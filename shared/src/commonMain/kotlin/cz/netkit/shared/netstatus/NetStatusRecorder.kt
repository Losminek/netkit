package cz.netkit.shared.netstatus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
 * - Zadání 55 (oprava SSID / veřejné IP na widgetu): only the 1 Hz values (signal, link rate, gateway RTT,
 *   mobile signal) wait for the interval. A part the widget shows as a new fact — another SSID, a public IP
 *   or its provider, a speed test, a channel width, a Wi-Fi ↔ no Wi-Fi or channel change, another operator
 *   or standard — is written at once ([isUrgentNetStatusPatch]). Before, the public IP (looked up ~1 s after
 *   Přehled opened) and an SSID that appeared after the first tick waited 30 s in memory and were lost when
 *   the user left Přehled earlier and the system froze or killed the cached process. [flush] writes what
 *   is pending at once (Přehled leaving the foreground).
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
    /** Last data a write produced (or read); decides what counts as new for [isUrgentNetStatusPatch]. */
    private var lastData: NetStatusData? = null
    private var urgent = false
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Queues foreground values; returns at once (the write happens in [scope]). */
    fun offer(patch: NetStatusPatch) {
        val order = elapsedMs()
        scope.launch {
            mutex.withLock {
                pending = pending.with(patch, order)
                if (isUrgentNetStatusPatch(patch, lastData)) { urgent = true; wake.trySend(Unit) }
                if (writer == null) writer = scope.launch { writeLoop() }
            }
        }
    }

    /** Writes the pending values now, without waiting for the interval (Přehled leaves the foreground). */
    fun flush() {
        scope.launch {
            mutex.withLock {
                if (pending.isEmpty) return@withLock
                urgent = true
                wake.trySend(Unit)
                if (writer == null) writer = scope.launch { writeLoop() }
            }
        }
    }

    private suspend fun writeLoop() {
        while (true) {
            val wait = mutex.withLock { if (urgent) 0L else lastWriteElapsedMs?.let { it + intervalMs - elapsedMs() } ?: 0L }
            // An urgent offer or a flush wakes the loop early; otherwise it sleeps out the interval.
            if (wait > 0) withTimeoutOrNull(wait) { wake.receive() }
            val patch = mutex.withLock {
                urgent = false
                wake.tryReceive()
                pending.toPatch().also { pending = PendingPatch() }
            }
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
        mutex.withLock { lastData = result }
        if (changed) onChanged(result)
        return result
    }
}

/**
 * A foreground patch the widget must show without the throttling delay (see [NetStatusRecorder]): it carries
 * something other than a new 1 Hz reading of a value already stored. [last] = the stored data (null before
 * the first write of this process: then everything is urgent once).
 */
fun isUrgentNetStatusPatch(patch: NetStatusPatch, last: NetStatusData?): Boolean {
    if (last == null) return true
    // Invalid parts are never stored; they must not count as "new" on every 1 Hz tick.
    val radio = patch.radio?.takeIf(::validRadio)
    if (radio != null && (last.radio == null || radio.wifi != last.radio.wifi || radio.frequencyMhz != last.radio.frequencyMhz)) return true
    val ssid = patch.ssid
    if (ssid != null && last.settings.showSsid && ssid.value != last.ssid?.value) return true
    val ip = patch.publicIp
    if (ip != null && last.settings.showPublicIp && (ip.value != last.publicIp?.value || ip.detail != last.publicIp.detail)) return true
    if (patch.speed != null && patch.speed != last.speed) return true
    if (patch.width != null && patch.width.widthMhz != last.width?.widthMhz) return true
    val cell = patch.cell?.takeIf(::validCell)
    if (cell != null && (last.cell == null || cell.operator != last.cell.operator || cell.rat != last.cell.rat)) return true
    if (patch.gateway != null && last.gateway == null) return true
    return false
}

/** Pending parts with the offer order each came with; a later offer wins per part, whatever its wall time. */
private class PendingPatch(
    val radio: Pair<Long, NetStatusRadio>? = null,
    val width: Pair<Long, NetStatusWidth>? = null,
    val gateway: Pair<Long, NetStatusGateway>? = null,
    val speed: Pair<Long, NetStatusSpeed>? = null,
    val ssid: Pair<Long, NetStatusSsidReport>? = null,
    val publicIp: Pair<Long, NetStatusLabel>? = null,
    val cell: Pair<Long, NetStatusCell>? = null,
) {
    val isEmpty get() = listOf(radio, width, gateway, speed, ssid, publicIp, cell).all { it == null }

    fun with(patch: NetStatusPatch, order: Long) = PendingPatch(
        radio = pick(radio, patch.radio, order), width = pick(width, patch.width, order),
        gateway = pick(gateway, patch.gateway, order), speed = pick(speed, patch.speed, order),
        ssid = pick(ssid, patch.ssid, order), publicIp = pick(publicIp, patch.publicIp, order),
        cell = pick(cell, patch.cell, order),
    )

    fun toPatch(): NetStatusPatch? = if (isEmpty) null else NetStatusPatch(
        radio = radio?.second, width = width?.second, gateway = gateway?.second,
        speed = speed?.second, ssid = ssid?.second, publicIp = publicIp?.second, cell = cell?.second,
    )

    private fun <T : Any> pick(old: Pair<Long, T>?, new: T?, order: Long): Pair<Long, T>? = when {
        new == null -> old
        old == null || order >= old.first -> order to new
        else -> old
    }
}
