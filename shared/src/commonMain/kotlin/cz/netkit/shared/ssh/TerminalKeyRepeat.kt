package cz.netkit.shared.ssh

import kotlinx.coroutines.delay

const val TERMINAL_KEY_REPEAT_DELAY = 400L
const val TERMINAL_KEY_REPEAT_INTERVAL = 60L

/** Arrows and Backspace: the only keys of the bar where holding is useful and safe. */
val TERMINAL_REPEATING_KEYS: Set<TerminalKey> =
    setOf(TerminalKey.UP, TerminalKey.DOWN, TerminalKey.LEFT, TerminalKey.RIGHT, TerminalKey.BACKSPACE)

/** Runs while a key is held; the caller cancels it on release. Ends by itself once [active] is false (disconnected). */
suspend fun repeatTerminalKey(active: () -> Boolean, send: () -> Unit) {
    delay(TERMINAL_KEY_REPEAT_DELAY)
    while (active()) {
        send()
        delay(TERMINAL_KEY_REPEAT_INTERVAL)
    }
}
