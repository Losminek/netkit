package cz.netkit.app.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlin.test.*

/**
 * Revize kolo 1 (zadání 46): a Settings action started from a composition scope must finish its
 * whole operation (store write, then state change) when the caller is cancelled while the write is
 * pending; only the owner (ViewModel scope) may cancel it.
 */
class OwnedOperationTest {
    @Test fun cancelledCallerDoesNotCutTheTail() {
        val dispatcher = StandardTestDispatcher()
        val owner = TestScope(dispatcher)
        val callerScope = TestScope(dispatcher)
        val write = CompletableDeferred<Boolean>()
        val steps = mutableListOf<String>()
        var callerFailure: Throwable? = null
        val caller = callerScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitInOwner(owner) {
                    steps += "state"
                    val written = write.await()
                    steps += "after-write:$written"
                    written
                }
            } catch (cancel: CancellationException) {
                callerFailure = cancel
                throw cancel
            }
        }
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("state"), steps)
        caller.cancel()
        dispatcher.scheduler.runCurrent()
        assertTrue(caller.isCancelled)
        assertIs<CancellationException>(callerFailure)
        // The store answers after the caller is gone: the rest of the operation still runs.
        write.complete(true)
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("state", "after-write:true"), steps)
    }

    @Test fun ownerCancellationStopsTheOperation() {
        val dispatcher = StandardTestDispatcher()
        val owner = TestScope(dispatcher)
        val write = CompletableDeferred<Boolean>()
        var finished = false
        var result: Result<Boolean>? = null
        TestScope(dispatcher).launch {
            result = runCatching { awaitInOwner(owner) { write.await().also { finished = true } } }
        }
        dispatcher.scheduler.runCurrent()
        owner.coroutineContext[Job]!!.cancel()
        write.complete(true)
        dispatcher.scheduler.runCurrent()
        assertFalse(finished)
        assertIs<CancellationException>(result?.exceptionOrNull())
    }

    @Test fun resultReachesALiveCaller() {
        val dispatcher = StandardTestDispatcher()
        val owner = TestScope(dispatcher)
        var result: Boolean? = null
        TestScope(dispatcher).launch { result = awaitInOwner(owner) { false } }
        dispatcher.scheduler.runCurrent()
        assertEquals(false, result)
    }
}
