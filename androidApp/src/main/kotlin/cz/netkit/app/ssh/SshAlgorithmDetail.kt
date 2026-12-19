package cz.netkit.app.ssh

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.copyFeedback
import cz.netkit.app.ui.copyPlainText
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.ssh.SshAlgorithmCategory
import cz.netkit.shared.ssh.SshAlgorithmDirection
import cz.netkit.shared.ssh.SshAlgorithmMismatch
import cz.netkit.shared.ssh.SshAlgorithmMismatchLabels
import cz.netkit.shared.ssh.formatSshAlgorithmMismatch
import cz.netkit.shared.ssh.sshAlgorithmMismatchHeading

/** Localized labels for the shared formatter (vlna 6 F5). */
internal fun sshAlgorithmMismatchLabels(resources: Resources) = SshAlgorithmMismatchLabels(
    title = resources.getString(R.string.ssh_algo_title),
    category = { category -> resources.getString(when (category) {
        SshAlgorithmCategory.KEX -> R.string.ssh_algo_cat_kex
        SshAlgorithmCategory.HOST_KEY -> R.string.ssh_algo_cat_host_key
        SshAlgorithmCategory.CIPHER -> R.string.ssh_algo_cat_cipher
        SshAlgorithmCategory.MAC -> R.string.ssh_algo_cat_mac
        SshAlgorithmCategory.COMPRESSION -> R.string.ssh_algo_cat_compression
        SshAlgorithmCategory.OTHER -> R.string.ssh_algo_cat_other
    }) },
    direction = { direction -> resources.getString(if (direction == SshAlgorithmDirection.CLIENT_TO_SERVER) R.string.ssh_algo_dir_c2s else R.string.ssh_algo_dir_s2c) },
    server = resources.getString(R.string.ssh_algo_server),
    permitted = resources.getString(R.string.ssh_algo_permitted),
    none = resources.getString(R.string.ssh_algo_none),
    omitted = { count -> resources.getQuantityString(R.plurals.ssh_algo_omitted, count, count) },
    policyNote = resources.getString(R.string.ssh_algo_policy),
)

/**
 * Detail under the ALGORITHMS banner: which list failed (always visible), what the server offers and
 * what NetKit permits (expandable, selectable), and a Copy action for a ticket or the server admin.
 * The policy is not changed and there is no "allow anyway" action.
 */
@Composable
internal fun SshAlgorithmMismatchDetail(mismatch: SshAlgorithmMismatch, legacyHintProfile: String?) {
    val context = LocalContext.current
    val defaults = sshAlgorithmMismatchLabels(LocalResources.current)
    val labels = if (legacyHintProfile != null) defaults.copy(policyNote = stringResource(R.string.ssh_algo_legacy_hint, legacyHintProfile)) else defaults
    val colors = NetKitTheme.colors
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(NetKitShape.nested).background(colors.surface2)
        .padding(horizontal = 14.dp, vertical = Spacing.small).testTag("ssh_algo_detail"),
        verticalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
        Text(sshAlgorithmMismatchHeading(mismatch, labels), style = NetKitType.panelTitle, color = colors.text)
        if (!expanded && legacyHintProfile != null) Hint(labels.policyNote)
        if (expanded) SelectionContainer {
            Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
                Text(labels.server, style = NetKitType.label, color = colors.muted)
                Text(mismatch.serverOffer.joinToString(", ").ifEmpty { labels.none }, style = NetKitType.address, color = colors.text)
                if (mismatch.serverOmitted > 0) Text(labels.omitted(mismatch.serverOmitted), style = NetKitType.label, color = colors.muted)
                Text(labels.permitted, style = NetKitType.label, color = colors.muted)
                Text(mismatch.permitted.joinToString(", ").ifEmpty { labels.none }, style = NetKitType.address, color = colors.text)
                Text(labels.policyNote, style = NetKitType.label, color = colors.muted)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            NeutralButton(stringResource(if (expanded) R.string.ssh_algo_hide else R.string.ssh_algo_show), { expanded = !expanded },
                Modifier.testTag("ssh_algo_toggle"), small = true)
            val clipLabel = stringResource(R.string.app_name)
            NeutralButton(stringResource(R.string.ssh_algo_copy), {
                copyFeedback(context, copyPlainText(context, clipLabel, formatSshAlgorithmMismatch(mismatch, labels), sensitive = false))
            }, Modifier.testTag("ssh_algo_copy"), small = true)
        }
    }
}
