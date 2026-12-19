@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package cz.netkit.shared.ssh

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlin.test.*

class TerminalPasteRunTest {
    private fun paste(text: String) = assertIs<TerminalPasteCheck.Ready>(checkTerminalPaste(text)).paste
    private fun TerminalPasteSessions.start(text: String, transport: TerminalPasteTransport, delay: Long = 50,
        bracketed: Boolean = false, onWritten: (String) -> Unit = {}) =
        start("s", paste(text).steps(bracketed), delay, bracketed, transport, onWritten)
    private fun recorder(writes: MutableList<String>) = TerminalPasteTransport { write -> write.writeTo { writes += it }; write.await() }

    @Test fun linesLeaveWithTheChosenPauseAndReportProgress() = runTest {
        for (pause in TERMINAL_PASTE_DELAYS) {
            val writes = mutableListOf<String>()
            val echoed = mutableListOf<String>()
            val sessions = TerminalPasteSessions(this)
            assertTrue(sessions.start("a\nb\nc", recorder(writes), pause) { echoed += it })
            assertFalse(sessions.start("other", recorder(writes), pause), "one paste per session")
            runCurrent()
            if (pause > 0) {
                assertEquals(listOf("a\r"), writes)
                assertEquals(TerminalPasteProgress(1, 3, block = false), sessions.state.value["s"])
                advanceTimeBy(pause - 1); runCurrent()
                assertEquals(1, writes.size)
                advanceTimeBy(1); runCurrent()
                assertEquals(listOf("a\r", "b\r"), writes)
                advanceTimeBy(pause); runCurrent()
            }
            assertEquals(listOf("a\r", "b\r", "c"), writes)
            assertEquals(writes, echoed)
            assertFalse(sessions.running("s"))
            assertNull(sessions.state.value["s"])
        }
    }

    @Test fun stopDuringThePauseSendsNothingMoreAndKeepsTheCount() = runTest {
        val writes = mutableListOf<String>()
        val sessions = TerminalPasteSessions(this)
        sessions.start("a\nb\nc\n", recorder(writes), 500)
        runCurrent(); advanceTimeBy(500); runCurrent()
        sessions.stop("s")
        assertFalse(sessions.running("s"))
        advanceUntilIdle()
        assertEquals(listOf("a\r", "b\r"), writes)
        assertEquals(TerminalPasteProgress(2, 3, block = false, running = false), sessions.state.value["s"])
        sessions.dismiss("s")
        assertTrue(sessions.state.value.isEmpty())
    }

    @Test fun stopWithdrawsTheLineWaitingInTheQueue() = runTest {
        val pump = TerminalWritePump(this)
        val sessions = TerminalPasteSessions(this)
        assertTrue(pump.send("typed"))
        sessions.start("a\nb", { pump.paste(it) }, 0)
        runCurrent()
        sessions.stop("s")
        val writes = mutableListOf<String>()
        val consumer = launch { pump.consume({ writes += it }, { _, _ -> }) }
        advanceUntilIdle()
        assertTrue(pump.send("after")); runCurrent()
        assertEquals(listOf("typed", "after"), writes)
        pump.close(); consumer.join()
    }

    @Test fun fullQueueWaitsAndKeepsTheOrder() = runTest {
        val pump = TerminalWritePump(this)
        val sessions = TerminalPasteSessions(this)
        repeat(32) { assertTrue(pump.send("q$it")) }
        assertFalse(pump.send("overflow"))
        val lines = (1..100).map { "line $it" }
        sessions.start(lines.joinToString("\n"), { pump.paste(it) }, 0)
        runCurrent()
        assertEquals(0, sessions.state.value.getValue("s").sent)
        val writes = mutableListOf<String>()
        val consumer = launch { pump.consume({ delay(1000); writes += it }, { _, _ -> }) }
        advanceUntilIdle()
        assertEquals((0..31).map { "q$it" } + lines.dropLast(1).map { it + "\r" } + lines.last(), writes)
        assertNull(sessions.state.value["s"])
        pump.close(); consumer.join()
    }

    @Test fun aPasteLeavesRoomForTerminalReplies() = runTest {
        val pump = TerminalWritePump(this)
        val sessions = TerminalPasteSessions(this)
        sessions.start((1..200).joinToString("\n"), { pump.paste(it) }, 0)
        runCurrent()
        // The peer is stuck: only one pasted line may occupy the queue, a cursor report still fits.
        repeat(31) { assertTrue(pump.send("\u001b[1;1R")) }
        sessions.stop("s"); pump.close()
    }

    @Test fun closedTransportEndsThePasteAndANewOneGetsNothing() = runTest {
        val old = TerminalWritePump(this)
        val new = TerminalWritePump(this)
        val writes = mutableListOf<String>()
        val later = mutableListOf<String>()
        val first = launch { old.consume({ writes += it }, { _, _ -> }) }
        val second = launch { new.consume({ later += it }, { _, _ -> }) }
        val sessions = TerminalPasteSessions(this)
        sessions.start("a\nb\nc", { old.paste(it) }, 200)
        runCurrent()
        old.close(); first.join()
        advanceUntilIdle()
        assertEquals(listOf("a\r"), writes)
        assertEquals(TerminalPasteProgress(1, 3, block = false, running = false), sessions.state.value["s"])
        // The reconnected tab reuses the session ID and starts clean.
        sessions.clear("s")
        assertTrue(sessions.state.value.isEmpty())
        sessions.start("x", { new.paste(it) }, 0)
        advanceUntilIdle()
        assertEquals(listOf("x"), later)
        new.close(); second.join()
    }

    @Test fun closingWhileALineWaitsForTheQueueDoesNotHang() = runTest {
        val pump = TerminalWritePump(this)
        repeat(32) { pump.send("q") }
        val sessions = TerminalPasteSessions(this)
        sessions.start("a\nb", { pump.paste(it) }, 0)
        runCurrent()
        pump.close(); advanceUntilIdle()
        assertFalse(sessions.running("s"))
        assertEquals(0, sessions.state.value.getValue("s").sent)
    }

    @Test fun bracketedPasteIsOneBlockWithoutPauses() = runTest {
        val pump = TerminalWritePump(this)
        val writes = mutableListOf<String>()
        val consumer = launch { pump.consume({ writes += it }, { _, _ -> }) }
        val sessions = TerminalPasteSessions(this)
        val long = "😀".repeat(3000)
        sessions.start("a\n$long\n", { pump.paste(it) }, 500, bracketed = true)
        runCurrent()
        assertEquals("\u001b[200~a\r$long\r\u001b[201~", writes.joinToString(""))
        assertTrue(writes.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
        assertEquals(0, currentTime)
        assertFalse(sessions.running("s"))
        pump.close(); consumer.join()
    }

    @Test fun stoppedBlockStillClosesPasteModeAndNothingElse() = runTest {
        val pump = TerminalWritePump(this)
        val gate = CompletableDeferred<Unit>()
        val writes = mutableListOf<String>()
        val consumer = launch { pump.consume({ writes += it; if (writes.size == 1) gate.await() }, { _, _ -> }) }
        val sessions = TerminalPasteSessions(this)
        sessions.start("x".repeat(5000), { pump.paste(it) }, 0, bracketed = true)
        runCurrent()
        sessions.stop("s")
        gate.complete(Unit); advanceUntilIdle()
        assertEquals(2, writes.size)
        assertEquals("\u001b[201~", writes.last())
        pump.close(); consumer.join()
    }

    @Test fun failedWriteReportsAnUnfinishedPaste() = runTest {
        val pump = TerminalWritePump(this)
        val consumer = launch { try { pump.consume({ error("cable") }, { _, _ -> }) } catch (_: IllegalStateException) { pump.close() } }
        val sessions = TerminalPasteSessions(this)
        sessions.start("a\nb", { pump.paste(it) }, 0)
        advanceUntilIdle(); consumer.join()
        assertEquals(TerminalPasteProgress(0, 2, block = false, running = false), sessions.state.value["s"])
    }
}
