package cz.netkit.app.ssh

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import cz.netkit.app.R
import cz.netkit.app.ui.*
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.ssh.*
import kotlinx.coroutines.delay

@Composable
internal fun WeakAlgorithmsTag() = Tag(stringResource(R.string.ssh_legacy_tag), Tone.WARN)

@Composable
internal fun connectionConfirmation(profile: SshProfile): String =
    if (profile.tunnelOnly) stringResource(R.string.ssh_tunnel_confirm, profile.endpoint)
    else stringResource(R.string.ssh_connect_confirm, profile.endpoint, profile.startupCommand.ifBlank { stringResource(R.string.ssh_none) })

@Composable
internal fun EmptyProfiles(enabled: Boolean, add: () -> Unit, importFile: () -> Unit) {
    Panel {
        EmptyState(stringResource(R.string.ssh_empty), NetKitIcons.Terminal) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                PrimaryButton(stringResource(R.string.ssh_empty_add), onClick = add, enabled = enabled, small = true)
                NeutralButton(stringResource(R.string.ssh_empty_import), onClick = importFile, enabled = enabled, small = true)
            }
        }
    }
}

@Composable
internal fun PasswordTargetDialog(old: SshProfile, draft: SshProfile, save: (SavedPasswordChoice) -> Unit, cancel: () -> Unit) {
    NetKitDialog(onDismiss = cancel, title = stringResource(R.string.ssh_password_target_title), text = {
        Text(stringResource(R.string.ssh_password_target, "${old.username}@${old.endpoint}", "${draft.username}@${draft.endpoint}"))
    }, confirm = {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            PrimaryButton(stringResource(R.string.ssh_password_delete), onClick = { save(SavedPasswordChoice.DELETE) }, small = true)
            NeutralButton(stringResource(R.string.ssh_password_keep), onClick = { save(SavedPasswordChoice.KEEP) }, small = true)
        }
    }, dismiss = { NeutralButton(stringResource(R.string.ssh_cancel), onClick = cancel, small = true) })
}

@Composable
internal fun TunnelPanel(session: SshSessionState, access: SshAccess) {
    val context = LocalContext.current
    val since = session.connectedSince
    var showLogin by remember(session.id, since) { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Panel {
            Text(stringResource(R.string.ssh_tunnel_only), style = NetKitType.panelTitle)
            if (session.connected && since != null) {
                var seconds by remember(since) { mutableLongStateOf((SystemClock.elapsedRealtime() - since) / 1000) }
                LaunchedEffect(since) {
                    while (true) {
                        seconds = (SystemClock.elapsedRealtime() - since) / 1000
                        delay(1000)
                    }
                }
                Hint(stringResource(R.string.ssh_tunnel_elapsed, seconds / 3600, seconds / 60 % 60, seconds % 60))
            }
            session.forwards.forEach { forward ->
                if (forward.kind == SshForwardKind.DYNAMIC && forward.state == SshForwardState.ACTIVE && forward.credentials == null)
                    Tag(stringResource(R.string.ssh_forwards_socks_open_tag), Tone.WARN)
                ForwardDetail(if (showLogin) forward else forward.copy(credentials = null), context, access)
                if (!showLogin && forward.credentials != null) NeutralButton(stringResource(R.string.ssh_tunnel_login),
                    onClick = { access.protect { showLogin = true } }, small = true)
            }
        }
    }
}
