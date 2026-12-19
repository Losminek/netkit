package cz.netkit.app.ssh

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import cz.netkit.app.R
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.Spacing
import cz.netkit.shared.ssh.TERMINAL_REPEATING_KEYS
import cz.netkit.shared.ssh.TerminalKey
import cz.netkit.shared.ssh.repeatTerminalKey
import kotlinx.coroutines.launch

/** What the key rows need from the terminal; Ctrl and Alt are one-shot modifiers owned by the caller. */
internal class TerminalKeyActions(
    val control: Boolean, val alt: Boolean, val more: Boolean,
    val toggleControl: () -> Unit, val toggleAlt: () -> Unit, val toggleMore: () -> Unit,
    /** key, shift */
    val key: (TerminalKey, Boolean) -> Unit,
    /** Held key with the modifiers that were on when the finger went down; a full queue only skips a repeat. */
    val repeat: (key: TerminalKey, control: Boolean, alt: Boolean) -> Unit,
    /** text, control */
    val text: (String, Boolean) -> Unit,
)

/** Main key row and, on demand, the second one. Order is fixed (zadání 72). */
@Composable
internal fun TerminalKeyRows(actions: TerminalKeyActions, enabled: Boolean) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
        KeyPill(stringResource(R.string.ssh_ctrl), actions.toggleControl, active = actions.control, description = stringResource(R.string.terminal_key_ctrl))
        KeyPill(stringResource(R.string.ssh_alt), actions.toggleAlt, active = actions.alt, description = stringResource(R.string.terminal_key_alt))
        SpecialKey(R.string.ssh_esc, R.string.terminal_key_esc, TerminalKey.ESCAPE, actions, enabled)
        SpecialKey(R.string.ssh_tab, R.string.terminal_key_tab, TerminalKey.TAB, actions, enabled)
        TextKey(R.string.terminal_question, R.string.terminal_key_question, "?", actions, enabled)
        TextKey(R.string.ssh_pipe, R.string.terminal_key_pipe, "|", actions, enabled)
        TextKey(R.string.terminal_ctrl_c, R.string.terminal_key_ctrl_c, "c", actions, enabled, control = true)
        TextKey(R.string.terminal_ctrl_z, R.string.terminal_key_ctrl_z, "z", actions, enabled, control = true)
        SpecialKey(R.string.ssh_up, R.string.terminal_key_up, TerminalKey.UP, actions, enabled)
        SpecialKey(R.string.ssh_down, R.string.terminal_key_down, TerminalKey.DOWN, actions, enabled)
        SpecialKey(R.string.ssh_left, R.string.terminal_key_left, TerminalKey.LEFT, actions, enabled)
        SpecialKey(R.string.ssh_right, R.string.terminal_key_right, TerminalKey.RIGHT, actions, enabled)
        SpecialKey(R.string.ssh_enter, R.string.terminal_key_enter, TerminalKey.ENTER, actions, enabled, Modifier.testTag("ssh_enter"))
        SpecialKey(R.string.ssh_backspace, R.string.terminal_key_backspace, TerminalKey.BACKSPACE, actions, enabled)
        KeyPill(stringResource(R.string.ssh_more_keys), actions.toggleMore, active = actions.more, icon = NetKitIcons.More)
    }
    if (actions.more) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
        SpecialKey(R.string.ssh_home, R.string.terminal_key_home, TerminalKey.HOME, actions, enabled)
        SpecialKey(R.string.ssh_end, R.string.terminal_key_end, TerminalKey.END, actions, enabled)
        SpecialKey(R.string.ssh_page_up, R.string.terminal_key_page_up, TerminalKey.PAGE_UP, actions, enabled)
        SpecialKey(R.string.ssh_page_down, R.string.terminal_key_page_down, TerminalKey.PAGE_DOWN, actions, enabled)
        SpecialKey(R.string.ssh_key_insert, R.string.terminal_key_insert, TerminalKey.INSERT, actions, enabled)
        SpecialKey(R.string.ssh_key_delete, R.string.terminal_key_delete, TerminalKey.DELETE, actions, enabled)
        KeyPill(stringResource(R.string.ssh_shift_tab), { actions.key(TerminalKey.TAB, true) }, enabled = enabled,
            description = stringResource(R.string.terminal_key_shift_tab))
        TextKey(R.string.ssh_tilde, R.string.terminal_key_tilde, "~", actions, enabled)
        TextKey(R.string.ssh_slash, R.string.terminal_key_slash, "/", actions, enabled)
        TerminalKey.entries.filter { it >= TerminalKey.F1 }.forEachIndexed { index, key ->
            KeyPill(stringResource(R.string.ssh_function_key, index + 1), { actions.key(key, false) }, enabled = enabled,
                description = stringResource(R.string.terminal_key_function, index + 1))
        }
    }
}

@Composable
private fun TextKey(label: Int, description: Int, text: String, actions: TerminalKeyActions, enabled: Boolean, control: Boolean = false) {
    KeyPill(stringResource(label), { actions.text(text, control) }, enabled = enabled, description = stringResource(description))
}

@Composable
private fun SpecialKey(label: Int, description: Int, key: TerminalKey, actions: TerminalKeyActions, enabled: Boolean, modifier: Modifier = Modifier) {
    val interactions = remember { MutableInteractionSource() }
    KeyPill(stringResource(label), { actions.key(key, false) }, modifier, enabled = enabled, description = stringResource(description),
        interactionSource = interactions,
        gesture = if (enabled && key in TERMINAL_REPEATING_KEYS) Modifier.repeatWhileHeld(key, actions, interactions) else Modifier)
}

/**
 * A tap sends the key on release, like the other pills, so scrolling the row never types. Holding repeats it and the
 * release then adds nothing. This inner handler consumes the touch; the pill's own click stays for TalkBack and keyboards.
 * Leaving the composition or disabling the key ends the pointer handler and with it the repeat.
 */
@Composable
private fun Modifier.repeatWhileHeld(key: TerminalKey, actions: TerminalKeyActions, interactions: MutableInteractionSource): Modifier {
    val current by rememberUpdatedState(actions)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    return pointerInput(key, lifecycle) {
        detectTapGestures(onPress = { offset ->
            val control = current.control
            val alt = current.alt
            val press = PressInteraction.Press(offset)
            interactions.tryEmit(press)
            var repeated = false
            var released = false
            val repeat = scope.launch {
                repeatTerminalKey({ lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }) {
                    repeated = true
                    current.repeat(key, control, alt)
                }
            }
            try { released = tryAwaitRelease() }
            finally {
                repeat.cancel()
                interactions.tryEmit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
            }
            if (released && !repeated) current.key(key, false)
        })
    }
}
