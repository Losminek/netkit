package cz.netkit.shared.ssh

/**
 * Gives an echo-enabled console's grid complete remote tokens. A local write can then use the grid between
 * reads, even in the middle of a CSI, window title or UTF-16 pair. TerminalBuffer still interprets the tokens
 * and produces all replies. Ignored strings consume constant space, including across reads.
 */
internal class ConsoleRemoteOutput {
    private enum class State { TEXT, ESC, INTERMEDIATE, CSI, OSC, OSC_ESC, STRING, STRING_ESC }
    private var state = State.TEXT
    private val pending = StringBuilder()
    private var length = 0
    private var high: Char? = null

    fun complete(text: String): String = buildString {
        for (char in text) {
            val first = high
            if (first != null) {
                high = null
                if (char.isLowSurrogate()) {
                    accept(0x10000 + ((first.code - 0xD800) shl 10) + char.code - 0xDC00, this)
                    continue
                }
                accept(0xFFFD, this)
            }
            if (char.isHighSurrogate()) high = char
            else accept(if (char.isLowSurrogate()) 0xFFFD else char.code, this)
        }
    }

    private fun escape() {
        pending.clear()
        pending.append('\u001b')
        length = 1
        state = State.ESC
    }

    private fun accept(code: Int, out: StringBuilder) {
        if (code == 0x18 || code == 0x1A) {
            state = State.TEXT
            pending.clear()
            return
        }
        when (state) {
            State.TEXT -> if (code == 0x1B) escape() else out.appendCodePoint(code)
            State.ESC, State.CSI, State.INTERMEDIATE -> when {
                code == 0x1B -> escape()
                code < 0x20 -> out.appendCodePoint(code) // C0 takes effect even inside CSI.
                state == State.ESC -> {
                    pending.appendCodePoint(code)
                    state = if (code in 0x20..0x2F) State.INTERMEDIATE else {
                        length++
                        when (code.toChar()) {
                            '[' -> State.CSI
                            ']' -> State.OSC
                            'P', 'X', '^', '_' -> State.STRING
                            else -> { out.append(pending); State.TEXT }
                        }
                    }
                }
                state == State.INTERMEDIATE -> {
                    if (code !in 0x20..0x2F) {
                        out.append(pending).appendCodePoint(code)
                        state = State.TEXT
                    } else if (++length > TerminalBuffer.MAX_SEQUENCE) state = State.TEXT
                    // TerminalBuffer uses only the first intermediate.
                }
                else -> {
                    appendBounded(code)
                    if (code in 0x40..0x7E) finish(out)
                }
            }
            State.OSC -> when (code) {
                0x07 -> { if (length <= TerminalBuffer.MAX_SEQUENCE) pending.append('\u0007'); finish(out) }
                0x1B -> state = State.OSC_ESC
                in 0..31 -> Unit
                else -> appendBounded(code)
            }
            State.OSC_ESC -> if (code == '\\'.code) {
                if (length <= TerminalBuffer.MAX_SEQUENCE) pending.append("\u001b\\")
                finish(out)
            } else {
                escape()
                accept(code, out)
            }
            State.STRING -> when (code) {
                0x07 -> state = State.TEXT
                0x1B -> state = State.STRING_ESC
            }
            State.STRING_ESC -> state = if (code == '\\'.code) State.TEXT else State.STRING
        }
    }

    private fun appendBounded(code: Int) {
        if (length > TerminalBuffer.MAX_SEQUENCE) return
        if (++length <= TerminalBuffer.MAX_SEQUENCE) pending.appendCodePoint(code)
    }

    private fun finish(out: StringBuilder) {
        if (length <= TerminalBuffer.MAX_SEQUENCE) out.append(pending)
        pending.clear()
        state = State.TEXT
    }
}
