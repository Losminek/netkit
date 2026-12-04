package cz.netkit.app.ssh.widget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import cz.netkit.app.R
import cz.netkit.app.ui.EmptyState
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.Panel
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.settings.SettingsHost
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.widget.ActionWidgetConfigScreen
import cz.netkit.app.widget.WidgetPickRow
import cz.netkit.app.widget.WidgetStyleSection
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.finishConfigured
import cz.netkit.app.widget.ownWidgetId
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.widget.SSH_WIDGET_MAX
import cz.netkit.shared.widget.SshWidgetKind
import cz.netkit.shared.widget.SshWidgetSlot
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.sshWidgetChoices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Picks 1–4 terminal profiles and the style of an SSH widget (zadání 55 S4). Shows names and kinds only (no host,
 * no user). Exported only for `APPWIDGET_CONFIGURE`; IDs of other providers close it at once.
 */
class SshWidgetConfigActivity : ComponentActivity() {
    private sealed interface Load { data object Loading : Load; data object Failed : Load; data class Done(val choices: List<SshWidgetSlot>) : Load }
    private val load = mutableStateOf<Load>(Load.Loading)
    private val style = mutableStateOf(WidgetStyleConfig())
    private val picked = mutableStateOf<List<String>>(emptyList())
    private var appWidgetId = 0
    private var saving = false

    private fun SshWidgetSlot.key() = "${kind.id}:$id"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        appWidgetId = ownWidgetId(SshWidgetReceiver::class.java) ?: run { finish(); return }
        enableEdgeToEdge()
        lifecycleScope.launch {
            style.value = withContext(Dispatchers.IO) { WidgetStyleStore(application).style(appWidgetId) }
            load.value = try {
                val choices = sshWidgetChoices((application as NetKitApplication).sshStore.read())
                val current = try { SshWidgets.slots(application, appWidgetId) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
                picked.value = current.map { it.key() }.filter { key -> choices.any { it.key() == key } }
                Load.Done(choices)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { Load.Failed }
        }
        setContent {
            SettingsHost(this) {
                val state = load.value
                ActionWidgetConfigScreen(stringResource(R.string.ssh_widget_config_title), stringResource(R.string.ssh_widget_config_subtitle, SSH_WIDGET_MAX),
                    stringResource(R.string.widget_config_save), canSave = state is Load.Done && picked.value.isNotEmpty(),
                    onSave = { save((state as? Load.Done)?.choices.orEmpty()) }) {
                    item(key = "style") {
                        WidgetStyleSection(style.value, { style.value = it }, { SshWidget(previewStyle = it) }, DpSize(260.dp, 180.dp))
                    }
                    when (state) {
                        Load.Loading -> item { Box(Modifier.fillMaxWidth().padding(Spacing.large), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = NetKitTheme.colors.accent) } }
                        Load.Failed -> item { StatusBanner(stringResource(R.string.ssh_widget_config_failed), StatusKind.ERROR) }
                        is Load.Done -> if (state.choices.isEmpty()) item {
                            Panel { EmptyState(stringResource(R.string.ssh_widget_config_empty), NetKitIcons.Terminal) }
                        } else {
                            item { StatusBanner(stringResource(R.string.ssh_widget_config_hint, picked.value.size, SSH_WIDGET_MAX)) }
                            items(state.choices, key = { it.key() }) { choice ->
                                val index = picked.value.indexOf(choice.key())
                                val kind = getString(when (choice.kind) {
                                    SshWidgetKind.SSH -> R.string.ssh_widget_kind_ssh
                                    SshWidgetKind.TELNET -> R.string.ssh_widget_kind_telnet
                                    SshWidgetKind.USB -> R.string.ssh_widget_kind_usb
                                })
                                WidgetPickRow(choice.label, kind, index >= 0, (index + 1).takeIf { index >= 0 },
                                    enabled = index >= 0 || picked.value.size < SSH_WIDGET_MAX,
                                    onToggle = {
                                        val key = choice.key()
                                        picked.value = when {
                                            key in picked.value -> picked.value - key
                                            picked.value.size >= SSH_WIDGET_MAX -> picked.value
                                            else -> picked.value + key
                                        }
                                    }, tag = "ssh_widget_pick_${choice.id}")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun save(choices: List<SshWidgetSlot>) {
        if (saving) return
        val chosen = picked.value.mapNotNull { key -> choices.firstOrNull { it.key() == key } }.take(SSH_WIDGET_MAX)
        if (chosen.isEmpty()) return
        saving = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { WidgetStyleStore(application).setStyle(appWidgetId, style.value) }
                WidgetStyles.changed()
                SshWidgets.configure(this@SshWidgetConfigActivity, appWidgetId, chosen)
                finishConfigured(appWidgetId)
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { finish() }
        }
    }
}
