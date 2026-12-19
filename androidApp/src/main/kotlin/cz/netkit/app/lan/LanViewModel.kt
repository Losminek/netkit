package cz.netkit.app.lan

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.netkit.app.R
import cz.netkit.app.net.ActiveNetworkInfo
import cz.netkit.app.net.ActiveNetworkMonitor
import cz.netkit.app.publicip.PublicIpRepository
import cz.netkit.app.speed.boundTo
import cz.netkit.app.net.netKindLabel
import cz.netkit.app.wifi.OuiAssets
import cz.netkit.shared.backup.TOOL_DEFAULT_PORTS
import cz.netkit.shared.lan.*
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.net.ToolRouteDecision
import cz.netkit.shared.net.chooseToolRoute
import java.net.Inet4Address
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

enum class LanTool { DISCOVERY, PING, TCP_PING, TRACE, PORTS, DNS, MDNS, SUBNET, MAC_VENDOR, RECORDS, WEB, RDAP, NEIGHBORS;
    val diagnostic get() = this == RECORDS || this == WEB || this == RDAP
    /** Zadání 48: the single-target tools share history and favourites; null = no target field. */
    val targetField: TargetField? get() = when (this) {
        PING, TCP_PING, TRACE, PORTS, DNS -> TargetField.HOST
        RECORDS -> TargetField.DNS_NAME
        WEB -> TargetField.URL
        RDAP -> TargetField.RDAP
        DISCOVERY, MDNS, SUBNET, MAC_VENDOR, NEIGHBORS -> null
    }
}
/** Vlna 6 F4: kind of the visible tool's run for the navigation policy in `shared`. */
internal val LanUiState.runKind: LanRunKind get() = when {
    tool == LanTool.PING && mtuSweep -> LanRunKind.MTU_SWEEP
    tool == LanTool.PING -> LanRunKind.PING
    tool == LanTool.TCP_PING -> LanRunKind.TCP_PING
    else -> LanRunKind.OTHER
}
/** Chip for a running ping-like tool; target and port of the run come from its latest result when there is one. */
internal fun LanUiState.runChip(): PingChip? = if (!busy) null else results.lastOrNull().let { last ->
    pingChip(runKind, last?.address?.takeIf { it.isNotEmpty() } ?: host, last?.port ?: tcpPort.toIntOrNull(), samples, sent, received)
}
internal data class LanProbeSettings(val timeout: Int = 1000, val parallel: Int = 1, val error: Int? = null)
internal fun validatedProbeSettings(tool: LanTool, timeoutText: String, parallelText: String): LanProbeSettings {
    val timeout = if(tool in listOf(LanTool.DNS,LanTool.MDNS,LanTool.NEIGHBORS)) 1000 else
        timeoutText.toIntOrNull()?.takeIf { it in 100..5000 } ?: return LanProbeSettings(error=R.string.lan_invalid_timeout)
    val parallel = if(tool !in listOf(LanTool.DISCOVERY,LanTool.PORTS)) 1 else
        parallelText.toIntOrNull()?.takeIf { it in 1..64 } ?: return LanProbeSettings(error=R.string.lan_invalid_concurrency)
    return LanProbeSettings(timeout,parallel)
}
data class LanUiState(
    val runStatus: LanRunStatus = LanRunStatus.IDLE, val confirmationReasons: Set<TargetConfirmationReason> = emptySet(),
    val pingFields: PingFields = PingFields(), val dfSupported: Boolean = false,
    val mtuSweep: Boolean = false, val mtuPayload: Int? = null,
    val maskInterpretation: MaskInterpretation = MaskInterpretation.NETMASK,
    val diagnosticInput: String = "", val recordType: RecordType = RecordType.A, val canCompare: Boolean = false,
    val recordServer: String = "",
    val neighbors: List<LanNeighbor> = emptyList(), val neighborVendors: Map<String, String?> = emptyMap(),
    val switchLocations: Map<String, SwitchLocation> = emptyMap(),
    val redirectPrefill: String? = null, val webConfirmation: WebLocalTarget? = null,
    val diagnosticLines: List<Pair<String, String>> = emptyList(),
    val subnetInput: String? = null, val wifiCidr: String = "",
    val exportFormat: LanExport = LanExport.TEXT,
    val navigation: ToolNavigation = ToolNavigation(),
    val tool: LanTool = LanTool.DISCOVERY,
    val cidr: String = "", val host: String = "", val ports: String = TOOL_DEFAULT_PORTS,
    val timeout: String = "1000", val concurrency: String = "32", val serviceType: String = "_http._tcp.",
    val awaitingTrace: Boolean = false, val probeCounts: ProbeCounts = ProbeCounts(), val traceRouteWarning: Boolean = false,
    val readBanner: Boolean = false, val busy: Boolean = false, val progress: Int = 0, val total: Int = 0,
    val results: List<LanResult> = emptyList(), val samples: List<Double?> = emptyList(),
    val dnsRcode: Int? = null, val sent: Int = 0, val received: Int = 0, val error: Int? = null, val notice: Int? = null,
    val confirmation: Boolean = false, val confirmationTarget: String = "", val wifiAddress: String? = null,
    /** Network the next run of the visible tool would use (`null` = no usable network). */
    val predictedRoute: NetKind? = null,
    /** Network of the current or last run; cleared when the target or tool changes. */
    val runRoute: NetKind? = null,
    /** Zadání 48: shared target history and favourites (DataStore of the tools). */
    val targets: ToolTargets = ToolTargets(),
    val tcpPort: String = TCP_PING_DEFAULT_PORT.toString(), val tcpCount: String = "10",
    val macInput: String = "", val macRows: List<MacVendorRow> = emptyList(), val macError: MacInputError? = null,
    /** The bundled OUI list could not be read: every vendor shows as unknown. */
    val ouiMissing: Boolean = false,
) {
    val routeKind: NetKind? get() = runRoute ?: predictedRoute
}

/** A run that cannot start on the current networks; [resource] explains why. */
private class ToolRefused(val resource: Int) : Exception()
class LanViewModel internal constructor(
    application: Application,
    private val backend: LanBackend,
    private val traceProbe: suspend (ToolRoute, String, Int, Int) -> PingReply,
) : AndroidViewModel(application) {
    private constructor(application: Application, backend: LanBackend) : this(application, backend, backend::ping)
    constructor(application: Application) : this(application, LanBackend(application))
    private val mutable = MutableStateFlow(LanUiState())
    val state = mutable.asStateFlow()
    private var active: Job? = null
    private val neighborSockets = Mutex()
    private val generation = AtomicInteger()
    /**
     * [wifi] is set for the Wi-Fi-only tools (discovery, mDNS); [route] for DNS, ping, traceroute and
     * ports, where [target] pins the numeric address to that route.
     */
    private data class PreparedRequest(val snapshot: LanUiState, val wifi: LanWifi?, val route: ToolRoute?, val timeout: Int,
        val parallel: Int, val subnet: Ipv4Subnet?, val ports: List<Int>, val target: PinnedLanHost<ToolRoute>?, val generation: Int, val traceRouteWarning: Boolean = false)
    private val pending = AtomicReference<PreparedRequest?>()
    private var networkSnapshot: LanWifi? = null
    @Volatile private var activeSnapshot: ActiveNetworkInfo? = null
    private var physicalWifi: Network? = null
    private val online by lazy { PublicIpRepository(getApplication<Application>()) }
    private var networkInitialized = false
    private var pendingExport: Pair<LanExport, List<LanResult>>? = null
    private val preferences = LanToolStore.get(application)
    private var pingEdited = false
    private var portsEdited = false

    private fun savePreference(transform: (LanToolPreferences) -> LanToolPreferences) {
        // UNDISPATCHED starts immediately. NonCancellable protects the bounded write when the ViewModel is cleared.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val saved = withContext(NonCancellable) {
                try { withTimeoutOrNull(3000) { preferences.updateData { transform(it) } } }
                catch (_: java.io.IOException) { null }
            }
            if (saved == null) mutable.update { it.copy(notice = R.string.lan_settings_io) }
        }
    }

    init {
        viewModelScope.launch {
            val supported = withContext(Dispatchers.IO) { WifiIcmp.supportsDf() }
            mutable.update { it.copy(dfSupported = supported) }
        }
        viewModelScope.launch {
            try {
                val saved = preferences.data.first()
                mutable.update { it.copy(navigation = it.navigation.withStoredRecent(saved.recentTools),
                    subnetInput = it.subnetInput ?: saved.subnetInput,
                    maskInterpretation = if (it.subnetInput == null) saved.maskInterpretation else it.maskInterpretation,
                    pingFields = if (pingEdited) it.pingFields else saved.ping,
                    ports = if (portsEdited) it.ports else saved.ports) }
            } catch (_: java.io.IOException) { mutable.update { it.copy(notice = R.string.lan_settings_io) } }
        }
        viewModelScope.launch {
            // Follows every write (this screen, another ViewModel or "Vymazat historii" in Settings).
            try { preferences.data.map { it.targets.normalized() }.distinctUntilChanged().collect { targets -> mutable.update { it.copy(targets = targets) } } }
            catch (_: java.io.IOException) { /* The load above already reported the storage problem. */ }
        }
        viewModelScope.launch {
            try {
                backend.wifiChanges().collect {
                    val (wifi, physical) = withContext(Dispatchers.IO) { backend.wifi() to backend.diagnosticWifi() }
                    physicalWifi = physical
                    networkChanged(wifi)
                    predictRoute()
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { fail(R.string.lan_no_wifi) }
        }
        viewModelScope.launch {
            ActiveNetworkMonitor(application.getSystemService(ConnectivityManager::class.java)).observe().collect { active ->
                if (state.value.tool.diagnostic && (state.value.busy || state.value.webConfirmation != null) && activeSnapshot?.network != active?.network) cancelActive()
                activeSnapshot = active
                predictRoute()
            }
        }
    }
    /** Updates the "measured over" tag; hostnames are resolved only at start, so they show the active network. */
    private fun predictRoute() {
        val wifi = networkSnapshot
        val active = activeSnapshot
        mutable.update { current ->
            val host = current.host.trim()
            val kind = when (current.tool) {
                // Wi-Fi-only tools always name Wi-Fi; the screen marks it when Wi-Fi is missing.
                LanTool.DISCOVERY, LanTool.MDNS, LanTool.NEIGHBORS -> NetKind.WIFI
                LanTool.RECORDS -> if (current.recordServer.isBlank()) active?.kind else
                    lanNumericAddress(current.recordServer)?.let { (routeFor(it.text, wifi, active) as? RouteChoice.Selected)?.route?.kind }
                LanTool.WEB, LanTool.RDAP -> active?.kind
                LanTool.DNS -> if (wifi != null) NetKind.WIFI else active?.kind
                else -> if (lanNumericAddress(host) != null) (routeFor(host, wifi, active) as? RouteChoice.Selected)?.route?.kind ?: active?.kind
                    else active?.kind ?: if (wifi != null) NetKind.WIFI else null
            }
            current.copy(predictedRoute = kind, canCompare = active?.kind == NetKind.VPN && physicalWifi != null && physicalWifi != active.network)
        }
    }
    private sealed interface RouteChoice {
        data class Selected(val route: ToolRoute) : RouteChoice
        data class Refused(val resource: Int) : RouteChoice
    }
    /** See [chooseToolRoute]: public targets over the active network, local ones over Wi-Fi or VPN. */
    private fun routeFor(address: String, wifi: LanWifi?, active: ActiveNetworkInfo?): RouteChoice =
        when (chooseToolRoute(address, wifi != null, active?.kind, active?.viaVpn == true,
            wifi != null && onWifiLink(address, wifi.subnet) { backend.ipv6Prefixes(wifi.network) })) {
            ToolRouteDecision.WIFI -> wifi?.let { RouteChoice.Selected(ToolRoute.wifi(it)) } ?: RouteChoice.Refused(R.string.lan_no_network)
            ToolRouteDecision.ACTIVE -> active?.let { RouteChoice.Selected(ToolRoute.active(it, wifi)) } ?: RouteChoice.Refused(R.string.lan_no_network)
            ToolRouteDecision.LOCAL_NEEDS_WIFI_OR_VPN -> RouteChoice.Refused(R.string.lan_local_needs_wifi)
            ToolRouteDecision.NO_NETWORK -> RouteChoice.Refused(R.string.lan_no_network)
        }
    /** DNS lookups keep using the Wi-Fi resolver when there is one, otherwise the active network. */
    private fun dnsRoute(wifi: LanWifi?, active: ActiveNetworkInfo?): ToolRoute? =
        wifi?.let(ToolRoute::wifi) ?: active?.let { ToolRoute.active(it, null) }
    private fun failure(error: Exception): Int = when (error.message) {
        "WIFI_LOST" -> R.string.lan_no_wifi
        "NETWORK_LOST" -> R.string.lan_network_changed
        else -> R.string.lan_operation_failed
    }
    private fun networkChanged(wifi: LanWifi?) {
        if (networkInitialized && networkSnapshot == wifi) return
        mutable.update { it.copy(wifiCidr = wifi?.let { w -> "${w.address}/${w.prefix}" }.orEmpty()) }
        if (!networkInitialized) {
            networkInitialized = true
            networkSnapshot = wifi
            mutable.update { old -> old.copy(wifiAddress=wifi?.address,
                cidr=old.cidr.ifEmpty { wifi?.let { selected -> Ipv4Subnet.parse("${selected.address}/${maxOf(selected.prefix,24)}").toString() }.orEmpty() }) }
            predictRoute()
            return
        }
        networkSnapshot = wifi
        cancelActive()
        if (state.value.tool == LanTool.NEIGHBORS) mutable.update {
            it.copy(neighbors = emptyList(), neighborVendors = emptyMap(), runStatus = LanRunStatus.IDLE, notice = null, error = null)
        }
        mutable.update { it.copy(wifiAddress=wifi?.address, cidr=wifi?.let { selected -> Ipv4Subnet.parse("${selected.address}/${maxOf(selected.prefix,24)}").toString() }.orEmpty()) }
        predictRoute()
    }
    fun refreshNetwork() {
        viewModelScope.launch {
            val wifi = withContext(Dispatchers.IO) { backend.wifi() }
            networkChanged(wifi)
        }
    }
    fun showDirectory() {
        cancelForNavigation()
        mutable.update { it.openDirectory() }
    }
    /** Reopening the running tile or chip is only navigation. Device actions may supply a new target via tool(). */
    fun openTool(tool: LanTool) {
        if (state.value.tool != tool) tool(tool)
        else {
            mutable.update { it.openDetail() }
            rememberTool(tool)
        }
    }

    fun tool(tool: LanTool) {
        cancelActive()
        mutable.update { it.copy(
            navigation = it.navigation.open(tool), tool = tool, neighbors = emptyList(), neighborVendors = emptyMap(),
            switchLocations = emptyMap(), diagnosticInput = "", macRows = emptyList(), macError = null, ouiMissing = false,
            redirectPrefill = null, diagnosticLines = emptyList(), mtuSweep = false, mtuPayload = null,
            traceRouteWarning = false, runStatus = LanRunStatus.IDLE, results = emptyList(), samples = emptyList(),
            error = null, notice = null, confirmation = false, progress = 0, total = 0, runRoute = null,
        ) }
        rememberTool(tool)
        predictRoute()
    }

    private fun rememberTool(tool: LanTool) = savePreference { saved ->
        val recent = ToolNavigation().open(tool).withStoredRecent(saved.recentTools).recent
        saved.copy(recentTools = recent.map { it.name })
    }
    fun cidr(value: String) { pending.set(null); mutable.update { it.copy(cidr=value,confirmation=false) } }
    fun host(value: String) { pending.set(null); mutable.update { it.copy(host=value,confirmation=false,runRoute=if(it.busy) it.runRoute else null) }; predictRoute() }
    fun pingFields(fields: PingFields) {
        pending.set(null)
        pingEdited = true
        mutable.update { it.copy(pingFields = fields, confirmation = false) }
        savePreference { it.copy(ping = fields) }
    }
    fun subnetInput(value: String, interpretation: MaskInterpretation = MaskInterpretation.NETMASK) {
        mutable.update { it.copy(subnetInput = value, maskInterpretation = interpretation) }
        savePreference { it.copy(subnetInput = value, maskInterpretation = interpretation) }
    }
    fun ports(value: String) {
        pending.set(null)
        portsEdited = true
        mutable.update { it.copy(ports=value,confirmation=false) }
        savePreference { it.copy(ports = value) }
    }
    fun tcpPort(value: String) { pending.set(null); mutable.update { it.copy(tcpPort=value,confirmation=false) } }
    fun tcpCount(value: String) { pending.set(null); mutable.update { it.copy(tcpCount=value,confirmation=false) } }

    /** A started run moves its target to the top of the shared history (only local). */
    private fun rememberTarget(value: String) { savePreference { it.copy(targets = it.targets.normalized().remember(value)) } }
    fun starTarget(value: String, label: String) {
        when (state.value.targets.star(value, label)) {
            FavoriteChange.Limit -> mutable.update { it.copy(error = R.string.tools48_favorite_limit) }
            FavoriteChange.Invalid -> mutable.update { it.copy(error = R.string.tools48_favorite_invalid) }
            is FavoriteChange.Updated -> savePreference { saved ->
                (saved.targets.normalized().star(value, label) as? FavoriteChange.Updated)?.let { saved.copy(targets = it.targets) } ?: saved
            }
        }
    }
    fun unstarTarget(value: String) { savePreference { it.copy(targets = it.targets.normalized().unstar(value)) } }
    fun clearTargetHistory(): Deferred<Boolean> = viewModelScope.async(start = CoroutineStart.UNDISPATCHED) {
        val cleared = withContext(NonCancellable) {
            try { withTimeoutOrNull(3_000) { LanToolStore.clearTargetHistory(preferences) } != null }
            catch (_: java.io.IOException) { false }
        }
        if (!cleared) mutable.update { it.copy(notice = R.string.lan_settings_io) }
        cleared
    }

    fun macInput(value: String) {
        // Anything longer than the limit is refused as a whole; holding a larger paste is pointless.
        if (!state.value.busy) mutable.update { it.copy(macInput = value.take(MAC_INPUT_MAX_BYTES + 1), macRows = emptyList(), macError = null,
            results = emptyList(), error = null, notice = null, runStatus = LanRunStatus.IDLE) }
    }
    /** Offline: the parser in commonMain and the bundled IEEE OUI list; nothing leaves the phone. */
    fun lookupMacs() {
        val form = state.value
        if (form.tool != LanTool.MAC_VENDOR || form.busy) return
        val id = generation.incrementAndGet()
        mutable.update { it.copy(busy = true, macRows = emptyList(), macError = null, results = emptyList(), error = null, notice = null,
            ouiMissing = false, runStatus = LanRunStatus.RUNNING) }
        active = viewModelScope.launch(Dispatchers.Default) {
            try {
                val extraction = extractMacAddresses(form.macInput)
                if (extraction.error != null) {
                    publish(id) { it.copy(macError = extraction.error, runStatus = LanRunStatus.FAILED) }
                    return@launch
                }
                val database = withContext(Dispatchers.IO) { OuiAssets.loadedOnIo(getApplication()) }
                val rows = macVendorRows(extraction.macs, database)
                val locations = switchLocations(form.macInput)
                publish(id) { it.copy(macRows = rows, switchLocations = locations, results = macExportRows(rows), ouiMissing = database.size == 0,
                    notice = if (rows.isEmpty()) R.string.tools48_mac_none else null) }
            } finally { finishRun(id) }
        }
    }
    fun timeout(value: String) { pending.set(null); mutable.update { it.copy(timeout=value,confirmation=false) } }
    fun concurrency(value: String) { pending.set(null); mutable.update { it.copy(concurrency=value,confirmation=false) } }
    fun serviceType(value: String) { pending.set(null); mutable.update { it.copy(serviceType=value,confirmation=false) } }
    fun banner(value: Boolean) { pending.set(null); mutable.update { it.copy(readBanner=value,confirmation=false) } }
    fun preset() { ports(commonPorts.joinToString(",")) }
    fun dismissConfirmation() { pending.set(null); mutable.update { it.copy(confirmation=false) } }
    fun selectHost(address: String) { host(address); tool(LanTool.PING) }
    fun continueTrace() {
        mutable.update { if (it.awaitingTrace) it.copy(awaitingTrace = false, notice = null) else it }
    }
    /**
     * Vlna 6 F4: tab or segment switch inside the app. A running ping or TCP ping keeps going (the top-bar
     * chip shows it with Stop); every other run or pending confirmation stops as before. onStop still calls [cancelActive].
     */
    fun cancelForNavigation() {
        val current = state.value
        if (current.busy && lanRunSurvivesNavigation(current.runKind)) return
        cancelActive()
    }
    fun cancelActive() { pending.set(null); generation.incrementAndGet(); active?.cancel(); active=null; mutable.update { it.copy(busy=false,webConfirmation=null,confirmation=false,awaitingTrace=false,
        notice=if(it.awaitingTrace) null else it.notice,runStatus=if(it.busy) LanRunStatus.CANCELLED else it.runStatus) } }
    private fun fail(resource: Int) { mutable.update { it.copy(error=resource,busy=false,confirmation=false,runStatus=LanRunStatus.FAILED) } }
    private suspend fun publish(runId: Int, change: (LanUiState)->LanUiState) = withContext(Dispatchers.Main.immediate) {
        currentCoroutineContext().ensureActive()
        if(generation.get() == runId) mutable.update(change)
    }
    private suspend fun finishRun(runId: Int) = withContext(NonCancellable+Dispatchers.Main.immediate) {
        if(generation.get() == runId) mutable.update { it.copy(busy=false,runStatus=if(it.runStatus == LanRunStatus.RUNNING) LanRunStatus.FINISHED else it.runStatus) }
    }
    private suspend fun failFor(runId: Int,resource: Int) = publish(runId) { it.copy(error=resource,busy=false,confirmation=false,runStatus=LanRunStatus.FAILED) }
    fun exportFailed() { mutable.update { it.copy(error=R.string.lan_export_failed) } }
    fun exportIpcFailed() { mutable.update { it.copy(error=R.string.lan_export_ipc_failed) } }
    fun exportFormat(value: LanExport) { mutable.update { it.copy(exportFormat=value) } }
    fun prepareExport() { pendingExport = state.value.exportFormat to state.value.results.toList() }
    fun cancelExport() { pendingExport = null }
    fun saveExport(uri: Uri?) {
        val snapshot = pendingExport
        pendingExport = null
        if (uri == null) return
        viewModelScope.launch(Dispatchers.IO) {
            var saved = false
            try {
                requireNotNull(snapshot)
                val bytes = lanExportFileBytes(exportLan(snapshot.second, snapshot.first))
                runInterruptible {
                    getApplication<Application>().contentResolver.openOutputStream(uri,"wt")?.use { it.write(bytes) }
                        ?: error("Export output unavailable")
                }
                saved = true
                withContext(Dispatchers.Main.immediate) { mutable.update { it.copy(notice=R.string.lan_export_saved,error=null) } }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { withContext(Dispatchers.Main.immediate) { exportFailed() } }
            finally {
                if (!saved) withContext(NonCancellable + Dispatchers.IO) {
                    // The URI was just created by CreateDocument; never delete an existing user document.
                    try { DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, uri) }
                    catch (_: Exception) { /* Provider may not support deletion; failure remains visible. */ }
                }
            }
        }
    }

    fun diagnosticInput(value: String) {
        if (!state.value.busy) mutable.update { it.copy(diagnosticInput = value, redirectPrefill = null, webConfirmation = null, results = emptyList(),
            diagnosticLines = emptyList(), error = null, runStatus = LanRunStatus.IDLE) }
    }
    fun recordServer(value: String) {
        if (state.value.busy) return
        diagnosticInput(state.value.diagnosticInput)
        mutable.update { it.copy(recordServer = value.take(128), runRoute = null) }
        predictRoute()
    }

    private fun runDirectRecords(form: LanUiState, server: String) {
        val name = recordQueryName(form.diagnosticInput, form.recordType) ?: return fail(R.string.diag_bad_name)
        val choice = routeFor(server, networkSnapshot, activeSnapshot)
        val route = when (choice) {
            is RouteChoice.Selected -> choice.route
            is RouteChoice.Refused -> return fail(choice.resource)
        }
        rememberTarget(form.diagnosticInput.trim())
        val id = generation.incrementAndGet()
        mutable.update { it.copy(busy = true, results = emptyList(), error = null, notice = null,
            runRoute = route.kind, runStatus = LanRunStatus.RUNNING) }
        active = viewModelScope.launch(Dispatchers.IO) {
            try {
                backend.checkRoute(route)
                val response = directDns(route, server, name, form.recordType)
                val app = getApplication<Application>()
                val serverInfo = app.getString(R.string.lan73_dns_result, server, response.transport, response.elapsedMs)
                val rows = response.reply.rows(name, form.recordType, app.getString(netKindLabel(route.kind)), serverInfo)
                publish(id) { it.copy(results = rows) }
            } catch (e: CancellationException) { throw e
            } catch (e: DiagnosticFailure) { failFor(id, e.label)
            } catch (_: Ipv6ZoneMismatchException) { failFor(id, R.string.lan39_ipv6_zone_mismatch)
            } catch (e: Exception) { failFor(id, failure(e))
            } finally { finishRun(id) }
        }
    }

    fun recordType(type: RecordType) {
        if (!state.value.busy) {
            diagnosticInput(state.value.diagnosticInput)
            mutable.update { it.copy(recordType = type) }
        }
    }

    fun startDiagnostic(compare: Boolean = false) = runDiagnostic(compare, null)

    internal fun confirmWeb(target: WebLocalTarget) {
        if (state.value.webConfirmation == target) runDiagnostic(false, target)
    }

    private fun runDiagnostic(compare: Boolean, confirmed: WebLocalTarget?) {
        val form = state.value
        if (!form.tool.diagnostic || form.busy) return
        if (form.tool == LanTool.RECORDS) {
            val server = try { selectedRecordServer(form.recordServer) } catch (e: DiagnosticFailure) { return fail(e.label) }
            if (server != null) {
                if (compare) return fail(R.string.lan73_split_disabled)
                return runDirectRecords(form, server)
            }
        }
        val network = activeSnapshot ?: return fail(R.string.lan_no_network)
        val field = form.tool.targetField
        if (field != null && targetFits(field, form.diagnosticInput)) rememberTarget(form.diagnosticInput.trim())
        val wifi = physicalWifi
        val id = generation.incrementAndGet()
        val app = getApplication<Application>()
        mutable.update { it.copy(busy = true, redirectPrefill = null, webConfirmation = null, results = emptyList(), diagnosticLines = emptyList(), error = null,
            notice = null, runRoute = network.kind, runStatus = LanRunStatus.RUNNING) }
        active = viewModelScope.launch(Dispatchers.IO) {
            try {
                withTimeout(45000) {
                    fun checkDefault() {
                        if (backend.activeNetwork()?.network != network.network) throw DiagnosticFailure(R.string.lan_network_changed)
                    }
                    checkDefault()
                    when (form.tool) {
                        LanTool.RECORDS -> {
                            val name = recordQueryName(form.diagnosticInput, form.recordType)
                                ?: throw DiagnosticFailure(R.string.diag_bad_name)
                            val routes = recordRoutes(network.network, network.kind, wifi, compare)
                            if (routes.isEmpty()) throw DiagnosticFailure(R.string.lan_network_changed)
                            for ((kind, target) in routes) {
                                ensureActive()
                                checkDefault()
                                if (compare && wifi != backend.diagnosticWifi()) throw DiagnosticFailure(R.string.lan_network_changed)
                                val route = app.getString(netKindLabel(kind))
                                val rows = try {
                                    val reply = queryRecords(target, name, form.recordType)
                                    reply.rows(name, form.recordType, route)
                                } catch (e: TimeoutCancellationException) {
                                    ensureActive()
                                    listOf(LanResult(name, method = route, detail = app.getString(R.string.lan_dns_timeout)))
                                } catch (e: DnsFailure) {
                                    listOf(LanResult(name, method = route, detail = app.getString(e.resource)))
                                }
                                publish(id) { it.copy(results = it.results + rows) }
                            }
                        }
                        LanTool.WEB -> {
                            val client = diagnosticClient().boundTo(network.network)
                            val report = inspectWeb(form.diagnosticInput, client, confirmed) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    app.getSystemService(ConnectivityManager::class.java).getLinkProperties(network.network)
                                        ?.nat64Prefix?.let { WebNat64Prefix(it.address, it.prefixLength) }
                                } else null
                            }
                            val lines = app.webLines(report)
                            publish(id) { it.copy(diagnosticLines = lines, error = report.error?.label(),
                                redirectPrefill = report.prefillUrl?.toString(), webConfirmation = report.confirmation,
                                runStatus = when {
                                    report.confirmation != null -> LanRunStatus.IDLE
                                    report.error != null -> LanRunStatus.FAILED
                                    else -> LanRunStatus.FINISHED
                                }) }
                        }
                        LanTool.RDAP -> {
                            val result = lookupRdap(form.diagnosticInput, online::isLookupEnabled) { path ->
                                fetchRdap(path, diagnosticClient().boundTo(network.network), online::isLookupEnabled)
                            }
                            publish(id) { it.copy(diagnosticLines = app.rdapLines(result)) }
                        }
                        else -> return@withTimeout
                    }
                }
            } catch (e: TimeoutCancellationException) { failFor(id, R.string.lan_operation_timeout)
            } catch (e: CancellationException) { throw e
            } catch (e: DiagnosticFailure) {
                val retry = e.retryAfterSeconds?.let { seconds ->
                    listOf("Retry-After" to app.getString(R.string.diag_rdap_wait, seconds))
                }.orEmpty()
                publish(id) { it.copy(error = e.label, diagnosticLines = retry, runStatus = LanRunStatus.FAILED) }
            } catch (e: Exception) { failFor(id, failure(e))
            } finally { finishRun(id) }
        }
    }

    fun start(confirmed: Boolean = false, mtuSweep: Boolean = false) {
        if (state.value.busy || state.value.tool.diagnostic || state.value.tool == LanTool.SUBNET || state.value.tool == LanTool.MAC_VENDOR) return
        if (confirmed) { acceptPending(); return }
        pending.set(null)
        val snapshot = state.value.copy(mtuSweep = mtuSweep)
        if (mtuSweep && (snapshot.tool != LanTool.PING || !snapshot.dfSupported)) return
        if (snapshot.tool == LanTool.PING && !mtuSweep && snapshot.pingFields.options(snapshot.dfSupported) == null)
            return fail(R.string.lan_ping_invalid)
        val settings = validatedProbeSettings(snapshot.tool,snapshot.timeout,snapshot.concurrency)
        settings.error?.let { return fail(it) }
        val timeout=settings.timeout
        val parallel=settings.parallel
        val subnet = if (snapshot.tool == LanTool.DISCOVERY) Ipv4Subnet.parse(snapshot.cidr) ?: return fail(R.string.lan_invalid_cidr) else null
        if (subnet != null && subnet.hostCount > 4096) return fail(R.string.lan_host_limit)
        val portList = when (snapshot.tool) {
            LanTool.PORTS -> parsePorts(snapshot.ports) ?: return fail(R.string.lan_invalid_ports)
            // One port; it also counts in the confirmation ("portů: 1").
            LanTool.TCP_PING -> listOf((tcpPingOptions(snapshot.tcpPort, snapshot.tcpCount) ?: return fail(R.string.tools48_tcp_invalid)).port)
            else -> emptyList()
        }
        val host = snapshot.host.trim()
        if (snapshot.tool.targetField == TargetField.HOST) {
            if (!validLanTarget(host)) return fail(R.string.lan_invalid_host)
            rememberTarget(host)
        }
        if (snapshot.tool == LanTool.MDNS && !Regex("_[A-Za-z0-9-]{1,62}\\._(?:tcp|udp)\\.?").matches(snapshot.serviceType)) return fail(R.string.lan_invalid_service)
        // Hostnames are resolved before the final address confirmation below; no probe yet.
        val runGeneration = generation.incrementAndGet()
        mutable.update { it.copy(busy=true,neighbors=emptyList(),neighborVendors=emptyMap(),mtuSweep=mtuSweep,mtuPayload=null,runStatus=LanRunStatus.RUNNING,error=null,notice=null,confirmation=false,results=emptyList(),samples=emptyList(),sent=0,received=0,progress=0,total=0,probeCounts=ProbeCounts(),traceRouteWarning=false,runRoute=null) }
        active = viewModelScope.launch(Dispatchers.IO) {
            try {
                val wifi = backend.wifi()
                val activeNetwork = backend.activeNetwork()
                currentCoroutineContext().ensureActive()
                publish(runGeneration) { it.copy(wifiAddress=wifi?.address) }
                val wifiOnly = snapshot.tool in listOf(LanTool.DISCOVERY,LanTool.MDNS,LanTool.NEIGHBORS)
                if (wifiOnly && wifi == null) { failFor(runGeneration,R.string.lan_no_wifi); return@launch }
                val target = if (snapshot.tool in listOf(LanTool.PING,LanTool.TCP_PING,LanTool.TRACE,LanTool.PORTS)) {
                    val address = resolveTarget(host,wifi,activeNetwork)
                    ipv6Refusal(snapshot.tool,address,mtuSweep,snapshot.pingFields.options(snapshot.dfSupported)?.payload?.takeUnless { mtuSweep })?.let { throw ToolRefused(it) }
                    when (val choice = routeFor(address,wifi,activeNetwork)) {
                        is RouteChoice.Selected -> PinnedLanHost(choice.route,address)
                        is RouteChoice.Refused -> throw ToolRefused(choice.resource)
                    }
                } else null
                val route = when (snapshot.tool) {
                    LanTool.DNS -> dnsRoute(wifi,activeNetwork) ?: throw ToolRefused(R.string.lan_no_network)
                    else -> target?.network
                }
                currentCoroutineContext().ensureActive()
                route?.let { selected -> publish(runGeneration) { it.copy(runRoute=selected.kind) } }
                val routeWarning = snapshot.tool == LanTool.TRACE && route != null && backend.traceNeedsConfirmation(route)
                val request = PreparedRequest(snapshot,if (wifiOnly) wifi else null,route,timeout,parallel,subnet,portList,target,runGeneration,routeWarning)
                val reasons = when {
                    subnet != null -> targetConfirmationReasons(subnet,wifi?.subnet,portList.size)
                    target != null -> toolTargetReasons(target.address,target.network.wifi?.subnet,target.network.wifi?.let { backend.ipv6Prefixes(it.network) },portList.size)
                        // Without Wi-Fi there is no own subnet to be outside of; the address class still counts.
                        .let { found -> if (target.network.wifi == null) found - TargetConfirmationReason.OUTSIDE_WIFI else found }
                    else -> emptySet()
                }
                if (routeWarning || reasons.isNotEmpty()) {
                    withContext(Dispatchers.Main.immediate) {
                        currentCoroutineContext().ensureActive()
                        if(generation.get() == runGeneration) {
                            pending.set(request)
                            mutable.update { it.copy(busy=false,runStatus=LanRunStatus.IDLE,confirmation=true,confirmationReasons=reasons,confirmationTarget=confirmationDescription(request),traceRouteWarning=routeWarning) }
                        }
                    }
                    return@launch
                }
                execute(request)
            } catch (error: TimeoutCancellationException) { currentCoroutineContext().ensureActive(); failFor(runGeneration,R.string.lan_operation_timeout)
            } catch (error: CancellationException) { throw error
            } catch (error: ToolRefused) { currentCoroutineContext().ensureActive(); failFor(runGeneration,error.resource)
            } catch (_: Ipv6ZoneMismatchException) { currentCoroutineContext().ensureActive(); failFor(runGeneration,R.string.lan39_ipv6_zone_mismatch)
            } catch (error: UnsupportedOperationException) { currentCoroutineContext().ensureActive(); failFor(runGeneration,R.string.lan_mdns_unsupported)
            } catch (error: DnsFailure) {
                publish(runGeneration) { it.copy(error = error.resource, dnsRcode = error.rcode, busy = false, runStatus = LanRunStatus.FAILED) }
            } catch (error: Exception) { currentCoroutineContext().ensureActive(); failFor(runGeneration,failure(error))
            } finally { finishRun(runGeneration) }
        }
    }
    /**
     * Numeric IPv4 as is. A hostname is resolved on Wi-Fi first (local names), then on the active
     * network (public names when the Wi-Fi resolver fails, e.g. Wi-Fi without internet).
     */
    private suspend fun resolveTarget(host: String, wifi: LanWifi?, active: ActiveNetworkInfo?): String {
        lanNumericAddress(host)?.let { return it.text }
        val routes = listOfNotNull(wifi?.let(ToolRoute::wifi), active?.let { ToolRoute.active(it,wifi) }).distinct()
        if (routes.isEmpty()) throw ToolRefused(R.string.lan_no_network)
        var last: Exception? = null
        for (route in routes) {
            try {
                return pickToolAddress(backend.resolve(route,host)) ?: throw IllegalArgumentException("ADDRESS")
            } catch (error: TimeoutCancellationException) { last = error
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) { last = error }
        }
        throw last!!
    }
    private fun confirmationDescription(request: PreparedRequest): String {
        val app = getApplication<Application>()
        val wifi = request.wifi ?: request.route?.wifi
        val network = when {
            wifi != null -> "${app.getString(R.string.net_kind_wifi)} ${wifi.address}/${wifi.prefix}"
            request.route != null -> listOfNotNull(app.getString(netKindLabel(request.route.kind)),request.route.localAddress).joinToString(" ")
            else -> app.getString(R.string.lan_unavailable)
        }
        return app.getString(R.string.lan_confirmation_details,request.subnet?.toString() ?: request.snapshot.host.trim(),
            request.target?.address ?: request.subnet?.toString().orEmpty(),network,
            request.subnet?.hostCount ?: 1L,request.ports.size)
    }
    private fun acceptPending() {
        val request=pending.getAndSet(null) ?: return
        if (request.generation != generation.get()) { dismissConfirmation(); return }
        val runGeneration=generation.incrementAndGet()
        mutable.update { it.copy(busy=true,runStatus=LanRunStatus.RUNNING,confirmation=false,error=null) }
        active=viewModelScope.launch(Dispatchers.IO) {
            try {
                val wifi=backend.wifi()
                val activeNetwork=backend.activeNetwork()
                currentCoroutineContext().ensureActive()
                // The confirmation covers this exact network; any change refuses the run.
                if (request.wifi != null && wifi != request.wifi) throw java.io.IOException("WIFI_LOST")
                val current = when {
                    request.target != null -> (routeFor(request.target.address,wifi,activeNetwork) as? RouteChoice.Selected)?.route
                    request.route != null -> dnsRoute(wifi,activeNetwork)
                    else -> null
                }
                if (current != request.route) throw java.io.IOException("NETWORK_LOST")
                if (request.snapshot.tool == LanTool.TRACE && request.route != null && backend.traceNeedsConfirmation(request.route) && !request.traceRouteWarning) throw java.io.IOException("ROUTE_CHANGED")
                execute(request.copy(generation=runGeneration))
            } catch (error: TimeoutCancellationException) { currentCoroutineContext().ensureActive(); failFor(runGeneration,R.string.lan_operation_timeout)
            } catch (error: CancellationException) { throw error
            } catch (error: DnsFailure) {
                publish(runGeneration) { it.copy(error = error.resource, dnsRcode = error.rcode, busy = false, runStatus = LanRunStatus.FAILED) }
            } catch (error: Exception) { currentCoroutineContext().ensureActive(); failFor(runGeneration,failure(error))
            } finally { finishRun(runGeneration) }
        }
    }
    private suspend fun execute(request: PreparedRequest) {
        val runId=request.generation
        val snapshot=request.snapshot
        request.wifi?.let(backend::checkWifi)
        request.route?.let(backend::checkRoute)
        if (snapshot.tool == LanTool.TRACE && request.route != null && backend.traceNeedsConfirmation(request.route) && !request.traceRouteWarning) throw java.io.IOException("ROUTE_CHANGED")
        when(snapshot.tool) {
            LanTool.NEIGHBORS -> {
                // A quick Stop/Start waits for the cancelled run to release its listening ports.
                val found = neighborSockets.withLock { discoverNeighbors(getApplication(), requireNotNull(request.wifi)) }
                val database = OuiAssets.loadedOnIo(getApplication())
                val vendors = found.devices.associate { it.mac to database.vendorFor(it.mac) }
                publish(runId) { it.copy(neighbors = found.devices, neighborVendors = vendors,
                    notice = if (found.mndpBusy) R.string.lan73_mndp_busy else null) }
            }
            LanTool.DISCOVERY -> discover(request.wifi!!,request.subnet!!,request.timeout,request.parallel,runId)
            LanTool.MDNS -> {
                val wifi=request.wifi!!
                withTimeoutOrNull(12_000) {
                    backend.services(wifi,snapshot.serviceType).collect { result ->
                        backend.checkWifi(wifi)
                        publish(runId) { old -> old.copy(results=(old.results.filterNot { it.name == result.name && it.detail == result.detail }+result).take(128),progress=old.progress+1) }
                    }
                }
                publish(runId) { it.copy(notice=R.string.lan_mdns_finished) }
            }
            LanTool.DNS -> {
                val route=request.route!!
                for (address in backend.resolve(route,snapshot.host.trim())) {
                    val ip=address.hostAddress.orEmpty()
                    append(LanResult(ip,if (address is Inet4Address) reverseOrEmpty(route,ip) else "",if (address is Inet4Address) "A" else "AAAA"),runId)
                }
            }
            else -> {
                val target=request.target!!
                val current=(routeFor(target.address,backend.wifi(),backend.activeNetwork()) as? RouteChoice.Selected)?.route
                if (current != target.network) throw java.io.IOException("NETWORK_LOST")
                probePinnedHost(target,current) { selected,ip ->
                    when(snapshot.tool) {
                        LanTool.PING -> if (snapshot.mtuSweep) sweep(selected, ip, request.timeout, runId)
                            else ping(selected, ip, request.timeout, runId, requireNotNull(snapshot.pingFields.options(snapshot.dfSupported)))
                        LanTool.TRACE -> trace(selected,ip,request.timeout,runId,request.traceRouteWarning)
                        LanTool.PORTS -> scanPorts(selected,ip,request.ports,request.timeout,request.parallel,snapshot.readBanner,runId)
                        LanTool.TCP_PING -> tcpPing(selected,ip,request.ports.single(),requireNotNull(tcpPingOptions(snapshot.tcpPort,snapshot.tcpCount)).count,request.timeout,runId)
                        else -> Unit
                    }
                }
            }
        }
    }
    private suspend fun append(result: LanResult,runId: Int) { publish(runId) { it.copy(results=it.results+result,progress=it.progress+1) } }
    private suspend fun reverseOrEmpty(wifi: LanWifi,ip: String): String = try { backend.reverse(wifi,ip)
    } catch (error: CancellationException) { currentCoroutineContext().ensureActive(); ""
    } catch (_: Exception) { "" }
    private suspend fun reverseOrEmpty(route: ToolRoute,ip: String): String = try { backend.reverse(route,ip)
    } catch (error: CancellationException) { currentCoroutineContext().ensureActive(); ""
    } catch (_: Exception) { "" }
    private suspend fun discover(wifi: LanWifi,range: Ipv4Subnet,timeout: Int,parallel: Int,runId: Int) {
        val hosts=range.hosts().filterNot { it == wifi.address }
        publish(runId) { it.copy(total=hosts.size) }
        probeBounded(hosts,parallel) { ip ->
            backend.checkWifi(wifi)
            val reply = try { backend.ping(wifi,ip,timeout) }
                catch (error: CancellationException) { currentCoroutineContext().ensureActive(); PingReply(null) }
                catch (_: IcmpUnavailableException) { publish(runId) { it.copy(notice=R.string.lan_icmp_unavailable) }; PingReply(null) }
            val result = reply.milliseconds?.let { LanResult(ip,method="ICMP",milliseconds=it) } ?: coroutineScope {
                // Four bounded probes run concurrently; the IO dispatcher caps total blocking sockets at 64.
                val probes = probeDiscoveryFallback { port -> backend.tcpProbe(wifi,ip,port,minOf(timeout,400)) }
                publish(runId) { old -> old.copy(probeCounts=probes.fold(old.probeCounts) { counts,probe -> counts.add(probe.status) }) }
                probes.firstOrNull { it.status == ProbeStatus.OPEN }?.result
                    ?: if (probes.any { it.status == ProbeStatus.REFUSED }) LanResult(ip,method="TCP-RST") else null
            }
            if (result != null) {
                val found=result.copy(name=reverseOrEmpty(wifi,ip))
                publish(runId) { it.copy(results=(it.results+found).sortedBy { row -> ipv4Number(row.address) }) }
            }
            publish(runId) { it.copy(progress=it.progress+1) }
        }
    }
    private suspend fun ping(route: ToolRoute, ip: String, timeout: Int, runId: Int, options: PingOptions) {
        val start = System.nanoTime()
        fun elapsedMs() = (System.nanoTime() - start) / 1_000_000
        options.count?.let { count -> publish(runId) { it.copy(total = count) } }
        try {
            runPingSeries(options, ::elapsedMs) {
                var tooLarge = false
                val rtt = try {
                    backend.pingWithOptions(route, ip, timeout, options.payload, options.df).milliseconds
                } catch (_: DfTooLargeException) { tooLarge = true; null }
                val elapsed = elapsedMs()
                publish(runId) { old ->
                    val rows = appendPingResult(old.results, ip, old.sent.toLong() + 1, elapsed, rtt,
                        dfTooLarge = tooLarge)
                    old.copy(samples = (old.samples + rtt).takeLast(600), sent = old.sent + 1,
                        received = old.received + if (rtt == null) 0 else 1, results = rows, progress = old.sent + 1)
                }
            }
        } catch (_: IcmpUnavailableException) { failFor(runId, R.string.lan_icmp_unavailable) }
    }

    /** Zadání 48: one TCP connect per second, never two at once (the next starts after the previous closed). */
    private suspend fun tcpPing(route: ToolRoute, ip: String, port: Int, count: Int?, timeout: Int, runId: Int) {
        val start = System.nanoTime()
        fun elapsedMs() = (System.nanoTime() - start) / 1_000_000
        count?.let { total -> publish(runId) { it.copy(total = total) } }
        runPingSeries(PingOptions(count, TCP_PING_INTERVAL_MS, 0, false), ::elapsedMs) {
            val probe = backend.tcpProbe(route, ip, port, timeout)
            val rtt = probe.result?.milliseconds
            val elapsed = elapsedMs()
            publish(runId) { old ->
                val rows = appendTcpPingResult(old.results, ip, port, old.sent.toLong() + 1, elapsed, rtt, probe.status)
                val reply = rows.last().milliseconds
                old.copy(samples = (old.samples + reply).takeLast(600), sent = old.sent + 1, received = old.received + if (reply == null) 0 else 1,
                    probeCounts = old.probeCounts.add(probe.status), results = rows, progress = old.sent + 1)
            }
        }
    }

    private suspend fun sweep(route: ToolRoute, ip: String, timeout: Int, runId: Int) {
        var probes = 0
        val result = try {
            findMtuPayload { size ->
                if (probes > 0) delay(200)
                val response = try {
                    val rtt = backend.pingWithOptions(route, ip, timeout, size, df = true).milliseconds
                    if (rtt == null) DfProbe.NO_REPLY else DfProbe.REPLY
                } catch (_: DfTooLargeException) { DfProbe.TOO_LARGE }
                probes++
                publish(runId) { it.copy(progress = probes) }
                response
            }
        } catch (_: IcmpUnavailableException) { failFor(runId, R.string.lan_icmp_unavailable); return }
        publish(runId) { it.copy(mtuPayload = result.bestPayload, notice = when {
            result.limit == SweepLimit.SOFT_TIMEOUT -> R.string.lan_mtu_soft_limit
            result.limit == SweepLimit.NO_BASELINE -> R.string.lan_mtu_inconclusive
            result.bestPayload == null -> R.string.lan_mtu_below
            else -> R.string.lan_mtu_complete
        }) }
    }
    private suspend fun trace(route: ToolRoute,ip: String,timeout: Int,runId: Int,routeWarning: Boolean) {
        publish(runId) { it.copy(total=30) }
        val reached = tracePath(ip, route.localAddress, probe = { ttl ->
            backend.checkRoute(route)
            if (backend.traceNeedsConfirmation(route) && !routeWarning) throw java.io.IOException("ROUTE_CHANGED")
            try { traceProbe(route, ip, timeout, ttl) } catch (_: TimeoutCancellationException) { PingReply(null) }
        }, record = { ttl, address, reply ->
            val measureHop = address.isNotEmpty() && address != ip
            val (milliseconds, name) = coroutineScope {
                // Vlna 6 F6: PTR name of the hop runs alongside the echo samples. Hops are recorded one by one,
                // so at most one lookup is in flight; LanBackend.reverse limits it to 1.5 s on the same network.
                val ptr = if (address.isNotEmpty()) async { reverseOrEmpty(route, address) } else null
                val rtt = if (measureHop) {
                    val echoTimeout = minOf(timeout,1000)
                    val samples = mutableListOf<Double?>()
                    repeat(3) {
                        currentCoroutineContext().ensureActive()
                        samples += try {
                            withTimeoutOrNull(echoTimeout.toLong()) { backend.ping(route,address,echoTimeout).milliseconds }
                        } catch (_: IcmpUnavailableException) { null }
                    }
                    // Direct echo RTT on the same network, not the duration of the TTL-exceeded probe.
                    pingStatistics(samples).minimum
                } else reply.milliseconds
                rtt to (ptr?.await().orEmpty())
            }
            append(LanResult(address,name=name,method=if (measureHop) "TTL+ICMP" else "TTL",milliseconds=milliseconds,detail=ttl.toString(),routeMayBeOutsideWifi=routeWarning),runId)
            publish(runId) { it.copy(progress=ttl) }
        }, awaitContinue = {
            publish(runId) { it.copy(awaitingTrace = true, notice = R.string.lan_trace_paused) }
            state.first { !it.awaitingTrace }
        })
        if (!reached) publish(runId) { it.copy(notice = R.string.lan_trace_limited) }
    }
    override fun onCleared() { cancelActive(); super.onCleared() }

    private suspend fun scanPorts(route: ToolRoute,ip: String,ports: List<Int>,timeout: Int,parallel: Int,banner: Boolean,runId: Int) {
        publish(runId) { it.copy(total=ports.size) }
        probeBounded(ports,parallel) { port ->
                val probe = backend.tcpProbe(route,ip,port,timeout,banner)
                publish(runId) { it.copy(probeCounts=it.probeCounts.add(probe.status)) }
                val result=probe.result
                if (result != null) publish(runId) { it.copy(results=(it.results+result).sortedBy { row -> row.port }) }
                publish(runId) { it.copy(progress=it.progress+1) }
        }
    }
}
