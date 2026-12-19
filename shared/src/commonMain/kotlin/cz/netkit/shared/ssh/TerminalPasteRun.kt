package cz.netkit.shared.ssh

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * One queued paste write that can still be withdrawn. The sender waits for [await] before it queues the next one, so a
 * stopped or disconnected paste never leaves lines in the transport queue. [closing] is the bracketed-paste end marker:
 * it follows even after a stop in the middle of a block, otherwise the remote side would stay in paste mode.
 */
class TerminalPasteWrite internal constructor(private val parts: List<String>, private val closing: String = "") {
    private val taken = CompletableDeferred<Boolean>()
    private val stopped = CompletableDeferred<Unit>()
    private val done = CompletableDeferred<Boolean>()

    /** Thread-safe. A write nobody took yet is dropped whole; a running one ends after the current part. */
    fun stop() {
        stopped.complete(Unit)
        if (taken.complete(false)) done.complete(false)
    }

    /** Called by the single writer of the transport, in queue order. */
    suspend fun writeTo(write: suspend (String) -> Unit) {
        if (!taken.complete(true)) return
        var sent = 0
        try {
            while (sent < parts.size && !stopped.isCompleted) { write(parts[sent]); sent++ }
            if (sent > 0 && closing.isNotEmpty()) write(closing)
            done.complete(sent == parts.size)
        } finally { done.complete(false) }
    }

    /** True once everything was written; false when the write was withdrawn, cut short or failed. */
    suspend fun await(): Boolean = done.await()
}

/** Implemented by the terminal connections; suspends while the write queue is full. */
fun interface TerminalPasteTransport {
    suspend fun paste(write: TerminalPasteWrite): Boolean
}

/** Queue [write] with [enqueue] and wait for the writer. A closed transport returns false, the caller's own cancel throws. */
suspend fun submitTerminalPaste(write: TerminalPasteWrite, enqueue: suspend () -> Unit): Boolean = try {
    enqueue()
    write.await()
} catch (_: ClosedSendChannelException) {
    false
} catch (_: CancellationException) {
    currentCoroutineContext().ensureActive()
    false
} finally { write.stop() }

/** [sent] counts lines the transport confirmed. A [running] = false entry reports a paste that did not finish. */
data class TerminalPasteProgress(val sent: Int, val total: Int, val block: Boolean, val running: Boolean = true)

/**
 * Running pastes by session ID. A paste is bound to the transport it started on, so a reconnect that reuses the ID
 * cannot receive the rest. Confined to the thread of [scope]; no pasted text is kept in [state].
 */
class TerminalPasteSessions(private val scope: CoroutineScope) {
    private class Run { var job: Job? = null; var current: TerminalPasteWrite? = null }
    private val runs = mutableMapOf<String, Run>()
    private val _state = MutableStateFlow<Map<String, TerminalPasteProgress>>(emptyMap())
    val state: StateFlow<Map<String, TerminalPasteProgress>> = _state.asStateFlow()

    fun running(id: String): Boolean = id in runs

    fun start(id: String, steps: List<TerminalPasteStep>, delayMillis: Long, block: Boolean, transport: TerminalPasteTransport,
        onWritten: (String) -> Unit = {}): Boolean {
        if (running(id) || steps.isEmpty()) return false
        val run = Run()
        runs[id] = run
        _state.update { it + (id to TerminalPasteProgress(0, steps.sumOf { step -> step.lines }, block)) }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var complete = false
            try { complete = send(id, run, steps, delayMillis, transport, onWritten) }
            finally { finish(id, run, complete) }
        }
        run.job = job
        job.start()
        return true
    }

    private suspend fun send(id: String, run: Run, steps: List<TerminalPasteStep>, delayMillis: Long,
        transport: TerminalPasteTransport, onWritten: (String) -> Unit): Boolean {
        for ((index, step) in steps.withIndex()) {
            if (index > 0) { if (delayMillis > 0) delay(delayMillis) else yield() }
            run.current = step.write
            if (!transport.paste(step.write) || runs[id] !== run) return false
            onWritten(step.text)
            _state.update { state -> state[id]?.let { state + (id to it.copy(sent = it.sent + step.lines)) } ?: state }
        }
        return true
    }

    private fun finish(id: String, run: Run, complete: Boolean) {
        if (runs[id] !== run) return
        runs -= id
        _state.update { state -> if (complete) state - id else state[id]?.let { state + (id to it.copy(running = false)) } ?: state }
    }

    /** The write in the queue is withdrawn before the job is cancelled, so the writer cannot take it in between. */
    fun stop(id: String) {
        val run = runs[id] ?: return
        run.current?.stop()
        finish(id, run, complete = false)
        run.job?.cancel()
    }

    /** Closed session or a new connection in the same tab: stop and forget the result too. */
    fun clear(id: String) { stop(id); dismiss(id) }

    fun dismiss(id: String) { if (!running(id)) _state.update { it - id } }
}
