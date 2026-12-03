package cz.netkit.app.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import cz.netkit.app.R
import cz.netkit.app.ui.NetKitDialog
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.update.UpdateInfo

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun UpdateDialog(info: UpdateInfo, onClose: () -> Unit, onDismissVersion: () -> Unit) {
    val context = LocalContext.current
    val language = LocalConfiguration.current.locales[0].language
    NetKitDialog(
        modifier = Modifier.testTag("update_dialog"),
        onDismiss = onClose,
        title = stringResource(R.string.update_available_title, info.versionName),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                info.notesFor(language)?.let { Text(it, style = NetKitType.body) }
                // Secondary action of the dialog body (not a third dialog button): hide this version.
                TextButton(onClick = onDismissVersion, modifier = Modifier.testTag("update_dialog_dismiss"), shape = NetKitShape.buttonSmall) {
                    Text(stringResource(R.string.update_dialog_dismiss_version), style = NetKitType.body, color = NetKitTheme.colors.accent)
                }
            }
        },
        confirm = {
            PrimaryButton(stringResource(R.string.update_download), {
                openLink(context, localizedUpdateUrl(info.openUrl, language))
                onClose()
            }, Modifier.testTag("update_dialog_download"), small = true)
        },
        dismiss = {
            NeutralButton(stringResource(R.string.update_dialog_close), onClose, Modifier.testTag("update_dialog_close"), small = true)
        },
    )
}
