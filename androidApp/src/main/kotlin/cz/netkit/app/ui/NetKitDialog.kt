package cz.netkit.app.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import cz.netkit.app.BuildConfig
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType

/** The one dialog title style (vlna 6, V7): Manrope 700, 20/26, −0,02 em (from `screenTitle`). */
val NetKitDialogTitle: TextStyle = NetKitType.screenTitle.copy(fontSize = 20.sp, lineHeight = 26.sp)

/**
 * The one NetKit dialog (vlna 6, V7; docs/design.md §5 "Dialog"): `surface` background without a
 * tonal tint, the card shape (radius 16), [NetKitDialogTitle], content in `text`, and the buttons
 * as [confirm] = [PrimaryButton] (small) and [dismiss] = [NeutralButton] (small); a destructive
 * confirm keeps the primary button, the title or text says what will be lost. Tags inside stay
 * exposed as resource ids for the instrumentation (debug builds), [modifier] carries the dialog tag.
 */
@Composable
fun NetKitDialog(
    onDismiss: () -> Unit,
    confirm: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismiss: (@Composable () -> Unit)? = null,
    title: String? = null,
    titleColor: Color = NetKitTheme.colors.text,
    properties: DialogProperties = DialogProperties(),
    text: @Composable () -> Unit,
) {
    val colors = NetKitTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss, confirmButton = confirm, dismissButton = dismiss,
        modifier = modifier.semantics { testTagsAsResourceId = BuildConfig.DEBUG },
        title = title?.let { { Text(it, style = NetKitDialogTitle, color = titleColor) } },
        text = text, shape = NetKitShape.card, containerColor = colors.surface, tonalElevation = 0.dp,
        titleContentColor = colors.text, textContentColor = colors.text, properties = properties,
    )
}
