package cz.netkit.app.ssh.widget

import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import cz.netkit.app.R
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.app.netstatus.isLockscreenHost
import cz.netkit.app.widget.WIDGET_INNER_RADIUS
import cz.netkit.app.widget.WidgetHeader
import cz.netkit.app.widget.WidgetIconTile
import cz.netkit.app.widget.WidgetPalette
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.WidgetSurface
import cz.netkit.app.widget.WidgetTheme
import cz.netkit.app.widget.WidgetType
import cz.netkit.app.widget.widgetListMore
import cz.netkit.app.widget.widgetPalette
import cz.netkit.app.widget.widgetText
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.ssh.SshData
import cz.netkit.shared.widget.SshWidgetItem
import cz.netkit.shared.widget.SshWidgetKind
import cz.netkit.shared.widget.SshWidgetSlot
import cz.netkit.shared.widget.WIDGET_LIST_BREAKPOINTS
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.WidgetTone
import cz.netkit.shared.widget.decodeSshWidgetSlots
import cz.netkit.shared.widget.encodeSshWidgetSlots
import cz.netkit.shared.widget.sshWidgetItems
import cz.netkit.shared.widget.widgetListLayout
import kotlinx.coroutines.CancellationException

/*
 * SSH widget (zadání 55 S4): quick connect to 1–4 chosen profiles (SSH, Telnet, USB console). A tap opens the SSH tab
 * with the connect confirmation of the profile through the whitelisted target `ssh_profile/<id>`; MainActivity locks
 * the SSH tab first (`ssh.access.leave()`), so the biometric lock (D20) applies. The widget state holds only ID, kind
 * and label per slot; host, user and secrets stay in the SSH store. Home screen only (no keyguard category).
 */

class SshWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SshWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        WidgetStyleStore(context).delete(appWidgetIds)
    }
}

private val KEY_SLOTS = stringPreferencesKey("ssh_widget_slots")

internal val SSH_WIDGET_SIZES: Set<DpSize> = WIDGET_LIST_BREAKPOINTS.map { DpSize(it.first.dp, it.second.dp) }.toSet()

internal fun sshWidgetPreviewSlots() = listOf(
    SshWidgetSlot("preview1", SshWidgetKind.SSH, "Router"),
    SshWidgetSlot("preview2", SshWidgetKind.SSH, "NAS"),
    SshWidgetSlot("preview3", SshWidgetKind.TELNET, "Switch"),
)

class SshWidget(private val previewStyle: WidgetStyleConfig? = null) : GlanceAppWidget(errorUiLayout = R.layout.widget_error) {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Responsive(SSH_WIDGET_SIZES)
    override val previewSizeMode: androidx.glance.appwidget.PreviewSizeMode =
        SizeMode.Responsive(setOf(DpSize(240.dp, 40.dp), DpSize(240.dp, 180.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        if (previewStyle != null) {
            val items = sshWidgetItems(sshWidgetPreviewSlots(), null)
            provideContent { SshDrawing(items, previewStyle, null, configured = true) }
            return
        }
        val app = context.applicationContext as NetKitApplication
        val appWidgetId = try { GlanceAppWidgetManager(context).getAppWidgetId(id) } catch (_: IllegalArgumentException) { null }
        // Names and existence only; the widget never shows host or user. Unreadable store = stored labels.
        val initial = readSshData(app)
        val store = WidgetStyleStore(context)
        provideContent {
            val styleVersion by WidgetStyles.version.collectAsState()
            val style = remember(styleVersion) { appWidgetId?.let(store::style) ?: WidgetStyleConfig() }
            // A running session does not call provideGlance again on updateAll() (revize S4): renamed or deleted
            // profiles arrive through the data version.
            val dataVersion by SshWidgets.version.collectAsState()
            var data by remember { mutableStateOf(initial) }
            LaunchedEffect(dataVersion) { data = readSshData(app) }
            val slots = decodeSshWidgetSlots(currentState<Preferences>()[KEY_SLOTS])
            SshDrawing(sshWidgetItems(slots, data), style, appWidgetId, configured = slots.isNotEmpty())
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val items = sshWidgetItems(sshWidgetPreviewSlots(), null)
        provideContent { SshDrawing(items, WidgetStyleConfig(), null, configured = true) }
    }
}

@Composable
private fun SshDrawing(items: List<SshWidgetItem>, style: WidgetStyleConfig, appWidgetId: Int?, configured: Boolean) {
    WidgetTheme(style) { SshContent(items, widgetPalette(style), appWidgetId, configured) }
}

@DrawableRes
private fun SshWidgetKind.icon(): Int = if (this == SshWidgetKind.USB) R.drawable.ic_widget_usb else R.drawable.ic_widget_terminal

private fun Context.kindText(kind: SshWidgetKind): String = getString(when (kind) {
    SshWidgetKind.SSH -> R.string.ssh_widget_kind_ssh
    SshWidgetKind.TELNET -> R.string.ssh_widget_kind_telnet
    SshWidgetKind.USB -> R.string.ssh_widget_kind_usb
})

@Composable
private fun SshContent(items: List<SshWidgetItem>, palette: WidgetPalette, appWidgetId: Int?, configured: Boolean) {
    val context = LocalContext.current
    val configure = appWidgetId?.let {
        actionStartActivity(Intent(context, SshWidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, it))
    }
    val lockscreen = isLockscreenHost(LocalAppWidgetOptions.current)
    val title = context.getString(R.string.ssh_widget_label)
    // Revize 69 V10: on a lock screen host the TalkBack summary carries no profile names either.
    val summary = if (lockscreen) "$title. ${context.getString(R.string.ssh_widget_locked)}" else buildList {
        add(title)
        if (!configured) add(context.getString(R.string.ssh_widget_unconfigured))
        items.forEach { add(if (it.deleted) context.getString(R.string.ssh_widget_deleted_item, it.label) else "${it.label}, ${context.kindText(it.slot.kind)}") }
    }.joinToString(". ")
    WidgetSurface(palette, if (!configured || lockscreen) configure else null, summary, padding = 8.dp) {
        // Lock screen (not offered by the provider; defensive): no profile names.
        if (!configured || lockscreen) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                WidgetHeader(R.drawable.ic_widget_terminal, title, palette,
                    subtitle = context.getString(if (lockscreen) R.string.ssh_widget_locked else R.string.ssh_widget_unconfigured))
            }
            return@WidgetSurface
        }
        val size = LocalSize.current
        fun action(item: SshWidgetItem): Action? = when {
            appWidgetId == null -> null
            item.deleted -> configure
            else -> actionStartActivity(AppShortcuts.openIntent(context, AppTarget.SshProfile(item.slot.id)))
        }
        if (size.height < 100.dp) {
            // One cell high: chips side by side (2×1 one profile, 4×1 up to four).
            val visible = items.take(if (size.width < 180.dp) 1 else 4)
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                visible.forEachIndexed { index, item ->
                    if (index > 0) Spacer(GlanceModifier.width(4.dp))
                    SshChip(item, palette, action(item), compact = visible.size > 2, modifier = GlanceModifier.defaultWeight().fillMaxHeight())
                }
            }
            return@WidgetSurface
        }
        val layout = widgetListLayout(size.height.value, items.size, rowDp = 50)
        Column(GlanceModifier.fillMaxSize()) {
            if (layout.header) {
                WidgetHeader(R.drawable.ic_widget_terminal, title, palette,
                    subtitle = context.resources.getQuantityString(R.plurals.ssh_widget_count, items.size, items.size))
                Spacer(GlanceModifier.height(6.dp))
            }
            items.take(layout.rows).forEachIndexed { index, item ->
                if (index > 0) Spacer(GlanceModifier.height(2.dp))
                SshRow(item, palette, action(item), wide = size.width >= 180.dp, modifier = GlanceModifier.fillMaxWidth().defaultWeight())
            }
            val left = size.height.value - 16 - layout.rows * 50 - (if (layout.header) 40 else 0)
            if (layout.overflow > 0 && left >= 14) {
                // Revize S4: the overflow row opens the SSH tab (the profile list), like the WoL list's overflow row.
                Text(widgetListMore(context, layout.overflow), maxLines = 1,
                    style = widgetText(palette.muted, WidgetType.small, FontWeight.Medium),
                    modifier = GlanceModifier.fillMaxWidth().padding(start = 4.dp)
                        .clickable(actionStartActivity(AppShortcuts.openIntent(context, AppTarget.Ssh))))
            }
        }
    }
}

@Composable
private fun SshRow(item: SshWidgetItem, palette: WidgetPalette, action: Action?, wide: Boolean, modifier: GlanceModifier) {
    val context = LocalContext.current
    var m = modifier.background(palette.container).cornerRadius(WIDGET_INNER_RADIUS).padding(horizontal = 8.dp)
    if (action != null) m = m.clickable(action)
    Row(m, verticalAlignment = Alignment.CenterVertically) {
        if (wide) {
            WidgetIconTile(item.slot.kind.icon(), if (item.deleted) palette.tone(WidgetTone.ERROR) else palette.accent, palette, 30.dp)
            Spacer(GlanceModifier.width(8.dp))
        }
        Column(GlanceModifier.defaultWeight()) {
            Text(item.label, style = widgetText(palette.onBackground, WidgetType.body, FontWeight.Bold), maxLines = 1)
            if (item.deleted) Text(context.getString(R.string.ssh_widget_deleted), maxLines = 1,
                style = widgetText(palette.tone(WidgetTone.ERROR), WidgetType.small, FontWeight.Bold))
            else Text(context.kindText(item.slot.kind), style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
        }
    }
}

@Composable
private fun SshChip(item: SshWidgetItem, palette: WidgetPalette, action: Action?, compact: Boolean, modifier: GlanceModifier) {
    var m = modifier.background(palette.container).cornerRadius(WIDGET_INNER_RADIUS).padding(horizontal = if (compact) 6.dp else 8.dp)
    if (action != null) m = m.clickable(action)
    Row(m, verticalAlignment = Alignment.CenterVertically) {
        if (!compact) {
            WidgetIconTile(item.slot.kind.icon(), if (item.deleted) palette.tone(WidgetTone.ERROR) else palette.accent, palette, 26.dp)
            Spacer(GlanceModifier.width(6.dp))
        }
        Text(item.label, maxLines = 1, style = widgetText(if (item.deleted) palette.tone(WidgetTone.ERROR) else palette.onBackground,
            if (compact) WidgetType.label else WidgetType.body, FontWeight.Bold))
    }
}

/** Keeps placed SSH widgets in step with the profile list (rename, deletion) and stores a new configuration. */
private suspend fun readSshData(app: NetKitApplication): SshData? =
    try { app.sshStore.read() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

object SshWidgets {
    /** Bumped when profile names or the profile list change; running sessions read the store again (revize S4). */
    internal val version = MutableStateFlow(0L)

    suspend fun refresh(context: Context) {
        version.update { it + 1 }
        try { SshWidget().updateAll(context) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    internal suspend fun configure(context: Context, appWidgetId: Int, slots: List<SshWidgetSlot>) {
        val id = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
            prefs.toMutablePreferences().apply { this[KEY_SLOTS] = encodeSshWidgetSlots(slots) }
        }
        SshWidget().update(context, id)
    }

    internal suspend fun slots(context: Context, appWidgetId: Int): List<SshWidgetSlot> {
        val id = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
        return decodeSshWidgetSlots(androidx.glance.appwidget.state.getAppWidgetState(context, PreferencesGlanceStateDefinition, id)[KEY_SLOTS])
    }
}
