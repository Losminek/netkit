package cz.netkit.app.overview

import cz.netkit.app.backup.ConfigFile
import android.app.Application
import android.net.Uri
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.netkit.app.BuildConfig
import cz.netkit.app.net.ActiveNetworkInfo
import cz.netkit.app.speed.SpeedStore
import cz.netkit.app.wifi.ExportNotice
import cz.netkit.app.wifi.ExportSession
import cz.netkit.app.wifi.live.LiveWifiStandard
import cz.netkit.app.wifi.live.WifiLiveState
import cz.netkit.app.wifi.writeExportDocument
import cz.netkit.shared.net.InternetValidation
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.report.DIAGNOSTIC_LATENCY_WINDOW_S
import cz.netkit.shared.report.DiagnosticLatencyInput
import cz.netkit.shared.report.DiagnosticPublicIpInput
import cz.netkit.shared.report.DiagnosticReportInput
import cz.netkit.shared.report.DiagnosticWifiInput
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.SpeedRecord
import cz.netkit.shared.wifi.LiveSeries
import cz.netkit.shared.wifi.WifiBand
import cz.netkit.shared.wifi.normalizeBssid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The link facts of the active network the report needs, without the platform `Network` handle
 * (so [diagnosticReportInput] is a plain JVM function).
 */
internal data class ReportNetworkFacts(
    val kind: NetKind,
    val metered: Boolean,
    val interfaceName: String?,
    val ipv4: String?,
    val ipv6: String?,
    val gateway: String?,
    val dnsServers: List<String>,
    val privateDns: Boolean,
    val privateDnsHost: String?,
    val dhcpServer: String?,
    val mtu: Int,
    /** Vlna 6 B6: system validation of the default network. */
    val internet: InternetValidation? = null,
)

internal fun ActiveNetworkInfo.reportFacts() = ReportNetworkFacts(kind, metered, interfaceName, localIpv4, localIpv6, gateway, dnsServers,
    privateDnsActive, privateDnsServerName, dhcpServer, mtu, validation)

/**
 * Report input from what Přehled already holds (zadání 47 §1): the live state, the active
 * network's link facts and the newest speed-test / iperf3 records. Latency is the last
 * [DIAGNOSTIC_LATENCY_WINDOW_S] seconds before [nowElapsedMs]; the gateway only on Wi-Fi.
 * Deliberately nothing from the mobile card or the cell detail (D31: cell identity stays local).
 */
internal fun diagnosticReportInput(
    live: WifiLiveState, network: ReportNetworkFacts?, records: List<SpeedRecord>, widthMhz: Int?,
    appVersion: String, nowEpochMs: Long, nowElapsedMs: Long,
): DiagnosticReportInput {
    val link = live.link
    val wifiActive = link != null && (network == null || network.kind == NetKind.WIFI || network.kind == NetKind.VPN)
    // Revize kolo 1 (P2): the Wi-Fi monitor fills a missing address only when Wi-Fi is the reported
    // network; with mobile data or a VPN as the default it would describe a different network.
    val wifiReported = link != null && network?.kind == NetKind.WIFI
    fun window(series: LiveSeries): List<Double?> =
        series.samples.filter { it.elapsedMs > nowElapsedMs - DIAGNOSTIC_LATENCY_WINDOW_S * 1_000L && it.elapsedMs <= nowElapsedMs }.map { it.value }
    val publicIp = live.publicIp.info?.takeIf { live.publicIp.enabled }
    return DiagnosticReportInput(
        generatedAtMs = nowEpochMs,
        appVersion = appVersion,
        networkKind = network?.kind,
        metered = network?.metered,
        interfaceName = network?.interfaceName,
        ipv4 = network?.ipv4 ?: link?.ipv4Address?.takeIf { wifiReported },
        ipv6 = network?.ipv6,
        gateway = network?.gateway ?: link?.gatewayIpv4?.takeIf { wifiReported },
        dnsServers = network?.dnsServers.orEmpty(),
        privateDns = network?.privateDns == true,
        privateDnsHost = network?.privateDnsHost,
        dhcpServer = network?.dhcpServer,
        mtu = network?.mtu?.takeIf { it > 0 },
        wifi = if (!wifiActive || link == null) null else DiagnosticWifiInput(
            ssid = link.ssid, bssid = link.bssid, rssiDbm = link.rssiDbm, rxLinkMbps = link.rxLinkMbps, txLinkMbps = link.txLinkMbps,
            frequencyMhz = link.frequencyMhz, channel = link.channel, band = link.band, widthMhz = widthMhz,
            standard = link.wifiStandard?.let { standardText(it, link.band) },
        ),
        gatewayLatency = if (wifiActive) DiagnosticLatencyInput(live.gatewayLatency.target, window(live.gatewayLatency.series)) else null,
        internetLatency = DiagnosticLatencyInput(live.internetLatency.target, window(live.internetLatency.series)),
        publicIp = publicIp?.let { DiagnosticPublicIpInput(it.v4?.address, it.v6?.address, it.asn, it.provider) },
        lastSpeedTest = records.filter { it.engine != SpeedEngine.IPERF3 }.maxByOrNull { it.timestampMs },
        lastIperf3 = records.filter { it.engine == SpeedEngine.IPERF3 }.maxByOrNull { it.timestampMs },
        internet = network?.internet,
    )
}

/** "802.11ax (Wi-Fi 6E)" on 6 GHz; the generation names of the Wi-Fi Alliance. */
internal fun standardText(standard: LiveWifiStandard, band: WifiBand): String = when (standard) {
    LiveWifiStandard.LEGACY -> "802.11a/b/g"
    LiveWifiStandard.N -> "802.11n (Wi-Fi 4)"
    LiveWifiStandard.AC -> "802.11ac (Wi-Fi 5)"
    LiveWifiStandard.AX -> if (band == WifiBand.GHZ_6) "802.11ax (Wi-Fi 6E)" else "802.11ax (Wi-Fi 6)"
    LiveWifiStandard.AD -> "802.11ad"
    LiveWifiStandard.BE -> "802.11be (Wi-Fi 7)"
}

/** UI state of the report dialog; [input] null while [loading] or closed. */
data class DiagnosticReportUiState(
    val open: Boolean = false,
    val loading: Boolean = false,
    val input: DiagnosticReportInput? = null,
    val saveNotice: ExportNotice? = null,
)

/**
 * Zadání 47 §1: builds the report input when the dialog opens (speed history read from the
 * app-private store, channel width from the last cached scan; no new scan, no network request)
 * and writes the chosen text to a SAF document. Nothing is kept after [close].
 */
class DiagnosticReportViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val store = SpeedStore(ConfigFile.SPEED.resolve(application))
    private val export = ExportSession<Uri> { uri, text -> writeExportDocument(app, uri, text) }
    private val _state = MutableStateFlow(DiagnosticReportUiState())
    val state: StateFlow<DiagnosticReportUiState> = _state.asStateFlow()
    private var job: Job? = null

    internal fun open(live: WifiLiveState, network: ActiveNetworkInfo?) {
        job?.cancel()
        export.clear()
        _state.value = DiagnosticReportUiState(open = true, loading = true)
        val facts = network?.reportFacts()
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowEpoch = System.currentTimeMillis()
        job = viewModelScope.launch {
            val records = store.read().data.records
            val width = withContext(Dispatchers.IO) { cachedWidthMhz(live.link?.bssid) }
            val input = diagnosticReportInput(live, facts, records, width, BuildConfig.VERSION_NAME, nowEpoch, nowElapsed)
            _state.update { if (it.open) it.copy(loading = false, input = input) else it }
        }
    }

    fun close() {
        job?.cancel()
        export.clear()
        _state.value = DiagnosticReportUiState()
    }

    /** Captures [text] for the SAF picker result; the file gets exactly this snapshot. */
    fun prepareSave(text: String): Boolean = export.prepare(text).also { syncNotice() }

    fun saveLaunchFailed() {
        export.launchFailed()
        syncNotice()
    }

    fun save(uri: Uri?) {
        viewModelScope.launch {
            export.save(uri)
            syncNotice()
        }
    }

    private fun syncNotice() = _state.update { it.copy(saveNotice = export.notice.value) }

    /** Width of the connected BSS from the last scan the system cached; null without a match or permission. */
    private fun cachedWidthMhz(bssid: String?): Int? {
        val target = normalizeBssid(bssid) ?: return null
        val wifi = app.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        val result = try { wifi.scanResults.orEmpty().firstOrNull { normalizeBssid(it.BSSID) == target } } catch (_: SecurityException) { null }
            ?: return null
        return when (result.channelWidth) {
            ScanResult.CHANNEL_WIDTH_20MHZ -> 20
            ScanResult.CHANNEL_WIDTH_40MHZ -> 40
            ScanResult.CHANNEL_WIDTH_80MHZ -> 80
            ScanResult.CHANNEL_WIDTH_160MHZ, ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
            else -> if (Build.VERSION.SDK_INT >= 33 && result.channelWidth == ScanResult.CHANNEL_WIDTH_320MHZ) 320 else null
        }
    }
}
