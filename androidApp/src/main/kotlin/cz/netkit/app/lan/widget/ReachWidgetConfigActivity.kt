package cz.netkit.app.lan.widget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import cz.netkit.app.R
import cz.netkit.app.lan.Field
import cz.netkit.app.lan.LanToolStore
import cz.netkit.app.ssh.netKitSwitchColors
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.Panel
import cz.netkit.app.ui.SectionCard
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.TonalButton
import cz.netkit.app.settings.SettingsHost
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.widget.ActionWidgetConfigScreen
import cz.netkit.app.widget.WidgetPickRow
import cz.netkit.app.widget.WidgetStyleSection
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.finishConfigured
import cz.netkit.app.widget.ownWidgetId
import cz.netkit.shared.lan.FavoriteTarget
import cz.netkit.shared.lan.TargetField
import cz.netkit.shared.lan.targetFits
import cz.netkit.shared.widget.REACH_MAX_TARGETS
import cz.netkit.shared.widget.ReachTarget
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.parseReachTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Targets (1–4), periodic check and style of a "Dostupnost cílů" widget (zadání 55 S4). Targets come from the Tools
 * favourites or are typed as `host`, `host:port` or `[IPv6]:port`; the screen reminds that only the user's own network
 * and devices may be probed (docs/bezpecnost.md). Exported only for `APPWIDGET_CONFIGURE`; IDs of other providers
 * close it at once. Nothing is probed here.
 */
class ReachWidgetConfigActivity : ComponentActivity() {
    private data class Row(val input: String = "", val label: String = "")
    private val rows = mutableStateOf(listOf(Row()))
    private val periodic = mutableStateOf(false)
    private val favorites = mutableStateOf<List<FavoriteTarget>>(emptyList())
    private val style = mutableStateOf(WidgetStyleConfig())
    private var appWidgetId = 0
    private var saving = false

    private fun parsed(): List<ReachTarget?> = rows.value.map { if (it.input.isBlank()) null else parseReachTarget(it.input, it.label) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        appWidgetId = ownWidgetId(ReachWidgetReceiver::class.java) ?: run { finish(); return }
        enableEdgeToEdge()
        lifecycleScope.launch {
            style.value = withContext(Dispatchers.IO) { WidgetStyleStore(application).style(appWidgetId) }
            favorites.value = try {
                LanToolStore.get(application).data.first().targets.normalized().favorites.filter { targetFits(TargetField.HOST, it.value) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            try {
                val (targets, isPeriodic) = ReachWidgets.stored(application, appWidgetId)
                if (targets.isNotEmpty()) rows.value = targets.map { Row(it.display, it.label) }
                periodic.value = isPeriodic
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        setContent {
            SettingsHost(this) {
                val colors = NetKitTheme.colors
                val checks = parsed()
                val valid = checks.filterNotNull()
                val canSave = valid.isNotEmpty() && checks.indices.all { i -> rows.value[i].input.isBlank() || checks[i] != null }
                ActionWidgetConfigScreen(stringResource(R.string.reach_widget_config_title), stringResource(R.string.reach_widget_config_subtitle, REACH_MAX_TARGETS),
                    stringResource(R.string.widget_config_save), canSave = canSave, onSave = { save(valid) }) {
                    item(key = "own") { StatusBanner(stringResource(R.string.reach_widget_config_own_network), StatusKind.WARNING) }
                    itemsIndexed(rows.value, key = { index, _ -> "row$index" }) { index, row ->
                        Panel {
                            Field(row.input, { v -> rows.value = rows.value.toMutableList().also { it[index] = it[index].copy(input = v) } },
                                R.string.reach_widget_config_target, enabled = true, mono = true, modifier = Modifier.testTag("reach_target_$index"))
                            if (row.input.isNotBlank() && checks[index] == null)
                                Text(stringResource(R.string.reach_widget_config_invalid), style = NetKitType.label, color = colors.err)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Field(row.label, { v -> rows.value = rows.value.toMutableList().also { it[index] = it[index].copy(label = v.take(24)) } },
                                    R.string.reach_widget_config_label, enabled = true, modifier = Modifier.weight(1f).testTag("reach_label_$index"))
                                if (rows.value.size > 1) IconButton(onClick = { rows.value = rows.value.toMutableList().also { it.removeAt(index) } }) {
                                    Icon(NetKitIcons.Delete, stringResource(R.string.reach_widget_config_remove), tint = colors.muted)
                                }
                            }
                        }
                    }
                    if (rows.value.size < REACH_MAX_TARGETS) item(key = "add") {
                        TonalButton(stringResource(R.string.reach_widget_config_add), { rows.value = rows.value + Row() },
                            Modifier.fillMaxWidth().testTag("reach_add"), icon = NetKitIcons.Plus)
                    }
                    if (favorites.value.isNotEmpty()) item(key = "favorites") {
                        SectionCard(title = stringResource(R.string.reach_widget_config_favorites)) {
                            favorites.value.take(10).forEach { favorite ->
                                val used = rows.value.any { it.input.trim().equals(favorite.value, ignoreCase = true) }
                                WidgetPickRow(favorite.label.ifEmpty { favorite.value }, favorite.value.takeIf { favorite.label.isNotEmpty() }, used, null,
                                    enabled = used || rows.value.count { it.input.isNotBlank() } < REACH_MAX_TARGETS,
                                    onToggle = {
                                        rows.value = if (used) rows.value.filterNot { it.input.trim().equals(favorite.value, ignoreCase = true) }.ifEmpty { listOf(Row()) }
                                        else {
                                            val filled = rows.value.filter { it.input.isNotBlank() }
                                            (filled + Row(favorite.value, favorite.label)).take(REACH_MAX_TARGETS)
                                        }
                                    }, tag = "reach_favorite_${favorite.value}")
                            }
                        }
                    }
                    item(key = "periodic") {
                        Panel {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(value = periodic.value, role = Role.Switch, onValueChange = { periodic.value = it }).testTag("reach_periodic"),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.reach_widget_config_periodic), style = NetKitType.body, color = colors.text)
                                    Text(stringResource(R.string.reach_widget_config_periodic_detail), style = NetKitType.label, color = colors.muted)
                                }
                                Switch(checked = periodic.value, onCheckedChange = null, colors = netKitSwitchColors())
                            }
                        }
                    }
                    item(key = "style") {
                        WidgetStyleSection(style.value, { style.value = it }, { ReachWidget(previewStyle = it) }, DpSize(260.dp, 130.dp))
                    }
                }
            }
        }
    }

    private fun save(targets: List<ReachTarget>) {
        if (saving || targets.isEmpty()) return
        saving = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { WidgetStyleStore(application).setStyle(appWidgetId, style.value) }
                WidgetStyles.changed()
                ReachWidgets.configure(this@ReachWidgetConfigActivity, appWidgetId, targets.distinctBy { it.host to it.port }, periodic.value)
                finishConfigured(appWidgetId)
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { finish() }
        }
    }
}
