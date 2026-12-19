@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package cz.netkit.app.ssh

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ui.*
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.ssh.*

private val CheckIcon = ImageVector.Builder("check", 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes("M5 12.5l4.5 4.5L19 7.5"),
    stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()

/** Choice chip whose selected state has a check mark, not only a colour (design.md §1). */
@Composable
internal fun CheckedChip(selected: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilterChip(selected = selected, onClick = onClick, modifier = modifier,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = if (selected) ({ Icon(CheckIcon, null, Modifier.size(18.dp)) }) else null)
}

/**
 * Review of a paste before anything is sent. The choice lives only in `remember`: neither the text nor the dialog may
 * reach savedInstanceState.
 */
@Composable
internal fun TerminalPasteDialog(check: TerminalPasteCheck, bracketed: Boolean, connected: Boolean, onInsert: (TerminalPaste) -> Unit,
    onSendLines: (TerminalPaste, Long) -> Unit, onDismiss: () -> Unit) {
    when (check) {
        is TerminalPasteCheck.Rejected -> NetKitDialog(onDismiss = onDismiss, title = stringResource(R.string.terminal_paste_rejected),
            text = { Box(Modifier.testTag("ssh_paste_rejected")) { Text(when (check.reason) {
                TerminalPasteRejection.TOO_LARGE -> stringResource(R.string.terminal_paste_too_large, TERMINAL_PASTE_MAX_BYTES / 1024)
                TerminalPasteRejection.TOO_MANY_LINES -> stringResource(R.string.terminal_paste_too_many_lines, TERMINAL_PASTE_MAX_LINES)
            }, style = NetKitType.body) } },
            confirm = { PrimaryButton(stringResource(R.string.ssh_ok), small = true, onClick = onDismiss) })
        is TerminalPasteCheck.Ready -> {
            val paste = check.paste
            var byLines by remember(check) { mutableStateOf(paste.multiline) }
            var delay by remember(check) { mutableLongStateOf(TERMINAL_PASTE_DEFAULT_DELAY) }
            NetKitDialog(onDismiss = onDismiss, title = stringResource(R.string.ssh_paste_confirm), text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    if (paste.multiline) Text(pluralStringResource(R.plurals.terminal_paste_lines, paste.lines.size, paste.lines.size),
                        Modifier.testTag("ssh_paste_lines"), style = NetKitType.panelTitle)
                    PastePreview(paste)
                    if (paste.replacedControls) Hint(stringResource(R.string.terminal_paste_replaced))
                    if (paste.multiline) {
                        Column {
                            ChoiceRow(byLines, stringResource(R.string.terminal_paste_by_lines), onClick = { byLines = true }, modifier = Modifier.testTag("ssh_paste_by_lines"))
                            ChoiceRow(!byLines, stringResource(R.string.terminal_paste_one_line), onClick = { byLines = false }, modifier = Modifier.testTag("ssh_paste_one_line"))
                        }
                        if (byLines) LineOptions(paste, bracketed, delay) { delay = it }
                        else Hint(stringResource(R.string.terminal_paste_one_line_hint))
                    } else Hint(stringResource(R.string.terminal_paste_insert_hint))
                }
            }, confirm = {
                if (byLines) PrimaryButton(stringResource(R.string.terminal_paste_send), small = true, enabled = connected,
                    modifier = Modifier.testTag("ssh_paste_send"), onClick = { onSendLines(paste, delay) })
                else PrimaryButton(stringResource(R.string.ssh_insert), small = true, modifier = Modifier.testTag("ssh_paste_insert"), onClick = { onInsert(paste) })
            }, dismiss = { NeutralButton(stringResource(R.string.ssh_cancel), small = true, onClick = onDismiss) })
        }
    }
}

@Composable
private fun LineOptions(paste: TerminalPaste, bracketed: Boolean, delay: Long, onDelay: (Long) -> Unit) {
    Hint(stringResource(if (paste.endsWithNewline) R.string.terminal_paste_last_enter else R.string.terminal_paste_last_open))
    if (bracketed) Hint(stringResource(R.string.terminal_paste_block_hint))
    else {
        StatusBanner(stringResource(R.string.terminal_paste_runs_warning), StatusKind.WARNING)
        Text(stringResource(R.string.terminal_paste_delay), style = NetKitType.label, color = NetKitTheme.colors.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            TERMINAL_PASTE_DELAYS.forEach { value ->
                CheckedChip(delay == value, stringResource(R.string.terminal_paste_delay_value, value.toInt()), { onDelay(value) },
                    Modifier.testTag("ssh_paste_delay_$value"))
            }
        }
    }
}

@Composable
private fun PastePreview(paste: TerminalPaste) {
    val preview = remember(paste) { paste.preview() }
    val colors = NetKitTheme.colors
    Column(Modifier.fillMaxWidth().clip(NetKitShape.nested).background(colors.terminalBackground).padding(Spacing.medium)) {
        @Composable fun PreviewLine(text: String) = Text(text, style = NetKitType.terminal, color = colors.terminalText, maxLines = 3, overflow = TextOverflow.Ellipsis)
        preview.head.forEach { PreviewLine(it) }
        if (preview.omitted > 0) Text(pluralStringResource(R.plurals.terminal_paste_omitted, preview.omitted, preview.omitted),
            style = NetKitType.label, color = TerminalChrome.muted)
        preview.tail.forEach { PreviewLine(it) }
    }
}

/** Progress with Stop while a paste runs; a paste that did not finish stays until the user confirms it. */
@Composable
internal fun TerminalPasteStatus(progress: TerminalPasteProgress, onStop: () -> Unit, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag("ssh_paste_progress"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        val text = when {
            progress.running && progress.block -> pluralStringResource(R.plurals.terminal_paste_running_block, progress.total, progress.total)
            progress.running -> stringResource(R.string.terminal_paste_running, minOf(progress.sent + 1, progress.total), progress.total)
            progress.block -> stringResource(R.string.terminal_paste_stopped_block)
            else -> stringResource(R.string.terminal_paste_stopped, progress.sent, progress.total)
        }
        Text(text, Modifier.weight(1f), style = NetKitType.label, color = TerminalChrome.text)
        if (progress.running) TonalButton(stringResource(R.string.terminal_paste_stop), small = true, onClick = onStop, modifier = Modifier.testTag("ssh_paste_stop"))
        else NeutralButton(stringResource(R.string.ssh_ok), small = true, onClick = onDismiss)
    }
}
