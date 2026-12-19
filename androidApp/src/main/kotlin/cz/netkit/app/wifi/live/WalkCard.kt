package cz.netkit.app.wifi.live

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import cz.netkit.app.ui.Panel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import cz.netkit.app.R
import cz.netkit.app.overview.signed
import cz.netkit.app.ui.NetKitDialog
import cz.netkit.app.ui.KeyValue
import cz.netkit.app.ui.KeyValueRows
import cz.netkit.app.ui.LiveBadge
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.TonalButton
import cz.netkit.app.ui.Tone
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.wifi.WALK_MARK_MAX_LENGTH
import cz.netkit.shared.wifi.WALK_MAX_DURATION_MS
import cz.netkit.shared.wifi.WALK_MAX_SAMPLES
import cz.netkit.shared.wifi.WalkMarkResult
import cz.netkit.shared.wifi.WalkStatus
import cz.netkit.shared.wifi.WalkStopReason
import cz.netkit.shared.wifi.WalkSummary
import java.text.NumberFormat

/** "1:05:09" / "5:09" for a duration in milliseconds. */
internal fun walkDurationText(ms: Long): String {
    val total = (ms / 1_000).coerceAtLeast(0)
    val hours = total / 3_600
    val minutes = total / 60 % 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}

/**
 * "Záznam obchůzky" card of the Overview (zadání 38 §2.4), stateless: idle → start; recording →
 * elapsed time, samples, "Značka" and stop; stopped → summary, export and discard. The mark
 * dialog limits the text to [WALK_MARK_MAX_LENGTH] characters.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WalkCard(
    walk: WalkUiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onMark: (String) -> WalkMarkResult,
    onExport: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
    expansion: androidx.compose.runtime.MutableState<Boolean> = rememberSaveable { mutableStateOf(false) },
) {
    val colors = NetKitTheme.colors
    var markOpen by rememberSaveable { mutableStateOf(false) }
    var markAdded by rememberSaveable { mutableStateOf(false) }
    val summary = walk.summary
    val recording = walk.status == WalkStatus.RECORDING
    val expanded = recording || expansion.value
    val stateText = stringResource(if (expanded) R.string.cell_detail_expanded else R.string.cell_detail_collapsed)
    Panel(modifier.testTag("walk_card"), padding = Spacing.medium) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .semantics { stateDescription = stateText }
            .clickable(enabled = !recording, role = Role.Button) { expansion.value = !expansion.value }.testTag("walk_toggle")
            .padding(horizontal = Spacing.small), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.walk_title), Modifier.weight(1f), style = NetKitType.panelTitle, color = colors.text)
            if (recording) LiveBadge(walkDurationText(summary?.durationMs ?: 0))
            else Icon(if (expansion.value) NetKitIcons.Minus else NetKitIcons.Plus, null, tint = colors.muted)
        }
        if (!expanded) return@Panel
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            when (walk.status) {
                WalkStatus.IDLE -> {
                    Text(stringResource(R.string.walk_intro), style = NetKitType.body, color = colors.muted)
                    PrimaryButton(stringResource(R.string.walk_start), onStart, Modifier.testTag("walk_start"), small = true)
                }
                WalkStatus.RECORDING -> {
                    Text(pluralStringResource(R.plurals.walk_recording, summary?.samples ?: 0, walkDurationText(summary?.durationMs ?: 0),
                        summary?.samples ?: 0),
                        Modifier.testTag("walk_recording"), style = NetKitType.body, color = colors.text)
                    if (markAdded) Text(stringResource(R.string.walk_mark_added), style = NetKitType.label, color = colors.ok)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        TonalButton(stringResource(R.string.walk_mark), { markAdded = false; markOpen = true }, Modifier.testTag("walk_mark"),
                            icon = NetKitIcons.Add, small = true)
                        NeutralButton(stringResource(R.string.walk_stop), onStop, Modifier.testTag("walk_stop"), small = true)
                    }
                }
                WalkStatus.STOPPED -> {
                    StatusBanner(stringResource(when (summary?.stopReason) {
                        WalkStopReason.PAUSED -> R.string.walk_stopped_paused
                        WalkStopReason.SAMPLE_LIMIT, WalkStopReason.DURATION_LIMIT -> R.string.walk_stopped_limit
                        else -> R.string.walk_stopped_user
                    }), if (summary?.stopReason == WalkStopReason.USER) StatusKind.INFO else StatusKind.WARNING)
                    summary?.let { WalkSummaryRows(it) }
                    when (walk.exportNotice) {
                        WalkExportNotice.SAVED -> StatusBanner(stringResource(R.string.wifi_export_saved), StatusKind.INFO)
                        WalkExportNotice.FAILED -> StatusBanner(stringResource(R.string.wifi_export_failed), StatusKind.ERROR)
                        null -> Unit
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        PrimaryButton(stringResource(R.string.walk_export), onExport, Modifier.testTag("walk_export"),
                            icon = NetKitIcons.Download, small = true, enabled = (summary?.samples ?: 0) > 0)
                        NeutralButton(stringResource(R.string.walk_new), onStart, Modifier.testTag("walk_new"), small = true)
                        NeutralButton(stringResource(R.string.walk_discard), onDiscard, Modifier.testTag("walk_discard"), small = true)
                    }
                }
            }
            Text(stringResource(R.string.walk_precision), style = NetKitType.label, color = colors.muted)
            val number = NumberFormat.getIntegerInstance()
            Text(stringResource(R.string.walk_limits, number.format(WALK_MAX_DURATION_MS / 3_600_000), number.format(WALK_MAX_SAMPLES)),
                style = NetKitType.label, color = colors.muted)
        }
    }
    if (markOpen) WalkMarkDialog(onDismiss = { markOpen = false }, onSubmit = { text ->
        when (onMark(text)) {
            WalkMarkResult.ADDED -> { markOpen = false; markAdded = true; true }
            WalkMarkResult.NOT_RECORDING -> { markOpen = false; true }
            WalkMarkResult.EMPTY, WalkMarkResult.TOO_LONG -> false
        }
    })
}

@Composable
private fun WalkSummaryRows(summary: WalkSummary) {
    val unknown = stringResource(R.string.walk_value_unknown)
    KeyValueRows(listOf(
        KeyValue(stringResource(R.string.walk_summary_duration), walkDurationText(summary.durationMs)),
        KeyValue(stringResource(R.string.walk_summary_samples), summary.samples.toString()),
        KeyValue(stringResource(R.string.walk_summary_roamings), summary.roamings.toString(),
            if (summary.roamings > 0) Tone.ACCENT else Tone.NEUTRAL),
        KeyValue(stringResource(R.string.walk_summary_channel_changes), summary.channelChanges.toString()),
        KeyValue(stringResource(R.string.walk_summary_min_rssi), summary.minRssiDbm?.let { stringResource(R.string.wifi_dbm_value, signed(it)) } ?: unknown),
        KeyValue(stringResource(R.string.walk_summary_ping_loss),
            stringResource(R.string.walk_summary_ping_loss_value, summary.gatewayLost, summary.gatewaySent),
            if (summary.gatewayLost > 0) Tone.WARN else Tone.NEUTRAL),
        KeyValue(stringResource(R.string.walk_summary_marks), summary.marks.toString()),
    ), Modifier.testTag("walk_summary"))
}

/** Text of one place mark; [onSubmit] returns whether the dialog may close. */
@Composable
private fun WalkMarkDialog(onDismiss: () -> Unit, onSubmit: (String) -> Boolean) {
    val colors = NetKitTheme.colors
    var text by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    fun submit() { invalid = !onSubmit(text) }
    NetKitDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.walk_mark_title),
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(WALK_MARK_MAX_LENGTH); invalid = false },
                modifier = Modifier.fillMaxWidth().testTag("walk_mark_input"),
                placeholder = { Text(stringResource(R.string.walk_mark_hint)) },
                singleLine = true,
                isError = invalid,
                supportingText = {
                    Text(if (invalid) stringResource(R.string.walk_mark_empty) else "${text.length}/$WALK_MARK_MAX_LENGTH")
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
        },
        confirm = {
            PrimaryButton(stringResource(R.string.walk_mark_add), ::submit, Modifier.testTag("walk_mark_add"), small = true)
        },
        dismiss = { NeutralButton(stringResource(R.string.wifi_export_cancel), onDismiss, small = true) },
    )
}
