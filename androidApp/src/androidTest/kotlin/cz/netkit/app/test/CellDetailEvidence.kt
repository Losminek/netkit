package cz.netkit.app.test

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.LocaleList
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.MainActivity
import cz.netkit.app.R
import cz.netkit.app.cellular.CellDetailStatus
import cz.netkit.app.cellular.CellDetailViewModel
import cz.netkit.shared.cellular.CellTech
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

private val CELL_PERMISSIONS = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
    Manifest.permission.READ_PHONE_STATE)

/**
 * Zadání 53, AC-002 on the emulator: the production Overview with the real [CellDetailViewModel]
 * and the emulator modem's synthetic LTE or NR cell (`requestCellInfoUpdate`, no fake data).
 *
 * The runner revokes location and phone permissions before the phase (revoking inside would kill
 * this process). 1) Without them the expanded detail explains why, offers both requests and
 * requests nothing. 2) After the grant (a recreate = resume) the detail shows the serving LTE or NR
 * cell: snapshots in Czech and English. 3) Collapsing forgets the detail of the SIM.
 * Markers carry only band / channel / PCI of the synthetic cell, never its cell ID or TAC.
 */
suspend fun cellDetailEvidence(test: Instrumentation, app: M1TestApplication, screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val ui = SshEvidenceUi(test)
    val localeManager = app.getSystemService(android.app.LocaleManager::class.java)
    val beforeLocales = localeManager.applicationLocales
    var activity: Activity? = null
    suspend fun settle() {
        delay(1_500)
        test.mainThreadPass()
        test.uiAutomation.waitForIdle(500, 5_000)
    }
    /** Scrolling is animated: another page on top of a running one could skip the target unseen. */
    suspend fun awaitStill() {
        fun positions() = ui.all().filter { !it.viewIdResourceName.isNullOrEmpty() }
            .map { node -> node.viewIdResourceName to Rect().also(node::getBoundsInScreen) }
        delay(300)
        var last = positions()
        repeat(20) {
            delay(100)
            val now = positions()
            if (now == last) return
            last = now
        }
    }
    /** Up first (a restored list may sit below the target), then down, 12 pages each way. */
    suspend fun scrollTo(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        for (direction in listOf(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            repeat(12) {
                val nodes = ui.all()
                nodes.firstOrNull { predicate(it) && it.isVisibleToUser }?.let { return it }
                nodes.firstOrNull { it.isScrollable }?.performAction(direction)
                // Also when scrolling was refused: the expanded list may still be laying out.
                awaitStill()
            }
        }
        return ui.await { predicate(it) && it.isVisibleToUser }
    }
    fun recreate(action: () -> Unit) {
        val monitor = test.addMonitor(MainActivity::class.java.name, null, false)
        try {
            test.runOnMainSync(action)
            activity = test.waitForMonitorWithTimeout(monitor, 10_000) ?: error("No recreated activity")
        } finally { test.removeMonitor(monitor) }
    }
    try {
        check(CELL_PERMISSIONS.none { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
            "Runner must revoke location and phone permissions before the phase"
        }
        test.runOnMainSync { localeManager.applicationLocales = LocaleList(Locale.forLanguageTag("cs")) }
        activity = test.startActivityNoIdle(Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        lateinit var model: CellDetailViewModel
        test.runOnMainSync { model = ViewModelProvider(activity as MainActivity)[CellDetailViewModel::class.java] }
        ui.clickTag("tab_signal")

        // --- 1) Without permissions: explanation, both buttons, no request ---------------------------
        val toggle = scrollTo { it.viewIdResourceName?.startsWith("cell_detail_toggle_") == true }
        val subId = toggle.viewIdResourceName!!.removePrefix("cell_detail_toggle_").toInt()
        ui.click(toggle)
        scrollTo { it.viewIdResourceName == "cell_detail_permission" }
        scrollTo { it.text?.toString() == app.getString(R.string.cell_detail_permission_why) }
        ui.await { it.viewIdResourceName == "cell_detail_allow_location" }
        ui.await { it.viewIdResourceName == "cell_detail_allow_phone" }
        delay(CELL_REQUEST_GRACE_MS)
        check(model.state.value.bySim.isEmpty()) { "Cell info requested without permissions" }
        marker("CELL:DETAIL:NO_REQUEST_WITHOUT_PERMISSION:PASS")
        settle()
        screenshot("cell-detail-permission-cs.png")
        marker("CELL:DETAIL:PERMISSION:UI_VERIFIED")

        // --- 2) Granted (emulator only) → recreate = resume → synthetic LTE or NR cell -----------------------
        CELL_PERMISSIONS.forEach { test.uiAutomation.grantRuntimePermission(app.packageName, it) }
        recreate { activity!!.recreate() }
        check(ViewModelProvider(activity as MainActivity)[CellDetailViewModel::class.java] === model)
        val entry = withTimeout(20_000) {
            model.state.first { state -> state.bySim[subId]?.status == CellDetailStatus.READY && state.bySim[subId]?.detail != null }
        }.bySim.getValue(subId)
        val detail = checkNotNull(entry.detail)
        val serving = detail.serving.firstOrNull { it.primary }
            ?: error("Emulator returned no primary cell")
        val cellIdLabel = when (serving.tech) {
            CellTech.LTE -> R.string.cell_detail_eci
            CellTech.NR -> R.string.cell_detail_nci
        }
        val channel = if (serving.tech == CellTech.LTE) "earfcn" else "nrarfcn"
        marker("CELL:DETAIL:${serving.tech}:band=${serving.band?.number}:$channel=${serving.arfcn}:pci=${serving.pci}:neighbors=${detail.neighbors.size}")
        for (language in listOf("cs", "en")) {
            if (language == "en") recreate { localeManager.applicationLocales = LocaleList(Locale.forLanguageTag("en")) }
            val res = activity!!.resources
            scrollTo { it.viewIdResourceName == "cell_detail_serving_0" }
            scrollTo { it.text?.toString() == res.getString(R.string.cell_detail_title) }
            scrollTo { it.text?.toString() == res.getString(cellIdLabel) }
            check(ui.all().none { it.viewIdResourceName == "cell_detail_permission" })
            settle()
            screenshot("cell-detail-$language.png")
            marker("CELL:DETAIL:${serving.tech}:$language:UI_VERIFIED")
        }

        // --- 3) Collapse → the detail of the SIM is forgotten ---------------------------------------
        ui.click(scrollTo { it.viewIdResourceName == "cell_detail_toggle_$subId" })
        withTimeout(5_000) { model.state.first { subId !in it.bySim } }
        marker("CELL:DETAIL:FORGET_ON_COLLAPSE:PASS")
    } finally {
        test.runOnMainSync { activity?.finish() }
        test.runOnMainSync { localeManager.applicationLocales = beforeLocales }
    }
}

/** Long enough for a request to have reached the ViewModel state if one had been made. */
private const val CELL_REQUEST_GRACE_MS = 1_500L
