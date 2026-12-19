package cz.netkit.app.test

import android.app.Activity
import android.app.Instrumentation
import android.app.NotificationManager
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.MainActivity
import cz.netkit.app.R
import cz.netkit.app.lan.LanDevicesViewModel
import cz.netkit.app.lan.LanPreferencesSerializer
import cz.netkit.app.lan.LanTool
import cz.netkit.app.lan.LanToolStore
import cz.netkit.app.lan.LanUiState
import cz.netkit.app.lan.keepsScreenOn
import cz.netkit.app.ssh.SshSessionService
import cz.netkit.app.settings.SettingsHost
import cz.netkit.app.settings.SettingsViewModel
import cz.netkit.app.speed.SpeedTestViewModel
import cz.netkit.app.ui.KeepScreenOn
import cz.netkit.app.ui.theme.DarkNetKitColors
import cz.netkit.app.ui.theme.LightNetKitColors
import cz.netkit.shared.lan.LanRunStatus
import cz.netkit.shared.lan.FavoriteTarget
import cz.netkit.shared.lan.ToolTargets
import cz.netkit.shared.lan.DiscoveryConsent
import cz.netkit.shared.settings.ThemeMode
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.SpeedRecord
import cz.netkit.shared.speed.SpeedStoreCodec
import cz.netkit.shared.speed.SpeedStoreData
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Zadání 46 on the real MainActivity, CS or EN app locale: predictive back (tab → Přehled, editors,
 * About/licences, leaving the app from Přehled), the Settings screen (theme with rendered background,
 * consent resets and history deletion against the real stores, online-query switch, update card,
 * About link, app language switched from the UI) and the KeepScreenOn helper under the production
 * SettingsHost (view flag and the window's KEEP_SCREEN_ON in WindowManager). Only synthetic data:
 * documentation addresses, a fake LAN consent key; the shared SharedPreferences and the app locale
 * are restored afterwards.
 */
suspend fun systemSettingsEvidence(test: Instrumentation, app: M1TestApplication, language: String,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    require(language in setOf("cs", "en"))
    // One small suspend method per stage: a single coroutine body with every step overflowed the
    // ART verifier (VerifyError on the spilled state-machine registers).
    val run = SystemSettingsRun(test, app, language, screenshot, marker)
    try {
        run.seed()
        run.predictiveBack()
        val main = run.settingsScreen()
        run.updatesAndAbout(main)
        val switched = run.languageFromUi()
        run.keepScreenOn(switched)
    } finally {
        run.restore()
    }
}

private class SystemSettingsRun(
    private val test: Instrumentation,
    private val app: M1TestApplication,
    private val language: String,
    private val screenshot: (String) -> Unit,
    private val marker: (String) -> Unit,
) {
    private val other = if (language == "cs") "en" else "cs"
    private val expected = localized(language)
    private val localeManager: LocaleManager = app.getSystemService(LocaleManager::class.java)
    private val beforeLocales: LocaleList = localeManager.applicationLocales
    private val lanPrefs = app.getSharedPreferences("lan-devices", Context.MODE_PRIVATE)
    private val overviewPrefs = app.getSharedPreferences("overview", Context.MODE_PRIVATE)
    private val lanBefore: Map<String, *> = lanPrefs.all.toMap()
    private val overviewBefore: Map<String, *> = overviewPrefs.all.toMap()
    private val speedFile = File(app.noBackupFilesDir, "speedtest.json")
    private val settingsFile = File(app.filesDir, "datastore/settings.json")
    private val ui = SshEvidenceUi(test)
    private val activities = mutableListOf<Activity>()

    private fun localized(tag: String): Context =
        app.createConfigurationContext(Configuration().apply { setLocales(LocaleList.forLanguageTags(tag)) })

    private fun start(): MainActivity = (test.startActivitySync(Intent(app, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity).also { activities += it }

    private suspend fun settle() {
        delay(800)
        test.waitForIdleSync()
        try { test.uiAutomation.waitForIdle(300, 5_000) } catch (_: java.util.concurrent.TimeoutException) { }
    }

    private suspend fun visible(tag: String) = ui.await { it.viewIdResourceName == tag && it.isVisibleToUser }

    private suspend fun gone(tag: String) =
        withTimeout(8_000) { while (ui.all().any { it.viewIdResourceName == tag && it.isVisibleToUser }) delay(100) }

    private suspend fun scrollTo(tag: String): AccessibilityNodeInfo {
        repeat(12) {
            val found = ui.all().firstOrNull { it.viewIdResourceName == tag && it.isVisibleToUser }
            if (found != null) return found
            ui.all().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            delay(300)
        }
        return visible(tag)
    }

    /** Like [scrollTo], but upwards: a row above the current viewport is not in the semantics tree. */
    private suspend fun scrollBackTo(tag: String): AccessibilityNodeInfo {
        repeat(12) {
            val found = ui.all().firstOrNull { it.viewIdResourceName == tag && it.isVisibleToUser }
            if (found != null) return found
            ui.all().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            delay(300)
        }
        return visible(tag)
    }

    private fun imeVisible(activity: Activity): Boolean {
        var shown = false
        test.runOnMainSync { shown = activity.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }
        return shown
    }

    /** System back as a key event; an open soft keyboard is closed first (that back belongs to the IME). */
    private suspend fun back(activity: Activity) {
        if (imeVisible(activity)) {
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            withTimeout(5_000) { while (imeVisible(activity)) delay(100) }
        }
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        delay(400)
    }

    private suspend fun overview(activity: Activity) {
        visible("signal_screen")
        check(ui.await { it.viewIdResourceName == "tab_signal" }.isSelected) { "Přehled tab selected" }
        check(!activity.isFinishing)
    }

    private fun pixel(name: String): Int {
        val image = test.uiAutomation.takeScreenshot() ?: error("screenshot $name")
        try {
            // Left gutter (16 dp) in the middle of the screen: the screen background, outside any card.
            return image.getPixel(8, image.height / 2)
        } finally { image.recycle() }
    }

    private fun near(color: Int, expected: Int) =
        listOf(16, 8, 0).all { shift -> abs((color shr shift and 0xFF) - (expected shr shift and 0xFF)) <= 6 }

    private fun speedData(): SpeedStoreData = SpeedStoreCodec.decode(speedFile.readText())

    private fun windowKeepsScreenOn(): Boolean {
        val dump = test.uiAutomation.executeShellCommand("dumpsys window windows").let { descriptor ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().decodeToString() }
        }
        // The section of NetKit's main window up to the next window entry.
        val start = dump.indexOf("cz.netkit.app/cz.netkit.app.MainActivity}:")
        check(start >= 0) { "main window not in dumpsys" }
        val end = dump.indexOf("Window #", start).let { if (it < 0) dump.length else it }
        return Regex("""\bfl=[^\n]*\bKEEP_SCREEN_ON\b""").containsMatchIn(dump.substring(start, end))
    }

    /** Synthetic history, NDT7 consent, iperf3 target and one fake LAN consent; app locale under test. */
    fun seed() {
        val now = System.currentTimeMillis()
        speedFile.parentFile?.mkdirs()
        speedFile.writeText(SpeedStoreCodec.encode(SpeedStoreData(ndt7ConsentMs = now - 60_000,
            records = listOf(SpeedRecord(now - 3_000, SpeedEngine.IPERF3, "192.0.2.10:5202", downloadMbps = 90.0),
                SpeedRecord(now - 2_000, SpeedEngine.LIBRESPEED, "Test LibreSpeed", downloadMbps = 100.0),
                SpeedRecord(now - 1_000, SpeedEngine.NDT7, "M-Lab NDT7", downloadMbps = 110.0)),
            iperfHost = "192.0.2.10", iperfPort = 5202)))
        check(lanPrefs.edit().putString("consent.netkit-test-46", "ALLOWED").commit())
        check(overviewPrefs.edit().putBoolean("public_ip.enabled", true).commit())
        test.runOnMainSync { localeManager.applicationLocales = LocaleList.forLanguageTags(language) }
    }

    suspend fun predictiveBack() {
        val first = start()
        check(first.resources.configuration.locales[0].language == language)
        marker("SYSTEM:LANGUAGE:$language")
        overview(first)
        ui.clickTag("tab_wol"); visible("wol_add")
        back(first); overview(first)
        ui.clickTag("tab_lan"); visible("lan_segment_tools")
        back(first); overview(first)
        marker("SYSTEM:BACK:TAB_TO_OVERVIEW:PASS")
        ui.clickTag("tab_lan"); ui.clickTag("lan_segment_tools")
        check(visible("tool_PING").containsNode { it.className?.toString() == "android.widget.Button" })
        ui.clickTag("tool_PING")
        val backButton = visible("tool_directory")
        check(backButton.containsNode { it.contentDescription?.toString() == expected.getString(R.string.visual_directory) })
        val backBounds = Rect().also(backButton::getBoundsInScreen)
        val title = ui.await { it.isHeading && it.text?.toString() == expected.getString(R.string.lan_ping) }
        check(backBounds.right <= Rect().also(title::getBoundsInScreen).left)
        val more = ui.await { it.contentDescription?.toString() == expected.getString(R.string.lan_more) }
        ui.click(more)
        ui.await { it.text?.toString() == expected.getString(R.string.lan_export_open) }
        check(ui.all().none { it.viewIdResourceName == "menu_settings" })
        ui.dismissMenu()
        ui.clickTag("header_settings"); visible("settings_screen")
        back(first); visible("tool_directory")
        scrollTo("ping_advanced")
        back(first); visible("tool_PING")
        back(first); overview(first)
        marker("SYSTEM:BACK:SETTINGS_TOOL_DIRECTORY:PASS")
        ui.clickTag("tab_wol"); ui.clickTag("wol_add"); visible("device_form")
        back(first); visible("wol_add")
        check(ui.await { it.viewIdResourceName == "tab_wol" }.isSelected) { "WoL form closes to the WoL list" }
        back(first); overview(first)
        marker("SYSTEM:BACK:WOL_EDITOR:PASS")
        ui.clickTag("tab_ssh"); ui.clickTag("ssh_add"); gone("ssh_add")
        back(first); visible("ssh_add")
        check(ui.await { it.viewIdResourceName == "tab_ssh" }.isSelected) { "Untouched editor closes directly to the SSH list" }
        ui.clickTag("ssh_add")
        val name = ui.await { it.isEditable && it.isVisibleToUser }
        check(name.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Lab")
        }))
        back(first); visible("ssh_confirm")
        ui.clickTag("ssh_confirm"); visible("ssh_add")
        back(first); overview(first)
        marker("SYSTEM:BACK:SSH_EDITOR:PASS")
        ui.clickTag("overview_menu"); ui.clickTag("overview_menu_about"); visible("about_screen")
        scrollTo("about_oss_licenses"); ui.clickTag("about_oss_licenses"); visible("oss_licenses_screen")
        back(first); visible("about_screen")
        back(first); overview(first)
        marker("SYSTEM:BACK:ABOUT_LICENSES:PASS")
        ui.clickTag("overview_menu"); ui.clickTag("overview_menu_settings"); visible("settings_screen")
        back(first); overview(first)
        marker("SYSTEM:BACK:SETTINGS:PASS")
        // On Přehled back belongs to the system: the app leaves the foreground (Android 12+: moved back, not finished).
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        withTimeout(8_000) { while (first.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) delay(100) }
        marker("SYSTEM:BACK:OVERVIEW_LEAVES_APP:PASS")
    }

    /** Settings on a fresh start: theme, keep-screen switch, consents, histories. Returns the activity. */
    suspend fun settingsScreen(): MainActivity {
        val main = start()
        val settings = ViewModelProvider(main)[SettingsViewModel::class.java]
        overview(main)
        ui.clickTag("overview_menu")
        ui.await { it.viewIdResourceName == "overview_menu_settings" && it.isVisibleToUser }
        settle(); screenshot("settings-menu.png")
        ui.clickTag("overview_menu_settings"); visible("settings_screen")
        ui.findText(expected.getString(R.string.settings_title))
        check(ui.await { it.viewIdResourceName == "settings_theme_system" }.isSelected)
        check(ui.await { it.viewIdResourceName == "settings_language_$language" }.isSelected) { "language segment shows $language" }
        check(ui.await { it.viewIdResourceName == "settings_language_open" }.isVisibleToUser)
        marker("SYSTEM:SETTINGS:OPENED:UI_VERIFIED")
        settle(); screenshot("settings-top.png")
        theme(settings)
        keepScreenSwitch(settings)
        consents()
        lanCancelledCaller(main)
        histories(main)
        targetHistory()
        return main
    }

    /** Theme: rendered background follows the choice, and the file keeps it. */
    private suspend fun theme(settings: SettingsViewModel) {
        ui.clickTag("settings_theme_dark")
        withTimeout(5_000) { while (settings.settings.value?.theme != ThemeMode.DARK) delay(50) }
        settle()
        check(near(pixel("dark"), DarkNetKitColors.background.toArgb())) { "dark background" }
        withTimeout(5_000) { while (!(settingsFile.isFile && settingsFile.readText().contains("\"DARK\""))) delay(100) }
        screenshot("settings-dark.png")
        marker("SYSTEM:THEME:DARK:PIXEL_AND_STORE_VERIFIED")
        ui.clickTag("settings_theme_light")
        withTimeout(5_000) { while (settings.settings.value?.theme != ThemeMode.LIGHT) delay(50) }
        settle()
        check(near(pixel("light"), LightNetKitColors.background.toArgb())) { "light background" }
        marker("SYSTEM:THEME:LIGHT:PIXEL_VERIFIED")
        ui.clickTag("settings_theme_system")
        withTimeout(5_000) { while (settings.settings.value?.theme != ThemeMode.SYSTEM) delay(50) }
        marker("SYSTEM:THEME:SYSTEM:RESTORED")
    }

    /** Keep the display on: the switch changes the stored setting. */
    private suspend fun keepScreenSwitch(settings: SettingsViewModel) {
        val keep = scrollTo("settings_keep_screen")
        check(keep.isChecked) { "keep screen on defaults to on" }
        ui.clickTag("settings_keep_screen")
        withTimeout(5_000) { while (settings.settings.value?.keepScreenOn != false) delay(50) }
        withTimeout(5_000) { while (!settingsFile.readText().contains("\"keepScreenOn\":false")) delay(100) }
        check(!scrollTo("settings_keep_screen").isChecked)
        ui.clickTag("settings_keep_screen")
        withTimeout(5_000) { while (settings.settings.value?.keepScreenOn != true) delay(50) }
        marker("SYSTEM:KEEP_SCREEN:SWITCH:STORE_VERIFIED")
    }

    /** Consents and online queries. */
    private suspend fun consents() {
        val online = scrollTo("settings_online")
        check(online.isChecked)
        ui.clickTag("settings_online")
        withTimeout(5_000) { while (overviewPrefs.getBoolean("public_ip.enabled", true)) delay(50) }
        check(!scrollTo("settings_online").isChecked)
        ui.clickTag("settings_online")
        withTimeout(5_000) { while (!overviewPrefs.getBoolean("public_ip.enabled", false)) delay(50) }
        marker("SYSTEM:ONLINE:TOGGLE:PREFS_VERIFIED")
        scrollTo("settings_ndt7_consent")
        ui.findText(expected.getString(R.string.settings_ndt7_acknowledged))
        settle(); screenshot("settings-privacy.png")
        // Since the target-history row (#51) the NDT7 row can push the LAN consent row above the viewport.
        scrollBackTo("settings_lan_consent")
        ui.clickTag("settings_lan_consent")
        visible("settings_confirm")
        ui.findText(expected.getString(R.string.settings_confirm_lan_title))
        settle(); screenshot("settings-confirm-lan.png")
        ui.clickTag("settings_confirm")
        visible("settings_lan_consent_result")
        withTimeout(5_000) { while (lanPrefs.all.keys.any { it.startsWith("consent.") }) delay(50) }
        marker("SYSTEM:RESET:LAN_CONSENT:PREFS_VERIFIED")
        scrollTo("settings_ndt7_consent")
        ui.clickTag("settings_ndt7_consent")
        visible("settings_ndt7_consent_result")
        withTimeout(5_000) { while (speedData().ndt7ConsentMs != null) delay(50) }
        ui.findText(expected.getString(R.string.settings_ndt7_pending))
        marker("SYSTEM:RESET:NDT7_CONSENT:STORE_VERIFIED")
    }

    /**
     * Revize kolo 1: the consent reset finishes in the ViewModel scope although its caller (Settings'
     * composition scope) is cancelled right away; the current network must not stay ALLOWED in memory.
     */
    private suspend fun lanCancelledCaller(main: MainActivity) {
        val devices = ViewModelProvider(main)[LanDevicesViewModel::class.java]
        withTimeout(10_000) { while (devices.state.value.let { it.loadingNetwork || it.network == null }) delay(100) }
        test.runOnMainSync { devices.allowAutoDiscovery() }
        withTimeout(5_000) { while (devices.state.value.consent != DiscoveryConsent.ALLOWED) delay(50) }
        cancelledCaller { devices.forgetAllConsents() }
        withTimeout(5_000) { while (devices.state.value.consent != DiscoveryConsent.UNKNOWN) delay(50) }
        withTimeout(5_000) { while (lanPrefs.all.keys.any { it.startsWith("consent.") }) delay(50) }
        marker("SYSTEM:CANCELLED_CALLER:LAN_CONSENT:STATE_AND_PREFS_VERIFIED")
    }

    /** Starts [action] on the main thread and cancels its caller before the store write can answer. */
    private fun cancelledCaller(action: suspend () -> Unit) {
        val caller = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var pending = false
        test.runOnMainSync {
            val job = caller.launch(start = CoroutineStart.UNDISPATCHED) { action() }
            pending = job.isActive
            job.cancel()
        }
        caller.cancel()
        check(pending) { "the action must still be waiting for its write when the caller is cancelled" }
    }

    /** Histories and the iperf3 target. */
    private suspend fun histories(main: MainActivity) {
        scrollTo("settings_speed_history")
        ui.findText(expected.resources.getQuantityString(R.plurals.settings_history_count, 2, 2))
        ui.findText("192.0.2.10:5202", scroll = true)
        settle(); screenshot("settings-data.png")
        ui.clickTag("settings_speed_history")
        visible("settings_confirm")
        settle(); screenshot("settings-confirm-delete.png")
        ui.clickTag("settings_confirm")
        withTimeout(5_000) { while (speedData().records.map { it.engine } != listOf(SpeedEngine.IPERF3)) delay(50) }
        marker("SYSTEM:DELETE:SPEED_HISTORY:STORE_VERIFIED")
        scrollTo("settings_iperf_history"); ui.clickTag("settings_iperf_history")
        visible("settings_confirm"); ui.clickTag("settings_confirm")
        withTimeout(5_000) { while (speedData().records.isNotEmpty()) delay(50) }
        marker("SYSTEM:DELETE:IPERF_HISTORY:STORE_VERIFIED")
        // Revize kolo 1: the row shows the stored server even when the iperf3 form is emptied.
        val speed = ViewModelProvider(main)[SpeedTestViewModel::class.java]
        test.runOnMainSync { speed.setIperfForm(speed.state.value.iperf.copy(host = "")) }
        withTimeout(5_000) { while (speed.state.value.iperf.host.isNotEmpty()) delay(50) }
        check(scrollTo("settings_iperf_target").isEnabled) { "Forget stays enabled for the stored server" }
        ui.findText("192.0.2.10:5202", scroll = true)
        check(speedData().iperfHost == "192.0.2.10")
        marker("SYSTEM:IPERF_TARGET:STORED_NOT_FORM:UI_VERIFIED")
        // Forget with a caller cancelled at once: store, saved target and form are still cleared.
        test.runOnMainSync { speed.setIperfForm(speed.state.value.iperf.copy(host = "192.0.2.10", port = "5202")) }
        cancelledCaller { speed.forgetIperfTarget() }
        withTimeout(5_000) { while (speedData().iperfHost.isNotEmpty() || speedData().iperfPort != 5201) delay(50) }
        withTimeout(5_000) { while (speed.state.value.let { it.savedIperfTarget != null || it.iperf.host.isNotEmpty() }) delay(50) }
        marker("SYSTEM:CANCELLED_CALLER:IPERF_TARGET:STATE_AND_STORE_VERIFIED")
        ui.findText(expected.getString(R.string.settings_iperf_target_none), scroll = true)
        check(!ui.await { it.viewIdResourceName == "settings_iperf_target" }.isEnabled) { "nothing stored to forget" }
        check(!ui.await { it.viewIdResourceName == "settings_speed_history" }.isEnabled) { "nothing left to delete" }
        settle(); screenshot("settings-data-cleared.png")
        marker("SYSTEM:FORGET:IPERF_TARGET:STORE_VERIFIED")
    }

    private suspend fun targetHistory() {
        val store = LanToolStore.get(app)
        val before = store.data.first().targets
        val seeded = ToolTargets(listOf("192.0.2.10", "192.0.2.11"), listOf(FavoriteTarget("192.0.2.10", "Lab")))
        try {
            store.updateData { it.copy(targets = seeded) }
            scrollTo("settings_tool_targets")
            ui.await { it.viewIdResourceName == "settings_tool_targets" && it.isEnabled }
            ui.clickTag("settings_tool_targets")
            visible("settings_confirm_cancel"); ui.clickTag("settings_confirm_cancel")
            gone("settings_confirm")
            check(store.data.first().targets == seeded)
            ui.clickTag("settings_tool_targets")
            visible("settings_confirm"); ui.clickTag("settings_confirm")
            withTimeout(5_000) { store.data.first { it.targets.recent.isEmpty() } }
            val saved = app.filesDir.resolve("datastore/lan-tools.json").inputStream().use {
                LanPreferencesSerializer.readFrom(it)
            }
            check(saved.targets == seeded.copy(recent = emptyList()))
            marker("SYSTEM:DELETE:TARGET_HISTORY:FAVORITES_PRESERVED")
        } finally { store.updateData { it.copy(targets = before) } }
    }

    /** Update check moved to Settings; About keeps a link back. */
    suspend fun updatesAndAbout(main: MainActivity) {
        scrollTo("about_check_now"); scrollTo("about_update_toggle")
        settle(); screenshot("settings-updates.png")
        marker("SYSTEM:UPDATES:IN_SETTINGS:UI_VERIFIED")
        back(main); overview(main)
        ui.clickTag("overview_menu"); ui.clickTag("overview_menu_about"); visible("about_screen")
        check(ui.all().none { it.viewIdResourceName == "about_check_now" }) { "About no longer has the check button" }
        ui.clickTag("about_open_settings"); visible("settings_screen")
        back(main); visible("about_screen")
        settle(); screenshot("about-settings-link.png")
        marker("SYSTEM:ABOUT:SETTINGS_LINK:UI_VERIFIED")
        back(main); overview(main)
    }

    /** App language from the UI: LocaleManager recreates the activity, the subscreen stays open. */
    suspend fun languageFromUi(): MainActivity {
        ui.clickTag("overview_menu"); ui.clickTag("overview_menu_settings"); visible("settings_screen")
        SshSessionService.createChannel(app)
        val recreated = test.addMonitor(MainActivity::class.java.name, null, false)
        ui.clickTag("settings_language_$other")
        val switched = test.waitForMonitorWithTimeout(recreated, 8_000) as? MainActivity ?: error("no recreated activity")
        test.removeMonitor(recreated)
        activities += switched
        check(switched.resources.configuration.locales[0].language == other)
        check(localeManager.applicationLocales.toLanguageTags().startsWith(other))
        ui.findText(localized(other).getString(R.string.settings_title))
        check(ui.await { it.viewIdResourceName == "settings_language_$other" }.isSelected)
        settle(); screenshot("settings-language-$other.png")
        val notifications = app.getSystemService(NotificationManager::class.java)
        val channelName = localized(other).getString(R.string.ssh_notification_channel)
        withTimeout(8_000) {
            while (notifications.getNotificationChannel(SshSessionService.CHANNEL_ID)?.name?.toString() != channelName) delay(100)
        }
        marker("SYSTEM:LANGUAGE:SSH_CHANNEL:VERIFIED")
        marker("SYSTEM:LANGUAGE:UI_SWITCH:PASS")
        return switched
    }

    /** KeepScreenOn under the production SettingsHost: view flag and the window's KEEP_SCREEN_ON. */
    suspend fun keepScreenOn(switched: MainActivity) {
        val tcpPing = mutableStateOf(LanUiState(tool = LanTool.TCP_PING))
        val second = mutableStateOf(false)
        val holder = arrayOfNulls<View>(1)
        val switchedSettings = ViewModelProvider(switched)[SettingsViewModel::class.java]
        test.runOnMainSync {
            switched.setContent {
                SettingsHost(switchedSettings, switched) {
                    val current = LocalView.current
                    SideEffect { holder[0] = current }
                    KeepScreenOn(tcpPing.value.keepsScreenOn)
                    KeepScreenOn(second.value)
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column { Text("SYNTHETIC UI · KeepScreenOn TCP ping=${tcpPing.value.runStatus} second=${second.value}") }
                    }
                }
            }
        }
        expectKeep(holder, false, "IDLE")
        test.runOnMainSync { tcpPing.value = tcpPing.value.copy(runStatus = LanRunStatus.RUNNING) }
        expectKeep(holder, true, "RUNNING")
        test.runOnMainSync { switchedSettings.setKeepScreenOn(false) }
        expectKeep(holder, false, "SETTING_OFF")
        test.runOnMainSync { switchedSettings.setKeepScreenOn(true) }
        expectKeep(holder, true, "SETTING_ON")
        test.runOnMainSync { second.value = true }
        test.runOnMainSync { tcpPing.value = tcpPing.value.copy(runStatus = LanRunStatus.FINISHED) }
        expectKeep(holder, true, "OVERLAP")
        test.runOnMainSync { second.value = false }
        expectKeep(holder, false, "RELEASED")
        marker("SYSTEM:KEEP_SCREEN:WINDOW_FLAG:VERIFIED")
    }

    private suspend fun expectKeep(holder: Array<View?>, on: Boolean, step: String) {
        withTimeout(5_000) { while (holder[0]?.keepScreenOn != on) delay(50) }
        withTimeout(8_000) { while (windowKeepsScreenOn() != on) delay(200) }
        marker("SYSTEM:KEEP_SCREEN:$step:${if (on) "ON" else "OFF"}")
    }

    /** Finish the test's activities and put back the app locale and the shared SharedPreferences. */
    fun restore() {
        test.runOnMainSync { activities.forEach { if (!it.isFinishing) it.finish() } }
        test.runOnMainSync { localeManager.applicationLocales = beforeLocales }
        restorePrefs(lanPrefs, lanBefore)
        restorePrefs(overviewPrefs, overviewBefore)
    }

    private fun restorePrefs(prefs: android.content.SharedPreferences, before: Map<String, *>) {
        prefs.edit().clear().apply {
            before.forEach { (key, value) -> when (value) {
                is Boolean -> putBoolean(key, value)
                is Int -> putInt(key, value)
                is Long -> putLong(key, value)
                is Float -> putFloat(key, value)
                is String -> putString(key, value)
            } }
        }.commit()
    }
}
