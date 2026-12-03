package cz.netkit.app.widget

import androidx.core.content.edit
import android.content.Context
import android.os.Build
import cz.netkit.app.BuildConfig
import cz.netkit.app.netstatus.NetStatusWidgetReceiver
import cz.netkit.app.wol.widget.WolWidgetReceiver
import androidx.glance.appwidget.GlanceAppWidgetManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide signal that a widget style changed: running Glance sessions re-read their style. */
object WidgetStyles {
    private val state = MutableStateFlow(0)
    val version: StateFlow<Int> = state.asStateFlow()
    fun changed() { state.value++ }
}

/**
 * Generated widget-picker previews (zadání 55, D33 §4; Glance 1.2 `providePreview` +
 * `GlanceAppWidgetManager.setWidgetPreviews`, Android 15 / API 35+). The system never asks for them, and the call
 * is rate limited (~2 per hour, developer.android.com "Generated previews", ověřeno 2026-12-02), so they are
 * published once per app version and language, off the main thread, and remembered only after success.
 * Launchers without generated previews (and API < 35) use `previewLayout` (API 31+) / `previewImage`.
 */
object WidgetPreviews {
    private const val FILE = "widget_previews"
    private const val KEY = "published"

    suspend fun publishIfNeeded(context: Context) {
        if (Build.VERSION.SDK_INT < 35) return
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val stamp = "${BuildConfig.VERSION_CODE}:${context.resources.configuration.locales[0].toLanguageTag()}"
        val manager = GlanceAppWidgetManager(context)
        // Each widget is remembered on its own: a rate-limited second call does not repeat the first one later.
        for ((key, receiver) in listOf("netstatus" to NetStatusWidgetReceiver::class, "wol" to WolWidgetReceiver::class,
                "cell" to cz.netkit.app.cellular.widget.CellWidgetReceiver::class,
                "publicip" to cz.netkit.app.publicip.widget.PublicIpWidgetReceiver::class,
            // Zadání 55 S4: action widgets.
            "wol_multi" to cz.netkit.app.wol.widget.WolMultiWidgetReceiver::class, "ssh" to cz.netkit.app.ssh.widget.SshWidgetReceiver::class,
            "speed" to cz.netkit.app.speed.widget.SpeedWidgetReceiver::class, "reach" to cz.netkit.app.lan.widget.ReachWidgetReceiver::class)) {
            if (prefs.getString("$KEY.$key", null) == stamp) continue
            val result = try { manager.setWidgetPreviews(receiver) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            // Rate limited, failed or no launcher support: the static previews stay; the next app start tries again.
            if (result != GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS) return
            prefs.edit { putString("$KEY.$key", stamp) }
        }
    }
}
