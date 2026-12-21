package cz.netkit.app.test

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.LocaleList
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.MainActivity
import cz.netkit.app.R
import cz.netkit.app.lan.LanDevicesViewModel
import cz.netkit.app.speed.SpeedShareDialog
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.wifi.live.WifiLiveViewModel
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.report.DIAGNOSTIC_REPORT_FORMAT
import cz.netkit.shared.report.DiagnosticReport
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.SpeedRecord
import java.io.File
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

private val SHARE_LOCATION = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/**
 * Zadání 47, AC-001 on the emulator (phase `share-results`), Czech then English:
 * 1) Přehled: a real long press copies the IPv4 (plain clip) and the BSSID (clip marked
 *    `EXTRA_IS_SENSITIVE`). 2) Diagnostický report: SSID/BSSID/public IP off by default, the
 *    shared `text/plain` equals what is saved through SAF, opting in adds the SSID, the JSON file
 *    parses. 3) Zařízení: discovery of the emulator's own virtual network, export dialog, CSV
 *    written through the SAF result path. 4) Rychlost: the share dialog of a synthetic, labelled
 *    record, SSID off by default. The share sheet and the document picker are replaced by an
 *    ActivityMonitor (the app code path up to `startActivity` and the ContentResolver write is real).
 */
suspend fun shareResultsEvidence(test: Instrumentation, app: M1TestApplication, screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val ui = SshEvidenceUi(test)
    val localeManager = app.getSystemService(android.app.LocaleManager::class.java)
    val beforeLocales = localeManager.applicationLocales
    var activity: Activity? = null
    val evidence = File(app.filesDir, "m1-evidence").apply { mkdirs() }
    val shared = mutableListOf<Intent>()
    var nextDocument: File? = null
    val monitor = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            when (intent.action) {
                Intent.ACTION_CHOOSER -> {
                    synchronized(shared) { shared += intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!! }
                    return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                }
                Intent.ACTION_CREATE_DOCUMENT -> {
                    val file = nextDocument ?: return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                    return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
                }
            }
            return null
        }
    }
    suspend fun settle() {
        delay(1_200)
        test.mainThreadPass()
        try { test.uiAutomation.waitForIdle(500, 5_000) } catch (_: java.util.concurrent.TimeoutException) { }
    }
    suspend fun scrollTo(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        for (direction in listOf(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            repeat(12) {
                ui.all().firstOrNull { predicate(it) && it.isVisibleToUser }?.let { return it }
                if (ui.all().firstOrNull { it.isScrollable }?.performAction(direction) != true) return@repeat
                delay(300)
            }
        }
        return ui.await { predicate(it) && it.isVisibleToUser }
    }
    suspend fun longPress(node: AccessibilityNodeInfo) {
        val bounds = Rect(); node.getBoundsInScreen(bounds)
        val down = SystemClock.uptimeMillis()
        fun inject(action: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { check(test.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        inject(MotionEvent.ACTION_DOWN)
        delay(900)
        inject(MotionEvent.ACTION_UP)
        delay(400)
    }
    /** Clipboard read on the main thread (the focused app may read it); polled, never throws there. */
    suspend fun clip(expected: String): Pair<String, Boolean>? = withTimeout(5_000) {
        var result: Pair<String, Boolean>? = null
        while (result?.first != expected) {
            test.runOnMainSync {
                result = try {
                    app.getSystemService(ClipboardManager::class.java).primaryClip?.let { clip ->
                        clip.getItemAt(0).text?.toString().orEmpty() to (clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
                    }
                } catch (_: RuntimeException) { null }
            }
            if (result?.first != expected) delay(200)
        }
        result
    }
    fun clearClip() = test.runOnMainSync { app.getSystemService(ClipboardManager::class.java).clearPrimaryClip() }
    suspend fun awaitShared(count: Int): Intent = withTimeout(8_000) {
        while (synchronized(shared) { shared.size } < count) delay(50)
        synchronized(shared) { shared[count - 1] }
    }
    suspend fun awaitFile(file: File): String = withTimeout(8_000) {
        while (!file.isFile || file.length() == 0L) delay(50)
        delay(200)
        file.readText()
    }
    fun recreate(action: () -> Unit) {
        val m = test.addMonitor(MainActivity::class.java.name, null, false)
        try {
            test.runOnMainSync(action)
            activity = test.waitForMonitorWithTimeout(m, 10_000) ?: error("No recreated activity")
        } finally { test.removeMonitor(m) }
    }

    var restoreLookup: () -> Unit = {}
    test.addMonitor(monitor)
    try {
        SHARE_LOCATION.forEach { test.uiAutomation.grantRuntimePermission(app.packageName, it) }
        test.runOnMainSync { localeManager.applicationLocales = LocaleList(Locale.forLanguageTag("cs")) }
        activity = test.startActivityNoIdle(Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        lateinit var live: WifiLiveViewModel
        test.runOnMainSync { live = ViewModelProvider(activity as MainActivity)[WifiLiveViewModel::class.java] }
        // No real public IP of the build host in screenshots or files: the lookup is switched off (isolated store).
        val lookupWas = withTimeout(10_000) { live.state.first { it.publicIp.settingLoaded } }.publicIp.enabled
        restoreLookup = { if (lookupWas) test.runOnMainSync { live.setPublicIpLookup(true) } }
        test.runOnMainSync { live.setPublicIpLookup(false) }
        withTimeout(10_000) { live.state.first { it.publicIp.settingLoaded && !it.publicIp.enabled && it.publicIp.info == null } }
        ui.clickTag("tab_signal")
        val link = withTimeout(20_000) { live.state.first { it.link?.ipv4Address != null && it.link?.bssid != null && it.link?.ssid != null } }.link!!
        val ssid = link.ssid!!
        val bssid = link.bssid!!.uppercase(Locale.ROOT)

        for (language in listOf("cs", "en")) {
            if (language == "en") recreate { localeManager.applicationLocales = LocaleList(Locale.forLanguageTag("en")) }
            val res = activity!!.resources

            // --- 1) Long press copies (IPv4 plain, BSSID sensitive) --------------------------------
            clearClip()
            longPress(scrollTo { it.viewIdResourceName == "overview_copy_ipv4" })
            check(clip(link.ipv4Address!!) == (link.ipv4Address!! to false)) { "IPv4 clip" }
            clearClip()
            longPress(scrollTo { it.viewIdResourceName == "overview_copy_bssid" })
            check(clip(bssid) == (bssid to true)) { "BSSID clip must be marked sensitive" }
            settle()
            screenshot("share-copy-$language.png")
            if (language == "cs") { marker("SHARE:COPY:IPV4:PASS"); marker("SHARE:COPY:BSSID_SENSITIVE:PASS") }
            marker("SHARE:COPY:$language:UI_VERIFIED")

            // --- 2) Diagnostic report -----------------------------------------------------------
            scrollTo { it.viewIdResourceName == "overview_menu" }
            ui.clickTag("overview_menu")
            ui.clickTag("overview_menu_report")
            ui.await { it.viewIdResourceName == "report_dialog" || it.viewIdResourceName == "report_preview" }
            val title = res.getString(R.string.report_label_title)
            ui.await { it.text?.toString()?.startsWith(title) == true }
            for (tag in listOf("report_include_ssid", "report_include_bssid", "report_include_public_ip")) {
                check(!ui.await { it.viewIdResourceName == tag }.isChecked) { "$tag must default to off" }
            }
            settle()
            screenshot("share-report-$language.png")
            val before = synchronized(shared) { shared.size }
            ui.clickTag("report_share")
            val sent = awaitShared(before + 1)
            val text = sent.getStringExtra(Intent.EXTRA_TEXT)!!
            check(sent.type == "text/plain" && text.startsWith(title)) { "share intent" }
            check(ssid !in text && bssid !in text && bssid.lowercase(Locale.ROOT) !in text) { "identifier in default report" }
            live.state.value.publicIp.info?.v4?.address?.let { check(it !in text) { "public IP in default report" } }
            check(res.getString(R.string.report_label_section_latency) in text) { "latency section" }
            if (language == "cs") {
                marker("SHARE:REPORT:DEFAULTS_OFF:PASS")
                marker("SHARE:REPORT:SHARE_INTENT:bytes=${text.encodeToByteArray().size}")
                // Save the same text through the SAF result path.
                val txt = File(evidence, "share-report.txt").apply { delete() }
                nextDocument = txt
                ui.clickTag("report_save")
                check(awaitFile(txt) == text) { "saved text differs from shared text" }
                ui.await { it.text?.toString() == res.getString(R.string.report_saved) }
                marker("SHARE:REPORT:SAF_TEXT:PASS")
                // JSON form.
                ui.clickTag("report_format_json")
                val json = File(evidence, "share-report.json").apply { delete() }
                nextDocument = json
                ui.clickTag("report_save")
                val report = Json.decodeFromString(DiagnosticReport.serializer(), awaitFile(json))
                check(report.format == DIAGNOSTIC_REPORT_FORMAT && report.wifi?.ssid == null && report.wifi?.bssid == null && report.publicIp == null)
                check(report.network.type == "wifi" && report.network.ipv4 == link.ipv4Address) { "JSON network" }
                marker("SHARE:REPORT:SAF_JSON:PASS:mtu=${report.network.mtu}:dhcp=${report.network.dhcpServer != null}:width=${report.wifi?.widthMhz}")
                // Opt-in: the SSID appears only after the switch.
                ui.clickTag("report_format_txt")
                ui.click(ui.await { it.viewIdResourceName == "report_include_ssid" })
                ui.clickTag("report_share")
                val withSsid = awaitShared(before + 2).getStringExtra(Intent.EXTRA_TEXT)!!
                check("SSID: $ssid" in withSsid) { "opt-in SSID missing" }
                marker("SHARE:REPORT:SSID_OPT_IN:PASS")
                nextDocument = null
            }
            ui.clickTag("report_close")
            marker("SHARE:REPORT:$language:UI_VERIFIED")

            // --- 3) Device list export ------------------------------------------------------------
            ui.clickTag("tab_lan")
            lateinit var devices: LanDevicesViewModel
            test.runOnMainSync { devices = ViewModelProvider(activity as MainActivity)[LanDevicesViewModel::class.java] }
            // A remembered consent starts an automatic scan on entry; export is enabled only after it ends.
            if (devices.state.value.devices.isEmpty() && !devices.state.value.scan.running) {
                delay(1_500)
                if (!devices.state.value.scan.running) ui.all().firstOrNull { it.viewIdResourceName == "devices_consent_allow" }?.let { ui.click(it) }
                    ?: ui.clickTag("devices_refresh")
            }
            withTimeout(90_000) { devices.state.first { s -> s.devices.isNotEmpty() && !s.scan.running } }
            ui.clickTag("devices_export")
            ui.await { it.viewIdResourceName == "devices_export_dialog" || it.viewIdResourceName == "devices_export_confirm" }
            ui.await { it.text?.toString() == res.getString(R.string.devices_export_warning) }
            settle()
            screenshot("share-devices-$language.png")
            val csv = File(evidence, "share-devices-$language.csv").apply { delete() }
            nextDocument = csv
            ui.clickTag("devices_export_format_csv")
            ui.clickTag("devices_export_confirm")
            val rows = awaitFile(csv).trimEnd().lines()
            check(rows.first().startsWith("address,name,nameSource") && rows.size == devices.state.value.devices.size + 1) { "CSV rows" }
            ui.await { it.viewIdResourceName == "devices_export_notice" }
            nextDocument = null
            if (language == "cs") marker("SHARE:DEVICES:CSV:SAF_FILE_VERIFIED:rows=${rows.size - 1}")
            marker("SHARE:DEVICES:$language:UI_VERIFIED")

            // --- 4) Speed result share (synthetic record, production dialog) ------------------------
            val record = SpeedRecord(timestampMs = 1_764_665_103_042, engine = SpeedEngine.IPERF3, serverName = "192.0.2.10:5201 (SYNTHETIC)",
                downloadMbps = 941.2, retransmits = 3, ssid = ssid, networkKind = NetKind.WIFI)
            test.runOnMainSync {
                (activity as MainActivity).setContent {
                    NetKitTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SpeedShareDialog(record) {} } }
                }
            }
            ui.await { it.viewIdResourceName == "speed_share_preview" }
            check(!ui.await { it.viewIdResourceName == "speed_share_include_ssid" }.isChecked) { "SSID must default to off" }
            settle()
            screenshot("share-speed-$language.png")
            val count = synchronized(shared) { shared.size }
            ui.clickTag("speed_share_confirm")
            val speedText = awaitShared(count + 1).getStringExtra(Intent.EXTRA_TEXT)!!
            check(speedText.startsWith(res.getString(R.string.report_label_speed_title)) && "941.2 Mb/s" in speedText && ssid !in speedText)
            if (language == "cs") marker("SHARE:SPEED:SHARE_INTENT:PASS")
            marker("SHARE:SPEED:$language:UI_VERIFIED")
            // Back to the production content for the next language.
            recreate { activity!!.recreate() }
            ui.clickTag("tab_signal")
        }
    } catch (failure: Throwable) {
        try { screenshot("share-results-failure.png") } catch (_: Throwable) { }
        throw failure
    } finally {
        test.removeMonitor(monitor)
        try { restoreLookup() } catch (_: Throwable) { }
        test.runOnMainSync { activity?.finish() }
        test.runOnMainSync { localeManager.applicationLocales = beforeLocales }
    }
}
