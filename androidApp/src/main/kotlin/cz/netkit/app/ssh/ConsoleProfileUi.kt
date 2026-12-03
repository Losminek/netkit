package cz.netkit.app.ssh

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ui.*
import cz.netkit.shared.ssh.*

@Composable
internal fun consoleType(kind: ConsoleKind) = stringResource(if (kind == ConsoleKind.TELNET) R.string.console_telnet else R.string.console_serial)

@Composable
internal fun ConsoleForm(initial: ConsoleProfile, busy: Boolean, save: (ConsoleProfile) -> Unit, close: () -> Unit) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var number by remember(initial) { mutableStateOf((if (initial.kind == ConsoleKind.TELNET) initial.port else initial.serial.baud).toString()) }
    val serial = draft.serial
    fun preset(s: SerialSettings) { number = s.baud.toString(); draft = draft.copy(serial = s) }
    val profile = if (draft.kind == ConsoleKind.TELNET) draft.copy(port = number.toIntOrNull() ?: 0)
        else draft.copy(serial = serial.copy(baud = number.toIntOrNull() ?: 0))
    NetKitDialog(onDismiss = close, title = consoleType(draft.kind), confirm = {
        PrimaryButton(stringResource(R.string.ssh_save), onClick = { save(profile.copy(group = profile.group?.trim())) }, enabled = profile.valid() && !busy)
    }, dismiss = { NeutralButton(stringResource(R.string.ssh_cancel), onClick = close) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            SshField(draft.name, { draft = draft.copy(name = it.take(100)) }, R.string.ssh_name)
            SshField(draft.group.orEmpty(), { draft = draft.copy(group = it.take(60).ifEmpty { null }) }, R.string.ssh_group)
            if (draft.kind == ConsoleKind.TELNET) {
                SshField(draft.host, { draft = draft.copy(host = it.take(253)) }, R.string.ssh_host, mono = true, hint = R.string.ssh_host_hint)
                SshField(number, { number = it.take(5) }, R.string.ssh_port, number = true)
            } else {
                listOf(SerialSettings.enterprise to R.string.console_preset_enterprise,
                    SerialSettings.mikrotik to R.string.console_preset_mikrotik).forEach { (settings, label) ->
                    FilterChip(selected = profile.serial == settings, onClick = { preset(settings) },
                        label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
                SshField(number, { number = it.take(6) }, R.string.console_baud, number = true)
                ConsoleChoice(stringResource(R.string.console_bits), (5..8).toList(), serial.dataBits, { it.toString() }) {
                    draft = draft.copy(serial = serial.copy(dataBits = it))
                }
                ConsoleChoice(stringResource(R.string.console_parity), SerialParity.entries, serial.parity, {
                    stringResource(when (it) {
                        SerialParity.NONE -> R.string.console_none
                        SerialParity.ODD -> R.string.console_odd
                        SerialParity.EVEN -> R.string.console_even
                        SerialParity.MARK -> R.string.console_mark
                        SerialParity.SPACE -> R.string.console_space
                    })
                }) { draft = draft.copy(serial = serial.copy(parity = it)) }
                ConsoleChoice(stringResource(R.string.console_stop), SerialStopBits.entries, serial.stopBits, {
                    when (it) { SerialStopBits.ONE -> "1"; SerialStopBits.ONE_AND_HALF -> "1.5"; SerialStopBits.TWO -> "2" }
                }) { draft = draft.copy(serial = serial.copy(stopBits = it)) }
                ConsoleChoice(stringResource(R.string.console_flow), listOf(false, true), serial.rtsCts, {
                    stringResource(if (it) R.string.console_rts else R.string.console_none)
                }) { draft = draft.copy(serial = serial.copy(rtsCts = it)) }
            }
        }
    })
}

@Composable
private fun <T> ConsoleChoice(label: String, options: List<T>, value: T, display: @Composable (T) -> String, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text("$label · ${display(value)}")
            Icon(NetKitIcons.ChevronRight, null, Modifier.size(18.dp).rotate(90f))
        }
        NetKitMenu(expanded = open, onDismiss = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(display(option)) }, onClick = { choose(option); open = false })
            }
        }
    }
}

@Composable
internal fun ConsoleConnect(profile: ConsoleProfile, viewModel: SshViewModel, replacement: String?,
    close: () -> Unit) {
    var rememberWarning by remember(profile) { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var ports by remember { mutableStateOf<List<ConsoleUsbPort>>(emptyList()) }
    var selected by remember { mutableStateOf<ConsoleUsbPort?>(null) }
    var loading by remember { mutableStateOf(profile.kind == ConsoleKind.SERIAL) }
    var enumerationFailed by remember { mutableStateOf(false) }
    if (profile.kind == ConsoleKind.SERIAL) LaunchedEffect(refresh) {
        loading = true
        try {
            ports = viewModel.usbPorts()
            selected = ports.singleOrNull()
            enumerationFailed = false
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { ports = emptyList(); selected = null; enumerationFailed = true }
        finally { loading = false }
    }
    NetKitDialog(onDismiss = close, title = profile.name, confirm = {
        PrimaryButton(stringResource(R.string.ssh_connect), enabled = profile.kind == ConsoleKind.TELNET || (!loading && selected != null),
            onClick = { viewModel.connectConsole(profile, selected, warningAccepted = true, remember = rememberWarning, replacement = replacement); close() })
    }, dismiss = { NeutralButton(stringResource(R.string.ssh_cancel), onClick = close) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if (profile.kind == ConsoleKind.TELNET) {
                Text(stringResource(R.string.console_endpoint, profile.host, profile.port))
                if (!profile.skipTelnetWarning) {
                    Text(stringResource(R.string.console_warning))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = rememberWarning, onCheckedChange = { rememberWarning = it })
                        Text(stringResource(R.string.console_skip_warning))
                    }
                }
            } else {
                Text(stringResource(R.string.console_select_port))
                ports.forEach { port ->
                    if (port == selected) TonalButton(port.label, onClick = { selected = port })
                    else NeutralButton(port.label, onClick = { selected = port })
                }
                if (!loading && ports.isEmpty()) Text(stringResource(if (enumerationFailed) R.string.console_usb_error else R.string.console_no_usb))
                NeutralButton(stringResource(R.string.console_refresh), enabled = !loading, onClick = { refresh++ })
            }
        }
    })
}
