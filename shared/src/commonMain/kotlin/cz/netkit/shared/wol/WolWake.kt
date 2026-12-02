package cz.netkit.shared.wol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/*
 * WoL send use-case (zadání 36 §2.5): network selection, broadcast target, repetition and sending,
 * without the wake probe and without UI state. WolController (app UI) and the home-screen widget
 * both call it; the caller owns the timeout.
 */

/**
 * Final check and socket write of one packet, run as one step: the guard calls `write` (a short
 * blocking UDP send) only while the caller still may send and returns whether it did. The widget runs
 * it inside its state transaction, so a change of the widget's device waits for the write or wins
 * before it (revize kolo 4).
 */
typealias PacketWriteGuard = suspend (write: () -> Unit) -> Boolean

/**
 * A [PacketSender] that resolves the target and prepares the socket (open, broadcast, bind) first and
 * only then hands the write to [PacketWriteGuard]; a refused guard skips the packet and returns false.
 * The widget uses it so a device change during DNS or socket setup never lets the old packet out
 * (revize kolo 3–4). Platforms without it (iOS) keep the plain [PacketSender] path, checked before
 * each packet only.
 */
interface GuardedPacketSender : PacketSender {
    suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray, guard: PacketWriteGuard): Boolean
}

sealed interface WolWakeResult {
    /** All [packets] were handed to the OS for [host] on [network]. */
    data class Sent(val network: WifiNetworkInfo, val host: String, val packets: Int) : WolWakeResult
    data class Failed(val reason: SendFailure) : WolWakeResult
}

/** Destination of the magic packet on [network]; null when an automatic broadcast cannot be derived. */
fun wolTargetHost(device: WolDevice, network: WifiNetworkInfo): String? = when (device.targetMode) {
    TargetMode.LIMITED_BROADCAST -> "255.255.255.255"
    TargetMode.CUSTOM -> requireNotNull(device.customTarget)
    TargetMode.AUTO_BROADCAST -> {
        val ip = network.ipv4?.let(::parseIpv4)
        (if (ip != null) network.prefixLength?.let { directedBroadcast(ip, it) } else null)?.toString()
    }
}

/**
 * Sends [repeatCount] magic packets for [device], [WolDevice.repeatIntervalMs] apart, over the current
 * Wi-Fi. [beforeSend] runs once the Wi-Fi network is known and before the target is resolved (the UI
 * uses it for its "already awake" pre-check); its exceptions count as an I/O failure.
 * [shouldContinue] is asked before every packet; [writeGuard] (only with a [GuardedPacketSender]) decides
 * the socket write itself after DNS and socket setup, default = [shouldContinue] then write. A refusal
 * stops the series with [SendFailure.CANCELLED]
 * (the widget uses it when its reservation is gone). Cancellation propagates; [PacketSendException]
 * becomes its reason, any other error [SendFailure.IO].
 */
suspend fun sendWolWake(
    device: WolDevice,
    networkInfo: NetworkInfoProvider,
    sender: PacketSender,
    repeatCount: Int = device.repeatCount,
    beforeSend: suspend (WifiNetworkInfo) -> Unit = {},
    shouldContinue: suspend () -> Boolean = { true },
    writeGuard: PacketWriteGuard = { write -> if (shouldContinue()) { write(); true } else false },
    /**
     * SecureOn password for [device] (zadání 39), asked once the Wi-Fi is known and before any packet:
     * null = plain 102 B packet; a [PacketSendException] with [SendFailure.SECURE_ON_UNAVAILABLE]
     * (fail-closed, see [secureOnPasswordForSend]) ends the wake before anything is sent.
     */
    secureOn: suspend () -> ByteArray? = { null },
): WolWakeResult {
    require(repeatCount >= 1)
    return try {
        val network = networkInfo.currentWifi() ?: return WolWakeResult.Failed(SendFailure.NO_WIFI)
        beforeSend(network)
        val host = wolTargetHost(device, network) ?: return WolWakeResult.Failed(SendFailure.NO_BROADCAST)
        val packet = secureOnMagicPacket(requireNotNull(parseMac(device.mac)), secureOn())
        repeat(repeatCount) { attempt ->
            if (attempt > 0) delay(device.repeatIntervalMs.toLong())
            if (!shouldContinue()) return WolWakeResult.Failed(SendFailure.CANCELLED)
            if (sender is GuardedPacketSender) {
                if (!sender.sendUdp(network.handle, host, device.port, packet, writeGuard))
                    return WolWakeResult.Failed(SendFailure.CANCELLED)
            } else sender.sendUdp(network.handle, host, device.port, packet)
        }
        WolWakeResult.Sent(network, host, repeatCount)
    } catch (e: CancellationException) { throw e
    } catch (e: PacketSendException) { WolWakeResult.Failed(e.reason)
    } catch (_: Exception) { WolWakeResult.Failed(SendFailure.IO)
    }
}

/** Longest span of repeated packets the widget allows, so the whole send fits its receiver budget. */
const val WOL_WIDGET_REPEAT_SPAN_MS = 4_000L

/**
 * Deadline of one widget tap, measured from entering the action callback: reading the widget state,
 * loading devices, publishing SENDING, sending and writing the result all fit in it. Android gives a
 * broadcast receiver about 10 s.
 */
const val WOL_WIDGET_TIMEOUT_MS = 8_000L

/** Part of [WOL_WIDGET_TIMEOUT_MS] kept for writing and drawing the result after the send. */
const val WOL_WIDGET_WRITE_RESERVE_MS = 1_500L

/** Time left for the send itself when [elapsedMillis] passed since the tap; 0 = do not start sending. */
fun wolWidgetSendBudget(elapsedMillis: Long): Long =
    (WOL_WIDGET_TIMEOUT_MS - WOL_WIDGET_WRITE_RESERVE_MS - elapsedMillis.coerceAtLeast(0)).coerceAtLeast(0)

/** Time left for any step (including the final write) when [elapsedMillis] passed since the tap. */
fun wolWidgetRemaining(elapsedMillis: Long): Long = (WOL_WIDGET_TIMEOUT_MS - elapsedMillis.coerceAtLeast(0)).coerceAtLeast(0)

/** Repeat count used by the widget: the device setting, shortened to fit [WOL_WIDGET_REPEAT_SPAN_MS]. */
fun wolWidgetRepeatCount(device: WolDevice): Int =
    device.repeatCount.coerceAtMost(1 + (WOL_WIDGET_REPEAT_SPAN_MS / device.repeatIntervalMs.coerceAtLeast(1)).toInt()).coerceAtLeast(1)
