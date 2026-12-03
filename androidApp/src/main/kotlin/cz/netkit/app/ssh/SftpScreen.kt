package cz.netkit.app.ssh

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.netkit.app.R
import cz.netkit.app.ui.*
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.ssh.SFTP_MAX_ENTRIES
import cz.netkit.shared.ssh.SFTP_MAX_NAME
import cz.netkit.shared.ssh.SftpEntry
import cz.netkit.shared.ssh.SftpEntryKind
import cz.netkit.shared.ssh.SftpFailure
import cz.netkit.shared.ssh.displaySftpName
import cz.netkit.shared.ssh.isValidSftpName
import cz.netkit.shared.ssh.sftpProgress

internal fun sftpFailureResource(failure: SftpFailure): Int = when (failure) {
    SftpFailure.NOT_FOUND -> R.string.sftp_error_not_found
    SftpFailure.PERMISSION -> R.string.sftp_error_permission
    SftpFailure.EXISTS -> R.string.sftp_error_exists
    SftpFailure.FAILURE -> R.string.sftp_error_failure
    SftpFailure.TOO_LARGE -> R.string.sftp_error_too_large
    SftpFailure.INVALID_NAME -> R.string.sftp_error_invalid_name
    SftpFailure.CONNECTION -> R.string.sftp_error_connection
    SftpFailure.UNSUPPORTED -> R.string.sftp_error_unsupported
    SftpFailure.CANCELLED -> R.string.sftp_error_cancelled
}

private fun sftpNoticeResource(notice: SftpNotice): Int = when (notice) {
    SftpNotice.DOWNLOADED -> R.string.sftp_notice_downloaded
    SftpNotice.UPLOADED -> R.string.sftp_notice_uploaded
    SftpNotice.RENAMED -> R.string.sftp_notice_renamed
    SftpNotice.DELETED -> R.string.sftp_notice_deleted
    SftpNotice.CREATED -> R.string.sftp_notice_created
}

/** Name dialog for "Nová složka" (entry == null) and "Přejmenovat". */
private data class NameRequest(val entry: SftpEntry?)

/**
 * SFTP browser of the selected session (zadání 42 §2.3). Names are shown through [displaySftpName];
 * every SAF document is picked by the user, nothing is written without that choice.
 */
@Composable
internal fun SftpBrowser(controller: SftpController, onClose: () -> Unit, modifier: Modifier = Modifier,
    onTransfer: (() -> Unit) -> Unit = { it() }) {
    val state by controller.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = NetKitTheme.colors
    var pendingDownload by rememberSaveable { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf<NameRequest?>(null) }
    var deleting by remember { mutableStateOf<SftpEntry?>(null) }
    val download = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val name = pendingDownload; pendingDownload = null
        val entry = state.entries.find { it.name == name }
        if (uri != null && entry != null) onTransfer { controller.download(entry, uri) }
    }
    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onTransfer { controller.upload(uri) } }
    BackHandler(onBack = onClose)
    val busy = state.loading || state.transfer != null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        SubscreenHeader(stringResource(R.string.sftp_title), onBack = onClose)
        Text(state.path?.let(::displaySftpName).orEmpty(), style = FieldMono, color = colors.muted, maxLines = 2,
            overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.testTag("sftp_path"))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = controller::up, enabled = !busy && state.path != null && state.path != "/", modifier = Modifier.testTag("sftp_up")) {
                Icon(NetKitIcons.FolderUp, contentDescription = stringResource(R.string.sftp_up), tint = colors.muted)
            }
            IconButton(onClick = controller::refresh, enabled = !busy && state.path != null, modifier = Modifier.testTag("sftp_refresh")) {
                Icon(NetKitIcons.Refresh, contentDescription = stringResource(R.string.sftp_refresh), tint = colors.muted)
            }
            Spacer(Modifier.weight(1f))
            NeutralButton(stringResource(R.string.sftp_new_folder), small = true, icon = NetKitIcons.Plus, enabled = !busy && state.path != null,
                onClick = { naming = NameRequest(null) }, modifier = Modifier.testTag("sftp_mkdir"))
            PrimaryButton(stringResource(R.string.sftp_upload), small = true, icon = NetKitIcons.Upload, enabled = !busy && state.path != null,
                onClick = {
                    try { upload.launch(arrayOf("*/*")) }
                    catch (_: android.content.ActivityNotFoundException) {
                        android.widget.Toast.makeText(context, R.string.ssh_share_unavailable, android.widget.Toast.LENGTH_LONG).show()
                    }
                }, modifier = Modifier.testTag("sftp_upload"))
        }
        state.transfer?.let { transfer ->
            Panel(Modifier.testTag("sftp_transfer")) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(stringResource(if (transfer.upload) R.string.sftp_uploading else R.string.sftp_downloading, displaySftpName(transfer.name)),
                        style = NetKitType.body, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val fraction = sftpProgress(transfer.done, transfer.total)
                    if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = colors.accent)
                    else LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accent)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(transfer.total?.let { stringResource(R.string.sftp_progress, Formatter.formatShortFileSize(context, transfer.done), Formatter.formatShortFileSize(context, it)) }
                            ?: stringResource(R.string.sftp_progress_unknown, Formatter.formatShortFileSize(context, transfer.done)),
                            Modifier.weight(1f), style = NetKitType.label, color = colors.muted)
                        NeutralButton(stringResource(R.string.sftp_cancel), small = true, onClick = controller::cancelTransfer, modifier = Modifier.testTag("sftp_cancel"))
                    }
                }
            }
        }
        if (state.loading && state.transfer == null) NetKitProgress()
        state.failure?.let { failure ->
            Box(Modifier.testTag("sftp_failure")) { StatusBanner(stringResource(sftpFailureResource(failure)), StatusKind.ERROR) }
        }
        state.notice?.let { notice -> Box(Modifier.testTag("sftp_notice")) { StatusBanner(stringResource(sftpNoticeResource(notice))) } }
        if (state.truncated) Hint(pluralStringResource(R.plurals.sftp_truncated, SFTP_MAX_ENTRIES, SFTP_MAX_ENTRIES))
        if (state.hidden > 0) Hint(pluralStringResource(R.plurals.sftp_hidden, state.hidden, state.hidden))
        LazyColumn(Modifier.weight(1f).testTag("sftp_list")) {
            if (!state.loading && state.path != null && state.entries.isEmpty()) item { EmptyState(stringResource(R.string.sftp_empty), NetKitIcons.Folder) }
            items(state.entries, key = { it.name }) { entry ->
                SftpRow(entry, enabled = !busy, onOpen = { controller.open(entry) },
                    onDownload = {
                        pendingDownload = entry.name
                        try { download.launch(displaySftpName(entry.name)) }
                        catch (_: android.content.ActivityNotFoundException) {
                            pendingDownload = null
                            android.widget.Toast.makeText(context, R.string.ssh_share_unavailable, android.widget.Toast.LENGTH_LONG).show()
                        }
                    },
                    onRename = { naming = NameRequest(entry) }, onDelete = { deleting = entry })
            }
            item { Hint(stringResource(R.string.sftp_limit_note)) }
        }
    }
    naming?.let { request -> NameDialog(request, onCancel = { naming = null }) { name ->
        naming = null
        if (request.entry == null) controller.mkdir(name) else controller.rename(request.entry, name)
    } }
    deleting?.let { entry ->
        ConfirmDialog(stringResource(when (entry.kind) {
            SftpEntryKind.DIRECTORY -> R.string.sftp_delete_dir_confirm
            SftpEntryKind.LINK -> R.string.sftp_delete_link_confirm
            else -> R.string.sftp_delete_file_confirm
        }, displaySftpName(entry.name)), onCancel = { deleting = null }) { controller.delete(entry); deleting = null }
    }
}

@Composable
private fun SftpRow(entry: SftpEntry, enabled: Boolean, onOpen: () -> Unit, onDownload: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val colors = NetKitTheme.colors
    var menu by remember { mutableStateOf(false) }
    val navigable = entry.kind == SftpEntryKind.DIRECTORY || entry.kind == SftpEntryKind.LINK
    val subtitle = when (entry.kind) {
        SftpEntryKind.DIRECTORY -> stringResource(R.string.sftp_directory)
        SftpEntryKind.LINK -> stringResource(R.string.sftp_link)
        SftpEntryKind.FILE -> Formatter.formatShortFileSize(context, entry.size)
        SftpEntryKind.OTHER -> stringResource(R.string.sftp_other)
    }
    val icon = when (entry.kind) {
        SftpEntryKind.DIRECTORY -> NetKitIcons.Folder
        SftpEntryKind.LINK -> NetKitIcons.Link
        else -> NetKitIcons.File
    }
    ListRow(displaySftpName(entry.name), subtitle, icon, onClick = if (navigable && enabled) onOpen else null,
        modifier = Modifier.testTag("sftp_entry_${entry.name.take(64)}"), showDivider = true) {
        Box {
            IconButton(onClick = { menu = true }, enabled = enabled, modifier = Modifier.testTag("sftp_entry_menu_${entry.name.take(64)}")) {
                Icon(NetKitIcons.More, contentDescription = stringResource(R.string.sftp_entry_actions), tint = colors.muted)
            }
            NetKitMenu(expanded = menu, onDismiss = { menu = false }) {
                // A link may point at a file: download follows it on the server (stat), size limit included.
                if (entry.kind == SftpEntryKind.FILE || entry.kind == SftpEntryKind.LINK) DropdownMenuItem(text = { MenuText(stringResource(R.string.sftp_download)) },
                    leadingIcon = { Icon(NetKitIcons.Download, null, Modifier.size(20.dp)) },
                    onClick = { menu = false; onDownload() }, modifier = Modifier.testTag("sftp_download"))
                DropdownMenuItem(text = { MenuText(stringResource(R.string.sftp_rename)) }, onClick = { menu = false; onRename() },
                    modifier = Modifier.testTag("sftp_rename"))
                DropdownMenuItem(text = { MenuText(stringResource(R.string.sftp_delete)) }, onClick = { menu = false; onDelete() },
                    modifier = Modifier.testTag("sftp_delete"))
            }
        }
    }
}

@Composable
private fun NameDialog(request: NameRequest, onCancel: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(request.entry?.name.orEmpty()) }
    val valid = isValidSftpName(name) && name != request.entry?.name
    NetKitDialog(onDismiss = onCancel, title = stringResource(if (request.entry == null) R.string.sftp_new_folder else R.string.sftp_rename),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                OutlinedTextField(name, { name = it.take(SFTP_MAX_NAME) }, label = { Text(stringResource(R.string.sftp_name)) }, singleLine = true,
                    textStyle = FieldMono, shape = NetKitShape.nested, colors = netKitFieldColors(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth().testTag("sftp_name"))
                if (name.isNotEmpty() && !isValidSftpName(name)) Hint(stringResource(R.string.sftp_error_invalid_name))
            }
        },
        confirm = { PrimaryButton(stringResource(if (request.entry == null) R.string.sftp_create else R.string.sftp_save), small = true, enabled = valid,
            onClick = { onConfirm(name) }, modifier = Modifier.testTag("sftp_name_confirm")) },
        dismiss = { NeutralButton(stringResource(R.string.sftp_cancel), small = true, onClick = onCancel) })
}
