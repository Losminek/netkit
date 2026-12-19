package cz.netkit.app.diagnose

import cz.netkit.shared.diagnose.ConnectionFacts
import cz.netkit.shared.net.NetKind
import kotlin.test.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosisRunTest {
    private val wifi = ConnectionFacts(kind = NetKind.WIFI, gateway = "192.168.1.1")

    @Test fun allThreeHangingProbesAreCancelledWithinBudget() = runTest {
        val run = DiagnosisRun(this) { {} }
        var started = 0
        var closed = 0
        val hanging: suspend () -> Boolean? = {
            started++
            try { awaitCancellation() } finally { closed++ }
        }
        run.start({ true }) { probeConnection(wifi, hanging, hanging, hanging) }
        runCurrent()
        assertEquals(3, started)
        advanceUntilIdle()
        assertEquals(3, closed)
        assertTrue(currentTime in 1..15_000)
        assertNull(assertIs<RunState.Finished>(run.state.value).result.facts.ipReply)
    }

    @Test fun totalDeadlineAlsoCoversStalledMeasurementSetup() = runTest {
        val run = DiagnosisRun(this) { {} }
        run.start({ true }) {
            try { awaitCancellation() } finally { withContext(NonCancellable) { delay(5_000) } }
        }
        advanceTimeBy(14_999)
        assertEquals(RunState.Running, run.state.value)
        advanceTimeBy(1)
        runCurrent()
        assertIs<RunState.Finished>(run.state.value)
        assertEquals(15_000L, currentTime)
    }

    @Test fun lateCompletionAfterCancelOrNetworkChangeCannotReplaceNewResult() = runTest {
        val run = DiagnosisRun(this) { {} }
        for (next in listOf(RunState.Changed, RunState.Idle)) {
            run.start({ true }) {
                withContext(NonCancellable) { delay(1_000) }
                wifi
            }
            runCurrent()
            run.stop(next)
            assertEquals(next, run.state.value)
            run.start({ true }) { ConnectionFacts(NetKind.CELLULAR) }
            advanceUntilIdle()
            assertEquals(NetKind.CELLULAR, assertIs<RunState.Finished>(run.state.value).result.facts.kind)
        }
    }

    @Test fun defaultNetworkSwitchBeforeCallbackRejectsResult() = runTest {
        var same = true
        val run = DiagnosisRun(this) { {} }
        run.start({ same }) { delay(50); wifi }
        runCurrent()
        same = false
        advanceUntilIdle()
        assertEquals(RunState.Changed, run.state.value)
    }

    @Test fun returningToAResultWatchesBeforeCheckingAndKeepsWatching() = runTest {
        var changed: (() -> Unit)? = null
        var registrations = 0
        var same = true
        var switchDuringRegistration = false
        val run = DiagnosisRun(this) { notify ->
            registrations++
            changed = notify
            if (switchDuringRegistration) same = false
            val unregister = { changed = null }
            unregister
        }
        for (switchEarly in listOf(false, true)) {
            same = true
            switchDuringRegistration = false
            run.start({ same }) { run.watchNetwork(); wifi }
            advanceUntilIdle()
            run.pause(changingConfigurations = false)
            assertIs<RunState.Finished>(run.state.value)
            assertNull(changed)

            switchDuringRegistration = switchEarly
            run.resume { same }
            if (!switchEarly) {
                val count = registrations
                run.resume { same }
                assertEquals(count, registrations)
                assertIs<RunState.Finished>(run.state.value)
                assertNotNull(changed).invoke()
            }
            assertEquals(RunState.Changed, run.state.value)
            assertNull(changed)
        }
    }

    @Test fun failedRegistrationOnReturnInvalidatesResult() = runTest {
        val run = DiagnosisRun(this) { throw IllegalStateException() }
        run.start({ true }) { wifi }
        advanceUntilIdle()
        run.resume { true }
        assertEquals(RunState.Changed, run.state.value)
    }

    @Test fun rotationKeepsRunningProbesButBackgroundStopsThem() = runTest {
        var watching = false
        val run = DiagnosisRun(this) {
            watching = true
            val unregister = { watching = false }
            unregister
        }
        for (rotating in listOf(true, false)) {
            run.start({ true }) { run.watchNetwork(); delay(500); wifi }
            runCurrent()
            run.pause(changingConfigurations = rotating)
            assertEquals(rotating, watching)
            assertEquals(if (rotating) RunState.Running else RunState.Idle, run.state.value)
            run.resume { true }
            advanceUntilIdle()
            if (rotating) assertIs<RunState.Finished>(run.state.value) else assertEquals(RunState.Idle, run.state.value)
        }
    }

    @Test fun skipsInapplicableProbesAndKeepsIndependentResults() = runTest {
        var gatewayCalls = 0
        val f = probeConnection(ConnectionFacts(NetKind.VPN), { gatewayCalls++; true },
            { false }, { throw java.io.IOException() })
        assertEquals(0, gatewayCalls)
        assertNull(f.gatewayReply)
        assertFalse(f.dnsReply!!)
        assertNull(f.ipReply)
        var calls = 0
        val probe = { calls++; true }
        probeConnection(ConnectionFacts(offline = true), { probe() }, { probe() }, { probe() })
        assertEquals(0, calls)
    }
}
