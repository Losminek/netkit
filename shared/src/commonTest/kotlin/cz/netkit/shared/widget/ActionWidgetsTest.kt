package cz.netkit.shared.widget

import cz.netkit.shared.net.NetKind
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.SpeedRecord
import cz.netkit.shared.ssh.ConsoleKind
import cz.netkit.shared.ssh.ConsoleProfile
import cz.netkit.shared.ssh.SshData
import cz.netkit.shared.ssh.SshProfile
import cz.netkit.shared.wol.TargetMode
import cz.netkit.shared.wol.WOL_MULTI_MAX
import cz.netkit.shared.wol.WolWidgetState
import cz.netkit.shared.wol.nextWolMultiRecords
import cz.netkit.shared.wol.reserveWolWidgetWake
import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.WolWidgetStatus
import cz.netkit.shared.wol.WolWidgetTap
import cz.netkit.shared.wol.canSaveWolMulti
import cz.netkit.shared.wol.configuredWolMultiState
import cz.netkit.shared.wol.parseWolMultiWakeData
import cz.netkit.shared.wol.syncWolMultiState
import cz.netkit.shared.wol.toggleWolMultiPick
import cz.netkit.shared.wol.wolDeviceKey
import cz.netkit.shared.wol.wolMultiNeedsReconfiguration
import cz.netkit.shared.wol.wolMultiWakeData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

/** Zadání 55 S4: list layout, WoL – více zařízení, SSH, Rychlost and Dostupnost cílů (pure logic). */
class ActionWidgetsTest {
    // --- list layout ---------------------------------------------------------------------------

    @Test fun listRowsAreAtLeast48dpAndHeaderOnlyWhenEverythingFits() {
        // 2×2 / 4×2 (130 dp): two 48 dp rows, no header, the rest as "+N".
        assertEquals(WidgetListLayout(2, false, 2), widgetListLayout(130f, 4))
        assertEquals(WidgetListLayout(2, false, 0), widgetListLayout(130f, 2))
        // 180 dp: three rows; 250 dp: four rows and a header.
        assertEquals(WidgetListLayout(3, false, 1), widgetListLayout(180f, 4))
        assertEquals(WidgetListLayout(3, false, 0), widgetListLayout(180f, 3))
        assertEquals(WidgetListLayout(4, true, 0), widgetListLayout(250f, 4))
        assertTrue(widgetListLayout(250f, 2).header)
        // Never zero rows for a non-empty list, even on a tiny drawing.
        assertEquals(1, widgetListLayout(40f, 3).rows)
        for (h in listOf(110f, 130f, 180f, 200f, 250f)) for (n in 1..4) {
            val l = widgetListLayout(h, n)
            assertEquals(n, l.rows + l.overflow)
            if (l.rows > 1) assertTrue(l.rows * WIDGET_ROW_DP <= h - 16, "$h/$n")
        }
        assertTrue(WIDGET_LIST_BREAKPOINTS.containsAll(WIDGET_SIZE_BREAKPOINTS.values))
    }

    // --- WoL – více zařízení -------------------------------------------------------------------

    private fun device(id: String, name: String = id, mac: String = "00:11:22:33:44:5${id.length % 10}") =
        WolDevice(id = id, name = name, mac = mac, targetMode = TargetMode.AUTO_BROADCAST, createdAt = 1_000L, updatedAt = 1_000L)

    @Test fun wolMultiPickAndSave() {
        var picked = emptyList<String>()
        for (id in listOf("a", "b", "c", "d", "e")) picked = toggleWolMultiPick(picked, id)
        assertEquals(listOf("a", "b", "c", "d"), picked, "at most four, in tap order")
        picked = toggleWolMultiPick(picked, "b")
        assertEquals(listOf("a", "c", "d"), picked)
        assertTrue(canSaveWolMulti(picked))
        assertFalse(canSaveWolMulti(listOf("a")), "one device is the single WoL widget")
    }

    @Test fun wolMultiRevisionSurvivesShrinkAndGrow() {
        // Revize S4 (Codex P2): 3 → 2 → 3 devices must not restart slot 3 at revision 1.
        val (a, b, c) = listOf(device("a", "PC"), device("bb", "NAS"), device("ccc", "Server"))
        var stored = List(WOL_MULTI_MAX) { WolWidgetState() }
        var count = 0
        fun configure(devices: List<WolDevice>) {
            stored = nextWolMultiRecords(stored, count, configuredWolMultiState(devices, stored))
            count = devices.size
        }
        configure(listOf(a, b, c))
        val stale = WolWidgetTap(checkNotNull(stored[2].deviceKey), stored[2].revision)
        configure(listOf(a, b))
        assertNull(stored[2].deviceKey)
        assertEquals(stale.revision + 1, stored[2].revision, "cleared slot keeps a newer revision")
        configure(listOf(a, b, c))
        assertEquals(stale.deviceKey, stored[2].deviceKey)
        assertTrue(stored[2].revision > stale.revision + 1)
        assertEquals(stored[2], reserveWolWidgetWake(stored[2], stale, 0L, "t"), "the button drawn before 3→2→3 is refused")
        val fresh = WolWidgetTap(stale.deviceKey, stored[2].revision)
        assertEquals("t", reserveWolWidgetWake(stored[2], fresh, 0L, "t").sendToken)
        assertEquals(WolWidgetState(), stored[3], "never used slot stays empty")
    }

    @Test fun wolMultiSlotsSyncAndAskForReconfigurationAfterDeletion() {
        val a = device("a", "PC")
        val b = device("bb", "NAS")
        val slots = configuredWolMultiState(listOf(a, b))
        assertEquals(listOf("PC", "NAS"), slots.map { it.name })
        assertTrue(slots.all { it.status == WolWidgetStatus.READY && it.revision == 1L })
        assertFalse(wolMultiNeedsReconfiguration(slots, 0))
        val renamed = syncWolMultiState(slots, listOf(a.copy(name = "Herní PC"), b))
        assertEquals("Herní PC", renamed[0].name)
        val deleted = syncWolMultiState(slots, listOf(a))
        assertEquals(WolWidgetStatus.DELETED, deleted[1].status)
        assertEquals(WolWidgetStatus.READY, deleted[0].status, "the other slot keeps working")
        assertTrue(wolMultiNeedsReconfiguration(deleted, 0))
        assertTrue(wolMultiNeedsReconfiguration(emptyList(), 0))
        // A new configuration bumps each slot's revision: older drawings of the slot are refused.
        val again = configuredWolMultiState(listOf(b, a), slots)
        assertEquals(listOf(2L, 2L), again.map { it.revision })
        assertEquals(wolDeviceKey(b), again[0].deviceKey)
    }

    @Test fun wolMultiWakeDataIsStrict() {
        val tap = WolWidgetTap("0123456789abcdef", 7)
        val data = wolMultiWakeData(42, 3, tap)
        assertEquals("netkit-wol-multi://wake/42/3/0123456789abcdef/7", data)
        assertEquals(Triple(42, 3, tap), parseWolMultiWakeData(data))
        assertFailsWith<IllegalArgumentException> { wolMultiWakeData(42, 4, tap) }
        for (bad in listOf(null, "", "netkit-wol-widget://wake/42/0123456789abcdef/7", "netkit-wol-multi://wake/42/4/0123456789abcdef/7",
            "netkit-wol-multi://wake/42/0/0123456789ABCDEF/7", "netkit-wol-multi://wake/42/0/0123456789abcdef/7/x",
            "netkit-wol-multi://wake/-1/0/0123456789abcdef/7"))
            assertNull(parseWolMultiWakeData(bad), "$bad")
    }

    // --- SSH -----------------------------------------------------------------------------------

    private val ssh = SshProfile("p1", "Router", "192.0.2.1", username = "admin")
    private val telnet = ConsoleProfile("c1", "Switch", ConsoleKind.TELNET, "192.0.2.2")
    private val usb = ConsoleProfile("c2", "Konzole", ConsoleKind.SERIAL)

    @Test fun sshSlotsKeepOnlyIdKindAndLabel() {
        val slots = sshWidgetChoices(SshData(profiles = listOf(ssh), consoles = listOf(telnet, usb)))
        assertEquals(listOf(SshWidgetKind.SSH, SshWidgetKind.TELNET, SshWidgetKind.USB), slots.map { it.kind })
        val text = encodeSshWidgetSlots(slots)
        assertFalse("192.0.2" in text || "admin" in text, "no host or user in the widget state: $text")
        assertEquals(slots, decodeSshWidgetSlots(text))
        assertEquals("ssh|p1|Router", text.lines().first())
        // Labels lose control characters and separators, IDs stay strict.
        assertEquals("ab", cleanSshWidgetLabel("a|\nb"))
        assertEquals(emptyList(), decodeSshWidgetSlots("ssh|bad id|x\nftp|p1|x\nssh|p1"))
        assertEquals(4, decodeSshWidgetSlots((1..6).joinToString("\n") { "ssh|p$it|P$it" }).size)
    }

    @Test fun sshItemsFollowRenamesAndMarkDeletedProfiles() {
        val slots = listOf(sshWidgetSlot(ssh), sshWidgetSlot(telnet), sshWidgetSlot(usb))
        val data = SshData(profiles = listOf(ssh.copy(name = "Core router")), consoles = listOf(usb))
        val items = sshWidgetItems(slots, data)
        assertEquals(listOf("Core router", "Switch", "Konzole"), items.map { it.label })
        assertEquals(listOf(false, true, false), items.map { it.deleted })
        // A console ID reused as another kind does not match.
        assertTrue(sshWidgetItems(listOf(SshWidgetSlot("c2", SshWidgetKind.TELNET, "x")), data).single().deleted)
        // Unreadable store: stored labels, nothing marked deleted.
        assertEquals(listOf(false, false, false), sshWidgetItems(slots, null).map { it.deleted })
    }

    // --- Rychlost ------------------------------------------------------------------------------

    @Test fun speedViewUsesTheNewestUsableResult() {
        val now = 10_000_000L
        val records = listOf(
            SpeedRecord(now - 60_000, SpeedEngine.LIBRESPEED, "x"), // nothing measured
            SpeedRecord(now - 5 * 60_000, SpeedEngine.NDT7, "M-Lab", downloadMbps = 410.0, uploadMbps = 95.0, idleLatencyMs = 11.0,
                ssid = "Secret-SSID", networkKind = NetKind.CELLULAR),
            SpeedRecord(now - 3 * 3_600_000, SpeedEngine.LIBRESPEED, "A", downloadMbps = 300.0),
            SpeedRecord(now - 4 * 3_600_000, SpeedEngine.LIBRESPEED, "B", uploadMbps = 50.0, partial = true),
        )
        val large = speedWidgetView(records, WidgetSizeClass.LARGE)
        assertEquals(410.0, large.last?.downloadMbps)
        // Absolute time of the shown result's own measurement, never the render time (revize S4).
        assertEquals(now - 5 * 60_000, large.measuredAtMs)
        assertEquals(NetKind.CELLULAR, large.network)
        assertTrue(large.history.isEmpty())
        assertEquals(listOf("A", "B"), speedWidgetView(records, WidgetSizeClass.TALL).history.map { it.serverName })
        assertNull(speedWidgetView(emptyList(), WidgetSizeClass.SMALL).last)
        assertNull(speedWidgetView(emptyList(), WidgetSizeClass.SMALL).measuredAtMs)
    }

    @Test fun autostartTokenIsOneTimeAndExpires() {
        val tokens = SpeedAutostartTokens(ttlMs = 1_000)
        val t = tokens.issue("0123456789abcdef0123", 100)
        assertFalse(tokens.consume("0123456789abcdef0124", 200), "wrong token")
        assertFalse(tokens.consume(t, 200), "a wrong attempt ends the token")
        tokens.issue(t, 300)
        assertTrue(tokens.consume(t, 900))
        assertFalse(tokens.consume(t, 901), "one time only")
        tokens.issue(t, 1_000)
        assertFalse(tokens.consume(t, 2_001), "expired")
        assertFalse(SpeedAutostartTokens().consume("anything-without-issue", 0))
        assertFailsWith<IllegalArgumentException> { tokens.issue("short", 0) }
    }

    // --- Dostupnost cílů -----------------------------------------------------------------------

    @Test fun targetsParseLikeTools() {
        assertEquals(ReachTarget("192.168.1.1", null), parseReachTarget(" 192.168.1.1 "))
        assertEquals(ReachTarget("nas.local", 445, "NAS"), parseReachTarget("NAS.local:445", " NAS "))
        assertEquals(ReachTarget("fd00::1", 22), parseReachTarget("[fd00::1]:22"))
        assertEquals(ReachTarget("fd00::1", null), parseReachTarget("fd00::1"))
        assertEquals("[fd00::1]:22", ReachTarget("fd00::1", 22).display)
        for (bad in listOf("", "a b", "host:0", "host:65536", "host:x", "[fd00::1", "[192.168.1.1]:22", "255.255.255.255", "0.0.0.0",
            "224.0.0.1:80", "http://x", "host:22:33", "-bad-.local"))
            assertNull(parseReachTarget(bad), bad)
    }

    @Test fun targetsAndResultsRoundTrip() {
        val targets = listOf(ReachTarget("192.168.1.1", null, "Brána"), ReachTarget("nas.local", 445), ReachTarget("fd00::1", 22, "a|b"))
        val text = encodeReachTargets(targets)
        assertEquals(listOf("Brána", "", "ab"), decodeReachTargets(text).map { it.label })
        assertEquals(targets.map { it.host to it.port }, decodeReachTargets(text).map { it.host to it.port })
        assertEquals(emptyList(), decodeReachTargets("255.255.255.255||\nnope"))
        val results = listOf(ReachResult(ReachStatus.OK, 1.26), ReachResult(ReachStatus.REFUSED, 3.0), ReachResult(ReachStatus.DNS_ERROR))
        val stored = encodeReachResults(results)
        assertEquals("o:1.2;r:3.0;d", stored)
        assertEquals(listOf(ReachResult(ReachStatus.OK, 1.2), ReachResult(ReachStatus.REFUSED, 3.0), ReachResult(ReachStatus.DNS_ERROR),
            ReachResult(ReachStatus.UNKNOWN)), decodeReachResults(stored, 4))
        assertEquals(listOf(ReachStatus.UNKNOWN, ReachStatus.OK), decodeReachResults("x;o:-1", 2).map { it.status })
        assertNull(decodeReachResults("o:-1", 1).single().latencyMs, "negative latency dropped")
        assertNull(decodeReachResults("t:5.0", 1).single().latencyMs, "a timeout has no latency")
    }

    @Test fun checkRespectsConcurrencyProbeLimitAndBudget() = runTest {
        val targets = (1..4).map { ReachTarget("192.0.2.$it", null) }
        var running = 0
        var peak = 0
        val results = runReachCheck(targets, networkAvailable = true, concurrency = 2, probe = { target, timeout ->
            assertEquals(REACH_PROBE_TIMEOUT_MS, timeout)
            running++; peak = maxOf(peak, running)
            try {
                when (target.host) {
                    "192.0.2.1" -> { delay(10); ReachResult(ReachStatus.OK, 10.0) }
                    "192.0.2.2" -> awaitCancellation() // hangs: the per-probe limit turns it into TIMEOUT
                    "192.0.2.3" -> throw IllegalStateException("boom")
                    else -> ReachResult(ReachStatus.REFUSED, 2.0)
                }
            } finally { running-- }
        })
        assertEquals(listOf(ReachStatus.OK, ReachStatus.TIMEOUT, ReachStatus.ERROR, ReachStatus.REFUSED), results.map { it.status })
        assertEquals(2, peak)
        assertTrue(currentTime <= REACH_BUDGET_MS)
    }

    @Test fun checkEndsWithinTheBudgetAndWithoutNetworkSendsNothing() = runTest {
        val targets = (1..4).map { ReachTarget("192.0.2.$it", 80) }
        // One at a time, every probe takes the full limit: the 8 s budget cuts the fourth.
        val results = runReachCheck(targets, true, concurrency = 1, probe = { _, _ -> delay(2_200); ReachResult(ReachStatus.OK, 1.0) })
        assertEquals(REACH_BUDGET_MS, currentTime)
        assertEquals(ReachStatus.TIMEOUT, results.last().status)
        var calls = 0
        val offline = runReachCheck(targets, networkAvailable = false, probe = { _, _ -> calls++; ReachResult(ReachStatus.OK) })
        assertEquals(0, calls)
        assertTrue(offline.all { it.status == ReachStatus.NO_NETWORK })
    }

    @Test fun periodicAndRunningRules() {
        val now = 100 * 60_000L
        assertFalse(reachPeriodicDue(false, null, now, 2), "instance did not opt in")
        assertTrue(reachPeriodicDue(true, null, now, 2))
        assertFalse(reachPeriodicDue(true, now - 10 * 60_000, now, 2), "redraws in between do not probe")
        assertTrue(reachPeriodicDue(true, now - 30 * 60_000, now, 2))
        assertTrue(reachPeriodicDue(true, now + 60_000, now, 2), "a clock moved back does not block forever")
        assertFalse(reachPeriodicDue(true, null, now, 0))
        assertTrue(reachCheckRunning(now - 1_000, now))
        assertFalse(reachCheckRunning(now - 20_000, now), "stale mark")
        assertEquals(WidgetTone.ERROR, reachOverallTone(listOf(ReachResult(ReachStatus.OK), ReachResult(ReachStatus.TIMEOUT))))
        assertEquals(WidgetTone.FAIR, reachOverallTone(listOf(ReachResult(ReachStatus.OK), ReachResult(ReachStatus.REFUSED))))
        assertEquals(WidgetTone.GOOD, reachOverallTone(listOf(ReachResult(ReachStatus.OK))))
        assertEquals(1, reachVisibleTargets(WidgetSizeClass.SMALL, 4))
        assertEquals(4, reachVisibleTargets(WidgetSizeClass.LARGE, 4))
    }
}
