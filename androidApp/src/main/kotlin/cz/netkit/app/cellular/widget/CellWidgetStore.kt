package cz.netkit.app.cellular.widget

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.glance.appwidget.updateAll
import cz.netkit.app.cellular.CellularMonitor
import cz.netkit.app.cellular.cellularPermissionNeeded
import cz.netkit.app.widget.OrderedWrites
import cz.netkit.app.widget.WidgetSnapshotFile
import cz.netkit.shared.cellular.CellularState
import cz.netkit.shared.widget.CELL_WIDGET_MAX_BYTES
import cz.netkit.shared.widget.CellWidgetCodec
import cz.netkit.shared.widget.CellWidgetData
import cz.netkit.shared.widget.CellWidgetSource
import cz.netkit.shared.widget.cellReadComplete
import cz.netkit.shared.widget.cellWidgetData
import cz.netkit.shared.widget.cellWidgetWriteNow
import cz.netkit.shared.widget.mergeCellWidget
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val CELL_WIDGET_FILE = "cell_widget.json"
/** Longest foreground read after a tap: the first TelephonyCallback reports arrive right after registration. */
internal const val CELL_WIDGET_READ_MS = 2_500L

/**
 * The only owner of the "Mobilní síť" widget snapshot (zadání 55, S3), one per process in
 * `NetKitApplication.cellWidget`. Přehled offers every monitor state (written at once when the structure changes,
 * otherwise at most every 30 s, the rest on [flush]); a tap on the widget and the configuration's Save read the
 * monitor once in the foreground ([readNow]). Nothing runs periodically, nothing needs a new permission or location.
 */
class CellWidgetStore internal constructor(private val context: Context, private val scope: CoroutineScope) {
    private val file = WidgetSnapshotFile(File(context.noBackupFilesDir, CELL_WIDGET_FILE), CELL_WIDGET_MAX_BYTES,
        CellWidgetCodec::encode, CellWidgetCodec::decode)
    private val lock = Any()
    private var written: CellWidgetData? = null
    private var writtenAtElapsed: Long? = null
    private var pending: Pair<CellWidgetData, Long>? = null
    private val order = OrderedWrites()

    val data: StateFlow<CellWidgetData?> get() = file.data

    suspend fun load(): CellWidgetData? = file.read()

    /** Přehled (foreground), each monitor state; [askPhoneState] = `cellularPermissionNeeded` as Přehled computed it. */
    fun offer(state: CellularState, askPhoneState: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val next = cellWidgetData(state, System.currentTimeMillis(), now, CellWidgetSource.FOREGROUND, askPhoneState)
        val sequence = synchronized(lock) {
            val sequence = order.next()
            if (cellWidgetWriteNow(written, writtenAtElapsed, next, now)) {
                written = next; writtenAtElapsed = now; pending = null; sequence
            } else { pending = next to sequence; null }
        }
        if (sequence != null) scope.launch { store(next, sequence) }
    }

    /** Přehled leaves the foreground: the pending offer is written now. */
    fun flush() {
        val (next, sequence) = synchronized(lock) {
            pending?.also { written = it.first; writtenAtElapsed = SystemClock.elapsedRealtime(); pending = null }
        } ?: return
        scope.launch { store(next, sequence) }
    }

    /** Tap or configuration save (activity in the foreground): one monitor read, stored at once. */
    suspend fun readNow(): CellWidgetData? {
        val state = readCellularOnce(context) ?: return null
        val next = cellWidgetData(state, System.currentTimeMillis(), SystemClock.elapsedRealtime(), CellWidgetSource.WIDGET_REFRESH,
            withContext(Dispatchers.IO) { cellularPermissionNeeded(context) })
        val sequence = synchronized(lock) { written = next; writtenAtElapsed = SystemClock.elapsedRealtime(); pending = null; order.next() }
        return store(next, sequence)
    }

    /**
     * Writes run as separate coroutines and may reach the file lock out of order; [sequence] (taken when [next] was
     * created) lets only a newer state through, an older one keeps the stored snapshot (review of S3).
     */
    private suspend fun store(next: CellWidgetData, sequence: Long): CellWidgetData? {
        val saved = try {
            file.update { previous -> if (order.claim(sequence)) mergeCellWidget(previous, next) else previous }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        CellWidgets.redraw(context)
        return saved
    }

    /** Instrumentation evidence only: replaces the snapshot. */
    @androidx.annotation.VisibleForTesting
    internal suspend fun replaceForEvidence(data: CellWidgetData?) { file.update { data } }
}

/**
 * The [CellularMonitor] for at most [CELL_WIDGET_READ_MS]: until [cellReadComplete] (every SIM has a signal, a known
 * standard and, where delivered, its display info; or no SIM / airplane mode), then the last state. The monitor stops (callbacks unregistered) when this returns.
 */
internal suspend fun readCellularOnce(context: Context): CellularState? {
    var last: CellularState? = null
    // Display info (4G+ / 5G NSA): API 31+ without a permission; API 30 only with READ_PHONE_STATE (CellularMonitor).
    val displayInfoExpected = Build.VERSION.SDK_INT >= 31 ||
        (Build.VERSION.SDK_INT == 30 && context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED)
    try {
        withTimeoutOrNull(CELL_WIDGET_READ_MS) {
            CellularMonitor(context).observe().first { state ->
                last = state
                cellReadComplete(state, displayInfoExpected)
            }
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    return last
}

object CellWidgets {
    suspend fun redraw(context: Context) {
        try { CellWidget().updateAll(context) } catch (e: CancellationException) { throw e } catch (_: IllegalStateException) { }
    }
}
