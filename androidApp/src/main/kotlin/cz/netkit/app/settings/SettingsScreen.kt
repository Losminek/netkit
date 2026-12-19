package cz.netkit.app.settings

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.netkit.app.R
import cz.netkit.app.lan.LanViewModel
import cz.netkit.app.lan.LanDevicesViewModel
import cz.netkit.app.speed.SpeedTestViewModel
import cz.netkit.app.ssh.netKitSwitchColors
import cz.netkit.app.ui.InfoNote
import cz.netkit.app.ui.ListRow
import cz.netkit.app.ui.NetKitDialog
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.SectionCard
import cz.netkit.app.ui.SegmentedTabs
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.about.SubscreenHeader
import cz.netkit.app.ui.about.UpdatesCard
import cz.netkit.app.ui.about.updatesNote
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.update.UpdateViewModel
import cz.netkit.app.update.openLink
import cz.netkit.app.wifi.live.WifiLiveViewModel
import cz.netkit.shared.settings.AppLanguage
import cz.netkit.shared.settings.AppSettings
import cz.netkit.shared.settings.ThemeMode
import cz.netkit.shared.speed.SpeedHistoryKind
import cz.netkit.shared.speed.countOf
import kotlinx.coroutines.launch

/** One reset/delete action of the screen; the name is also the test-tag suffix. */
private enum class SettingsAction(val tag: String) {
    LAN_CONSENT("lan_consent"), NDT7_CONSENT("ndt7_consent"), SPEED_HISTORY("speed_history"),
    IPERF_HISTORY("iperf_history"), IPERF_TARGET("iperf_target"), TOOL_TARGETS("tool_targets"),
}

/**
 * Settings (zadání 46 §3), a subscreen of Přehled next to About: theme, colour scheme and
 * "Čistě černá" (zadání 55 §3), app language (Android 13+),
 * keep the display on during measurements, consents and online queries, histories and the iperf3
 * target, and the update check moved here from About. Every reset acts through the ViewModel that
 * owns the data, so the open screens see the change at once. Deleting a history asks first.
 */
@Composable
fun SettingsScreen(
    settings: SettingsViewModel, update: UpdateViewModel, live: WifiLiveViewModel, speed: SpeedTestViewModel,
    devices: LanDevicesViewModel, lan: LanViewModel, onBack: () -> Unit, modifier: Modifier = Modifier, onBackup: () -> Unit,
) {
    val prefs = settings.settings.collectAsStateWithLifecycle().value ?: AppSettings()
    val writeFailed by settings.writeFailed.collectAsStateWithLifecycle()
    val updateState by update.state.collectAsStateWithLifecycle()
    val liveState by live.state.collectAsStateWithLifecycle()
    val speedState by speed.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Read once per composition of the screen; changing it recreates the activity anyway.
    var language by remember { mutableStateOf(AppLanguageSystem.current(context)) }
    var confirm by rememberSaveable { mutableStateOf<SettingsAction?>(null) }
    val results = remember { mutableStateMapOf<SettingsAction, Boolean>() }
    val speedCount = speedState.history.countOf(SpeedHistoryKind.SPEED_TEST)
    val iperfCount = speedState.history.countOf(SpeedHistoryKind.IPERF3)
    val targetCount = lan.state.collectAsStateWithLifecycle().value.targets.recent.size
    val note = updatesNote(updateState)

    fun run(action: SettingsAction) {
        confirm = null
        scope.launch {
            results[action] = when (action) {
                SettingsAction.LAN_CONSENT -> devices.forgetAllConsents()
                SettingsAction.NDT7_CONSENT -> speed.resetNdt7Consent()
                SettingsAction.SPEED_HISTORY -> speed.clearHistory(SpeedHistoryKind.SPEED_TEST)
                SettingsAction.IPERF_HISTORY -> speed.clearHistory(SpeedHistoryKind.IPERF3)
                SettingsAction.TOOL_TARGETS -> lan.clearTargetHistory().await()
                SettingsAction.IPERF_TARGET -> speed.forgetIperfTarget()
            }
        }
    }

    BackHandler(onBack = onBack)
    LazyColumn(
        modifier.fillMaxSize().testTag("settings_screen"),
        contentPadding = PaddingValues(start = Spacing.normal, end = Spacing.normal, bottom = Spacing.normal),
        verticalArrangement = Arrangement.spacedBy(Spacing.normal),
    ) {
        item(key = "header") { SubscreenHeader(stringResource(R.string.settings_title), "settings_back", onBack) }
        if (writeFailed) item(key = "write_failed") { StatusBanner(stringResource(R.string.settings_write_failed), StatusKind.WARNING) }
        // Result of a restore applied at the start: on top, the backup itself is a row of its section below.
        val app = context.applicationContext as cz.netkit.app.wol.NetKitApplication
        if (app.restoreIoError || app.restoreMapReset || app.restoreApplied != null) item(key = "restore_result") {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                if (app.restoreIoError) StatusBanner(stringResource(R.string.backup_retry_start), StatusKind.ERROR)
                if (app.restoreMapReset) StatusBanner(stringResource(R.string.backup_map_reset), StatusKind.WARNING)
                app.restoreApplied?.let {
                    StatusBanner(stringResource(if (it) R.string.backup_applied else R.string.backup_stale))
                }
            }
        }
        item(key = "appearance") {
            SectionCard(stringResource(R.string.settings_appearance)) {
                Caption(stringResource(R.string.settings_theme))
                SegmentedTabs(
                    listOf(stringResource(R.string.settings_theme_system), stringResource(R.string.settings_theme_light),
                        stringResource(R.string.settings_theme_dark)),
                    prefs.theme.ordinal, { settings.setTheme(ThemeMode.entries[it]) },
                    testTags = ThemeMode.entries.map { "settings_theme_" + it.name.lowercase() },
                )
                Caption(stringResource(R.string.settings_scheme))
                ColorSchemePicker(prefs.colorScheme, prefs.pureBlack, settings::setColorScheme)
                Caption(stringResource(R.string.settings_scheme_note))
                SwitchRow(stringResource(R.string.settings_pure_black),
                    stringResource(if (NetKitTheme.colors.isDark) R.string.settings_pure_black_detail else R.string.settings_pure_black_light),
                    prefs.pureBlack, "settings_pure_black", onChange = settings::setPureBlack)
            }
        }
        item(key = "language") {
            SectionCard(stringResource(R.string.settings_language)) {
                val current = language
                if (current == null) {
                    Text(stringResource(R.string.settings_language_unsupported), Modifier.testTag("settings_language_unsupported"),
                        style = NetKitType.body, color = NetKitTheme.colors.muted)
                } else {
                    SegmentedTabs(
                        listOf(stringResource(R.string.settings_language_system), stringResource(R.string.settings_language_cs),
                            stringResource(R.string.settings_language_en)),
                        current.ordinal,
                        { index ->
                            val chosen = AppLanguage.entries[index]
                            if (chosen != language) { language = chosen; AppLanguageSystem.set(context, chosen) }
                        },
                        testTags = AppLanguage.entries.map { "settings_language_" + it.name.lowercase() },
                    )
                    Text(stringResource(R.string.settings_language_detail), style = NetKitType.label, color = NetKitTheme.colors.muted)
                    ListRow(stringResource(R.string.settings_language_open), stringResource(R.string.settings_language_open_detail),
                        NetKitIcons.Globe, showDivider = true, modifier = Modifier.testTag("settings_language_open"), onClick = {
                            if (!AppLanguageSystem.openSystemSettings(context)) {
                                Toast.makeText(context, R.string.settings_language_open_failed, Toast.LENGTH_LONG).show()
                            }
                        })
                }
            }
        }
        item(key = "measure") {
            SectionCard(stringResource(R.string.settings_measure)) {
                SwitchRow(stringResource(R.string.settings_keep_screen), stringResource(R.string.settings_keep_screen_detail),
                    prefs.keepScreenOn, "settings_keep_screen", onChange = settings::setKeepScreenOn)
            }
        }
        item(key = "privacy") {
            SectionCard(stringResource(R.string.settings_privacy)) {
                SwitchRow(stringResource(R.string.settings_online), stringResource(R.string.settings_online_detail),
                    liveState.publicIp.enabled, "settings_online", enabled = liveState.publicIp.settingLoaded,
                    onChange = live::setPublicIpLookup)
                ActionRow(stringResource(R.string.settings_lan_consent), stringResource(R.string.settings_lan_consent_detail),
                    SettingsAction.LAN_CONSENT, stringResource(R.string.settings_forget), results[SettingsAction.LAN_CONSENT]) {
                    confirm = SettingsAction.LAN_CONSENT
                }
                ActionRow(stringResource(R.string.settings_ndt7_consent),
                    stringResource(if (speedState.ndt7Acknowledged) R.string.settings_ndt7_acknowledged else R.string.settings_ndt7_pending),
                    SettingsAction.NDT7_CONSENT, stringResource(R.string.settings_show_again), results[SettingsAction.NDT7_CONSENT],
                    enabled = speedState.loaded && speedState.ndt7Acknowledged) { run(SettingsAction.NDT7_CONSENT) }
            }
        }
        item(key = "data") {
            SectionCard(stringResource(R.string.settings_data)) {
                ActionRow(stringResource(R.string.settings_history_speed),
                    pluralStringResource(R.plurals.settings_history_count, speedCount, speedCount),
                    SettingsAction.SPEED_HISTORY, stringResource(R.string.settings_delete), results[SettingsAction.SPEED_HISTORY],
                    enabled = speedState.loaded && speedCount > 0) { confirm = SettingsAction.SPEED_HISTORY }
                ActionRow(stringResource(R.string.settings_history_iperf),
                    pluralStringResource(R.plurals.settings_history_count, iperfCount, iperfCount),
                    SettingsAction.IPERF_HISTORY, stringResource(R.string.settings_delete), results[SettingsAction.IPERF_HISTORY],
                    enabled = speedState.loaded && iperfCount > 0) { confirm = SettingsAction.IPERF_HISTORY }
                // The stored server, not the iperf3 form being edited (revize kolo 1).
                val target = speedState.savedIperfTarget
                ActionRow(stringResource(R.string.settings_iperf_target),
                    target ?: stringResource(R.string.settings_iperf_target_none),
                    SettingsAction.IPERF_TARGET, stringResource(R.string.settings_forget), results[SettingsAction.IPERF_TARGET],
                    enabled = speedState.loaded && !speedState.running && target != null) { run(SettingsAction.IPERF_TARGET) }
                ActionRow(stringResource(R.string.settings_target_history),
                    pluralStringResource(R.plurals.settings_history_count, targetCount, targetCount),
                    SettingsAction.TOOL_TARGETS, stringResource(R.string.settings_delete), results[SettingsAction.TOOL_TARGETS],
                    enabled = targetCount > 0) { confirm = SettingsAction.TOOL_TARGETS }
            }
        }
        item(key = "inventory") { cz.netkit.app.lan.InventorySettings(devices.inventory) }
        item(key = "backup") {
            SectionCard(stringResource(R.string.settings_backup_section)) {
                ListRow(stringResource(R.string.backup_title), stringResource(R.string.settings_backup_detail), NetKitIcons.Document,
                    onClick = onBackup, modifier = Modifier.testTag("settings_backup"), subtitleMaxLines = 2)
            }
        }
        item(key = "updates") {
            UpdatesCard(updateState, onToggle = update::setEnabled, onCheck = update::checkNow, onOpen = { url -> openLink(context, url) })
        }
        note?.let { detail -> item(key = "updates_note") { InfoNote(stringResource(R.string.about_updates_note_summary), detail) } }
    }

    confirm?.let { action ->
        val (title, text) = when (action) {
            SettingsAction.LAN_CONSENT -> stringResource(R.string.settings_confirm_lan_title) to stringResource(R.string.settings_confirm_lan_text)
            SettingsAction.TOOL_TARGETS -> stringResource(R.string.settings_confirm_delete_title) to stringResource(R.string.settings_confirm_targets,
                pluralStringResource(R.plurals.settings_history_count, targetCount, targetCount))
            SettingsAction.SPEED_HISTORY -> stringResource(R.string.settings_confirm_delete_title) to stringResource(R.string.settings_confirm_delete_text,
                stringResource(R.string.settings_history_speed), pluralStringResource(R.plurals.settings_history_count, speedCount, speedCount))
            else -> stringResource(R.string.settings_confirm_delete_title) to stringResource(R.string.settings_confirm_delete_text,
                stringResource(R.string.settings_history_iperf), pluralStringResource(R.plurals.settings_history_count, iperfCount, iperfCount))
        }
        NetKitDialog(
            onDismiss = { confirm = null }, title = title,
            confirm = { PrimaryButton(stringResource(if (action == SettingsAction.LAN_CONSENT) R.string.settings_forget else R.string.settings_delete),
                { run(action) }, Modifier.testTag("settings_confirm")) },
            dismiss = { NeutralButton(stringResource(R.string.settings_cancel), { confirm = null }, Modifier.testTag("settings_confirm_cancel")) },
        ) { Text(text, style = NetKitType.body, color = NetKitTheme.colors.muted) }
    }
}

@Composable
private fun Caption(text: String) = Text(text, style = NetKitType.label, color = NetKitTheme.colors.muted)

/** Whole row toggles (48 dp+), switch on the right; [tag] goes on the row. */
@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, tag: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val colors = NetKitTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = NetKitType.body, color = if (enabled) colors.text else colors.dim)
            Text(detail, style = NetKitType.label, color = colors.muted)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled, colors = netKitSwitchColors())
    }
}

/** Title, state line and one small button; after the action the state line ends with "Hotovo" or the failure. */
@Composable
private fun ActionRow(title: String, detail: String, action: SettingsAction, button: String, result: Boolean?,
    enabled: Boolean = true, onClick: () -> Unit) {
    val colors = NetKitTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = NetKitType.body, color = colors.text)
            Text(detail, Modifier.testTag("settings_${action.tag}_detail"), style = NetKitType.label, color = colors.muted)
            result?.let { ok ->
                Text(stringResource(if (ok) R.string.settings_done else R.string.settings_failed), Modifier.testTag("settings_${action.tag}_result"),
                    style = NetKitType.label, color = if (ok) colors.ok else colors.err)
            }
        }
        NeutralButton(button, onClick, Modifier.testTag("settings_${action.tag}"), enabled = enabled, small = true)
    }
}
