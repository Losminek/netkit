package cz.netkit.app.wifi.live

import android.annotation.SuppressLint
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.annotation.RequiresApi
import cz.netkit.shared.wifi.AssociatedLink
import cz.netkit.shared.wifi.MloConnection
import cz.netkit.shared.wifi.MloScanWidth
import cz.netkit.shared.wifi.mloConnection
import cz.netkit.shared.wifi.usableBssid

/** MLO belongs to this radio sample. A platform read failure only drops the MLO detail. */
internal inline fun <T : Any> readLiveMlo(radio: T?, callbackInfo: T?, read: (T) -> MloConnection?): MloConnection? =
    try { (radio ?: callbackInfo)?.let(read) } catch (_: RuntimeException) { null }

/** One instance per foreground sampling loop. Only read the system scan cache, never start a scan. */
internal class MloReader(private val wifi: WifiManager) {
    private var cachedMld: String? = null
    private var readAtMs = 0L
    private var widths = emptyList<MloScanWidth>()

    fun read(info: WifiInfo, locationAllowed: Boolean, nowMs: Long): MloConnection? {
        if (Build.VERSION.SDK_INT < 34 || info.wifiStandard != ScanResult.WIFI_STANDARD_11BE) return null
        val links = info.associatedMloLinks.map { link ->
            AssociatedLink(link.linkId, link.band, link.channel,
                ScanResult.convertChannelToFrequencyMhzIfSupported(link.channel, link.band), link.rssi, link.state)
        }
        val mld = if (locationAllowed && links.isNotEmpty()) usableBssid(info.apMldMacAddress?.toString()) else null
        if (mld != cachedMld || (mld != null && nowMs - readAtMs >= 10_000)) {
            widths = if (mld == null) emptyList() else scanWidths(mld)
            cachedMld = mld
            readAtMs = nowMs
        }
        return mloConnection(links, mld, locationAllowed, widths, nowMs)
    }

    @RequiresApi(34)
    @SuppressLint("MissingPermission") // Caller checked precise location and the system location switch this tick.
    private fun scanWidths(mld: String): List<MloScanWidth> = try {
        wifi.scanResults.mapNotNull { scan ->
            if (scan.apMldMacAddress?.toString() == mld) MloScanWidth(mld, scan.apMloLinkId, scan.frequency,
                scan.timestamp / 1000, scan.channelWidth) else null
        }
    } catch (_: RuntimeException) {
        emptyList() // Cache unavailable or permission revoked during the read. Keep the link metrics.
    }
}
