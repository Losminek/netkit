package cz.netkit.app.test

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import cz.netkit.app.R
import cz.netkit.app.cellular.widget.CellWidgetReceiver
import cz.netkit.app.publicip.widget.PublicIpWidgetReceiver
import cz.netkit.app.settings.SettingsStore
import cz.netkit.app.widget.NetWidgetConfigActivity
import cz.netkit.shared.settings.AppColorScheme
import cz.netkit.shared.settings.ThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/** Open the actual launcher configuration activity with a bound test ID and settings in the M1 store. */
internal suspend fun oceanWidgetConfigEvidence(test: Instrumentation, app: M1TestApplication, screenshot: (String) -> Unit) {
    val settings = SettingsStore.get(app)
    val before = settings.data.first()
    val host = AppWidgetHost(app, 56)
    val manager = AppWidgetManager.getInstance(app)
    val ui = SshEvidenceUi(test)
    try {
        settings.updateData { it.copy(colorScheme = AppColorScheme.OCEAN, theme = ThemeMode.LIGHT) }
        for ((provider, title, name) in listOf(
            Triple(CellWidgetReceiver::class.java, R.string.cellwidget_config_title, "cell"),
            Triple(PublicIpWidgetReceiver::class.java, R.string.ipwidget_config_title, "ip"),
        )) {
            val id = host.allocateAppWidgetId()
            var activity: Activity? = null
            try {
                test.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.BIND_APPWIDGET)
                try {
                    check(manager.bindAppWidgetIdIfAllowed(id, ComponentName(app, provider)))
                } finally {
                    test.uiAutomation.dropShellPermissionIdentity()
                }
                activity = test.startActivityNoIdle(Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                    .setClass(app, NetWidgetConfigActivity::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val configActivity = activity
                ui.await { it.isVisibleToUser && it.text?.toString() == configActivity.getString(title) }
                // The preview is a native RemoteViews subtree inside Compose. Wait for its data too.
                val sample = if (name == "cell") "Operator 2" else "203.0.113.7"
                withTimeout(8_000) {
                    var ready = false
                    while (!ready) {
                        test.runOnMainSync {
                            ready = configActivity.findViewById<ViewGroup>(android.R.id.content).descendants.filterIsInstance<TextView>()
                                .any { it.isShown && sample in it.text }
                        }
                        if (!ready) delay(100)
                    }
                }
                test.uiAutomation.waitForIdle(500, 5_000)
                screenshot("widget-config-ocean-$name.png")
            } finally {
                test.runOnMainSync { activity?.finish() }
                host.deleteAppWidgetId(id)
            }
        }
    } finally {
        settings.updateData { it.copy(colorScheme = before.colorScheme, theme = before.theme) }
    }
}
