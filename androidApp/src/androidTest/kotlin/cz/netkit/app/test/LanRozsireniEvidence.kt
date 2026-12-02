package cz.netkit.app.test

import android.app.Instrumentation
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import cz.netkit.app.lan.DeviceRow
import cz.netkit.app.lan.LanBackend
import cz.netkit.app.lan.LanDeviceNetworkReader
import cz.netkit.app.lan.LanTool
import cz.netkit.app.lan.LanViewModel
import cz.netkit.app.lan.NetworkInfoCard
import cz.netkit.app.lan.PingFields
import cz.netkit.app.lan.ToolRoute
import cz.netkit.app.lan.UdpServiceProbe
import cz.netkit.app.lan.deviceRows
import cz.netkit.app.ui.Panel
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.wol.AndroidNetworkInfoProvider
import cz.netkit.app.wol.AndroidPacketSender
import cz.netkit.app.wol.AndroidWolSecureOnStore
import cz.netkit.shared.lan.LanAliveMethod
import cz.netkit.shared.lan.LanDevice
import cz.netkit.shared.lan.LanDeviceName
import cz.netkit.shared.lan.LanNameSource
import cz.netkit.shared.lan.LanRunStatus
import cz.netkit.shared.lan.TargetConfirmationReason
import cz.netkit.shared.lan.UdpProbeOutcome
import cz.netkit.shared.lan.UdpServicePorts
import cz.netkit.shared.wol.TargetMode
import cz.netkit.shared.wol.WolController
import cz.netkit.shared.wol.WolDeviceDraft
import cz.netkit.shared.wol.WolDeviceStore
import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.encodeWolCsvExport
import cz.netkit.shared.wol.encodeWolExport
import java.net.Inet6Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.InetSocketAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/*
 * Zadání 39 evidence on the emulator (synthetic data, own/loopback/host-fixture targets only).
 * Fixture ports for lan-udp are fixed so the runner needs no extra arguments:
 * `python3 -I tools/testsrv/udp_services.py --community netkit-fixture-community --snmp-port 18161 --ntp-port 18123 --dns-port 18053`
 * and for wol-secureon `python3 -I tools/testsrv/wol_listener.py --count 1 --secureon 112233445566`.
 */
const val LAN39_FIXTURE_COMMUNITY = "netkit-fixture-community"
val LAN39_FIXTURE_PORTS = UdpServicePorts(18161, 18123, 18053)

private fun syntheticDevices(count: Int, first: Int = 1): List<LanDevice> = (first until first + count).map { host ->
    val address = "10.0.${host / 256}.${host % 256}"
    LanDevice(address, names = if (host % 3 == 0) listOf(LanDeviceName(LanNameSource.PTR, "host-$host.lan")) else emptyList(),
        isGateway = host == 1, firstSeenElapsedMs = 0, lastSeenElapsedMs = 0, lastRttMs = host % 50 + 0.5, method = LanAliveMethod.ICMP)
}

/** AC-001: 254 synthetic rows as lazy items; laziness, scroll, testTags, anchor and composition time vs. the old single panel. */
@OptIn(ExperimentalComposeUiApi::class)
suspend fun captureLanListEvidence(instrumentation: Instrumentation, activity: ComponentActivity, screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val devices = syntheticDevices(254)
    val identity = "SYNTHETIC UI · 254 devices (lazy rows)"

    suspend fun firstFrameMs(legacy: Boolean): Double {
        // Empty screen first, so every measurement starts from the same state.
        instrumentation.runOnMainSync { activity.setContent { Text("reset") } }
        instrumentation.waitForIdleSync()
        val drawn = CompletableDeferred<Long>()
        val started = System.nanoTime()
        instrumentation.runOnMainSync {
            activity.setContent {
                NetKitTheme {
                    LazyColumn(Modifier.fillMaxSize().drawWithContent { drawContent(); if (!drawn.isCompleted) drawn.complete(System.nanoTime()) },
                        contentPadding = PaddingValues(Spacing.normal)) {
                        if (legacy) item(key = "devices") {
                            // The pre-39 implementation: one item, every row composed in a Column.
                            Panel(padding = Spacing.normal) { Column { devices.forEachIndexed { index, device -> DeviceRow(device, index > 0) {} } } }
                        } else deviceRows(devices) {}
                    }
                }
            }
        }
        val end = withTimeout(10_000) { drawn.await() }
        instrumentation.waitForIdleSync()
        return (end - started) / 1_000_000.0
    }
    // Warm-up of both paths (class loading, fonts), then alternating measured runs.
    firstFrameMs(true); firstFrameMs(false)
    val legacy = mutableListOf<Double>(); val lazy = mutableListOf<Double>()
    repeat(5) { legacy += firstFrameMs(true); lazy += firstFrameMs(false) }
    fun median(values: List<Double>) = values.sorted()[values.size / 2]
    marker("LAN_LIST:FIRST_FRAME_MS:legacy=${"%.1f".format(java.util.Locale.ROOT, median(legacy))};lazy=${"%.1f".format(java.util.Locale.ROOT, median(lazy))};" +
        "legacy_runs=${legacy.joinToString("/") { "%.1f".format(java.util.Locale.ROOT, it) }};lazy_runs=${lazy.joinToString("/") { "%.1f".format(java.util.Locale.ROOT, it) }}")

    // Behaviour on the production rows.
    val listState = LazyListState()
    var shown by mutableStateOf(devices)
    instrumentation.runOnMainSync {
        activity.setContent {
            NetKitTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding().semantics { testTagsAsResourceId = true }, state = listState,
                        contentPadding = PaddingValues(Spacing.normal)) {
                        item(key = "identity") { Text(identity, style = MaterialTheme.typography.labelSmall) }
                        deviceRows(shown) {}
                    }
                }
            }
        }
    }
    instrumentation.waitForIdleSync()
    awaitNode(instrumentation) { it.text?.toString() == identity }
    awaitNode(instrumentation) { it.viewIdResourceName == "devices_row_10.0.0.1" }
    check(findNode(instrumentation) { it.viewIdResourceName == "devices_row_10.0.0.254" } == null) { "last row composed before scrolling" }
    val composed = withContext(Dispatchers.Main) { listState.layoutInfo.visibleItemsInfo.size }
    check(composed in 2..40) { "visible items: $composed" }
    marker("LAN_LIST:LAZY_VISIBLE_ITEMS:$composed")
    delay(800)
    screenshot("lan-list-top.png")
    withContext(Dispatchers.Main) { listState.scrollToItem(254) }
    instrumentation.waitForIdleSync()
    awaitNode(instrumentation) { it.viewIdResourceName == "devices_row_10.0.0.254" }
    marker("LAN_LIST:SCROLL_END_ROW_254:PASS")
    // Anchor: with row 10.0.0.100 first visible, hosts appearing above it must not move it.
    withContext(Dispatchers.Main) { listState.scrollToItem(100) }
    instrumentation.waitForIdleSync()
    // The first visible item (an item partly inside the top content padding does not count).
    fun firstKey() = listState.layoutInfo.visibleItemsInfo.first { it.index == listState.firstVisibleItemIndex }.key
    val anchor = withContext(Dispatchers.Main) { firstKey() }
    marker("LAN_LIST:ANCHOR_BEFORE:$anchor")
    check(anchor == "device:10.0.0.100") { "anchor $anchor" }
    val growing = syntheticDevices(253, first = 2)
    instrumentation.runOnMainSync { shown = growing.filter { it.address != "10.0.0.50" } }
    instrumentation.waitForIdleSync()
    instrumentation.runOnMainSync { shown = growing }
    instrumentation.waitForIdleSync()
    delay(300)
    val after = withContext(Dispatchers.Main) { firstKey() }
    marker("LAN_LIST:ANCHOR_AFTER:$after")
    check(after == anchor) { "anchor moved to $after" }
    awaitNode(instrumentation) { it.viewIdResourceName == "devices_row_10.0.0.100" }
    marker("LAN_LIST:ANCHOR_KEPT_ON_INSERT:PASS")
    delay(800)
    screenshot("lan-list-middle.png")
    marker("LAN_LIST:254_ROWS_TESTTAGS:PASS")
}

/** AC-002 + AC-003: Info o síti from the real emulator Wi-Fi, IPv6 ping/AAAA/TCP through production code. */
@OptIn(ExperimentalComposeUiApi::class)
suspend fun captureLanIpv6Evidence(instrumentation: Instrumentation, activity: ComponentActivity, screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val app = instrumentation.targetContext.applicationContext as android.app.Application
    val backend = LanBackend(app)
    val wifi = withContext(Dispatchers.IO) { backend.wifi() } ?: error("Wi-Fi unavailable")
    val info = LanDeviceNetworkReader(app).info(wifi) ?: error("LinkProperties unavailable")
    marker("LAN_INFO:SDK:${Build.VERSION.SDK_INT};dhcp=${info.dhcpServer ?: "null"};mtu=${info.mtu};ipv6=${info.ipv6.size};dns=${info.dnsServers.size}")
    check(info.dhcpServerSupported == (Build.VERSION.SDK_INT >= 30))
    val identity = "EMULATOR · Info o síti (LinkProperties)"
    instrumentation.runOnMainSync {
        activity.setContent {
            NetKitTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.normal)
                        .semantics { testTagsAsResourceId = true }, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        Text(identity, style = MaterialTheme.typography.labelSmall)
                        NetworkInfoCard(info, initiallyExpanded = true)
                    }
                }
            }
        }
    }
    instrumentation.waitForIdleSync()
    awaitNode(instrumentation) { it.text?.toString() == identity }
    awaitNode(instrumentation) { it.text?.toString() == "${wifi.address}/${wifi.prefix}" }
    marker("LAN_INFO:CARD:PASS")
    delay(1_000)
    screenshot("lan-network-info.png")

    // IPv6 ping of ::1 through the real tool ViewModel (confirmation like 127.0.0.1, then replies).
    val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    try {
        lateinit var model: LanViewModel
        instrumentation.runOnMainSync {
            model = ViewModelProvider(owner, ViewModelProvider.AndroidViewModelFactory(app))[LanViewModel::class.java]
        }
        withTimeout(8_000) { model.state.first { it.wifiAddress != null } }
        instrumentation.runOnMainSync {
            model.tool(LanTool.PING); model.pingFields(PingFields(count = "3", seconds = "0.3")); model.timeout("1000"); model.host("::1"); model.start()
        }
        val asked = withTimeout(8_000) { model.state.first { it.confirmation || it.error != null } }
        check(asked.confirmation && asked.confirmationReasons == setOf(TargetConfirmationReason.OUTSIDE_WIFI)) { "reasons ${asked.confirmationReasons} error ${asked.error}" }
        instrumentation.runOnMainSync { model.start(true) }
        val done = withTimeout(15_000) { model.state.first { !it.busy && it.runStatus != LanRunStatus.RUNNING && it.runStatus != LanRunStatus.IDLE } }
        check(done.runStatus == LanRunStatus.FINISHED && done.received == 3) { "ping ::1 status ${done.runStatus} received ${done.received} error ${done.error}" }
        marker("LAN_IPV6:PING_LOOPBACK_VM:PASS:rtt=${done.samples.filterNotNull().joinToString(";") { "%.2f".format(java.util.Locale.ROOT, it) }}")
        // A trace to IPv6 is refused with its own message, not a crash.
        instrumentation.runOnMainSync { model.tool(LanTool.TRACE); model.host("::1"); model.start() }
        val refused = withTimeout(8_000) { model.state.first { it.error != null || it.confirmation } }
        check(refused.error == cz.netkit.app.R.string.lan39_ipv6_trace_unsupported) { "trace error ${refused.error}" }
        marker("LAN_IPV6:TRACE_REFUSED:PASS")
    } finally { instrumentation.runOnMainSync { owner.viewModelStore.clear() } }

    // Own link-local over the Wi-Fi (needs the interface scope) and TCP to [::1].
    val route = ToolRoute.wifi(wifi)
    val ownLinkLocal = info.ipv6.map { it.substringBefore('/').substringBefore('%') }.firstOrNull { it.startsWith("fe80") }
    if (ownLinkLocal != null) {
        val reply = backend.pingWithOptions(route, ownLinkLocal, 1000, 16, false)
        check(reply.milliseconds != null) { "no reply from own link-local" }
        marker("LAN_IPV6:PING_OWN_LINK_LOCAL:PASS")
    } else marker("LAN_IPV6:PING_OWN_LINK_LOCAL:NOT_POSSIBLE:no-link-local")
    withContext(Dispatchers.IO) {
        ServerSocket().use { server ->
            server.bind(InetSocketAddress(InetAddress.getByName("::1"), 0))
            val open = backend.tcpProbe(route, "::1", server.localPort, 1000)
            check(open.status == cz.netkit.shared.lan.ProbeStatus.OPEN && open.result?.port == server.localPort) { "tcp ::1 ${open.status}" }
        }
    }
    marker("LAN_IPV6:TCP_LOOPBACK_OPEN:PASS")

    // AAAA: typed query through the Wi-Fi resolver (emulator forwards DNS to the host).
    val answers = try { backend.resolve(route, "localhost") } catch (error: Exception) { marker("LAN_IPV6:AAAA:error=${error.javaClass.simpleName}"); emptyList() }
    val v6 = answers.filterIsInstance<Inet6Address>()
    marker("LAN_IPV6:AAAA_LOCALHOST:" + if (v6.isNotEmpty()) "PASS:${v6.first().hostAddress}" else "NOT_POSSIBLE:answers=${answers.size}")
}

/** AC-004 emulator part: production UDP probe (socket bound to the Wi-Fi) against the host fixture via 10.0.2.2. */
suspend fun captureLanUdpEvidence(instrumentation: Instrumentation, marker: (String) -> Unit) {
    val app = instrumentation.targetContext.applicationContext as android.app.Application
    val backend = LanBackend(app)
    val wifi = withContext(Dispatchers.IO) { backend.wifi() } ?: error("Wi-Fi unavailable")
    val result = UdpServiceProbe.identify(backend, wifi, "10.0.2.2", LAN39_FIXTURE_COMMUNITY.encodeToByteArray(), dnsAllowed = true, ports = LAN39_FIXTURE_PORTS)
    marker("LAN_UDP:RESULT:snmp=${result.snmp.outcome};ntp=${result.ntp.outcome};dns=${result.dns.outcome}")
    check(result.snmp.outcome == UdpProbeOutcome.OK && result.snmp.sysName == "netkit-fixture") { "snmp ${result.snmp}" }
    marker("LAN_UDP:SNMP:PASS")
    check(result.ntp.outcome == UdpProbeOutcome.OK && result.ntp.reply?.stratum == 2 && result.ntp.reply?.reference == "192.0.2.1") { "ntp ${result.ntp}" }
    marker("LAN_UDP:NTP:PASS")
    check(result.dns.outcome == UdpProbeOutcome.OK && result.dns.reply?.version == "netkit-fixture") { "dns ${result.dns}" }
    marker("LAN_UDP:DNS_VERSION:PASS")
    val wrong = UdpServiceProbe.identify(backend, wifi, "10.0.2.2", "wrong".encodeToByteArray(), dnsAllowed = false, ports = LAN39_FIXTURE_PORTS)
    check(wrong.snmp.outcome == UdpProbeOutcome.NO_REPLY && wrong.dns.outcome == UdpProbeOutcome.SKIPPED) { "wrong ${wrong.snmp} ${wrong.dns}" }
    marker("LAN_UDP:WRONG_COMMUNITY_SILENT:PASS")
}

/** AC-005 emulator part: WolController + encrypted SecureOn store + real UDP sender to the host listener (108 B). */
suspend fun captureWolSecureOnEvidence(instrumentation: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    val scope = MainScope()
    try {
        val memory = object : WolDeviceStore {
            var data: List<WolDevice> = emptyList()
            override suspend fun load() = data
            override suspend fun save(devices: List<WolDevice>) { data = devices }
        }
        val secrets = AndroidWolSecureOnStore(app.createWolSecretStore())
        lateinit var controller: WolController
        instrumentation.runOnMainSync {
            controller = WolController(memory, AndroidNetworkInfoProvider(app), AndroidPacketSender(app), scope, { 1L }, { "secureon-e2e" },
                secureOn = secrets)
        }
        withTimeout(5_000) { controller.state.first { !it.loading } }
        withContext(Dispatchers.Main) {
            controller.add()
            controller.updateDraft(WolDeviceDraft(name = "SecureOn E2E", mac = "AA:BB:CC:DD:EE:FF", targetMode = TargetMode.CUSTOM,
                customTarget = "10.0.2.2", port = "9009", repeatCount = "1", secureOn = "11:22:33:44:55:66"))
            controller.save()
        }
        withTimeout(10_000) { controller.state.first { !it.saving && it.devices.isNotEmpty() } }
        check(controller.state.value.secureOnIds == setOf("secureon-e2e"))
        // The encrypted store holds it; the device list and both exports do not.
        check(secrets.load().getValue("secureon-e2e").password.size == 6)
        val exports = listOf(encodeWolExport(memory.data), encodeWolCsvExport(memory.data, { null }, "Default")).map { it.decodeToString() }
        check(exports.none { "112233445566" in it.replace(":", "").replace("-", "") || "\"secureOn\":" in it }) { "export carries the password" }
        check(memory.data.single().secureOnRequired) { "persistent protection flag" }
        marker("WOL_SECUREON:STORED_NOT_EXPORTED:PASS")
        withContext(Dispatchers.Main) { controller.wake("secureon-e2e") }
        val outcome = withTimeout(10_000) { controller.state.first { it.outcomes["secureon-e2e"] != null && it.sendingDeviceId == null } }
        check(outcome.outcomes.getValue("secureon-e2e").sent) { "send ${outcome.outcomes}" }
        marker("WOL_SECUREON:SENT_TO_HOST_LISTENER:PASS")
    } finally {
        scope.cancel()
    }
}

private suspend fun awaitNode(instrumentation: Instrumentation, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo =
    withTimeout(8_000) {
        var found = findNode(instrumentation, predicate)
        val started = SystemClock.elapsedRealtime()
        while (found == null) { delay(50); found = findNode(instrumentation, predicate); check(SystemClock.elapsedRealtime() - started < 8_000) }
        found
    }

private fun findNode(instrumentation: Instrumentation, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
    fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (index in 0 until node.childCount) node.getChild(index)?.let(::find)?.let { return it }
        return null
    }
    return instrumentation.uiAutomation.rootInActiveWindow?.let(::find)
}
