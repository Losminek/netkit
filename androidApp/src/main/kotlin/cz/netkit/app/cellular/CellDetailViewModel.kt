package cz.netkit.app.cellular

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.netkit.shared.cellular.CellDetail
import cz.netkit.shared.cellular.cellDetailOf
import cz.netkit.shared.cellular.cellDetailRefreshPass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class CellDetailStatus { LOADING, READY, FAILED, NO_PERMISSION }

/** Detail of one SIM; [detail] is null until the first answer (and after a permission loss). */
data class CellDetailEntry(val status: CellDetailStatus, val detail: CellDetail? = null)

/** Subscription id → detail of every SIM whose expanded "Detail buňky" is on screen. */
data class CellDetailUiState(val bySim: Map<Int, CellDetailEntry> = emptyMap())

/**
 * Zadání 53 (D31): cell detail **only in memory, only while visible**.
 *
 * - The UI calls [show] when an expanded "Detail buňky" of a SIM is composed and the app is
 *   resumed, and [hide] when it collapses, scrolls away or the app pauses. Only shown SIMs are
 *   requested, each at most once per 5 s ([cellDetailRefreshPass]); without any shown SIM the loop
 *   ends (cancelled, no request in flight is awaited).
 * - [hide] also forgets the detail of that SIM: cell ID and TAC are a location hint, nothing is
 *   stored, exported, shared or sent, and the diagnostic report never reads this ViewModel.
 */
class CellDetailViewModel(application: Application) : AndroidViewModel(application) {
    private val reader = CellInfoReader(application)
    private val visible = linkedMapOf<Int, Int>()
    private val lastRequestMs = mutableMapOf<Int, Long>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var loop: Job? = null
    private val _state = MutableStateFlow(CellDetailUiState())
    val state: StateFlow<CellDetailUiState> = _state.asStateFlow()

    /** An expanded detail of [subscriptionId] became visible (reference counted). */
    fun show(subscriptionId: Int) {
        visible[subscriptionId] = (visible[subscriptionId] ?: 0) + 1
        _state.update { s ->
            if (subscriptionId in s.bySim) s else s.copy(bySim = s.bySim + (subscriptionId to CellDetailEntry(CellDetailStatus.LOADING)))
        }
        if (loop?.isActive == true) wake.trySend(Unit) else loop = viewModelScope.launch { run() }
    }

    /** The detail of [subscriptionId] left the screen: forget it, stop when nothing is shown. */
    fun hide(subscriptionId: Int) {
        val count = (visible[subscriptionId] ?: return) - 1
        if (count > 0) {
            visible[subscriptionId] = count
            return
        }
        visible.remove(subscriptionId)
        _state.update { it.copy(bySim = it.bySim - subscriptionId) }
        if (visible.isEmpty()) {
            loop?.cancel()
            loop = null
        }
    }

    private suspend fun run() {
        while (visible.isNotEmpty()) {
            // Each SIM's request time is read right before its own request (cellDetailRefreshPass).
            val nextMs = cellDetailRefreshPass({ visible.keys.toSet() }, lastRequestMs, SystemClock::elapsedRealtime) { id ->
                // Binder calls stay off the main thread (as CellularMonitor); cancellable.
                val result = withContext(Dispatchers.IO) { reader.read(id) }
                if (id in visible) apply(id, result)
            }
            // A newly shown SIM wakes the loop; the schedule still keeps 5 s per SIM.
            withTimeoutOrNull(nextMs.coerceAtLeast(MIN_WAIT_MS)) { wake.receive() }
        }
    }

    private fun apply(id: Int, result: CellInfoResult) {
        _state.update { s ->
            val previous = s.bySim[id]
            val entry = when (result) {
                is CellInfoResult.Cells -> CellDetailEntry(
                    CellDetailStatus.READY, cellDetailOf(result.readings, result.signalReadings),
                )
                // A failed refresh keeps the last answer on screen; without one it says so.
                CellInfoResult.Failed -> previous?.takeIf { it.detail != null } ?: CellDetailEntry(CellDetailStatus.FAILED)
                CellInfoResult.NoPermission -> CellDetailEntry(CellDetailStatus.NO_PERMISSION)
            }
            s.copy(bySim = s.bySim + (id to entry))
        }
    }

    private companion object {
        const val MIN_WAIT_MS = 250L
    }
}
