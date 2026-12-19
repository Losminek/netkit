package cz.netkit.shared.wol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Upper bound of one storage step (vault write + list save, or rollback) that runs NonCancellable. */
const val STORAGE_STEP_TIMEOUT_MS = 10_000L

class WolController(
    private val store: WolDeviceStore,
    private val networkInfo: NetworkInfoProvider,
    private val sender: PacketSender,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long,
    private val newId: () -> String,
    private val sendTimeoutMillis: Long = 5_000,
    private val prober: WakeProber? = null,
    private val monotonicMillis: () -> Long = wakeMonotonicClock(),
    private val nameComparator: Comparator<String> = naturalOrder(),
    /** Encrypted SecureOn passwords (zadání 39); null = feature unavailable on this platform. */
    private val secureOn: WolSecureOnStore? = null,
) {
    private val mutableState = MutableStateFlow(WolUiState())
    val state: StateFlow<WolUiState> = mutableState.asStateFlow()
    private val storageMutex = Mutex()
    private var loadJob: Job? = null
    private var wakeJob: Job? = null
    private var wakeGeneration = 0L
    private var probeJob: Job? = null
    private var probeGeneration = 0L
    private var probeDevice: WolDevice? = null

    init { retryLoad() }

    fun retryLoad() {
        if (loadJob?.isActive == true || (!state.value.loading && !state.value.loadFailed)) return
        mutableState.update { it.copy(loading = true, loadFailed = false, loadFailure = null, message = null) }
        loadJob = scope.launch {
            storageMutex.withLock {
                try {
                    val devices = store.load()
                    require(validateStoredDevices(devices))
                    val (secureOnIds, secureOnFailed) = loadSecureOnIds(devices)
                    mutableState.update { it.copy(devices = devices, secureOnIds = secureOnIds, secureOnFailed = secureOnFailed, loading = false, loadFailed = false, loadFailure = null, recoveryConfirmationPending = false, archivePath = store.recoveryArchivePath ?: it.archivePath) }
                } catch (e: CancellationException) { throw e
                } catch (error: Exception) {
                    mutableState.update { it.copy(loading = false, loadFailed = true, loadFailure = (error as? StoreReadException)?.kind ?: StoreFailure.IO, archivePath = (error as? StoreReadException)?.archivePath ?: it.archivePath, message = WolMessage.LOAD_FAILED) }
                }
            }
        }
    }

    fun requestRecovery() {
        if (state.value.loadFailed && state.value.loadFailure != StoreFailure.IO && !state.value.recovering)
            mutableState.update { it.copy(recoveryConfirmationPending = true) }
    }
    fun cancelRecovery() { mutableState.update { it.copy(recoveryConfirmationPending = false) } }
    fun confirmRecovery() {
        if (!state.value.recoveryConfirmationPending || state.value.recovering) return
        mutableState.update { it.copy(recoveryConfirmationPending = false, recovering = true) }
        scope.launch {
            try {
                storageMutex.withLock {
                    val result = store.recover()
                    mutableState.update { it.copy(devices = result.devices, loadFailed = false, loading = false,
                        loadFailure = null, message = null, archivePath = result.archivePath) }
                }
            } catch (e: CancellationException) { throw e
            } catch (error: Exception) { mutableState.update { it.copy(loadFailed = true,
                loadFailure = (error as? StoreReadException)?.kind ?: StoreFailure.IO,
                message = WolMessage.LOAD_FAILED, archivePath = (error as? StoreReadException)?.archivePath ?: it.archivePath) }
            }
        }.invokeOnCompletion { mutableState.update { it.copy(recovering = false) } }
    }
    private fun original(draft: WolDeviceDraft) = state.value.devices.find { it.id == draft.id }
    private fun canEdit() = !state.value.loading && !state.value.loadFailed && !state.value.saving && !state.value.recovering && state.value.sendingDeviceId == null
    /**
     * SecureOn binding of the edited device when its editor was opened, and whether its stored
     * password matched that configuration then (revize 39/3). Only such a password may follow the
     * owner's edit to a new MAC/target/port; anything else (e.g. left over from an import) is never re-bound.
     */
    private var editOrigin: Pair<String, String>? = null

    /** [prefill] comes from the LAN device detail (zadání 36 §2.7); it never targets an existing device. */
    fun add(prefill: WolDeviceDraft = WolDeviceDraft()) {
        if (canEdit()) { editOrigin = null; mutableState.update { it.copy(draft = prefill.copy(id = null, secureOn = "", secureOnStored = false,
            secureOnRemove = false, secureOnStale = false), errors = emptySet()) } }
    }
    fun edit(id: String) {
        if (!canEdit()) return
        val device = state.value.devices.find { it.id == id } ?: return
        editOrigin = id to secureOnBinding(device)
        mutableState.update { it.copy(draft = device.toDraft().copy(secureOnStored = id in it.secureOnIds,
            secureOnStale = id !in it.secureOnIds && (id in vaultIds || device.secureOnRequired)), errors = emptySet()) }
    }
    fun updateDraft(draft: WolDeviceDraft) {
        if (canEdit() && state.value.draft != null && draft.id == state.value.draft?.id)
            mutableState.update { it.copy(draft = draft, errors = validateDevice(draft, original(draft)).errors) }
    }
    fun cancelEdit() { if (!state.value.saving) mutableState.update { it.copy(draft = null, errors = emptySet()) } }
    fun cancelDraft() = cancelEdit()

    fun save() {
        if (!canEdit()) return
        val draft = state.value.draft ?: return
        val errors = validateDevice(draft, original(draft)).errors
        mutableState.update { it.copy(errors = errors) }
        if (errors.isNotEmpty()) return
        var savedId: String? = null
        var previousVault: Map<String, SecureOnEntry>? = null
        val origin = editOrigin?.takeIf { it.first == draft.id }?.second
        mutate(beforeSave = { updated -> previousVault = writeDraftSecureOn(draft, origin, updated.first { it.id == savedId }, updated) },
            afterSave = { updated -> removeDraftSecureOn(draft, updated.first { it.id == savedId }, updated) },
            onSaveFailed = { previousVault?.let { restoreSecureOn(it) } }) {
            val old = draft.id?.let { id -> state.value.devices.find { it.id == id } }
            require(draft.id == null || old != null)
            val time = nowMillis()
            val id = old?.id ?: newId().also { value -> require(value.isNotBlank() && state.value.devices.none { it.id == value }) }
            savedId = id
            val device = WolDevice(id, draft.name.trim(), parseMac(draft.mac)!!.toString(), draft.targetMode,
                draft.customTarget.trim().ifEmpty { null }, draft.port.toInt(), draft.probeHost.trim().ifEmpty { null },
                draft.probePort.ifEmpty { null }?.toInt(), draft.note.trim().ifEmpty { null }, old?.createdAt ?: time, time,
                draft.repeatCount.toInt(), draft.repeatIntervalMs.toInt(), draft.probeEnabled, draft.probeDelaySeconds.toInt(),
                allowVpn = draft.targetMode == TargetMode.CUSTOM && draft.allowVpn,
                // Persistent "password required" (revize 39/4): set by a typed password, kept until the owner removes it.
                secureOnRequired = when {
                    draft.secureOnRemove -> false
                    draft.secureOn.isNotEmpty() -> true
                    else -> old?.secureOnRequired == true || draft.secureOnStored
                })
            if (old == null) state.value.devices + device else state.value.devices.map { if (it.id == id) device else it }
        }
    }

    fun delete(id: String) {
        if (!canEdit() || state.value.devices.none { it.id == id }) return
        // Removed only after the device list is saved: a failed save keeps both (an orphan password is harmless).
        mutate(afterSave = { updated -> pruneSecureOn(updated) }) { state.value.devices.filterNot { it.id == id } }
    }

    fun sortByName() { if (canEdit()) mutate { state.value.devices.sortedWith { first, second -> nameComparator.compare(first.name, second.name).takeIf { it != 0 } ?: first.id.compareTo(second.id) } } }
    fun move(id: String, delta: Int) {
        if (!canEdit() || delta !in listOf(-1, 1)) return
        val index = state.value.devices.indexOfFirst { it.id == id }
        val target = index + delta
        if (index < 0 || target !in state.value.devices.indices) return
        mutate { state.value.devices.toMutableList().apply { add(target, removeAt(index)) } }
    }
    fun previewImport(devices: List<WolDevice>, skippedCount: Int = 0, secureOnDropped: Int = 0): Boolean {
        require(skippedCount >= 0 && secureOnDropped >= 0)
        require(validateImportedDevices(devices))
        if (!canEdit() || state.value.draft != null) return false
        mutableState.update { it.copy(pendingImport = devices, skippedCount = skippedCount, secureOnDropped = secureOnDropped) }
        return true
    }
    fun cancelImport() { mutableState.update { it.copy(pendingImport = null, skippedCount = 0, secureOnDropped = 0) } }
    /** The configuration restore stages exactly this merge and the same vault invalidations. */
    data class ImportPlan(val devices: List<WolDevice>, val forgetSecureOn: Set<String>)
    companion object {
        fun prepareImport(current: List<WolDevice>, incoming: List<WolDevice>) =
            ImportPlan(mergeWolDevices(current, incoming), incoming.map { it.id }.toSet())
    }

    fun confirmImport() {
        if (!canEdit()) return
        val incoming = state.value.pendingImport ?: return
        // The list is saved first; the vault is changed only afterwards (an orphan is safer than a lost password).
        // If that change fails, the old entry no longer matches the imported MAC/target and sending is blocked.
        lateinit var plan: ImportPlan
        mutate(afterSave = { updated -> dropSecureOn(plan.forgetSecureOn, updated) }) {
            plan = prepareImport(state.value.devices, incoming)
            plan.devices
        }
    }

    /** IDs with any entry in the vault, as last read or written (also entries bound to another configuration). */
    private var vaultIds: Set<String> = emptySet()

    /** IDs whose stored password is bound to the device as it is now; (empty, true) when the store cannot be read. */
    private suspend fun loadSecureOnIds(devices: List<WolDevice>): Pair<Set<String>, Boolean> {
        val store = secureOn ?: return emptySet<String>() to false
        return try { store.load().let { vault -> vaultIds = vault.keys; matchingSecureOnIds(vault, devices) } to false }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptySet<String>() to true }
    }

    private fun matchingSecureOnIds(vault: Map<String, SecureOnEntry>, devices: List<WolDevice>): Set<String> =
        devices.filter { secureOnPasswordFor(it, vault) != null }.map { it.id }.toSet()

    private fun publishSecureOn(vault: Map<String, SecureOnEntry>, devices: List<WolDevice>) {
        vaultIds = vault.keys
        mutableState.update { it.copy(secureOnIds = matchingSecureOnIds(vault, devices), secureOnFailed = false) }
    }

    /**
     * Before the device list is saved (revize 39/2): a newly typed password, or a kept password
     * re-bound to the owner's own edit of MAC/target/port, is written bound to the device being
     * saved. Returns the previous vault for a rollback when the list save then fails (null when
     * nothing was written). An unreadable store is replaced by a typed password only when no other
     * device requires a password (revize 39/4): otherwise their passwords would be silently lost, so
     * the save fails instead. A failed write stops the save, so the editor stays open and the old
     * configuration keeps its old binding.
     */
    private suspend fun writeDraftSecureOn(draft: WolDeviceDraft, originBinding: String?, device: WolDevice, updated: List<WolDevice>): Map<String, SecureOnEntry>? {
        val store = secureOn ?: return null
        val typed = draft.secureOn.takeIf { it.isNotEmpty() }?.let { requireNotNull(parseSecureOn(it)) }
        val binding = secureOnBinding(device)
        val ids = updated.map { it.id }.toSet()
        if (typed != null) {
            val current = try { store.load() } catch (e: CancellationException) { throw e } catch (error: Exception) {
                if (updated.any { it.id != device.id && it.secureOnRequired }) throw error
                null
            }
            val next = current.orEmpty().filterKeys { it in ids && it != device.id } + (device.id to SecureOnEntry(typed, binding))
            store.save(next)
            publishSecureOn(next, updated)
            return current
        }
        if (draft.secureOnRemove || !draft.secureOnStored) return null
        val current = store.load()
        val entry = current[device.id] ?: return null
        if (entry.binding == binding) return null
        // Re-bind only the password that belonged to the configuration the owner opened (revize 39/3).
        if (originBinding == null || entry.binding != originBinding) return null
        val next = current + (device.id to SecureOnEntry(entry.password, binding))
        store.save(next)
        publishSecureOn(next, updated)
        return current
    }

    /** Rollback after a failed list save; if it fails too, the mismatching binding blocks sending (fail-closed). */
    private suspend fun restoreSecureOn(previous: Map<String, SecureOnEntry>) {
        val store = secureOn ?: return
        try { store.save(previous); publishSecureOn(previous, state.value.devices) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Fail-closed: see secureOnFor. */ }
    }

    /**
     * After a successful save without a new password: "remove" deletes the entry, and so does
     * saving a device whose entry is bound to another configuration (the form showed no stored
     * password, so the owner explicitly saved it without one).
     */
    private suspend fun removeDraftSecureOn(draft: WolDeviceDraft, device: WolDevice, updated: List<WolDevice>) {
        val store = secureOn ?: return
        if (draft.secureOn.isNotEmpty()) return
        // A device that still requires a password keeps its (stale) entry: it stays blocked until re-entered or removed.
        if (!draft.secureOnRemove && (draft.secureOnStored || device.secureOnRequired || device.id !in vaultIds)) return
        val current = store.load()
        val entry = current[device.id] ?: return
        if (!draft.secureOnRemove && entry.binding == secureOnBinding(device)) return
        val next = current - device.id
        store.save(next)
        publishSecureOn(next, updated)
    }

    private suspend fun pruneSecureOn(updated: List<WolDevice>) {
        val store = secureOn ?: return
        val ids = updated.map { it.id }.toSet()
        val current = store.load()
        val next = current.filterKeys { it in ids }
        if (next.size != current.size) store.save(next)
        publishSecureOn(next, updated)
    }

    /** Import, after the list was saved: entries of the incoming IDs belong to the replaced cards. */
    private suspend fun dropSecureOn(ids: Set<String>, updated: List<WolDevice>) {
        val store = secureOn ?: return
        val current = store.load()
        if (current.keys.none { it in ids }) return
        val next = current - ids
        store.save(next)
        publishSecureOn(next, updated)
    }

    /**
     * Password for [device] at send time (revize 39/2, fail-closed): the entry must be bound to the
     * device's current MAC/target/port. A protected device (an entry exists, it was protected when
     * last read, or the store was unreadable) whose password cannot be obtained or does not match
     * is never woken without it: [SendFailure.SECURE_ON_UNAVAILABLE] ("enter it again").
     */
    private suspend fun secureOnFor(device: WolDevice): ByteArray? = secureOnPasswordForSend(device, secureOn,
        protectedOnFailure = device.secureOnRequired || device.id in vaultIds || device.id in state.value.secureOnIds || state.value.secureOnFailed,
        expectProtected = device.secureOnRequired || device.id in state.value.secureOnIds)

    /**
     * The vault write for the list ([beforeSave]), the list save and, on failure, [onSaveFailed]
     * (rollback) run as one unit: NonCancellable, bounded by [STORAGE_STEP_TIMEOUT_MS] each (revize
     * 39/3), so cancelling the scope cannot leave a vault change without its list or its rollback.
     * After a saved list the SecureOn flags are recomputed from the vault and the new list, also
     * when [afterSave] fails (revize 39/3).
     */
    private fun mutate(beforeSave: suspend (List<WolDevice>) -> Unit = {}, afterSave: suspend (List<WolDevice>) -> Unit = {},
        onSaveFailed: suspend () -> Unit = {}, transform: () -> List<WolDevice>) {
        // Reserve immediately, before launch dispatches, so rapid UI events cannot race.
        mutableState.update { it.copy(saving = true, message = null) }
        scope.launch {
            try {
                storageMutex.withLock {
                    val updated = transform()
                    val previous = state.value.devices.associateBy { it.id }
                    val unchanged = updated.filter { previous[it.id] == it }.map { it.id }.toSet()
                    withContext(NonCancellable) {
                        try {
                            withTimeout(STORAGE_STEP_TIMEOUT_MS) { beforeSave(updated); store.save(updated) }
                        } catch (error: Throwable) {
                            // The list was not written: undo a vault change made for it.
                            try { withTimeout(STORAGE_STEP_TIMEOUT_MS) { onSaveFailed() } } catch (_: Throwable) { /* Fail-closed via binding. */ }
                            throw if (error is TimeoutCancellationException) StorageTimeoutException(error) else error
                        }
                    }
                    if (probeDevice?.id?.let { it !in unchanged } == true) cancelProbe(publishCancelled = false)
                    mutableState.update { it.copy(devices = updated, draft = null, errors = emptySet(), pendingImport = null, skippedCount = 0, secureOnDropped = 0,
                        outcomes = it.outcomes.filterKeys { id -> id in unchanged }, probes = it.probes.filterKeys { id -> id in unchanged }) }
                    try { afterSave(updated) } finally { withContext(NonCancellable) { refreshSecureOnFlags(updated, previous) } }
                }
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { mutableState.update { it.copy(message = WolMessage.SAVE_FAILED) } }
        }.invokeOnCompletion { mutableState.update { it.copy(saving = false) } }
    }

    private class StorageTimeoutException(cause: Throwable) : Exception("STORAGE_TIMEOUT", cause)

    /**
     * Flags after a saved list: from the vault when readable; otherwise an ID stays "matching" only
     * if its device kept the binding it had, and the store counts as failed (sending fails closed).
     */
    private suspend fun refreshSecureOnFlags(updated: List<WolDevice>, previous: Map<String, WolDevice>) {
        val store = secureOn ?: return
        try { withTimeout(STORAGE_STEP_TIMEOUT_MS) { publishSecureOn(store.load(), updated) } }
        catch (_: Throwable) {
            mutableState.update { state -> state.copy(secureOnFailed = true, secureOnIds = state.secureOnIds.filter { id ->
                val before = previous[id]; val after = updated.firstOrNull { it.id == id }
                before != null && after != null && secureOnBinding(before) == secureOnBinding(after)
            }.toSet()) }
        }
    }

    fun wake(id: String) {
        if (state.value.loading || state.value.loadFailed || state.value.saving || state.value.recovering || state.value.sendingDeviceId != null) return
        val device = state.value.devices.find { it.id == id } ?: return
        cancelProbe()
        val generation = ++wakeGeneration
        mutableState.update { it.copy(sendingDeviceId = id, message = null, outcomes = it.outcomes - id, probes = it.probes - id) }
        wakeJob = scope.launch {
            try {
                var destination: WolDestination? = null
                var alreadyResponded = false
                val completed = withTimeoutOrNull(sendTimeoutMillis + (device.repeatCount - 1) * device.repeatIntervalMs.toLong() + (if (device.probeEnabled) WAKE_PRECHECK_TIMEOUT_MS else 0)) {
                    // The shared use-case sends; only the "already awake" pre-check stays here (zadání 36 §2.5).
                    val result = sendWolWake(device, networkInfo, sender, beforeSend = { target ->
                        destination = target
                        if (device.probeEnabled) {
                            alreadyResponded = wakeProbeAttempt(WAKE_PRECHECK_TIMEOUT_MS) {
                                prober?.probe(target.network.handle, target.probeHost(device), device.probePort)
                                    ?: WakeProbeStatus.UNAVAILABLE
                            } == WakeProbeStatus.RESPONDS
                        }
                    }, secureOn = { secureOnFor(device) })
                    when (result) {
                        is WolWakeResult.Sent -> outcome(id, null, result.network.handle is WolVpnHandle)
                        is WolWakeResult.Failed -> outcome(id, result.reason)
                    }
                }
                if (completed == null) outcome(id, SendFailure.TIMEOUT)
                if (state.value.outcomes[id]?.sent == true && device.probeEnabled) {
                    if (alreadyResponded) mutableState.update { it.copy(probes = it.probes + (id to WakeProbeStatus.ALREADY_RESPONDED)) }
                    else startProbe(device, requireNotNull(destination))
                }
            } catch (e: CancellationException) {
                if (state.value.outcomes[id]?.sent == true) mutableState.update { it.copy(probes = it.probes + (id to WakeProbeStatus.CANCELLED)) }
                else outcome(id, SendFailure.CANCELLED)
                throw e
            } catch (e: PacketSendException) { outcome(id, e.reason)
            } catch (_: Exception) { outcome(id, SendFailure.IO)
            }
        }.also { job -> job.invokeOnCompletion { cause ->
            if (cause is CancellationException && state.value.outcomes[id]?.sent != true && state.value.outcomes[id]?.reason != SendFailure.CANCELLED) outcome(id, SendFailure.CANCELLED)
            if (generation == wakeGeneration) mutableState.update { it.copy(sendingDeviceId = null) }
        } }
    }
    private fun outcome(id: String, reason: SendFailure?, viaVpn: Boolean = false) {
        val result = WolSendOutcome(reason == null, reason, nowMillis(), viaVpn)
        mutableState.update { it.copy(outcomes = it.outcomes + (id to result), message = when (reason) {
            null -> WolMessage.SENT
            SendFailure.NO_WIFI -> WolMessage.NO_WIFI
            SendFailure.NO_BROADCAST -> WolMessage.NO_BROADCAST
            SendFailure.SECURE_ON_UNAVAILABLE -> WolMessage.SECURE_ON_UNAVAILABLE
            SendFailure.CANCELLED -> null
            else -> WolMessage.SEND_FAILED
        }) }
    }
    private fun startProbe(device: WolDevice, target: WolDestination) {
        val generation = ++probeGeneration
        probeDevice = device
        mutableState.update { it.copy(probingDeviceId = device.id, probes = it.probes + (device.id to WakeProbeStatus.WAITING)) }
        probeJob = scope.launch {
            val result = pollWakeResponse(device.probeDelaySeconds * 1000L, monotonicMillis) {
                prober?.probe(target.network.handle, target.probeHost(device), device.probePort) ?: WakeProbeStatus.UNAVAILABLE
            }
            if (generation == probeGeneration && state.value.devices.any { it == device }) {
                mutableState.update { it.copy(probes = it.probes + (device.id to result)) }
            }
        }.also { job -> job.invokeOnCompletion {
            if (generation == probeGeneration) {
                probeDevice = null
                mutableState.update { it.copy(probingDeviceId = null) }
            }
        } }
    }
    fun cancelProbe(publishCancelled: Boolean = true) {
        val snapshot = probeDevice
        ++probeGeneration
        probeDevice = null
        probeJob?.cancel()
        probeJob = null
        mutableState.update { state -> state.copy(probingDeviceId = null,
            probes = if (publishCancelled && snapshot != null && state.devices.any { it == snapshot })
                state.probes + (snapshot.id to WakeProbeStatus.CANCELLED) else state.probes) }
    }
    fun cancelWake() { wakeJob?.cancel(); cancelProbe() }
}
