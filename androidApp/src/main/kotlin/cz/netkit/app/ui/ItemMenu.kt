package cz.netkit.app.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import cz.netkit.app.BuildConfig
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType

/**
 * One action of a list item menu (vlna 6, V2). [description] is the TalkBack name with the item
 * identity ("Upravit profil NAS"); the menu shows the short [label]. [destructive] actions (Smazat)
 * sit last, behind a divider, in `err`. [testTag] goes on the menu item.
 */
@Immutable
data class ItemAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val testTag: String? = null,
    val description: String? = null,
)

/**
 * The ⋮ button of a list item and its menu (docs/design.md §5 "Menu položky"): edit, pin, move,
 * and separated delete. [expanded] is hoisted, so a long press on the item opens the same menu.
 */
@Composable
fun ItemActionsMenu(actions: List<ItemAction>, expanded: Boolean, onExpandedChange: (Boolean) -> Unit,
    buttonDescription: String, buttonTestTag: String, modifier: Modifier = Modifier) {
    val colors = NetKitTheme.colors
    Box(modifier) {
        IconButton(onClick = { onExpandedChange(true) }, modifier = Modifier.testTag(buttonTestTag)) {
            Icon(NetKitIcons.More, buttonDescription, tint = colors.muted)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { onExpandedChange(false) }, shape = NetKitShape.nested,
            containerColor = colors.surface2, tonalElevation = 0.dp,
            modifier = Modifier.semantics { testTagsAsResourceId = BuildConfig.DEBUG }) {
            val (regular, destructive) = actions.partition { !it.destructive }
            regular.forEach { ItemMenuEntry(it) { onExpandedChange(false) } }
            if (regular.isNotEmpty() && destructive.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp), thickness = 1.dp, color = colors.divider)
            }
            destructive.forEach { ItemMenuEntry(it) { onExpandedChange(false) } }
        }
    }
}

@Composable
private fun ItemMenuEntry(action: ItemAction, close: () -> Unit) {
    val colors = NetKitTheme.colors
    val ink = when {
        !action.enabled -> colors.dim
        action.destructive -> colors.err
        else -> colors.text
    }
    DropdownMenuItem(
        text = { Text(action.label, style = NetKitType.body, color = ink) },
        onClick = { close(); action.onClick() }, enabled = action.enabled,
        leadingIcon = { Icon(action.icon, null, Modifier.size(18.dp), tint = if (action.destructive && action.enabled) colors.err else
            if (action.enabled) colors.muted else colors.dim) },
        modifier = Modifier
            .then(action.testTag?.let { Modifier.testTag(it) } ?: Modifier)
            .then(action.description?.let { description -> Modifier.semantics { contentDescription = description } } ?: Modifier),
    )
}

/**
 * Long press and TalkBack for a list item (V2): a long press opens the item menu ([onOpenMenu]) with
 * the long-press haptic; TalkBack gets the enabled actions as custom actions on the item, so they do
 * not need the popup. Put it on the merged text block of the item.
 */
@Composable
fun Modifier.itemActions(actions: List<ItemAction>, menuLabel: String, onOpenMenu: () -> Unit): Modifier {
    val haptics = rememberNetKitHaptics()
    val open by rememberUpdatedState(onOpenMenu)
    val current by rememberUpdatedState(actions)
    return this
        .pointerInput(Unit) { detectTapGestures(onLongPress = { haptics.perform(NetKitHaptic.LONG_PRESS); open() }) }
        .semantics {
            onLongClick(menuLabel) { open(); true }
            customActions = current.filter { it.enabled }.map { action ->
                CustomAccessibilityAction(action.description ?: action.label) { action.onClick(); true }
            }
        }
}
