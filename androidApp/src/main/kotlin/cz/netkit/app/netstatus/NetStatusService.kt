package cz.netkit.app.netstatus

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import cz.netkit.app.publicip.publicIpLookupEnabled
import cz.netkit.shared.netstatus.NET_STATUS_MAX_BYTES
import cz.netkit.shared.netstatus.NetStatusCodec
import cz.netkit.shared.netstatus.NetStatusCorrupt
import cz.netkit.shared.netstatus.NetStatusData
import cz.netkit.shared.cellular.CellRat
import cz.netkit.shared.cellular.CellSignal
import cz.netkit.shared.cellular.primaryDbm
import cz.netkit.shared.netstatus.NET_STATUS_OPERATOR_MAX
import cz.netkit.shared.netstatus.NetStatusCell
import cz.netkit.shared.netstatus.NetStatusPatch
import cz.netkit.shared.netstatus.NetStatusPrivacy
import cz.netkit.shared.netstatus.NetStatusRadioReader
import cz.netkit.shared.netstatus.NetStatusRadioReading
import cz.netkit.shared.netstatus.NetStatusRadioSource
import cz.netkit.shared.netstatus.NetStatusRecorder
import cz.netkit.shared.netstatus.NetStatusRefreshResult
import cz.netkit.shared.netstatus.NetStatusSettings
import cz.netkit.shared.netstatus.NetStatusSpeed
import cz.netkit.shared.netstatus.NetStatusSsidReport
import cz.netkit.shared.netstatus.NetStatusStore
import cz.netkit.shared.netstatus.NetStatusWidth
import cz.netkit.shared.netstatus.NetStatusGateway
import cz.netkit.shared.netstatus.netStatusRadio
import cz.netkit.shared.netstatus.netStatusPublicIp
import cz.netkit.shared.netstatus.refreshNetStatus
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** File of the widget snapshot: app-private, outside backups (`noBackupFilesDir`, plus `allowBackup=false`). */
internal const val NET_STATUS_FILE = "netstatus_widget.json"

/**
 * Snapshot file with an atomic replace (temp file + move), serialized by a mutex. [data] is the last read or
 * written state for the widget composition. An unreadable file counts as empty (both options off).
 */
internal class FileNetStatusStore(private val file: File) : NetStatusStore {
    private val mutex = Mutex()
    private val state = MutableStateFlow<NetStatusData?>(null)
    val data: StateFlow<NetStatusData?> = state.asStateFlow()

    override suspend fun read(): NetStatusData = withContext(Dispatchers.IO) { mutex.withLock { readLocked().also { state.value = it } } }

    override suspend fun update(transform: (NetStatusData) -> NetStatusData): NetStatusData = withContext(Dispatchers.IO) {
        mutex.withLock {
            val before = readLocked()
            val next = transform(before)
            if (next != before || !file.exists()) writeLocked(next)
            state.value = next
            next
        }
    }

    private fun readLocked(): NetStatusData {
        if (!file.exists()) return NetStatusData()
        return try {
            if (file.length() > NET_STATUS_MAX_BYTES) throw NetStatusCorrupt("size")
            NetStatusCodec.decode(file.readText(Charsets.UTF_8))
        } catch (_: NetStatusCorrupt) {
            NetStatusData()
        } catch (_: IOException) {
            NetStatusData()
        }
    }

    private fun writeLocked(data: NetStatusData) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(NetStatusCodec.encode(data), Charsets.UTF_8)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}

/** What may be kept now: SSID needs fine location (as reading it does), public IP its enabled lookup. Disk read. */
internal fun netStatusPrivacy(context: Context) = NetStatusPrivacy(
    locationGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED,
    publicIpLookupEnabled = publicIpLookupEnabled(context),
)

/**
 * The only owner of the network status widget snapshot (zadání 37), one per process in
 * `NetKitApplication.netStatus`. Screens offer foreground measurements; the widget reads [data] and
 * refreshes the radio values. Nothing here runs periodically or opens a socket.
 */
class NetStatusService internal constructor(
    private val context: Context,
    scope: CoroutineScope,
    private val store: FileNetStatusStore = FileNetStatusStore(File(context.noBackupFilesDir, NET_STATUS_FILE)),
    private val reader: NetStatusRadioReader = AndroidNetStatusRadioReader(context, scope),
) {
    private val refreshing = AtomicBoolean(false)
    private val recorder = NetStatusRecorder(
        scope = scope, store = store,
        privacy = { withContext(Dispatchers.IO) { netStatusPrivacy(context) } },
        elapsedMs = SystemClock::elapsedRealtime,
        nowMs = System::currentTimeMillis,
        onChanged = { NetStatusWidgets.redraw(context) },
    )

    /** Last known snapshot (`null` before the first read). */
    val data: StateFlow<NetStatusData?> get() = store.data

    suspend fun load(): NetStatusData = store.read()

    /** Přehled, 1 Hz: link values and optional SSID (written at most every 30 s). */
    fun offerLink(atMs: Long, frequencyMhz: Int?, rssiDbm: Int?, rxLinkMbps: Int?, txLinkMbps: Int?, ssid: String?) =
        recorder.offer(NetStatusPatch(
            radio = netStatusRadio(atMs, frequencyMhz, rssiDbm, rxLinkMbps, txLinkMbps, NetStatusRadioSource.FOREGROUND),
            ssid = NetStatusSsidReport(atMs, ssid),
        ))

    /** Přehled without a Wi-Fi network: the widget says "Bez Wi-Fi" from now on. */
    fun offerNoWifi(atMs: Long) = recorder.offer(NetStatusPatch(
        radio = cz.netkit.shared.netstatus.NetStatusRadio(atMs, wifi = false), ssid = NetStatusSsidReport(atMs, null)))

    fun offerGateway(atMs: Long, latencyMs: Double) = recorder.offer(NetStatusPatch(gateway = NetStatusGateway(atMs, latencyMs)))

    /** A finished speed test; its Wi-Fi context (if it ran on Wi-Fi) is a radio reading of the same time. */
    fun offerSpeed(atMs: Long, downloadMbps: Double?, uploadMbps: Double?, pingMs: Double?,
                   wifi: NetStatusRadioReading?, ssid: String?) = recorder.offer(NetStatusPatch(
        speed = NetStatusSpeed(atMs, downloadMbps, uploadMbps, pingMs),
        radio = wifi?.let { netStatusRadio(atMs, it.frequencyMhz, it.rssiDbm, it.rxLinkMbps, it.txLinkMbps, NetStatusRadioSource.FOREGROUND) },
        ssid = wifi?.let { NetStatusSsidReport(atMs, ssid) },
    ))

    /** Wi-Fi analyzer: channel width of the connected AP on [frequencyMhz]. */
    fun offerWidth(atMs: Long, frequencyMhz: Int, widthMhz: Int) = recorder.offer(NetStatusPatch(width = NetStatusWidth(atMs, frequencyMhz, widthMhz)))

    /**
     * Public IP shown in Přehled (only while its lookup is enabled) with its provider (AS name). The widget itself
     * looks it up only after an explicit tap (refresh, configuration save), never in the background.
     */
    fun offerPublicIp(atMs: Long, address: String, provider: String?) = recorder.offer(NetStatusPatch(
        publicIp = netStatusPublicIp(atMs, address, provider)))

    /** Zadání 55: the data SIM from Přehled (operator, standard, primary value); throttled like the link. */
    fun offerCell(atMs: Long, operator: String?, rat: CellRat, signal: CellSignal?) = recorder.offer(NetStatusPatch(cell = NetStatusCell(
        atMs = atMs, operator = operator?.trim()?.take(NET_STATUS_OPERATOR_MAX)?.takeIf { it.isNotBlank() }, rat = rat.name,
        dbm = primaryDbm(signal), rsrqDb = signal?.rsrqDb, sinrDb = signal?.sinrDb)))

    /** Přehled leaves the foreground: write what is pending now (zadání 55). */
    fun flush() = recorder.flush()

    /** A foreground read outside Přehled (refresh activity, configuration save): stored at once. */
    suspend fun applyForeground(patch: NetStatusPatch): NetStatusData = recorder.applyNow(patch)

    /** The lookup was switched off in Přehled: the stored copy goes at once. */
    suspend fun clearPublicIp() { recorder.update { it.copy(publicIp = null) } }

    suspend fun setSettings(settings: NetStatusSettings): NetStatusData = recorder.update { it.copy(settings = settings) }

    /** App start and every widget update: removes SSID / public IP no longer allowed. */
    suspend fun enforcePrivacy(): NetStatusData = recorder.enforcePrivacy()

    /** Instrumentation evidence only (zadání 37 AC-002/003): replaces the snapshot; the privacy rules still apply. */
    @androidx.annotation.VisibleForTesting
    internal suspend fun replaceForEvidence(data: NetStatusData): NetStatusData = recorder.update { data }

    /** The widget's refresh tap; a second tap while one runs is ignored. */
    suspend fun refresh(): NetStatusRefreshResult? {
        if (!refreshing.compareAndSet(false, true)) return null
        return try { refreshNetStatus(reader, recorder, System::currentTimeMillis) } finally { refreshing.set(false) }
    }
}

/**
 * Radio values for the refresh tap without location and without traffic (zadání 37 §2.2).
 *
 * - API 31+: a one-shot `ConnectivityManager.getNetworkCapabilities` — no `NetworkCallback`, so no
 *   `FLAG_INCLUDE_LOCATION_INFO`. The platform redacts SSID/BSSID without any location check; RSSI,
 *   frequency and link rates stay. They are as fresh as the last capabilities update of the Wi-Fi stack.
 * - API 29–30: `NetworkCapabilities` carry no `WifiInfo`; the legacy `WifiManager.connectionInfo` is the
 *   only source. Only radio values are taken from it (the system may still run its location check there).
 *
 * Binder calls are blocking, so they run in [scope] and the caller only awaits (cancellable deadline).
 */
internal class AndroidNetStatusRadioReader(context: Context, private val scope: CoroutineScope) : NetStatusRadioReader {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)

    override suspend fun read(): NetStatusRadioReading? = scope.async(Dispatchers.IO) { readBlocking() }.await()

    private fun readBlocking(): NetStatusRadioReading? {
        val info = if (Build.VERSION.SDK_INT >= 31) redactedWifiInfo() else legacyWifiInfo()
        return info?.let { NetStatusRadioReading(it.frequency, it.rssi, it.rxLinkSpeedMbps, it.txLinkSpeedMbps) }
    }

    private fun redactedWifiInfo(): WifiInfo? {
        @Suppress("DEPRECATION") // the only list of all networks; the Wi-Fi one may sit under a VPN
        val networks = connectivity.allNetworks
        return networks.firstNotNullOfOrNull { network ->
            connectivity.getNetworkCapabilities(network)
                ?.takeIf { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }
                ?.transportInfo as? WifiInfo
        }
    }

    @Suppress("DEPRECATION") // API 29–30 only, see the class comment
    private fun legacyWifiInfo(): WifiInfo? {
        val connected = connectivity.allNetworks.any { network ->
            connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        return if (connected) wifi.connectionInfo?.takeIf { it.networkId != -1 || it.rssi > -127 } else null
    }
}
