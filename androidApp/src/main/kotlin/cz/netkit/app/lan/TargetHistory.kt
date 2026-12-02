package cz.netkit.app.lan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.netkit.app.BuildConfig
import cz.netkit.app.R
import cz.netkit.app.ui.Eyebrow
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.lan.TARGET_LABEL_LIMIT
import cz.netkit.shared.lan.TargetField
import cz.netkit.shared.lan.ToolTargets
import cz.netkit.shared.lan.targetFits

/**
 * Zadání 48: a tool's target field with the shared history and favourites behind the clock icon.
 * The menu offers only entries the tool accepts; starring asks for an optional label.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TargetInput(value: String, onChange: (String) -> Unit, label: Int, enabled: Boolean, field: TargetField,
    targets: ToolTargets, viewModel: LanViewModel, modifier: Modifier = Modifier) {
    val colors = NetKitTheme.colors
    var open by remember { mutableStateOf(false) }
    var starring by rememberSaveable { mutableStateOf<String?>(null) }
    val suggestions = remember(targets, field) { targets.suggestions(field) }
    val current = value.trim()
    val canStar = remember(current, field) { targetFits(field, current) }
    val starred = remember(targets, current) { targets.isFavorite(current) }
    Field(value, onChange, label, enabled, modifier, mono = true, trailing = {
        Box {
            IconButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.testTag("target_history")) {
                Icon(NetKitIcons.History, stringResource(R.string.tools48_history_open), tint = colors.muted)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = colors.surface2,
                modifier = Modifier.widthIn(max = 360.dp).semantics { testTagsAsResourceId = BuildConfig.DEBUG }) {
                if (canStar) DropdownMenuItem(
                    text = { Text(stringResource(if (starred) R.string.tools48_unstar else R.string.tools48_star), style = NetKitType.body) },
                    leadingIcon = { Icon(if (starred) NetKitIcons.StarFilled else NetKitIcons.Star, null, tint = colors.accent) },
                    modifier = Modifier.testTag("target_star"),
                    onClick = { open = false; if (starred) viewModel.unstarTarget(current) else starring = current })
                val favorites = suggestions.filter { it.favorite }
                val recent = suggestions.filterNot { it.favorite }
                if (suggestions.isEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.tools48_history_empty), style = NetKitType.body,
                    color = colors.muted) }, enabled = false, onClick = {})
                if (favorites.isNotEmpty()) Eyebrow(stringResource(R.string.tools48_favorites), Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small))
                favorites.forEach { item ->
                    DropdownMenuItem(
                        text = { TargetText(item.label.ifEmpty { item.value }, item.value.takeIf { item.label.isNotEmpty() }) },
                        leadingIcon = { Icon(NetKitIcons.StarFilled, null, tint = colors.accent) },
                        trailingIcon = {
                            IconButton(onClick = { viewModel.unstarTarget(item.value) }) {
                                Icon(NetKitIcons.Close, stringResource(R.string.tools48_unstar_item, item.label.ifEmpty { item.value }), tint = colors.muted)
                            }
                        },
                        modifier = Modifier.testTag("target_item_${item.value}"),
                        onClick = { open = false; onChange(item.value) })
                }
                if (recent.isNotEmpty()) Eyebrow(stringResource(R.string.tools48_recent), Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small))
                recent.forEach { item ->
                    DropdownMenuItem(text = { TargetText(item.value, null) },
                        leadingIcon = { Icon(NetKitIcons.History, null, tint = colors.muted) },
                        modifier = Modifier.testTag("target_item_${item.value}"),
                        onClick = { open = false; onChange(item.value) })
                }
                HorizontalDivider(color = colors.divider)
                DropdownMenuItem(text = { Text(stringResource(R.string.tools48_clear_history), style = NetKitType.body) },
                    enabled = targets.recent.isNotEmpty(), modifier = Modifier.testTag("target_clear_history"),
                    onClick = { open = false; viewModel.clearTargetHistory() })
            }
        }
    })
    starring?.let { target -> FavoriteDialog(target, { starring = null }) { name -> starring = null; viewModel.starTarget(target, name) } }
}

@Composable
private fun TargetText(title: String, subtitle: String?) {
    val colors = NetKitTheme.colors
    Column {
        Text(title, style = if (subtitle == null) NetKitType.addressFor(NetKitType.body) else NetKitType.body, color = colors.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        subtitle?.let { Text(it, style = NetKitType.addressFor(NetKitType.label), color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FavoriteDialog(target: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val colors = NetKitTheme.colors
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, containerColor = colors.surface, shape = NetKitShape.card,
        titleContentColor = colors.text, textContentColor = colors.text,
        modifier = Modifier.semantics { testTagsAsResourceId = BuildConfig.DEBUG },
        title = { Text(stringResource(R.string.tools48_star_title), style = NetKitType.panelTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Text(target, style = NetKitType.addressFor(NetKitType.value), color = colors.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Field(name, { name = it.take(TARGET_LABEL_LIMIT) }, R.string.tools48_star_label, true, Modifier.testTag("target_favorite_label"))
                Text(stringResource(R.string.tools48_local_only), style = NetKitType.label, color = colors.muted)
            }
        },
        confirmButton = { PrimaryButton(stringResource(R.string.tools48_star_save), { onSave(name) }, Modifier.testTag("target_favorite_save"), small = true) },
        dismissButton = { NeutralButton(stringResource(R.string.lan_cancel), onDismiss, small = true) },
    )
}
