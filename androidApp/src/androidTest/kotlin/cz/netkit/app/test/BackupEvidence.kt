package cz.netkit.app.test

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.app.LocaleManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.MainActivity
import cz.netkit.app.R
import cz.netkit.app.backup.*
import cz.netkit.shared.backup.encryptedBackup
import cz.netkit.shared.backup.BackupSection
import cz.netkit.shared.ssh.SshAuthentication
import cz.netkit.shared.ssh.SshData
import cz.netkit.shared.ssh.SshKeyInfo
import cz.netkit.shared.ssh.SshProfile
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/** Exercise the real Settings screen and transfer ViewModel with a per-run file in place of
 * the system document picker. Positive process termination is covered by the physical checklist. */
internal suspend fun backupEvidence(test: Instrumentation, app: M1TestApplication,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val ui = SshEvidenceUi(test)
    val locales = app.getSystemService(LocaleManager::class.java)
    val previous = locales.applicationLocales
    var current: MainActivity? = null
    val file = app.filesDir.resolve("fixture-backup.json")
    val corrupt = app.filesDir.resolve("fixture-backup-corrupt.json")
    val stored = app.sshStore.read()
    // Revize 51, kolo 2: a key profile is exported, removed locally and must be previewed as keyless.
    val key = SshKeyInfo(UUID.randomUUID().toString(), "Lab key", "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIFixture lab")
    val keyed = SshProfile(UUID.randomUUID().toString(), "Lab key host", "192.0.2.30", username = "operator",
        authentication = SshAuthentication.KEY, keyRef = key.id)
    try {
        for (language in listOf("cs", "en")) {
            app.sshStore.update { SshData(profiles = listOf(keyed), keys = listOf(key)) }
            test.runOnMainSync { locales.applicationLocales = LocaleList.forLanguageTags(language) }
            val activity = test.startActivityNoIdle(Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            current = activity
            check(activity.resources.configuration.locales[0].language == language)
            ui.clickTag("overview_menu"); ui.clickTag("overview_menu_settings")
            // Zadání 74: the backup is a row of its own section below the histories.
            ui.await { it.viewIdResourceName == "settings_screen" }
            repeat(10) {
                if (ui.all().none { it.viewIdResourceName == "settings_backup" && it.isVisibleToUser }) {
                    ui.all().firstOrNull { it.isScrollable }?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    kotlinx.coroutines.delay(300)
                }
            }
            ui.clickTag("settings_backup")
            ui.await { it.viewIdResourceName == "backup_password" }
            screenshot("backup-export-$language.png")
            ui.clickText(activity.getString(R.string.backup_encrypt))
            ui.await { it.text?.toString() == activity.getString(R.string.backup_plain_warning) }
            screenshot("backup-warning-$language.png")
            ui.clickText(activity.getString(R.string.settings_cancel))

            lateinit var model: BackupViewModel
            val pass = UUID.randomUUID().toString()
            val ready = CompletableDeferred<Unit>()
            test.runOnMainSync {
                model = ViewModelProvider(activity)[BackupViewModel::class.java]
                model.prepare(pass.toCharArray()) { ready.complete(Unit) }
            }
            withTimeout(30_000) { ready.await() }
            val uri = Uri.fromFile(file)
            test.runOnMainSync { model.write(uri) }
            withTimeout(20_000) { model.state.first { it.message == R.string.backup_exported && !it.busy } }
            check(encryptedBackup(file.readBytes()))
            marker("BACKUP:ENCRYPTED:$language:PASS")
            // Build-host verification: a truncated envelope and a JSON nested beyond the json/ limit
            // end with the generic error, without a crash and without leaving the export screen.
            for (broken in listOf(file.readBytes().copyOf(file.length().toInt() / 2),
                ("[".repeat(200) + "]".repeat(200)).encodeToByteArray())) {
                corrupt.writeBytes(broken)
                test.runOnMainSync { model.read(Uri.fromFile(corrupt)) }
                withTimeout(20_000) { model.state.first { it.message == R.string.backup_failed && !it.busy } }
                check(!model.state.value.preview && !model.state.value.needsPassword)
            }
            ui.findText(activity.getString(R.string.backup_failed), scroll = true)
            screenshot("backup-corrupt-$language.png")
            marker("BACKUP:CORRUPT:$language:PASS")
            app.sshStore.update { SshData(keys = listOf(key)) }
            test.runOnMainSync { model.read(uri) }
            withTimeout(20_000) { model.state.first { it.needsPassword && !it.busy } }
            test.runOnMainSync { model.unlock(UUID.randomUUID().toString().toCharArray()) }
            withTimeout(30_000) { model.state.first { it.message == R.string.backup_wrong_password && !it.busy } }
            ui.findText(activity.getString(R.string.backup_wrong_password), scroll = true)
            screenshot("backup-password-error-$language.png")
            marker("BACKUP:AUTH_ERROR:$language:PASS")
            test.runOnMainSync { model.unlock(pass.toCharArray()) }
            withTimeout(30_000) { model.state.first { it.plan != null && !it.busy } }
            ui.await { it.viewIdResourceName == "backup_preview" }
            withTimeout(8_000) { model.state.first { keyed.name in it.plan?.keyless.orEmpty() } }
            ui.findText(activity.getString(R.string.backup_key_missing))
            screenshot("backup-preview-$language.png")
            marker("BACKUP:KEYLESS_NOTE:$language:PASS")
            ui.clickText(activity.getString(R.string.backup_ssh))
            withTimeout(8_000) { model.state.first { !it.busy && BackupSection.SSH !in it.selected && it.plan != null } }
            ui.clickText(activity.getString(R.string.backup_restore), scroll = true)
            // Plain AlertDialog: its own window does not inherit testTagsAsResourceId, so find it by text.
            ui.findText(activity.getString(R.string.backup_restart))
            screenshot("backup-confirm-$language.png")
            ui.clickText(activity.getString(R.string.settings_cancel))
            check(model.state.value.preview && BackupSection.KNOWN_HOSTS !in model.state.value.selected)
            marker("BACKUP:SELECT_CONFIRM_CANCEL:$language:PASS")
            val last = if (language == "cs") rotatedPicker(test, app, ui, activity, model, screenshot, marker) else activity
            current = last
            test.runOnMainSync { last.finish() }
            withTimeout(8000) { while (!last.isDestroyed) delay(50) }
            current = null
        }
    } finally {
        test.runOnMainSync { current?.finish(); locales.applicationLocales = previous }
        file.delete()
        corrupt.delete()
        app.sshStore.update { stored }
    }
}

/**
 * Revize 51, kolo 1: the display rotates while PBKDF2 runs. The document picker must start from the
 * recreated composition (state flag in the ViewModel), exactly once and without a crash. Cancelling the
 * picker writes nothing. Returns the resumed activity to finish.
 */
private suspend fun rotatedPicker(test: Instrumentation, app: M1TestApplication, ui: SshEvidenceUi, activity: MainActivity,
    model: BackupViewModel, screenshot: (String) -> Unit, marker: (String) -> Unit): MainActivity {
    fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(test.uiAutomation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }
    fun pickerShown() = ui.all().any { it.packageName?.contains("documentsui") == true }
    val resumed = AtomicReference<MainActivity?>(activity)
    val tracker = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) { if (activity is MainActivity) resumed.set(activity) }
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityCreated(activity: Activity, state: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }
    val rotation = shell("wm user-rotation")
    check(rotation == "free" || Regex("""lock [0-3]""").matches(rotation))
    test.runOnMainSync { model.reset() }
    val field = ui.await { it.viewIdResourceName == "backup_password" }
    check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, UUID.randomUUID().toString())
    }))
    app.registerActivityLifecycleCallbacks(tracker)
    try {
        ui.clickTag("backup_export")
        // Window-size changes are handled in place. Also exercise actual recreation during preparation.
        test.runOnMainSync { activity.recreate() }
        check(shell("wm user-rotation lock 1").isEmpty())
        withTimeout(30_000) { while (!pickerShown()) delay(200) }
        // The composition that started PBKDF2 is gone; the picker came from its successor.
        check(activity.isDestroyed)
        screenshot("backup-rotated-picker-cs.png")
        check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        ui.await { it.viewIdResourceName == "backup_password" && it.isVisibleToUser }
        delay(1000)
        check(!pickerShown() && !model.state.value.pickDocument && !model.state.value.busy)
        marker("BACKUP:ROTATED_PICKER:cs:PASS")
    } finally {
        try { shell("wm user-rotation $rotation") } finally { app.unregisterActivityLifecycleCallbacks(tracker) }
    }
    delay(1000) // Allow the restored window dimensions to settle.
    return checkNotNull(resumed.get())
}
