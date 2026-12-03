package cz.netkit.app.netstatus

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import cz.netkit.app.publicip.PublicIpRepository
import cz.netkit.app.publicip.publicIpLookupEnabled
import cz.netkit.app.wifi.live.liveSsid
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.netstatus.NET_STATUS_REFRESH_BUDGET_MS
import cz.netkit.shared.publicip.PublicIpInfo
import cz.netkit.shared.netstatus.NetStatusLabel
import cz.netkit.shared.netstatus.NetStatusPatch
import cz.netkit.shared.netstatus.NetStatusSsidReport
import cz.netkit.shared.netstatus.netStatusPublicIp
import cz.netkit.shared.netstatus.netStatusRefreshData
import cz.netkit.shared.netstatus.parseNetStatusRefreshData
import cz.netkit.shared.overview.publicIpNetworkKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Zadání 55 (oprava SSID / veřejné IP): foreground reads for the network status widget outside Přehled.
 * Android hands out the SSID only to an app in the foreground with precise location, so these reads run
 * only from an activity the user just opened by a tap (refresh, configuration save) and only for the
 * options that are on. Nothing here runs in the background, periodically or without a tap.
 */

/** Longest public IP lookup after a tap (two traces + Cymru DNS run in parallel with 5 s steps). */
internal const val NET_STATUS_IP_LOOKUP_MS = 12_000L

internal object NetStatusForeground {
    private fun fineLocation(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * The connected SSID, read by the foreground activity (precise location granted, location on); null when
     * redacted or without Wi-Fi. `connectionInfo` is the one-shot call that works on API 29+ for a foreground app.
     */
    @Suppress("DEPRECATION")
    fun readSsid(context: Context): String? {
        if (!fineLocation(context)) return null
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        return try { liveSsid(wifi.connectionInfo?.ssid) } catch (_: Exception) { null }
    }

    /**
     * Public IP + provider of the active network after a tap, with the kind of that network; only while the lookup
     * is enabled in the app. Also the Veřejná IP widget's refresh (zadání 55, S3).
     */
    suspend fun lookupPublicIpInfo(context: Context): Pair<PublicIpInfo, NetKind>? = withContext(Dispatchers.IO) {
        if (!publicIpLookupEnabled(context)) return@withContext null
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return@withContext null
        val network = connectivity.activeNetwork ?: return@withContext null
        val caps = connectivity.getNetworkCapabilities(network)
        val kind = when {
            caps == null -> NetKind.OTHER
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetKind.VPN
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetKind.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetKind.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetKind.ETHERNET
            else -> NetKind.OTHER
        }
        val info = try {
            withTimeoutOrNull(NET_STATUS_IP_LOOKUP_MS) {
                PublicIpRepository(context).fetch(network, publicIpNetworkKey(kind, null, null, network.networkHandle))
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return@withContext null
        info to kind
    }

    /** Wall-clock time of a lookup ([PublicIpInfo.fetchedAtMs] is elapsedRealtime). */
    fun lookupWallTime(info: PublicIpInfo): Long = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - info.fetchedAtMs).coerceAtLeast(0)

    /** Public IP + provider of the active network after a tap; only while the lookup is enabled in the app. */
    suspend fun lookupPublicIp(context: Context): NetStatusLabel? {
        val (info, kind) = lookupPublicIpInfo(context) ?: return null
        // Zadání 55, S3: the same tap result also updates the Veřejná IP widget.
        (context.applicationContext as? NetKitApplication)?.publicIpWidget?.offer(info, kind)
        val address = info.v4?.address ?: info.v6?.address ?: return null
        return netStatusPublicIp(lookupWallTime(info), address, info.provider)
    }

    /**
     * After a tap: SSID (option on) now, the public IP (option on, lookup on) in the process scope, so the calling
     * activity can finish at once. Returns when the SSID part is stored.
     */
    suspend fun capture(context: Context) {
        val app = context.applicationContext as NetKitApplication
        val settings = app.netStatus.load().settings
        if (settings.showSsid) {
            val ssid = withContext(Dispatchers.IO) { readSsid(context) }
            // Only a read SSID is stored: a redacted read must not delete the last known one (H3).
            if (ssid != null) app.netStatus.applyForeground(NetStatusPatch(ssid = NetStatusSsidReport(System.currentTimeMillis(), ssid)))
        }
        if (settings.showPublicIp) app.appScope.launch {
            try {
                lookupPublicIp(app)?.let { app.netStatus.applyForeground(NetStatusPatch(publicIp = it)) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }
}

/**
 * The refresh icon of the status widget (zadání 55; replaces the 2.0 broadcast): a transparent, not exported
 * activity started directly by the widget's PendingIntent (no trampoline). In the foreground for a moment it
 * reads the radio values (as 2.0) and — only with the options on — the SSID and the public IP, then finishes.
 * The data URI carries only the app widget ID; IDs of other providers are refused.
 */
class NetStatusRefreshActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = parseNetStatusRefreshData(intent?.dataString)
        val ours = appWidgetId != null && AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider ==
            ComponentName(this, NetStatusWidgetReceiver::class.java)
        if (!ours) { finish(); return }
        val app = application as NetKitApplication
        // The activity has no UI; lifecycle of a plain Activity is enough, the work continues in the app scope.
        app.appScope.launch {
            try {
                withTimeoutOrNull(NET_STATUS_REFRESH_BUDGET_MS) {
                    app.netStatus.refresh()
                    NetStatusForeground.capture(this@NetStatusRefreshActivity)
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
            } finally {
                runOnUiThread { finish() }
            }
        }
    }

    companion object {
        fun intent(context: Context, appWidgetId: Int): Intent = Intent(context, NetStatusRefreshActivity::class.java)
            .setData(netStatusRefreshData(appWidgetId).toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
}
