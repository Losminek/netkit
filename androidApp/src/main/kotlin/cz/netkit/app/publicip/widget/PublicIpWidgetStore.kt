package cz.netkit.app.publicip.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import cz.netkit.app.netstatus.NetStatusForeground
import cz.netkit.app.publicip.publicIpLookupEnabled
import cz.netkit.app.widget.WidgetSnapshotFile
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.netstatus.netStatusPublicIp
import cz.netkit.shared.netstatus.NetStatusPatch
import cz.netkit.shared.publicip.PublicIpInfo
import cz.netkit.shared.widget.PUBLIC_IP_WIDGET_MAX_BYTES
import cz.netkit.shared.widget.PublicIpWidgetCodec
import cz.netkit.shared.widget.PublicIpWidgetData
import cz.netkit.shared.widget.publicIpWidgetData
import cz.netkit.shared.widget.mergePublicIpWidget
import cz.netkit.shared.widget.publicIpWidgetFailed
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

internal const val PUBLIC_IP_WIDGET_FILE = "publicip_widget.json"

/**
 * The only owner of the "Veřejná IP" widget snapshot (zadání 55, S3), one per process in
 * `NetKitApplication.publicIpWidget`. Values come only from a lookup the app ran anyway (Přehled, Stav sítě refresh)
 * or from a tap on this widget / its Save — never in the background, and only while "look up the public IP" is on.
 * Every write checks that setting inside the file lock right before writing; off deletes the file.
 */
class PublicIpWidgetStore internal constructor(private val context: Context, private val scope: CoroutineScope) {
    private val file = WidgetSnapshotFile(File(context.noBackupFilesDir, PUBLIC_IP_WIDGET_FILE), PUBLIC_IP_WIDGET_MAX_BYTES,
        PublicIpWidgetCodec::encode, PublicIpWidgetCodec::decode)

    val data: StateFlow<PublicIpWidgetData?> get() = file.data

    private val lookupState = MutableStateFlow<Boolean?>(null)

    /**
     * "Look up the public IP" as this store last saw it (null = not read yet). A running widget session collects it
     * together with [data], so switching the lookup off hides the address at once (review of S3: `updateAll` does
     * not restart `provideGlance` of a running session).
     */
    val lookupEnabled: StateFlow<Boolean?> get() = lookupState

    suspend fun load(): PublicIpWidgetData? = file.read()

    /** A lookup result of the app (Přehled, Stav sítě refresh); [kind] = the network it ran on. */
    fun offer(info: PublicIpInfo, kind: NetKind?) {
        val next = publicIpWidgetData(NetStatusForeground.lookupWallTime(info), info.v4?.address, info.v6?.address, info.asn, info.provider, kind)
        if (next.v4 == null && next.v6 == null) return
        // Review of S3: Přehled hands over its cached result again; an older result never replaces a newer widget one.
        scope.launch { write { previous -> mergePublicIpWidget(previous, next, System.currentTimeMillis()) } }
    }

    /**
     * The widget's tap (activity in the foreground). Lookup off = nothing is sent and the copy is deleted.
     * A failed lookup keeps the older addresses with their own time and records the failure.
     */
    suspend fun refreshNow(): PublicIpWidgetData? {
        val app = context.applicationContext as NetKitApplication
        val result = NetStatusForeground.lookupPublicIpInfo(app)
        if (result == null) {
            val now = System.currentTimeMillis()
            return write { previous -> publicIpWidgetFailed(previous, now) }
        }
        val (info, kind) = result
        val next = publicIpWidgetData(NetStatusForeground.lookupWallTime(info), info.v4?.address, info.v6?.address, info.asn, info.provider, kind)
        // The Stav sítě widget shows the same address when its own option is on (same tap, no second lookup).
        try {
            if (app.netStatus.load().settings.showPublicIp) (info.v4?.address ?: info.v6?.address)?.let { address ->
                app.netStatus.applyForeground(NetStatusPatch(publicIp = netStatusPublicIp(next.atMs ?: System.currentTimeMillis(), address, info.provider)))
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        return write { previous ->
            next.takeIf { it.v4 != null || it.v6 != null }?.let { mergePublicIpWidget(previous, it, System.currentTimeMillis(), fresh = true) }
                ?: publicIpWidgetFailed(previous, System.currentTimeMillis())
        }
    }

    /** The lookup was switched off (Přehled) or is off at a widget update: the stored copy goes. */
    suspend fun clear() {
        lookupState.value = false
        file.update { null }
        PublicIpWidgets.redraw(context)
    }

    /** The lookup was switched on (Přehled): the widget leaves "Zjišťování vypnuto" before the first result. */
    suspend fun lookupSwitchedOn() {
        lookupState.value = withContext(Dispatchers.IO) { publicIpLookupEnabled(context) }
        PublicIpWidgets.redraw(context)
    }

    /** Every widget update: a copy kept although the lookup is off is deleted. */
    suspend fun enforcePrivacy(): PublicIpWidgetData? {
        val current = file.read()
        val enabled = withContext(Dispatchers.IO) { publicIpLookupEnabled(context) }
        lookupState.value = enabled
        if (current != null && !enabled) { file.update { null }; return null }
        return current
    }

    private suspend fun write(transform: (PublicIpWidgetData?) -> PublicIpWidgetData?): PublicIpWidgetData? {
        val saved = try {
            // The setting is read under the file lock, right before the write (as the Stav sítě snapshot, revize 37/1).
            file.update { previous ->
                val enabled = publicIpLookupEnabled(context)
                lookupState.value = enabled
                if (enabled) transform(previous) else null
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        PublicIpWidgets.redraw(context)
        return saved
    }

    /** Instrumentation evidence only: replaces the snapshot. */
    @androidx.annotation.VisibleForTesting
    internal suspend fun replaceForEvidence(data: PublicIpWidgetData?) { file.update { data } }
}

object PublicIpWidgets {
    suspend fun redraw(context: Context) {
        try { PublicIpWidget().updateAll(context) } catch (e: CancellationException) { throw e } catch (_: IllegalStateException) { }
    }
}
