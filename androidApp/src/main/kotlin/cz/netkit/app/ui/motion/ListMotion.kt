package cz.netkit.app.ui.motion

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset

/**
 * Vlna 6 (V8): [LazyItemScope.animateItem] with the motion tokens of docs/design.md §7: items fade in
 * and out (`base` / `fast`) and slide to a new position (`base`) when the list changes. With reduced
 * motion ([LocalReduceMotion]) the item has no animation at all, it simply appears in place.
 */
// It must live on LazyItemScope (animateItem is a member there), so it cannot extend Modifier itself.
@android.annotation.SuppressLint("ModifierFactoryExtensionFunction")
@Composable
fun LazyItemScope.animateListItem(modifier: Modifier = Modifier): Modifier =
    if (LocalReduceMotion.current) modifier
    else modifier.animateItem(
        fadeInSpec = netKitTween<Float>(MotionToken.BASE, false),
        placementSpec = netKitTween<IntOffset>(MotionToken.BASE, false),
        fadeOutSpec = netKitTween<Float>(MotionToken.FAST, false),
    )
