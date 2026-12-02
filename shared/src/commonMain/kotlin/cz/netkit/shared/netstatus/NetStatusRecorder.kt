package cz.netkit.shared.netstatus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The snapshot file: atomic read-modify-write. */
interface NetStatusStore {
    suspend fun read(): NetStatusData
    /** Applies [transform] to the current data, stores it (if it changed) and returns it. */
    suspend fun update(transform: (NetStatusData) -> NetStatusData): NetStatusData
}

/**
 * Writes foreground measurements into the widget snapshot (zadání 37 §2.1–2.5).
 *
 * - [offer] (Přehled at 1 Hz, speed test, Wi-Fi analyzer): parts are merged in memory and written at most
 *   once per [intervalMs] (the first offer after a quiet period at once, the rest as one trailing write
 *   when the interval has passed). The trailing write runs in [scope] (process lifetime), not in a screen.
 * - [update] (options, deletions, the widget's refresh tap): written at once; privacy deletions are never delayed.
 * - Every write, deletion and option change runs under one write lock, and the [NetStatusPrivacy] check
 *   happens inside it right before the store write (revize kolo 1): a write that read "allowed" can never
 *   land after a deletion that followed the revocation. A revoked location permission or a disabled public
 *   IP lookup therefore removes the stored value on the next write as well.
 * - Pending parts are merged by offer order (monotonic [elapsedMs], taken when [offer] is called), not by
 *   wall-clock time, so a clock moved backwards cannot make a later measurement lose. Against the stored
 *   snapshot, a part whose wall time lies in the future ([nowMs] + tolerance) is untrusted and replaced.
 * - [onChanged] runs after a write that changed the data (redraw the widgets).
 */
class NetStatusRecorder(
    private val scope: CoroutineScope,
    private val store: NetStatusStore,
    private val privacy: suspend () -> NetStatusPrivacy,
    private val elapsedMs: () -> Long,
    private val nowMs: () -> Long,
    private val onChanged: suspend (NetStatusData) -> Unit,
    private val intervalMs: Long = NET_STATUS_WRITE_INTERVAL_MS,
) {
    private val mutex = Mutex()
    /** Serializes privacy check + store write of every change (throttled, immediate, deletion). */
    private val writeLock = Mutex()
    private var pending = PendingPatch()
    private var lastWriteElapsedMs: Long? = null
    private var writer: Job? = null

    /** Queues foreground values; returns at once (the write happens in [scope]). */
    fun offer(patch: NetStatusPatch) {
        val order = elapsedMs()
        scope.launch {
            mutex.withLock {
                pending = pending.with(patch, order)
                if (writer == null) writer = scope.launch { writeLoop() }
            }
        }
    }

    private suspend fun writeLoop() {
        while (true) {
            val wait = mutex.withLock { lastWriteElapsedMs?.let { it + intervalMs - elapsedMs() } ?: 0L }
            if (wait > 0) delay(wait)
            val patch = mutex.withLock { pending.toPatch().also { pending = PendingPatch() } }
            if (patch != null) {
                try {
                    write { data, access -> data.applied(patch, access, nowMs()) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Storage failure: these values are lost; the next offer tries again after the interval.
                }
            }
            mutex.withLock {
                lastWriteElapsedMs = elapsedMs()
                if (pending.isEmpty) { writer = null; return }
            }
        }
    }

    /** Immediate, unthrottled change (options, deletions); privacy applied after [transform]. */
    suspend fun update(transform: (NetStatusData) -> NetStatusData): NetStatusData =
        write { data, access -> transform(data).sanitized(access) }

    /** Immediate, unthrottled measurement (the widget's refresh tap). */
    suspend fun applyNow(patch: NetStatusPatch): NetStatusData = write { data, access -> data.applied(patch, access, nowMs()) }

    /** Deletes SSID / public IP the current options or permissions no longer allow (app start, widget update). */
    suspend fun enforcePrivacy(): NetStatusData = update { it }

    private suspend fun write(transform: (NetStatusData, NetStatusPrivacy) -> NetStatusData): NetStatusData {
        var changed = false
        val result = writeLock.withLock {
            // Read inside the lock, right before the write: no other change can interleave.
            val access = privacy()
            store.update { before -> transform(before, access).also { changed = it != before } }
        }
        if (changed) onChanged(result)
        return result
    }
}

/** Pending parts with the offer order each came with; a later offer wins per part, whatever its wall time. */
private class PendingPatch(
    val radio: Pair<Long, NetStatusRadio>? = null,
    val width: Pair<Long, NetStatusWidth>? = null,
    val gateway: Pair<Long, NetStatusGateway>? = null,
    val speed: Pair<Long, NetStatusSpeed>? = null,
    val ssid: Pair<Long, NetStatusSsidReport>? = null,
    val publicIp: Pair<Long, NetStatusLabel>? = null,
) {
    val isEmpty get() = listOf(radio, width, gateway, speed, ssid, publicIp).all { it == null }

    fun with(patch: NetStatusPatch, order: Long) = PendingPatch(
        radio = pick(radio, patch.radio, order), width = pick(width, patch.width, order),
        gateway = pick(gateway, patch.gateway, order), speed = pick(speed, patch.speed, order),
        ssid = pick(ssid, patch.ssid, order), publicIp = pick(publicIp, patch.publicIp, order),
    )

    fun toPatch(): NetStatusPatch? = if (isEmpty) null else NetStatusPatch(
        radio = radio?.second, width = width?.second, gateway = gateway?.second,
        speed = speed?.second, ssid = ssid?.second, publicIp = publicIp?.second,
    )

    private fun <T : Any> pick(old: Pair<Long, T>?, new: T?, order: Long): Pair<Long, T>? = when {
        new == null -> old
        old == null || order >= old.first -> order to new
        else -> old
    }
}
