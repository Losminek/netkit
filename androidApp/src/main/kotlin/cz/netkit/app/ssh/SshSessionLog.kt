package cz.netkit.app.ssh

import cz.netkit.shared.ssh.SSH_SESSION_LOG_LIMIT_BYTES
import cz.netkit.shared.ssh.SessionLogBudget
import cz.netkit.shared.ssh.TerminalLogFilter
import java.io.OutputStream
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class SshLogStop { USER, SESSION_ENDED, LIMIT, OVERFLOW, WRITE_FAILED }

/**
 * Plain-text session log written off the main thread. Terminal output is filtered (no escape
 * sequences), bounded to [limitBytes] including header and footer, and every stop writes a footer
 * with the end time and reason. Output arriving faster than the file accepts stops the log rather
 * than growing memory ([SshLogStop.OVERFLOW]).
 *
 * A document provider may block forever in open, write, flush or close (review of 41, P2). Every such
 * call is timed: one that takes longer than [ioTimeoutMs] aborts the log — [cancelOpen] cancels a
 * pending open, the stream is closed from another thread and [onStopped] reports
 * [SshLogStop.WRITE_FAILED] exactly once, so the session can start a new log. A thread stuck inside
 * the provider is abandoned (it ends when the provider returns or fails on the closed descriptor).
 */
class SshSessionLog(
    private val scope: CoroutineScope,
    private val sessionName: String,
    private val open: suspend () -> OutputStream,
    private val onStopped: (SshLogStop) -> Unit,
    private val limitBytes: Long = SSH_SESSION_LOG_LIMIT_BYTES,
    private val now: () -> OffsetDateTime = { OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS) },
    private val cancelOpen: () -> Unit = {},
    private val ioTimeoutMs: Long = IO_TIMEOUT_MS,
) {
    companion object { const val IO_TIMEOUT_MS = 15_000L }
    private val reported = AtomicBoolean(false)
    private val activeStream = AtomicReference<OutputStream?>()
    /** Monotonic start (ms) of the blocking provider call in progress, 0 when none. */
    @Volatile private var busySince = 0L

    private sealed interface Item { class Text(val value: String) : Item; class Stop(val reason: SshLogStop) : Item }
    private val queue = Channel<Item>(capacity = 512)
    @Volatile var stopped = false; private set
    @Volatile private var pendingReason: SshLogStop? = null

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Separate from construction: the owner first registers this instance, then starts it, so even an
     * immediate open failure reports [onStopped] for a fully registered log (revize P2).
     */
    fun start() {
        check(started.compareAndSet(false, true))
        scope.launch(Dispatchers.IO) { run() }
        scope.launch { watch() }
    }

    private fun clock() = System.nanoTime() / 1_000_000

    private suspend fun watch() {
        val step = (ioTimeoutMs / 4).coerceIn(10, 1000)
        while (!reported.get()) {
            delay(step)
            val since = busySince
            if (since != 0L && clock() - since > ioTimeoutMs) { abort(); return }
        }
    }

    /** A provider call hangs: give up on it without waiting for it. */
    private fun abort() {
        stopped = true; queue.close()
        try { cancelOpen() } catch (_: Exception) { }
        activeStream.getAndSet(null)?.let(::closeAsync)
        report(SshLogStop.WRITE_FAILED)
    }

    /** Closing may block in the provider as well: never on the caller's thread. */
    private fun closeAsync(stream: OutputStream) {
        Thread({ try { stream.close() } catch (_: Exception) { } }, "netkit-log-close").apply { isDaemon = true }.start()
    }

    private fun report(reason: SshLogStop) { if (reported.compareAndSet(false, true)) onStopped(reason) }

    private inline fun <T> io(block: () -> T): T {
        if (reported.get()) throw java.io.IOException("Log aborted")
        busySince = clock().coerceAtLeast(1)
        try { return block() } finally { busySince = 0L }
    }

    /** Called from the transport reader thread; never blocks it. */
    fun append(text: String) {
        if (stopped || text.isEmpty()) return
        if (queue.trySend(Item.Text(text)).isFailure) stop(SshLogStop.OVERFLOW)
    }

    fun stop(reason: SshLogStop) {
        if (stopped) return
        stopped = true
        // The stop marker must not be lost to a full buffer: close after a best-effort marker.
        if (queue.trySend(Item.Stop(reason)).isFailure) pendingReason = reason
        queue.close()
    }

    private suspend fun run() {
        val filter = TerminalLogFilter()
        val format = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        val footerReserve = 256
        val budget = SessionLogBudget((limitBytes - footerReserve).coerceAtLeast(0))
        var stream: OutputStream? = null
        var reason: SshLogStop = SshLogStop.SESSION_ENDED
        try {
            val output = io { open() }
            stream = output
            activeStream.set(output)
            fun write(text: String): Boolean {
                val part = budget.take(text)
                if (part.isNotEmpty()) io { output.write(part.toByteArray(Charsets.UTF_8)) }
                return !budget.exhausted
            }
            write("# NetKit SSH log: ${sessionName.filter { it.code >= 32 }}\n# start: ${now().format(format)}\n")
            io { output.flush() }
            loop@ for (item in queue) {
                when (item) {
                    is Item.Text -> if (!write(filter.feed(item.value))) { reason = SshLogStop.LIMIT; break@loop }
                    is Item.Stop -> { reason = item.reason; break@loop }
                }
                if (queue.isEmpty) io { output.flush() }
            }
            if (reason != SshLogStop.LIMIT) pendingReason?.let { reason = it }
            if (reason != SshLogStop.LIMIT && !write(filter.flush())) reason = SshLogStop.LIMIT
            val footer = "# end: ${now().format(format)}" + when (reason) {
                SshLogStop.LIMIT -> " (size limit ${limitBytes / (1024 * 1024)} MiB reached)"
                SshLogStop.OVERFLOW -> " (output faster than storage, log stopped)"
                else -> ""
            } + "\n"
            io { output.write(footer.toByteArray(Charsets.UTF_8)) }
            io { output.flush() }
        } catch (e: CancellationException) {
            reason = SshLogStop.WRITE_FAILED; throw e
        } catch (_: Exception) {
            reason = SshLogStop.WRITE_FAILED
        } finally {
            stopped = true; queue.close()
            // After an abort the closing thread owns the stream; otherwise close it here, also timed.
            val own = stream?.takeIf { activeStream.compareAndSet(it, null) }
            withContext(NonCancellable) {
                if (own != null) {
                    if (reported.get()) closeAsync(own) // aborted while open() was still returning
                    else try { io { own.close() } } catch (_: Exception) { reason = SshLogStop.WRITE_FAILED }
                }
            }
            report(reason)
        }
    }
}
