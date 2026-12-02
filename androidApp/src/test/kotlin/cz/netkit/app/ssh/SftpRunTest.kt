package cz.netkit.app.ssh

import cz.netkit.shared.ssh.SftpFailure
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/** Review round 2 of zadání 42: per-operation SFTP state and the abort clean-up with hanging peers. */
class SftpRunTest {
    private class Hanging : Closeable {
        val closeStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        override fun close() { closeStarted.countDown(); release.await() } // a provider that never returns from close()
    }

    private class Recording : Closeable {
        val closed = CountDownLatch(1)
        override fun close() { closed.countDown() }
    }

    @Test fun lateThreadOfAnAbortedRunCannotTouchTheNextRun() {
        var now = 0L
        val old = SftpRun(1, transfer = true) { now }
        val oldCleanups = AtomicInteger()
        old.onFailure { oldCleanups.incrementAndGet() }
        val (stream, cleanup) = assertNotNull(old.abort())
        assertNull(stream)
        cleanup!!.invoke()
        assertNull(old.abort(), "resources are handed out once")

        val next = SftpRun(2, transfer = true) { now }
        val nextStream = Recording()
        val nextCleanups = AtomicInteger()
        next.attach(nextStream)
        next.onFailure { nextCleanups.incrementAndGet() }

        // The old thread finally returns from the provider: it opens its stream and runs its catch block.
        val lateStream = Recording()
        old.attach(lateStream)
        old.cleanUp()
        assertTrue(lateStream.closed.await(2, TimeUnit.SECONDS), "a stream attached after the abort is closed at once")
        assertEquals(1, oldCleanups.get(), "the old clean-up ran exactly once")
        assertEquals(1L, nextStream.closed.count, "the next run's stream is untouched")
        assertEquals(0, nextCleanups.get())
        val (taken, nextCleanup) = assertNotNull(next.abort())
        assertSame(nextStream, taken)
        nextCleanup!!.invoke()
        assertEquals(1, nextCleanups.get(), "the next run still owns its clean-up")
    }

    @Test fun cancelBelongsToItsTransferOnly() {
        var now = 1_000L
        val transfer = SftpRun(1, transfer = true) { now }
        assertTrue(transfer.requestCancel())
        assertTrue(transfer.cancelled.get())
        now += 1_000
        assertNull(transfer.overdue(ioTimeoutMs = 30_000, cancelGraceMs = 2_000), "the copy loop gets its chance first")
        // The loop stopped cooperatively and the run ended; the next operation starts clean.
        transfer.completed()
        val refresh = SftpRun(2, transfer = false) { now }
        assertFalse(refresh.requestCancel(), "cancel never applies to a refresh, navigation or rename")
        now += 10_000
        assertNull(refresh.overdue(ioTimeoutMs = 30_000, cancelGraceMs = 2_000), "no leftover cancel request")
        now += 25_000
        assertEquals(SftpFailure.CONNECTION, refresh.overdue(ioTimeoutMs = 30_000, cancelGraceMs = 2_000))
        refresh.alive()
        assertNull(refresh.overdue(ioTimeoutMs = 30_000, cancelGraceMs = 2_000), "activity resets the clock")

        val stuck = SftpRun(3, transfer = true) { now }
        stuck.requestCancel()
        now += 2_001
        assertEquals(SftpFailure.CANCELLED, stuck.overdue(ioTimeoutMs = 30_000, cancelGraceMs = 2_000))
        assertNotNull(stuck.abort())
        assertFalse(stuck.requestCancel(), "an aborted run takes no further requests")
    }

    @Test fun hangingStreamCloseDoesNotBlockChannelCloseOrDocumentCleanup() {
        val stream = Hanging()
        val channelClosed = CountDownLatch(1)
        val documentDeleted = CountDownLatch(1)
        val started = System.nanoTime()
        SftpAbandon.release(channel = { channelClosed.countDown() }, stream = stream,
            cleanup = { documentDeleted.countDown() }, streamWaitMs = 200)
        try {
            assertTrue(stream.closeStarted.await(2, TimeUnit.SECONDS))
            assertTrue(channelClosed.await(1, TimeUnit.SECONDS), "the channel closes although the stream hangs")
            assertTrue(documentDeleted.await(2, TimeUnit.SECONDS), "the half-written document is deleted after the wait")
            assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
        } finally { stream.release.countDown() }
    }

    @Test fun hangingChannelCloseDoesNotBlockStreamOrCleanup() {
        val channelGate = CountDownLatch(1)
        val stream = Recording()
        val documentDeleted = CountDownLatch(1)
        SftpAbandon.release(channel = { channelGate.await() }, stream = stream, cleanup = { documentDeleted.countDown() })
        try {
            assertTrue(stream.closed.await(1, TimeUnit.SECONDS))
            assertTrue(documentDeleted.await(1, TimeUnit.SECONDS))
        } finally { channelGate.countDown() }
    }
}
