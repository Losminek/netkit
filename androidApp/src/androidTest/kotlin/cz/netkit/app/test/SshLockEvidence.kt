package cz.netkit.app.test

import android.accessibilityservice.AccessibilityService
import android.app.Instrumentation
import android.app.LocaleManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.LocaleList
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.MainActivity
import cz.netkit.app.R
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.app.ssh.SshViewModel
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.ssh.*
import java.io.File
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/** Real shortcut, UI and protected entry points. System authentication is a separate device check. */
internal suspend fun sshLockEvidence(test: Instrumentation, app: M1TestApplication,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val ui = SshEvidenceUi(test)
    val locale = app.getSystemService(LocaleManager::class.java)
    val sortPrefs = app.getSharedPreferences("ssh_list", 0)
    val previousSort = sortPrefs.getString("sort", null)
    val previousLocale = locale.applicationLocales
    val prefs = app.getSharedPreferences("ssh_access", 0)
    val previousEnabled = prefs.getBoolean("enabled", false)
    val previousMinutes = prefs.getInt("minutes", 5)
    val stored = app.sshStore.read()
    val ssh = SshProfile("one", "Lab SSH", "192.0.2.1", username = "operator", group = "Rack", authentication = SshAuthentication.KEY)
    val telnet = ConsoleProfile("two", "Lab Telnet", ConsoleKind.TELNET, "192.0.2.2", group = "Rack")
    val serial = ConsoleProfile("three", "Lab USB", ConsoleKind.SERIAL, group = "Cabinet")
    var current: MainActivity? = null
    try {
        app.sshStore.update { SshData(profiles = listOf(ssh), consoles = listOf(telnet, serial), recentProfiles = listOf(telnet.listKey)) }
        check(prefs.edit().putBoolean("enabled", true).putInt("minutes", 0).commit())
        for (language in listOf("cs", "en")) {
            test.runOnMainSync { locale.applicationLocales = LocaleList(Locale.forLanguageTag(language)) }
            val activity = test.startActivityNoIdle(AppShortcuts.openIntent(app, AppTarget.SshProfile(ssh.id))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            current = activity
            check(activity.resources.configuration.locales[0].language == language)
            lateinit var model: SshViewModel
            test.runOnMainSync { model = ViewModelProvider(activity)[SshViewModel::class.java] }
            model.state.first { it.loaded }
            ui.await { it.viewIdResourceName == "ssh_unlock" }
            check(ui.all().none { it.text?.contains(ssh.host) == true || it.viewIdResourceName == "ssh_add" })
            screenshot("ssh-locked-$language.png")
            marker("SSH_LOCK:SHORTCUT:$language:PASS")

            // API 35 evidence AVD must already have a screen lock. Exercise the real system
            // prompt and Back without reading, changing or entering the emulator credential.
            ui.clickTag("ssh_unlock")
            // The SystemUI prompt is an overlay window: rootInActiveWindow keeps returning the app,
            // so look for it among the interactive windows (FLAG_RETRIEVE_INTERACTIVE_WINDOWS is set).
            fun systemPrompt() = test.uiAutomation.windows.any { window ->
                val root = window.root
                window.title?.toString() == "BiometricPrompt" || root?.packageName?.toString() == "com.android.settings" ||
                    root?.findAccessibilityNodeInfosByViewId("com.android.systemui:id/lockPassword")?.isNotEmpty() == true
            }
            withTimeout(8_000) { while (!systemPrompt()) delay(100) }
            // On API 35 the PIN view of the prompt may consume the first Back; repeat until it closes.
            withTimeout(8_000) {
                while (systemPrompt()) { check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)); delay(1_000) }
            }
            ui.await { it.viewIdResourceName == "ssh_unlock" }
            check(ui.all().none { it.viewIdResourceName == "ssh_confirm" })
            marker("SSH_LOCK:SYSTEM_CANCEL:$language:PASS")

            // No callbacks are granted. A denied operation must not even prepare the SAF destination.
            var requests = 0
            val out = File(app.cacheDir, "lock-evidence-$language.json")
            check(!out.exists())
            test.runOnMainSync {
                model.access.prompt = { requests++ }
                model.connect(ssh)
                model.connectConsole(telnet, null, warningAccepted = false, remember = false)
                model.connectConsole(serial, null, warningAccepted = false, remember = false)
                model.openSftp("absent")
                model.prepareExport { error("Opened SAF while locked") }
                model.export(Uri.fromFile(out))
            }
            check(requests == 6 && !out.exists() && model.state.value.sessions.isEmpty() && model.sftp.value == null)
            check(model.state.value.keySelectionRequired == null)
            marker("SSH_LOCK:DENIED:$language:PASS")

            // Inject only the result in this instrumentation activity. Keep device credentials untouched.
            test.runOnMainSync { model.access.prompt = { success -> success() } }
            ui.clickTag("ssh_unlock")
            ui.await { it.text?.contains(ssh.endpoint) == true }
            check(model.state.value.sessions.isEmpty())
            ui.clickText(activity.getString(R.string.ssh_cancel))
            suspend fun search(term: String) {
                val field = ui.await { it.viewIdResourceName == "ssh_search" && it.isEditable }
                check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, term)
                }))
            }
            for ((term, name) in listOf("cabinet" to serial.name, telnet.host to telnet.name, ssh.username to ssh.name)) {
                search(term)
                withTimeout(5_000) {
                    val names = listOf(serial.name, telnet.name, ssh.name)
                    while (ui.all().mapNotNull { it.text?.toString() }.filter { it in names }.toSet() != setOf(name)) delay(100)
                }
            }
            ui.await { it.text?.toString() == "Rack" }
            screenshot("ssh-groups-$language.png")
            marker("SSH_LOCK:DIRECTORY:$language:PASS")
            search("Rack")
            for ((order, title, first) in listOf(
                Triple(ProfileSort.ALPHABETICAL, R.string.ssh_sort_alpha, ssh.name),
                Triple(ProfileSort.RECENT, R.string.ssh_sort_recent, telnet.name),
                Triple(ProfileSort.MANUAL, R.string.ssh_sort_manual, telnet.name))) {
                ui.clickTag("ssh_sort")
                ui.clickText(activity.getString(title))
                ui.await { it.text?.toString() == first && it.isVisibleToUser }
                check(sortPrefs.getString("sort", null) == order.name)
                val names = ui.all().filter { it.isVisibleToUser && it.text?.toString() in listOf(ssh.name, telnet.name) }
                check(names.first().text.toString() == first)
                if (order == ProfileSort.RECENT) screenshot("ssh-sort-$language.png")
            }
            marker("SSH_LOCK:SORT:$language:PASS")
            test.runOnMainSync { activity.finish() }
            withTimeout(5_000) { while (!activity.isDestroyed) delay(50) }
            current = null
        }
    } finally {
        test.runOnMainSync { current?.finish(); locale.applicationLocales = previousLocale }
        check(prefs.edit().putBoolean("enabled", previousEnabled).putInt("minutes", previousMinutes).commit())
        check(sortPrefs.edit().putString("sort", previousSort).commit())
        app.sshStore.update { stored }
    }
}
