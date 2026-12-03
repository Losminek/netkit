package cz.netkit.app.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ssh.netKitRadioColors
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitColors
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.ui.theme.dynamicColorSupported
import cz.netkit.app.ui.theme.dynamicMaterialScheme
import cz.netkit.app.ui.theme.netKitColors
import cz.netkit.shared.settings.AppColorScheme

/** Name and one-line description of a colour scheme in the picker. */
internal data class SchemeLabel(@StringRes val title: Int, @StringRes val detail: Int)

internal fun schemeLabel(scheme: AppColorScheme): SchemeLabel = when (scheme) {
    AppColorScheme.NETKIT -> SchemeLabel(R.string.settings_scheme_netkit, R.string.settings_scheme_netkit_detail)
    AppColorScheme.DYNAMIC -> SchemeLabel(R.string.settings_scheme_dynamic, R.string.settings_scheme_dynamic_detail)
    AppColorScheme.OCEAN -> SchemeLabel(R.string.settings_scheme_ocean, R.string.settings_scheme_ocean_detail)
    AppColorScheme.ORCHID -> SchemeLabel(R.string.settings_scheme_orchid, R.string.settings_scheme_orchid_detail)
    AppColorScheme.GRAPHITE -> SchemeLabel(R.string.settings_scheme_graphite, R.string.settings_scheme_graphite_detail)
}

/** Test tag of the picker row for [scheme], e.g. `settings_scheme_ocean`. */
internal fun schemeTag(scheme: AppColorScheme) = "settings_scheme_" + scheme.name.lowercase()

/**
 * Colour scheme picker (zadání 55 §3): one radio row per scheme with a small preview drawn in the
 * scheme's own tokens for the current mode and "Čistě černá" setting, so the choice is visible
 * before it is made. Choosing applies at once (the settings flow recomposes the theme). Dynamic
 * stays listed below Android 12 but is disabled with the reason as its description.
 */
@Composable
internal fun ColorSchemePicker(selected: AppColorScheme, pureBlack: Boolean, onSelect: (AppColorScheme) -> Unit) {
    val current = NetKitTheme.colors
    val dark = current.isDark
    val context = LocalContext.current
    val dynamicSupported = dynamicColorSupported()
    val dynamic = remember(dark, context) { dynamicMaterialScheme(context, dark) }
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (scheme in AppColorScheme.entries) {
            val enabled = scheme != AppColorScheme.DYNAMIC || dynamicSupported
            val label = schemeLabel(scheme)
            val detail = if (enabled) label.detail else R.string.settings_scheme_dynamic_unsupported
            val preview = remember(scheme, dark, pureBlack, dynamic) { netKitColors(scheme, dark, pureBlack, dynamic) }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(NetKitShape.nested)
                    .selectable(selected = scheme == selected, enabled = enabled, role = Role.RadioButton) { onSelect(scheme) }
                    .padding(horizontal = Spacing.tiny, vertical = Spacing.tiny)
                    .testTag(schemeTag(scheme)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            ) {
                SchemeSwatch(preview, current.border, Modifier.alpha(if (enabled) 1f else 0.4f))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(label.title), style = NetKitType.body, color = if (enabled) current.text else current.dim)
                    Text(stringResource(detail), style = NetKitType.label, color = current.muted)
                }
                RadioButton(selected = scheme == selected, onClick = null, enabled = enabled, colors = netKitRadioColors())
            }
        }
    }
}

/**
 * Miniature screen in [preview] tokens: background, a card with a text and a muted line, the
 * accent pill and the "ok" dot. Decorative only; the row's text carries the meaning for TalkBack.
 */
@Composable
private fun SchemeSwatch(preview: NetKitColors, outline: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.size(width = 56.dp, height = 44.dp).clip(NetKitShape.nested).background(preview.background)
            .border(1.dp, outline, NetKitShape.nested).padding(6.dp),
    ) {
        Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(preview.surface).padding(5.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(Modifier.fillMaxWidth(0.75f).height(4.dp).clip(NetKitShape.pill).background(preview.text))
            Box(Modifier.fillMaxWidth(0.5f).height(4.dp).clip(NetKitShape.pill).background(preview.muted))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 16.dp, height = 6.dp).clip(NetKitShape.pill).background(preview.accent))
                Box(Modifier.size(6.dp).clip(NetKitShape.pill).background(preview.ok))
            }
        }
    }
}
