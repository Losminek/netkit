package cz.netkit.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.netkit.shared.nav.isShortWindow
import cz.netkit.shared.nav.useTwoPanes

@Composable
internal fun shortWindow(): Boolean {
    val height = LocalWindowInfo.current.containerSize.height
    return isShortWindow(with(LocalDensity.current) { height.toDp().value.toInt() })
}

// A remeasure can clamp the scroll offset to zero without any movement towards the top.
internal fun headerAfterScroll(compact: Boolean, leftScrolled: Boolean, rightScrolled: Boolean,
    towardStart: Boolean): Boolean = leftScrolled || rightScrolled || (compact && !towardStart)

@Composable
internal fun ScrollingHeaderColumn(
    modifier: Modifier,
    left: LazyListState,
    right: LazyListState? = null,
    header: (@Composable (Boolean) -> Unit)?,
    content: @Composable () -> Unit,
) {
    if (header == null) {
        Column(modifier) { content() }
        return
    }
    var compact by remember(left, right) { mutableStateOf(left.canScrollBackward || right?.canScrollBackward == true) }
    // Accessibility and programmatic scrolling may bypass nested scroll. A pane that
    // returns to offset zero and can still scroll forward reached the top without a clamp.
    LaunchedEffect(left, right) {
        var previous = false to false
        snapshotFlow { left.canScrollBackward to (right?.canScrollBackward == true) }.collect { panes ->
            val returned = (previous.first && !panes.first && left.canScrollForward) ||
                (previous.second && !panes.second && right?.canScrollForward == true)
            compact = headerAfterScroll(compact, panes.first, panes.second, towardStart = returned)
            previous = panes
        }
    }
    val connection = remember(left, right) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                compact = headerAfterScroll(compact, left.canScrollBackward, right?.canScrollBackward == true,
                    towardStart = consumed.y > 0f || available.y > 0f)
                return Offset.Zero
            }
        }
    }
    Column(modifier.nestedScroll(connection)) {
        Box(Modifier.padding(horizontal = Spacing.normal)) { header(shortWindow() || compact) }
        content()
    }
}

/** Both lists only present state. Screen lifecycle and launchers belong above this layout. */
@Composable
internal fun AdaptiveLists(
    modifier: Modifier,
    padding: PaddingValues,
    spacing: Dp = 0.dp,
    header: (@Composable (compact: Boolean) -> Unit)? = null,
    first: LazyListScope.() -> Unit,
    second: LazyListScope.() -> Unit,
) {
    val window = LocalWindowInfo.current.containerSize
    val split = with(LocalDensity.current) {
        useTwoPanes(window.width.toDp().value.toInt(), window.height.toDp().value.toInt())
    }
    val left = rememberLazyListState()
    val right = rememberLazyListState()
    ScrollingHeaderColumn(modifier, left, right.takeIf { split }, header) {
        Row(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f), state = left, contentPadding = padding,
                verticalArrangement = Arrangement.spacedBy(spacing)) {
                first()
                if (!split) second()
            }
            if (split) LazyColumn(Modifier.weight(1f), state = right, contentPadding = padding,
                verticalArrangement = Arrangement.spacedBy(spacing), content = second)
        }
    }
}
