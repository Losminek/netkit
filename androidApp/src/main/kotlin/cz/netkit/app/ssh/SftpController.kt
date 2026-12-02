package cz.netkit.app.ssh

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.jcraft.jsch.ChannelSftp
import cz.netkit.shared.ssh.SftpEntry
import cz.netkit.shared.ssh.SftpEntryKind
import cz.netkit.shared.ssh.SftpFailure
import cz.netkit.shared.ssh.isValidSftpName
import cz.netkit.shared.ssh.sftpChild
import cz.netkit.shared.ssh.sftpSizeAllowed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SftpTransfer(val upload: Boolean, val name: String, val done: Long, val total: Long?)
enum class SftpNotice { DOWNLOADED, UPLOADED, RENAMED, DELETED, CREATED }

data class SftpUiState(
    val sessionId: String, val path: String? = null, val entries: List<SftpEntry> = emptyList(),
    val truncated: Boolean = false, val hidden: Int = 0, val loading: Boolean = true,
    val failure: SftpFailure? = null, val transfer: SftpTransfer? = null, val notice: SftpNotice? = null,
)

/**
 * SFTP browser of one SSH session (zadání 42). Operations run one at a time on [Dispatchers.IO].
 *
 * Review round 1: a blocking JSch call or document provider cannot be interrupted by a flag alone.
 * Every operation has a watchdog: no progress for [ioTimeoutMs] (timeout → CONNECTION) or a pending
 * "Cancel" for [cancelGraceMs] (→ CANCELLED) aborts it — the channel and the SAF stream are closed
 * from another thread, a half-written download document is deleted, and the browser is usable at once.
 * Each abort (and [close]) starts a new *generation*: the stuck thread, when it finally returns, may
 * neither touch the UI state nor keep a channel (one opened after the abort is released immediately).
 * Review round 2: stream, clean-up, activity clock and cancel request belong to one [SftpRun], never to
 * the controller, and the abort closes channel, stream and document independently ([SftpAbandon]).
 * Transfers survive the app going to the background because the SSH session (and its service) does.
 */
class SftpController(
    private val scope: CoroutineScope,
    val sessionId: String,
    private val resolver: ContentResolver,
    private val open: () -> ChannelSftp,
    private val release: (ChannelSftp) -> Unit = { it.disconnect() },
    private val ioTimeoutMs: Long = IO_TIMEOUT_MS,
    private val cancelGraceMs: Long = CANCEL_GRACE_MS,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val canOperate: () -> Boolean = { true },
) {
    companion object {
        /** No byte moved and no reply for this long: the peer or the document provider hangs. */
        const val IO_TIMEOUT_MS = 30_000L
        /** "Cancel" first asks the copy loop; after this the channel and stream are closed under it. */
        const val CANCEL_GRACE_MS = 2_000L
    }

    private val mutable = MutableStateFlow(SftpUiState(sessionId))
    val state: StateFlow<SftpUiState> = mutable.asStateFlow()
    @Volatile private var closed = false
    private val jobs = mutableListOf<Job>()

    /** Guards [client], [generation] and [lock]; never held during network or provider calls. */
    private val handoff = Any()
    private var client: SftpClient? = null
    private var generation = 0
    private var lock = Mutex()
    /** The running operation (its stream, clean-up, clock and cancel request live there, review round 2). */
    @Volatile private var running: SftpRun? = null

    /** One running operation: its client, and state updates that are dropped once it was aborted. */
    private inner class Op(val run: SftpRun, val client: SftpClient) {
        fun isCurrent(): Boolean = synchronized(handoff) { run.generation == generation }
        fun update(change: (SftpUiState) -> SftpUiState) { if (isCurrent()) mutable.update(change) }
        fun alive() { run.alive() }
        fun progress(): (Long) -> Unit {
            var last = 0L
            return { done ->
                run.alive()
                if (done - last >= 64 * 1024) { last = done; update { s -> s.copy(transfer = s.transfer?.copy(done = done)) } }
            }
        }
        fun show(path: String) {
            val listing = client.list(path); alive()
            update { it.copy(path = listing.path, entries = listing.entries, truncated = listing.truncated, hidden = listing.hidden) }
        }
    }

    fun start() = operation { show(client.home()) }
    fun refresh() = operation { show(current()) }
    fun up() = operation { show(client.parent(current())) }

    fun open(entry: SftpEntry) = operation {
        val directory = current()
        when (entry.kind) {
            SftpEntryKind.DIRECTORY -> show(client.resolve(sftpChild(directory, entry.name)))
            SftpEntryKind.LINK -> {
                val (target, kind) = client.follow(directory, entry.name)
                if (kind == SftpEntryKind.DIRECTORY) show(target) else throw SftpOperationException(SftpFailure.UNSUPPORTED)
            }
            else -> Unit
        }
    }

    fun mkdir(name: String) = operation {
        client.mkdir(current(), name); show(current()); update { it.copy(notice = SftpNotice.CREATED) }
    }
    fun rename(entry: SftpEntry, name: String) = operation {
        client.rename(current(), entry.name, name); show(current()); update { it.copy(notice = SftpNotice.RENAMED) }
    }
    fun delete(entry: SftpEntry) = operation {
        client.delete(current(), entry); show(current()); update { it.copy(notice = SftpNotice.DELETED) }
    }

    /** Downloads [entry] (a file or a link to a file) into the SAF document [uri]; a failed copy deletes the document. */
    fun download(entry: SftpEntry, uri: Uri) = operation(transfer = true) {
        val path = sftpChild(current(), entry.name)
        val attrs = client.stat(path); alive()
        if (!sftpSizeAllowed(attrs.size)) { discard(uri); throw SftpOperationException(SftpFailure.TOO_LARGE) }
        update { it.copy(transfer = SftpTransfer(false, entry.name, 0, attrs.size)) }
        run.onFailure { discard(uri) }
        try {
            val output = resolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("Destination unavailable")
            run.attach(output); alive()
            output.use { client.download(path, it, progress(), run.cancelled::get) }
        } catch (e: Exception) { run.cleanUp(); throw e } // no-op when the watchdog already took the clean-up
        run.completed()
        update { it.copy(notice = SftpNotice.DOWNLOADED) }
    }

    /** Uploads the SAF document [uri] under its display name into the current directory; never overwrites. */
    fun upload(uri: Uri) = operation(transfer = true) {
        val (name, size) = describe(uri); alive()
        if (name == null || !isValidSftpName(name)) throw SftpOperationException(SftpFailure.INVALID_NAME)
        if (!sftpSizeAllowed(size)) throw SftpOperationException(SftpFailure.TOO_LARGE)
        update { it.copy(transfer = SftpTransfer(true, name, 0, size?.takeIf { it >= 0 })) }
        val input = resolver.openInputStream(uri) ?: throw java.io.IOException("Source unavailable")
        run.attach(input); alive()
        input.use { client.upload(current(), name, it, progress(), run.cancelled::get) }
        run.completed()
        show(current())
        update { it.copy(notice = SftpNotice.UPLOADED) }
    }

    /** Asks only the running transfer to stop; a finished transfer leaves nothing behind for the next operation. */
    fun cancelTransfer() { running?.requestCancel() }
    fun dismiss() { mutable.update { it.copy(failure = null, notice = null) } }

    /** Ends the browser: stops a transfer and closes the channel, also one still being opened (the SSH session stays). */
    fun close() {
        closed = true
        val victim = synchronized(handoff) { generation++; client.also { client = null } }
        val resources = running?.abort()
        running = null
        synchronized(jobs) { jobs.forEach { it.cancel() } }
        SftpAbandon.release(victim?.let { { it.close() } }, resources?.first, resources?.second)
    }

    /** Test hook: the channel the browser currently keeps (null after close or an abort). */
    internal val hasClient: Boolean get() = synchronized(handoff) { client != null }

    private fun current(): String = mutable.value.path ?: throw SftpOperationException(SftpFailure.FAILURE)

    private fun describe(uri: Uri): Pair<String?, Long?> =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null to null
            val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getString)
            val size = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getLong)
            name to size
        } ?: (uri.lastPathSegment?.substringAfterLast('/') to null) // file:// (tests) has no provider columns

    private fun discard(uri: Uri) {
        try {
            when (uri.scheme) {
                ContentResolver.SCHEME_CONTENT -> DocumentsContract.deleteDocument(resolver, uri)
                ContentResolver.SCHEME_FILE -> uri.path?.let { java.io.File(it).delete() }
            }
        } catch (_: Exception) { /* Provider may not support delete; the UI reports the failure. */ }
    }

    private fun operation(transfer: Boolean = false, block: suspend Op.() -> Unit) {
        if (closed || !canOperate()) return
        val (gen, mutex) = synchronized(handoff) { generation to lock }
        val job = scope.launch(Dispatchers.IO) {
            mutex.withLock {
                if (closed || !canOperate() || synchronized(handoff) { gen != generation }) return@withLock
                val run = SftpRun(gen, transfer, now)
                running = run
                mutable.update { it.copy(loading = true, failure = null, notice = null) }
                val watchdog = scope.launch { watch(run) }
                try {
                    Op(run, obtain(gen)).block()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    val reason = (e as? SftpOperationException)?.reason
                        ?: if (synchronized(handoff) { client?.connected } != true) SftpFailure.CONNECTION else SftpFailure.FAILURE
                    if (reason == SftpFailure.CONNECTION || reason == SftpFailure.CANCELLED) reset(gen)
                    if (!closed && synchronized(handoff) { gen == generation }) mutable.update { it.copy(failure = reason) }
                } finally {
                    watchdog.cancel()
                    withContext(NonCancellable) {
                        if (running === run) running = null
                        if (!run.isAborted && synchronized(handoff) { gen == generation })
                            mutable.update { it.copy(loading = false, transfer = null) }
                    }
                }
            }
        }
        synchronized(jobs) { jobs.removeAll { !it.isActive }; jobs += job }
    }

    /** The kept client, or a new channel; one opened after an abort or [close] is released, never kept. */
    private fun obtain(gen: Int): SftpClient {
        synchronized(handoff) { client?.takeIf { it.connected }?.let { return it } }
        val channel = open() // may block; close() or an abort meanwhile starts a new generation
        val (kept, stale) = synchronized(handoff) {
            if (closed || gen != generation) null to null
            else SftpClient(channel, release).let { fresh -> fresh to client.also { client = fresh } }
        }
        if (kept == null) {
            release(channel)
            throw SftpOperationException(SftpFailure.CANCELLED)
        }
        stale?.close()
        return kept
    }

    private suspend fun watch(run: SftpRun) {
        val step = (minOf(ioTimeoutMs, cancelGraceMs) / 4).coerceIn(10, 500)
        while (true) {
            delay(step)
            run.overdue(ioTimeoutMs, cancelGraceMs)?.let { reason -> abort(run, reason); return }
        }
    }

    /** The running operation hangs: give up on it without waiting for its thread. */
    private fun abort(run: SftpRun, reason: SftpFailure) {
        val victim = synchronized(handoff) {
            if (run.generation != generation) return
            generation++; lock = Mutex()
            client.also { client = null }
        }
        val (stream, cleanup) = run.abort() ?: return
        if (running === run) running = null
        SftpAbandon.release(victim?.let { { it.close() } }, stream, cleanup)
        if (!closed) mutable.update { it.copy(loading = false, transfer = null, failure = reason) }
    }

    private fun reset(gen: Int) {
        val victim = synchronized(handoff) { if (gen != generation) null else client.also { client = null } }
        victim?.close()
    }
}
