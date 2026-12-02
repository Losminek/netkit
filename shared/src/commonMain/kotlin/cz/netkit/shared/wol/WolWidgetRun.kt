package cz.netkit.shared.wol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * One "Wake" tap of the home-screen widget (zadání 36 §2.6, revize kolo 1 a 2). Platform-free so the
 * whole sequence is tested with fake stores, senders and virtual time; Android supplies the Glance
 * preferences store, the device store and the clocks.
 */

/** Transactions over one widget's stored state (Glance preferences on Android). */
interface WolWidgetStore {
    /** Atomically replaces the current state with [change] of it and returns the stored result. */
    suspend fun transact(change: (WolWidgetState) -> WolWidgetState): WolWidgetState
    suspend fun read(): WolWidgetState
}

enum class WolWidgetRunOutcome { REFUSED, DEVICE_GONE, FINISHED, LOST_RESERVATION }

/**
 * Runs one tap within [WOL_WIDGET_TIMEOUT_MS] measured by [elapsedMillis] from the tap:
 * 1. reserve (drawn key and revision must match, see [reserveWolWidgetWake]); a refused tap only redraws;
 * 2. redraw SENDING, load devices, check the binding and that the reservation still holds;
 * 3. send; the series stops before the next packet once the reservation is gone, and with a
 *    [GuardedPacketSender] the final check and the socket write of each packet run inside one store
 *    transaction (after DNS and socket setup), serialized with any change of the widget's binding;
 * 4. write the result with the real remaining time (writing before redrawing); with no time left the
 *    reservation simply expires ([WOL_WIDGET_STALE_SENDING_MS]).
 */
suspend fun runWolWidgetWake(
    tap: WolWidgetTap,
    reservation: String,
    store: WolWidgetStore,
    loadDevices: suspend () -> List<WolDevice>?,
    networkInfo: NetworkInfoProvider,
    sender: PacketSender,
    nowMillis: () -> Long,
    elapsedMillis: () -> Long,
    redraw: suspend () -> Unit,
    /** SecureOn password of the bound device (zadání 39), fail-closed via [secureOnPasswordForSend]. */
    secureOnPassword: suspend (WolDevice) -> ByteArray? = { null },
): WolWidgetRunOutcome {
    suspend fun <T> inSendBudget(block: suspend () -> T): T? {
        val budget = wolWidgetSendBudget(elapsedMillis())
        return if (budget <= 0) null else withTimeoutOrNull(budget) { block() }
    }
    var binding: String? = null
    /** The reservation still holds and (once the device is known) still targets the same configuration. */
    fun owns(state: WolWidgetState) = state.sendToken == reservation && (binding == null || state.bindingKey == binding)
    suspend fun holds() = owns(store.read())

    val reserved = inSendBudget { store.transact { reserveWolWidgetWake(it, tap, nowMillis(), reservation) } }
    if (reserved?.sendToken != reservation) {
        // Stale drawing, second callback of a double tap or another device chosen: show the current state.
        inSendBudget { redraw() }
        return WolWidgetRunOutcome.REFUSED
    }
    val deviceId = requireNotNull(reserved.deviceId)
    val deviceKey = requireNotNull(reserved.deviceKey)
    var status = WolWidgetStatus.FAILED
    var devices: List<WolDevice>? = null
    var outcome = WolWidgetRunOutcome.FINISHED
    try {
        inSendBudget { redraw() }
        devices = inSendBudget {
            try { loadDevices() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        }
        val device = devices?.firstOrNull { it.id == deviceId && wolDeviceKey(it) == deviceKey }
        when {
            devices != null && device == null -> outcome = WolWidgetRunOutcome.DEVICE_GONE
            device != null && inSendBudget {
                // Adopt the configuration being sent (revize 39/4); a later change of it cancels this reservation.
                binding = wolDeviceBindingKey(device)
                store.transact { if (it.sendToken == reservation) it.copy(bindingKey = binding) else it }
                holds()
            } != true -> outcome = WolWidgetRunOutcome.LOST_RESERVATION
            device != null -> {
                val result = inSendBudget {
                    sendWolWake(device, networkInfo, sender, wolWidgetRepeatCount(device), shouldContinue = { holds() },
                        secureOn = { secureOnPassword(device) },
                        // Last check and socket write inside one widget transaction: a new choice or a
                        // deletion either wins before it (no write) or waits until the write is done.
                        writeGuard = { write ->
                            var wrote = false
                            store.transact { current -> current.also { if (owns(it)) { write(); wrote = true } } }
                            wrote
                        })
                }
                if ((result as? WolWakeResult.Failed)?.reason == SendFailure.CANCELLED) outcome = WolWidgetRunOutcome.LOST_RESERVATION
                status = wolWidgetStatus(result)
            }
        }
    } finally {
        withContext(NonCancellable) {
            val writeTime = wolWidgetRemaining(elapsedMillis())
            if (writeTime > 0) {
                val written = withTimeoutOrNull(writeTime) {
                    store.transact { current ->
                        val list = devices
                        // A readable list without the bound device: deleted or replaced, never "sent".
                        if (list != null && boundWolDevice(current, list) == null && current.sendToken == reservation) syncWolWidgetState(current, list)
                        else completeWolWidgetWake(current, reservation, deviceId, deviceKey, status, nowMillis())
                    }
                }
                val redrawTime = wolWidgetRemaining(elapsedMillis())
                if (written != null && redrawTime > 0) withTimeoutOrNull(redrawTime) { redraw() }
            }
        }
    }
    return outcome
}

/**
 * Data URI of one drawn "Wake" button (revize kolo 3). Android identifies a PendingIntent by its intent
 * data, so every widget, device key and revision gets its own PendingIntent: redrawing for device B can
 * never update the extras of a PendingIntent still held by an older drawing for A. The URI carries the
 * whole tap; there are no extras.
 */
fun wolWidgetWakeData(appWidgetId: Int, tap: WolWidgetTap): String {
    require(appWidgetId >= 0 && tap.revision >= 0 && tap.deviceKey.length == 16 && tap.deviceKey.all { it in '0'..'9' || it in 'a'..'f' })
    return "$WOL_WIDGET_WAKE_SCHEME://wake/$appWidgetId/${tap.deviceKey}/${tap.revision}"
}

const val WOL_WIDGET_WAKE_SCHEME = "netkit-wol-widget"

private val wakeData = Regex("^$WOL_WIDGET_WAKE_SCHEME://wake/([0-9]{1,10})/([0-9a-f]{16})/([0-9]{1,19})$")

/** Strict inverse of [wolWidgetWakeData]; null for anything else. */
fun parseWolWidgetWakeData(data: String?): Pair<Int, WolWidgetTap>? {
    val match = wakeData.matchEntire(data ?: return null) ?: return null
    val (id, key, revision) = match.destructured
    return (id.toIntOrNull() ?: return null) to WolWidgetTap(key, revision.toLongOrNull() ?: return null)
}
