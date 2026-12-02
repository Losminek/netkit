package cz.netkit.shared.wol

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** WoL use-case (zadání 36 §2.5) over a fake PacketSender; MACs are locally administered test values. */
@OptIn(ExperimentalCoroutinesApi::class)
class WolWakeTest {
    private val handle = object : WifiNetworkHandle {}
    private val wifi = WifiNetworkInfo(handle, "192.168.50.23", 24)
    private fun device(mode: TargetMode = TargetMode.AUTO_BROADCAST, custom: String? = null, repeat: Int = 3, interval: Int = 250) =
        WolDevice("pc", "PC", "02:00:5E:10:00:01", mode, custom, 9, createdAt = 1, updatedAt = 1, repeatCount = repeat, repeatIntervalMs = interval)
    private fun provider(info: WifiNetworkInfo?) = object : NetworkInfoProvider { override suspend fun currentWifi() = info }

    private class Sender(private val now: () -> Long) : PacketSender {
        val sends = mutableListOf<Triple<String, Int, ByteArray>>()
        val times = mutableListOf<Long>()
        var failWith: Exception? = null
        override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray) {
            failWith?.let { throw it }
            sends += Triple(host, port, payload); times += now()
        }
    }

    @Test fun repeatsWithTheConfiguredIntervalAndPacket() = runTest {
        val sender = Sender { currentTime }
        val result = sendWolWake(device(repeat = 4, interval = 300), provider(wifi), sender)
        val sent = assertIs<WolWakeResult.Sent>(result)
        assertEquals(4, sent.packets)
        assertEquals(listOf(0L, 300L, 600L, 900L), sender.times)
        val packet = magicPacket(parseMac("02:00:5E:10:00:01")!!)
        sender.sends.forEach { (host, port, bytes) -> assertEquals("192.168.50.255", host); assertEquals(9, port); assertContentEquals(packet, bytes) }
    }

    @Test fun broadcastTargetFollowsTheMode() = runTest {
        suspend fun hostFor(device: WolDevice, info: WifiNetworkInfo = wifi): String? {
            val sender = Sender { currentTime }
            sendWolWake(device, provider(info), sender, repeatCount = 1)
            return sender.sends.singleOrNull()?.first
        }
        assertEquals("192.168.50.255", hostFor(device(TargetMode.AUTO_BROADCAST)))
        assertEquals("10.20.0.255", hostFor(device(TargetMode.AUTO_BROADCAST), WifiNetworkInfo(handle, "10.20.0.7", 24)))
        assertEquals("255.255.255.255", hostFor(device(TargetMode.LIMITED_BROADCAST)))
        assertEquals("192.0.2.9", hostFor(device(TargetMode.CUSTOM, "192.0.2.9")))
        assertEquals("pc.home.arpa", hostFor(device(TargetMode.CUSTOM, "pc.home.arpa")))
        // /31, /32 or no IPv4 → no directed broadcast, nothing sent.
        val noBroadcast = Sender { currentTime }
        assertEquals(WolWakeResult.Failed(SendFailure.NO_BROADCAST),
            sendWolWake(device(), provider(WifiNetworkInfo(handle, "192.168.50.23", 32)), noBroadcast))
        assertEquals(WolWakeResult.Failed(SendFailure.NO_BROADCAST),
            sendWolWake(device(), provider(WifiNetworkInfo(handle, null, null)), noBroadcast))
        assertTrue(noBroadcast.sends.isEmpty())
    }

    @Test fun noWifiSendsNothing() = runTest {
        val sender = Sender { currentTime }
        var hook = false
        assertEquals(WolWakeResult.Failed(SendFailure.NO_WIFI), sendWolWake(device(), provider(null), sender, beforeSend = { hook = true }))
        assertTrue(sender.sends.isEmpty())
        assertTrue(!hook, "the pre-send hook runs only with a Wi-Fi network")
    }

    @Test fun sendErrorsMapToReasons() = runTest {
        val dns = Sender { currentTime }.apply { failWith = PacketSendException(SendFailure.DNS) }
        assertEquals(WolWakeResult.Failed(SendFailure.DNS), sendWolWake(device(TargetMode.CUSTOM, "pc.home.arpa"), provider(wifi), dns))
        val io = Sender { currentTime }.apply { failWith = IllegalStateException("socket") }
        assertEquals(WolWakeResult.Failed(SendFailure.IO), sendWolWake(device(), provider(wifi), io))
        val hookFailure = sendWolWake(device(), provider(wifi), Sender { currentTime }, beforeSend = { error("probe") })
        assertEquals(WolWakeResult.Failed(SendFailure.IO), hookFailure)
    }

    @Test fun callerTimeoutCancelsRemainingRepeats() = runTest {
        val sender = Sender { currentTime }
        val result = withTimeoutOrNull(450) { sendWolWake(device(repeat = 10, interval = 200), provider(wifi), sender) }
        assertNull(result, "timeout propagates as cancellation, not as a failure result")
        assertEquals(3, sender.sends.size)
    }

    @Test fun seriesStopsWhenTheCallerSaysSo() = runTest {
        val sender = Sender { currentTime }
        var allowed = 2
        val result = sendWolWake(device(repeat = 5), provider(wifi), sender, shouldContinue = { allowed-- > 0 })
        assertEquals(WolWakeResult.Failed(SendFailure.CANCELLED), result)
        assertEquals(2, sender.sends.size)
    }

    @Test fun widgetRepeatCountFitsTheReceiverBudget() {
        assertEquals(3, wolWidgetRepeatCount(device(repeat = 3, interval = 250)))
        assertEquals(10, wolWidgetRepeatCount(device(repeat = 10, interval = 250)))
        assertEquals(3, wolWidgetRepeatCount(device(repeat = 10, interval = 2000)), "1 + 4000/2000")
        assertEquals(1, wolWidgetRepeatCount(device(repeat = 1, interval = 2000)))
        // Worst case of the widget: repeats + DNS stay under its own timeout.
        val worst = device(repeat = 10, interval = 2000)
        assertTrue((wolWidgetRepeatCount(worst) - 1) * worst.repeatIntervalMs <= WOL_WIDGET_REPEAT_SPAN_MS)
        assertTrue(WOL_WIDGET_TIMEOUT_MS < 10_000)
    }

    @Test fun widgetDeadlineCountsFromTheTap() {
        assertEquals(WOL_WIDGET_TIMEOUT_MS - WOL_WIDGET_WRITE_RESERVE_MS, wolWidgetSendBudget(0))
        // Slow store read: less time for the send, the write reserve stays.
        assertEquals(WOL_WIDGET_TIMEOUT_MS - WOL_WIDGET_WRITE_RESERVE_MS - 3_000, wolWidgetSendBudget(3_000))
        assertEquals(0, wolWidgetSendBudget(WOL_WIDGET_TIMEOUT_MS - WOL_WIDGET_WRITE_RESERVE_MS))
        assertEquals(0, wolWidgetSendBudget(60_000))
        assertEquals(WOL_WIDGET_WRITE_RESERVE_MS, wolWidgetRemaining(WOL_WIDGET_TIMEOUT_MS - WOL_WIDGET_WRITE_RESERVE_MS))
        assertEquals(0, wolWidgetRemaining(9_000))
        // The longest allowed repeat span plus a DNS lookup fits the send budget.
        assertTrue(WOL_WIDGET_REPEAT_SPAN_MS < wolWidgetSendBudget(0))
    }
}
