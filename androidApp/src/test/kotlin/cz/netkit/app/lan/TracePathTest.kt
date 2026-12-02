package cz.netkit.app.lan

import cz.netkit.shared.lan.PingReply
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class TracePathTest {
    private val target = "10.0.2.2"

    @Test fun fiveSilentHopsWaitForContinueThenReachTarget() = runTest {
        val gate = CompletableDeferred<Unit>()
        val rows = mutableListOf<Pair<Int, String>>()
        val run = async {
            tracePath(target, null, { ttl -> PingReply(if (ttl == 6) 1.0 else null) },
                { ttl, address, _ -> rows += ttl to address }, gate::await)
        }
        runCurrent()
        assertFalse(run.isCompleted)
        assertEquals((1..5).map { it to "" }, rows)
        gate.complete(Unit)
        assertTrue(run.await())
        assertEquals(6 to target, rows.last())
    }

    @Test fun cancellationDuringNextProbeCannotAppendAHop() = runTest {
        val gate = CompletableDeferred<Unit>()
        val enteredSix = CompletableDeferred<Unit>()
        val rows = mutableListOf<Int>()
        val job = launch {
            tracePath(target, null, { ttl ->
                if (ttl == 6) { enteredSix.complete(Unit); awaitCancellation() }
                PingReply(null)
            }, { ttl, _, _ -> rows += ttl }, gate::await)
        }
        runCurrent()
        gate.complete(Unit)
        enteredSix.await()
        job.cancelAndJoin()
        assertEquals((1..5).toList(), rows)
    }

    @Test fun knownIntermediateHopSkipsPauseAndLimitRemainsThirty() = runTest {
        val rows = mutableListOf<Int>()
        val reached = tracePath(target, null, { PingReply(null, hop = if (it == 2) "127.0.0.1" else null) },
            { ttl, _, _ -> rows += ttl }, { fail("unexpected pause") })
        assertFalse(reached)
        assertEquals((1..30).toList(), rows)
    }
}
