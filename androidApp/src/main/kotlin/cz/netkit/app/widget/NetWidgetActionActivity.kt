package cz.netkit.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.widget.Toast
import androidx.core.net.toUri
import cz.netkit.app.R
import cz.netkit.app.cellular.widget.CellWidgetReceiver
import cz.netkit.app.publicip.widget.PublicIpWidgetReceiver
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.netstatus.NET_STATUS_REFRESH_BUDGET_MS
import cz.netkit.shared.widget.NetWidgetAction
import cz.netkit.shared.widget.NetWidgetKind
import cz.netkit.shared.widget.netWidgetActionData
import cz.netkit.shared.widget.parseNetWidgetActionData
import cz.netkit.shared.widget.publicIpCopyText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Taps of the Mobilní síť and Veřejná IP widgets (zadání 55, S3): a transparent, not exported activity started directly
 * by the widget's own PendingIntent (no trampoline), like `NetStatusRefreshActivity` of Stav sítě. The data URI carries
 * only the widget kind, the action and the app widget ID ([netWidgetActionData]); an ID of another provider closes it.
 *
 * - Mobilní síť / refresh: in the foreground for a moment, one read of the signal without location ([cz.netkit.app.cellular.widget.CellWidgetStore.readNow]).
 * - Veřejná IP / refresh: one lookup, only with the lookup enabled in the app (else nothing is sent).
 * - Veřejná IP / copy: the stored address to the clipboard (Android 13+ shows its own confirmation).
 *
 * The work continues in the process scope, so the activity finishes at once (copy) or within the budget (refresh).
 */
class NetWidgetActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = parseNetWidgetActionData(intent?.dataString)
        val provider = when (action?.kind) {
            NetWidgetKind.CELL -> CellWidgetReceiver::class.java
            NetWidgetKind.PUBLIC_IP -> PublicIpWidgetReceiver::class.java
            null -> null
        }
        val ours = action != null && provider != null &&
            AppWidgetManager.getInstance(this).getAppWidgetInfo(action.appWidgetId)?.provider == ComponentName(this, provider)
        if (!ours) { finish(); return }
        val app = application as NetKitApplication
        if (action!!.action == NetWidgetAction.COPY) {
            // The process may have just started: read the stored snapshot first (small file, IO dispatcher).
            app.appScope.launch {
                val address = try { publicIpCopyText(app.publicIpWidget.load()) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                runOnUiThread { address?.let(::copy); finish() }
            }
            return
        }
        app.appScope.launch {
            try {
                withTimeoutOrNull(NET_STATUS_REFRESH_BUDGET_MS) {
                    when (action.kind) {
                        NetWidgetKind.CELL -> app.cellWidget.readNow()
                        // The lookup itself may outlive this activity (12 s limit in the process scope).
                        NetWidgetKind.PUBLIC_IP -> app.appScope.launch { app.publicIpWidget.refreshNow() }
                    }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
            } finally {
                runOnUiThread { finish() }
            }
        }
    }

    private fun copy(address: String) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(getString(R.string.ipwidget_title), address)
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        clipboard.setPrimaryClip(clip)
        // Android 13+ confirms a copy itself; below that a short toast says it happened.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.ipwidget_copied, Toast.LENGTH_SHORT).show()
    }

    companion object {
        fun intent(context: Context, kind: NetWidgetKind, action: NetWidgetAction, appWidgetId: Int): Intent =
            Intent(context, NetWidgetActionActivity::class.java)
                .setData(netWidgetActionData(kind, action, appWidgetId).toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
}
