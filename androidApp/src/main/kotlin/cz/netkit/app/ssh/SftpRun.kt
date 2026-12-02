package cz.netkit.app.ssh

import cz.netkit.shared.ssh.SftpFailure
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * State of ONE SFTP browser operation (review round 2): its stream, its clean-up, its activity clock
 * and its cancel request. Nothing here is shared with the next operation, so a thread that returns
 * late from a hanging provider or peer can neither replace the next transfer's stream, nor remove its
 * clean-up, nor leave a cancel request behind that would abort the next refresh.
 */
internal class SftpRun(
    val generation: Int,
    val transfer: Boolean,
    private val now: () -> Long,
) {
    @Volatile private var activity = now()
    @Volatile private var cancelAt = 0L
    /** Cooperative flag for the copy loops (checked every 32 KiB). */
    val cancelled = AtomicBoolean(false)
    private val aborted = AtomicBoolean(false)
    private val stream = AtomicReference<Closeable?>()
    private val cleanup = AtomicReference<(() -> Unit)?>()

    fun alive() { activity = now() }

    /** "Cancel" applies only to this transfer; non-transfer operations ignore it. */
    fun requestCancel(): Boolean {
        if (!transfer || aborted.get()) return false
        if (cancelAt == 0L) cancelAt = now()
        cancelled.set(true)
        return true
    }

    /** Why the watchdog must abort this run now, or null. */
    fun overdue(ioTimeoutMs: Long, cancelGraceMs: Long): SftpFailure? {
        val time = now()
        val requested = cancelAt
        return when {
            requested != 0L && time - requested > cancelGraceMs -> SftpFailure.CANCELLED
            time - activity > ioTimeoutMs -> SftpFailure.CONNECTION
            else -> null
        }
    }

    /** Registers the SAF stream of this run; after an abort it is closed at once instead (late return). */
    fun attach(value: Closeable) {
        stream.set(value)
        if (aborted.get()) stream.getAndSet(null)?.let { late -> SftpAbandon.closeQuietly("netkit-sftp-late-stream") { late.close() } }
    }

    fun onFailure(action: () -> Unit) { cleanup.set(action) }

    /** The operation finished normally: its clean-up is no longer needed. */
    fun completed() { cleanup.set(null); stream.set(null) }

    /** Runs the clean-up if this run still owns it (exactly once, by the run or by the watchdog). */
    fun cleanUp() { cleanup.getAndSet(null)?.invoke() }

    val isAborted: Boolean get() = aborted.get()

    /**
     * Gives up on this run: returns its stream and clean-up exactly once (null on a second call).
     * The caller closes them through [SftpAbandon.release].
     */
    fun abort(): Pair<Closeable?, (() -> Unit)?>? {
        if (!aborted.compareAndSet(false, true)) return null
        cancelled.set(true)
        return stream.getAndSet(null) to cleanup.getAndSet(null)
    }
}

/** Closing after an abort: every step may block in a provider or a stuck transport, none may hold up another. */
internal object SftpAbandon {
    /** How long the document clean-up waits for the stream to close before deleting anyway. */
    const val STREAM_CLOSE_WAIT_MS = 3_000L

    fun closeQuietly(name: String, action: () -> Unit): Thread =
        Thread({ try { action() } catch (_: Exception) { } }, name).apply { isDaemon = true; start() }

    /**
     * The SFTP channel is closed on its own thread first, independent of the SAF stream; the stream on
     * another; the half-written document is deleted after the stream closed or after [STREAM_CLOSE_WAIT_MS].
     */
    fun release(channel: (() -> Unit)?, stream: Closeable?, cleanup: (() -> Unit)?, streamWaitMs: Long = STREAM_CLOSE_WAIT_MS) {
        channel?.let { closeQuietly("netkit-sftp-abort-channel", it) }
        val closing = stream?.let { open -> closeQuietly("netkit-sftp-abort-stream") { open.close() } }
        cleanup?.let { delete ->
            closeQuietly("netkit-sftp-abort-cleanup") { closing?.join(streamWaitMs); delete() }
        }
    }
}
