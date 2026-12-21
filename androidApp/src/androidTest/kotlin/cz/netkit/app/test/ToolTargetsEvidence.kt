package cz.netkit.app.test

import android.app.Activity
import android.app.Instrumentation
import android.app.LocaleManager
import android.content.Intent
import android.os.Bundle
import android.os.LocaleList
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.MainActivity
import cz.netkit.app.R
import cz.netkit.app.lan.LanTool
import cz.netkit.app.lan.LanToolStore
import cz.netkit.app.lan.LanViewModel
import cz.netkit.shared.lan.FavoriteChange
import cz.netkit.shared.lan.LanRunStatus
import cz.netkit.shared.lan.TargetConfirmationReason
import cz.netkit.shared.lan.ToolTargets
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Synthetic Cisco `show mac address-table` with RFC 7042 documentation MACs plus one LAA and one multicast. */
private val MAC_TABLE_SAMPLE = """
    |Vlan    Mac Address       Type        Ports
    |----    -----------       --------    -----
    |  10    0000.5e00.5301    DYNAMIC     Gi1/0/1
    |  10    0200.5e00.5302    DYNAMIC     Gi1/0/2
    |  20    0000.5e00.5301    DYNAMIC     Po1
    | All    0100.5e00.0001    STATIC      CPU
""".trimMargin()

private fun seedTargets(): ToolTargets {
    val recent = ToolTargets().remember("192.0.2.20").remember("https://example.com/").remember("example.com")
    return (recent.star("198.51.100.1", "Lab switch") as FavoriteChange.Updated).targets
}

/**
 * Zadání 48 on the emulator, production MainActivity and [LanViewModel] in Czech and English:
 * 1) shared history and favourites at the target field (filtered per tool, choose, star with a
 * label, clear history keeps favourites); 2) TCP ping to a loopback listener in this process
 * (statistics, one connection at a time, RST counted as loss, target remembered on start);
 * 3) MAC → vendor over a synthetic MAC table with the bundled IEEE OUI list.
 * The tool DataStore is restored afterwards.
 */
suspend fun toolTargetsEvidence(test: Instrumentation, app: M1TestApplication, screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val ui = SshEvidenceUi(test)
    val localeManager = app.getSystemService(LocaleManager::class.java)
    val beforeLocales = localeManager.applicationLocales
    val store = LanToolStore.get(app)
    val beforeTargets = store.data.first().targets
    var activity: Activity? = null
    // Loopback listener: counts connections that are open at the same time.
    val server = withContext(Dispatchers.IO) { ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")) }
    val open = AtomicInteger(); val maximum = AtomicInteger(); val accepted = AtomicInteger()
    val acceptor = thread(name = "tools48-tcp-ping", isDaemon = true) {
        while (!server.isClosed) {
            val socket = try { server.accept() } catch (_: java.io.IOException) { break }
            accepted.incrementAndGet()
            maximum.accumulateAndGet(open.incrementAndGet()) { a, b -> maxOf(a, b) }
            thread(isDaemon = true) { try { socket.use { it.getInputStream().read() } } catch (_: java.io.IOException) { } finally { open.decrementAndGet() } }
        }
    }
    val closedPort = withContext(Dispatchers.IO) { ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort } }

    suspend fun settle() { delay(1_000); test.mainThreadPass(); test.uiAutomation.waitForIdle(300, 5_000) }
    suspend fun setText(tag: String, value: String) {
        val field = ui.await { it.viewIdResourceName == tag && it.isEditable }
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }))
    }
    suspend fun scrollTo(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        repeat(10) {
            ui.all().firstOrNull { predicate(it) && it.isVisibleToUser }?.let { return it }
            ui.all().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            delay(300)
        }
        return ui.await { predicate(it) && it.isVisibleToUser }
    }
    suspend fun closeMenu() { test.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); delay(400) }
    suspend fun runToEnd(model: LanViewModel) {
        // busy is true while the target resolves, then the confirmation (loopback is outside the Wi-Fi) or the end.
        val terminal = setOf(LanRunStatus.FINISHED, LanRunStatus.FAILED, LanRunStatus.CANCELLED)
        val asked = withTimeout(10_000) { model.state.first { it.confirmation || it.error != null || (!it.busy && it.runStatus in terminal) } }
        check(asked.error == null) { "error ${asked.error}" }
        if (asked.confirmation) {
            check(TargetConfirmationReason.OUTSIDE_WIFI in asked.confirmationReasons) { "reasons ${asked.confirmationReasons}" }
            test.runOnMainSync { model.start(true) }
        }
        withTimeout(20_000) { model.state.first { !it.busy && !it.confirmation && it.runStatus != LanRunStatus.RUNNING && it.runStatus != LanRunStatus.IDLE } }
    }

    try {
        for (language in listOf("cs", "en")) {
            store.updateData { it.copy(targets = seedTargets()) }
            test.runOnMainSync { localeManager.applicationLocales = LocaleList(Locale.forLanguageTag(language)) }
            activity = test.startActivityNoIdle(Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            val res = activity!!.resources
            check(res.configuration.locales[0].language == language)
            lateinit var model: LanViewModel
            test.runOnMainSync { model = ViewModelProvider(activity as MainActivity)[LanViewModel::class.java] }
            ui.clickTag("tab_lan")
            ui.clickTag("lan_segment_tools")
            test.runOnMainSync { model.tool(LanTool.PING); model.host("") }
            withTimeout(5_000) { model.state.first { it.targets == seedTargets() } }

            // --- 1) History and favourites ---------------------------------------------------------
            ui.clickTag("target_history")
            ui.await { it.text?.toString() == "Lab switch" }
            ui.await { it.text?.toString() == "example.com" }
            ui.await { it.text?.toString() == res.getString(R.string.tools48_clear_history) }
            check(ui.all().none { it.text?.toString() == "https://example.com/" }) { "URL offered to ping" }
            settle()
            screenshot("tools-targets-menu-$language.png")
            marker("TARGETS:MENU_FILTERED:$language:UI_VERIFIED")
            ui.click(ui.await { it.text?.toString() == "example.com" })
            withTimeout(5_000) { model.state.first { it.host == "example.com" } }
            marker("TARGETS:CHOOSE:$language:PASS")

            // The same list in Web/TLS offers only the URL.
            test.runOnMainSync { model.tool(LanTool.WEB) }
            ui.clickTag("target_history")
            ui.await { it.text?.toString() == "https://example.com/" }
            check(ui.all().none { it.text?.toString() == "example.com" || it.text?.toString() == "192.0.2.20" }) { "host offered to Web/TLS" }
            closeMenu()
            marker("TARGETS:WEB_URL_ONLY:$language:PASS")

            // Star the current target with a label.
            test.runOnMainSync { model.tool(LanTool.PING); model.host("198.51.100.7") }
            ui.clickTag("target_history")
            ui.clickTag("target_star")
            setText("target_favorite_label", "Core $language")
            ui.await { it.text?.toString() == "Core $language" }
            settle()
            screenshot("tools-targets-star-$language.png")
            ui.clickTag("target_favorite_save")
            withTimeout(5_000) { model.state.first { state -> state.targets.favorites.any { it.value == "198.51.100.7" && it.label == "Core $language" } } }
            marker("TARGETS:STAR_LABEL:$language:PASS")

            // Clear history: recent entries go, both favourites stay.
            ui.clickTag("target_history")
            ui.clickTag("target_clear_history")
            withTimeout(5_000) { model.state.first { it.targets.recent.isEmpty() } }
            check(model.state.value.targets.favorites.map { it.value } == listOf("198.51.100.1", "198.51.100.7"))
            marker("TARGETS:CLEAR_KEEPS_FAVORITES:$language:PASS")

            // --- 2) TCP ping to the loopback listener ------------------------------------------------
            val before = accepted.get()
            test.runOnMainSync {
                model.tool(LanTool.TCP_PING); model.host("127.0.0.1"); model.tcpPort(server.localPort.toString())
                model.tcpCount("4"); model.timeout("1000"); model.start()
            }
            val done = run { runToEnd(model); model.state.value }
            check(done.runStatus == LanRunStatus.FINISHED && done.sent == 4 && done.received == 4) {
                "tcp ping ${done.runStatus} sent ${done.sent} received ${done.received} error ${done.error}"
            }
            check(accepted.get() - before == 4) { "accepted ${accepted.get() - before}" }
            check(done.results.all { it.method == "TCP" && it.port == server.localPort })
            marker("TCP_PING:LOOPBACK:$language:sent=${done.sent};received=${done.received};rtt=" +
                done.samples.filterNotNull().joinToString("/") { "%.2f".format(Locale.ROOT, it) })
            check(done.targets.recent.firstOrNull() == "127.0.0.1" || model.state.value.targets.recent.firstOrNull() == "127.0.0.1")
            marker("TARGETS:REMEMBERED_ON_START:$language:PASS")
            scrollTo { it.text?.toString() == res.getString(R.string.lan_ping_statistics) }
            settle()
            screenshot("tools-tcp-ping-$language.png")
            marker("TCP_PING:$language:UI_VERIFIED")

            if (language == "cs") {
                // RST from a closed port is a lost sample, not a reply.
                test.runOnMainSync { model.tcpPort(closedPort.toString()); model.tcpCount("2"); model.start() }
                val refused = run { runToEnd(model); model.state.value }
                check(refused.sent == 2 && refused.received == 0 && refused.results.all { it.detail == "REFUSED" && it.milliseconds == null }) {
                    "refused ${refused.sent}/${refused.received} ${refused.results.map { it.detail }}"
                }
                marker("TCP_PING:REFUSED_IS_LOSS:PASS")
            }

            // --- 3) MAC → vendor ---------------------------------------------------------------------
            test.runOnMainSync { model.tool(LanTool.MAC_VENDOR); model.macInput(MAC_TABLE_SAMPLE) }
            ui.clickTag("mac_lookup")
            val macs = withTimeout(10_000) { model.state.first { !it.busy && it.macRows.isNotEmpty() } }
            val byMac = macs.macRows.associateBy { it.mac.text }
            check(byMac.keys.toList() == listOf("00:00:5E:00:53:01", "02:00:5E:00:53:02", "01:00:5E:00:00:01")) { "macs ${byMac.keys}" }
            check(byMac.getValue("00:00:5E:00:53:01").vendor == "ICANN, IANA Department" && byMac.getValue("00:00:5E:00:53:01").mac.occurrences == 2)
            check(byMac.getValue("02:00:5E:00:53:02").let { it.vendor == null && it.mac.locallyAdministered })
            check(byMac.getValue("01:00:5E:00:00:01").let { it.vendor == null && it.mac.multicast })
            check(macs.results.size == 3 && !macs.ouiMissing)
            if (language == "cs") marker("MAC_VENDOR:TABLE:PASS")
            scrollTo { it.viewIdResourceName == "mac_row_02:00:5E:00:53:02" }
            ui.await { it.text?.toString() == res.getString(R.string.tools48_mac_no_vendor_local) }
            settle()
            screenshot("tools-mac-$language.png")
            marker("MAC_VENDOR:$language:UI_VERIFIED")
            // Revize kolo 1: a failed export of the MAC table is visible in this panel (not only in the sheet).
            test.runOnMainSync { model.exportFailed() }
            repeat(6) { ui.all().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD); delay(200) }
            scrollTo { it.text?.toString() == res.getString(R.string.lan_export_failed) }
            check(macs.macRows.isNotEmpty() && model.state.value.macRows == macs.macRows) { "rows lost on export error" }
            marker("MAC_VENDOR:EXPORT_ERROR_VISIBLE:$language:PASS")
            test.runOnMainSync { activity?.finish() }
            activity = null
        }
    } finally {
        test.runOnMainSync { activity?.finish() }
        withContext(Dispatchers.IO) { server.close() }
        acceptor.join(2_000)
        check(maximum.get() <= 1) { "concurrent TCP ping connections ${maximum.get()}" }
        store.updateData { it.copy(targets = beforeTargets) }
        test.runOnMainSync { localeManager.applicationLocales = beforeLocales }
    }
    marker("TCP_PING:ONE_CONNECTION_AT_A_TIME:PASS:max=${maximum.get()}")
}
