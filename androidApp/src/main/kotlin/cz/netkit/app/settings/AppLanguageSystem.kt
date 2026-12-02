package cz.netkit.app.settings

import android.app.LocaleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.glance.appwidget.updateAll
import cz.netkit.app.netstatus.NetStatusWidgets
import cz.netkit.app.ssh.SshSessionService
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.app.wol.widget.WolWidget
import cz.netkit.shared.settings.AppLanguage
import cz.netkit.shared.settings.appLanguageFromTags
import kotlinx.coroutines.launch

/**
 * Per-app language through the framework [LocaleManager] (Android 13+, zadání 46 §1), no AppCompat.
 * The system keeps the choice (also shown in Settings → Apps → NetKit → Language, from the
 * `LocaleConfig` AGP generates); setting it recreates the activity with the new configuration.
 * Below Android 13 the app follows the system language and the Settings screen only says so.
 */
internal object AppLanguageSystem {
    @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** The current choice, `null` below Android 13. */
    fun current(context: Context): AppLanguage? =
        if (supported) appLanguageFromTags(manager(context).applicationLocales.toLanguageTags()) else null

    /** Applies [language] ([AppLanguage.SYSTEM] = empty list = follow the system); main thread. */
    fun set(context: Context, language: AppLanguage) {
        if (!supported) return
        manager(context).applicationLocales = language.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
    }

    /** Opens the system per-app language page; false when no activity handles it. */
    fun openSystemSettings(context: Context): Boolean {
        if (!supported) return false
        return try {
            context.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun manager(context: Context): LocaleManager = context.getSystemService(LocaleManager::class.java)
}

/** The system also sends this when per-app language is changed outside NetKit, even with no activity open. */
class AppLocaleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_LOCALE_CHANGED) return
        val app = context.applicationContext as NetKitApplication
        SshSessionService.createChannel(app, onlyIfPresent = true)
        val pending = goAsync()
        app.appScope.launch {
            try {
                NetStatusWidgets.redraw(app)
                WolWidget().updateAll(app)
            } catch (_: IllegalStateException) {
                // A widget can disappear while Glance is enumerating or updating its instances.
            } finally { pending.finish() }
        }
    }
}
