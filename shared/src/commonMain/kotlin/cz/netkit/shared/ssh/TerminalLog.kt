package cz.netkit.shared.ssh

/** Session log limit: writing stops (with a footer) once this many UTF-8 bytes were written. */
const val SSH_SESSION_LOG_LIMIT_BYTES = 50L * 1024 * 1024

/**
 * Turns raw terminal output into plain text lines for the session log. Escape sequences (CSI, OSC,
 * DCS/APC/PM, charset designations, C1 controls) never reach the file; a small line editor applies
 * carriage return, backspace, cursor left/right and erase-in-line so shell line editing and progress
 * bars produce the text the user saw on that line. Full-screen programs (cursor addressing) are not
 * reproduced, their printable text is kept in order. Stateful: a sequence split across chunks is handled.
 */
class TerminalLogFilter(private val maxLine: Int = 4096) {
    private val line = StringBuilder()
    private var column = 0
    private var state = State.TEXT
    private val params = StringBuilder()
    private var pendingCarriageReturn = false

    private enum class State { TEXT, ESCAPE, CSI, CSI_SKIP, STRING, STRING_ESCAPE, CHARSET }

    /** Returns completed lines (each ending with `\n`); the current line stays buffered. */
    fun feed(text: String): String {
        val out = StringBuilder()
        for (char in text) {
            when (state) {
                State.TEXT -> text(char, out)
                State.ESCAPE -> escape(char)
                State.CSI -> if (char in '@'..'~') { csi(char, params.toString()); params.clear(); state = State.TEXT }
                    else if (params.length < 64) params.append(char) else { params.clear(); state = State.CSI_SKIP }
                State.CSI_SKIP -> if (char in '@'..'~') state = State.TEXT // Overlong parameters: drop the whole sequence.
                State.STRING -> when (char) { '\u0007', '\u009c' -> state = State.TEXT; '\u001b' -> state = State.STRING_ESCAPE }
                State.STRING_ESCAPE -> state = if (char == '\\') State.TEXT else State.STRING
                State.CHARSET -> state = State.TEXT
            }
        }
        return out.toString()
    }

    /** Pending partial line (without a trailing newline if it is empty). */
    fun flush(): String {
        pendingCarriageReturn = false
        if (line.isEmpty()) return ""
        val text = line.toString().trimEnd() + "\n"
        line.clear(); column = 0
        return text
    }

    private fun text(char: Char, out: StringBuilder) {
        if (pendingCarriageReturn && char != '\n') {
            // A lone CR returns to column 0: the following text overwrites the line (progress bars, prompts).
            column = 0
        }
        pendingCarriageReturn = false
        when {
            char == '\u001b' -> state = State.ESCAPE
            char == '\u009b' -> { params.clear(); state = State.CSI }
            char == '\u009d' || char == '\u0090' || char == '\u009e' || char == '\u009f' || char == '\u0098' -> state = State.STRING
            char == '\r' -> pendingCarriageReturn = true
            char == '\n' -> newline(out)
            char == '\b' -> column = (column - 1).coerceAtLeast(0)
            char == '\t' -> put('\t', out)
            char.code < 32 || char.code in 127..159 -> Unit
            else -> put(char, out)
        }
    }

    private fun put(char: Char, out: StringBuilder) {
        if (column >= maxLine) newline(out)
        while (line.length < column) line.append(' ')
        if (column < line.length) line[column] = char else line.append(char)
        column++
    }

    private fun newline(out: StringBuilder) {
        out.append(line.toString().trimEnd()).append('\n')
        line.clear(); column = 0
    }

    private fun escape(char: Char) {
        state = when (char) {
            '[' -> { params.clear(); State.CSI }
            ']', 'P', 'X', '^', '_' -> State.STRING
            '(', ')', '*', '+', '-', '.', '/', '#', '%', ' ' -> State.CHARSET
            else -> State.TEXT // Two-byte sequences (ESC 7, ESC M, ESC =, ...) are dropped.
        }
    }

    private fun csi(command: Char, raw: String) {
        if (raw.any { it !in '0'..'9' && it != ';' }) return // Private/intermediate forms have no text meaning.
        val first = raw.substringBefore(';').toIntOrNull()
        val count = (first ?: 1).coerceIn(1, maxLine)
        when (command) {
            'C' -> column = (column + count).coerceAtMost(maxLine)
            'D' -> column = (column - count).coerceAtLeast(0)
            'G' -> column = (count - 1).coerceIn(0, maxLine)
            'K' -> when (first ?: 0) {
                0 -> if (column < line.length) line.setLength(column)
                1 -> for (index in 0 until minOf(column + 1, line.length)) line[index] = ' '
                2 -> line.clear()
            }
            'P' -> if (column < line.length) line.deleteRange(column, minOf(line.length, column + count))
            '@' -> if (column < line.length) {
                val spaces = minOf(count, maxLine - line.length).coerceAtLeast(0)
                line.insertRange(column, CharArray(spaces) { ' ' }, 0, spaces)
            }
        }
    }
}

/** Byte budget of one log file. [take] returns the part that still fits; afterwards [exhausted] is true. */
class SessionLogBudget(private val limitBytes: Long = SSH_SESSION_LOG_LIMIT_BYTES) {
    var written: Long = 0; private set
    var exhausted: Boolean = false; private set

    fun take(text: String): String {
        if (exhausted || text.isEmpty()) return ""
        val bytes = text.encodeToByteArray()
        if (written + bytes.size <= limitBytes) { written += bytes.size; return text }
        // Cut at a character boundary that keeps the UTF-8 size within the limit.
        val remaining = limitBytes - written
        var size = 0L
        var end = 0
        while (end < text.length) {
            val step = if (text[end].isHighSurrogate() && end + 1 < text.length) 2 else 1
            val charBytes = text.substring(end, end + step).encodeToByteArray().size
            if (size + charBytes > remaining) break
            size += charBytes; end += step
        }
        written += size; exhausted = true
        return text.substring(0, end)
    }
}
