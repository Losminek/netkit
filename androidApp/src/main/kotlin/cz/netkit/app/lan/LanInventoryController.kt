package cz.netkit.app.lan

import android.app.Application
import cz.netkit.app.backup.ConfigFile
import cz.netkit.shared.backup.initialInventoryLabel
import cz.netkit.shared.lan.*
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class InventoryNotice { UNREADABLE, FAILED, FULL }

internal data class InventoryState(val data: LanInventory = LanInventory.empty, val loaded: Boolean = false,
    val notice: InventoryNotice? = null, val applied: Long? = null, val observed: Set<String> = emptySet())

/** A sweep carries its original connection, consent and ID through best-effort identification. */
internal data class InventoryTicket(val key: String, val id: String, val generation: Long)

internal fun inventoryKey(identity: LanNetworkIdentity, key: String?) =
    key?.takeIf { !identity.ssid.isNullOrBlank() && identity.gateway?.let(::ipv4Number) != null }

internal class LanInventoryController(private val store: LanInventoryStore,
    dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)) {
    companion object {
        private var instance: LanInventoryController? = null
        @Synchronized fun forApplication(app: Application): LanInventoryController =
            instance ?: LanInventoryController(LanInventoryStore { ConfigFile.INVENTORY.resolve(app) }).also { instance = it }
    }

    // Operations are non-suspending transactions in submission order, independent of screen lifetimes.
    private val owner = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutable = MutableStateFlow(InventoryState())
    val state = mutable.asStateFlow()
    private var generation = 0L // main thread only
    private var session = 0L
    val initialLoad = submit { store.read() }

    private fun submit(applied: Long? = null, observed: Set<String>? = null, invalidateScan: Boolean = false,
        notice: () -> InventoryNotice? = { null }, action: () -> LanInventory) = owner.launch {
        try {
            val data = action()
            val previous = mutable.value.takeUnless { invalidateScan }
            mutable.value = InventoryState(data, true, notice(), applied ?: previous?.applied, observed ?: previous?.observed.orEmpty())
        } catch (_: InventoryFull) { mutable.value = mutable.value.copy(notice = InventoryNotice.FULL) }
        catch (_: Exception) {
            val readable = runCatching { store.read() }.getOrNull()
            mutable.value = if (readable == null) InventoryState(notice = InventoryNotice.UNREADABLE)
                else InventoryState(readable, true, InventoryNotice.FAILED)
        }
    }

    /** Cold restore closes the process. Finish previously submitted file operations before staging it. */
    suspend fun awaitPendingWrites() { owner.launch {}.join() }

    fun recover() { submit(invalidateScan = true) { store.recover() } }

    fun enable(key: String?, label: String?, detachedId: String? = null) {
        if (key == null || label.isNullOrBlank()) return
        session++
        submit(invalidateScan = true) { store.update { data ->
            val bound = data.bound(key)
            val network = if (detachedId != null) {
                require(detachedId !in data.bindings)
                data.networks.single { it.id == detachedId }
            } else bound ?: InventoryNetwork(UUID.randomUUID().toString(), initialInventoryLabel(label))
            val networks = if (network in data.networks) data.networks else data.networks + network
            val bindings = if (bound != null && bound.id != network.id) data.bindings - bound.id else data.bindings
            data.copy(networks = networks, bindings = bindings + (network.id to InventoryBinding(key, true, true)))
        } }
    }

    fun pause(id: String) {
        session++
        submit(invalidateScan = true) { store.update { data ->
            val binding = data.bindings[id] ?: return@update data
            data.copy(bindings = data.bindings + (id to binding.copy(enabled = false)))
        } }
    }

    fun delete(id: String?) {
        session++
        submit(invalidateScan = true) { store.update { if (id == null) LanInventory.empty else it.remove(id) } }
    }

    fun edit(id: String, edit: (InventoryNetwork) -> InventoryNetwork) {
        submit { store.update { data -> data.networks.find { it.id == id }?.let { data.replace(edit(it)) } ?: data } }
    }

    fun ticket(key: String?): InventoryTicket? {
        val data = state.value.data
        val network = data.bound(key) ?: return null
        return InventoryTicket(requireNotNull(key), network.id, session).takeIf { data.bindings[network.id]?.enabled == true }
    }

    fun start(key: String?, self: String): InventorySweep = InventorySweep(++generation, ticket(key), self, this)
    fun complete(ticket: InventoryTicket?, activeKey: String?, run: Long, hosts: List<InventoryObservation>, at: Long) {
        if (ticket == null || ticket.generation != session || ticket.key != activeKey || generation != run) return
        var skipped = 0
        submit(run, hosts.map { it.address }.toSet(), notice = { InventoryNotice.FULL.takeIf { skipped > 0 } }) {
            store.update {
                val result = recordInventoryScan(it, ticket.id, ticket.key, hosts, at) { UUID.randomUUID().toString() }
                skipped = result.skipped
                result.data
            }
        }
    }
}

/** Probe workers add only this sweep's evidence. Main thread seals the batch at full-range completion.
 * A cancelled identification flushes an already sealed batch, but a cancelled discovery has none. */
internal class InventorySweep(val run: Long, private val ticket: InventoryTicket?, private val self: String,
    private val controller: LanInventoryController) {
    private val hosts = java.util.concurrent.ConcurrentHashMap<String, InventoryObservation>()
    private var finishedAt: Long? = null

    fun observe(host: InventoryObservation) {
        if (ticket != null && host.address != self) hosts[host.address] = host
    }
    fun discoveryFinished(at: Long, identity: LanIdentityMatch): Boolean {
        if (ticket == null || identity != LanIdentityMatch.SAME) return false
        finishedAt = at
        return true
    }
    fun flush(currentKey: String?, findings: MdnsFindings? = null) {
        val at = finishedAt ?: return
        finishedAt = null
        val scan = hosts.values.map { host ->
            val mdns = lanDeviceName(LanNameSource.MDNS, findings?.names?.get(host.address)?.name)
            if (mdns == null) host else host.copy(names = host.names + mdns)
        }
        controller.complete(ticket, currentKey, run, scan, at)
    }
}
