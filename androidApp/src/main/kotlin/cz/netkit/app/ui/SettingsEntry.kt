package cz.netkit.app.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.lan.HeaderIconButton
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType

/**
 * Zadání 74: opens Settings over the current tab; back returns to it. Provided by `NetKitApp`; null (a screen hosted
 * elsewhere, instrumentation) = the entries below draw nothing.
 */
val LocalOpenSettings = staticCompositionLocalOf<(() -> Unit)?> { null }

/** "Nastavení" in the ⋮ menu of a tab header (Terminál, WoL); [close] closes that menu first. */
@Composable
fun SettingsMenuItem(close: () -> Unit) {
    val open = LocalOpenSettings.current ?: return
    val colors = NetKitTheme.colors
    DropdownMenuItem(
        text = { Text(stringResource(R.string.settings_title), style = NetKitType.body, color = colors.text) },
        onClick = { close(); open() },
        leadingIcon = { Icon(NetKitIcons.Settings, null, Modifier.size(20.dp)) },
        modifier = Modifier.testTag("menu_settings"),
    )
}

/** The last header button for direct access to Settings (Spektrum, Zařízení, Nástroje). */
@Composable
fun SettingsHeaderButton() {
    val open = LocalOpenSettings.current ?: return
    HeaderIconButton(NetKitIcons.Settings, stringResource(R.string.settings_title), open, Modifier.testTag("header_settings"))
}
