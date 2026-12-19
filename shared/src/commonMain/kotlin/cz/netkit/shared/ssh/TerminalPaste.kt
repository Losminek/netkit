package cz.netkit.shared.ssh

/** Limits of one paste, measured on the text as it was pasted. A longer text is refused, never cut. */
const val TERMINAL_PASTE_MAX_BYTES = 64 * 1024
const val TERMINAL_PASTE_MAX_LINES = 2000

/** Pause between pasted lines; devices with a slow CLI lose characters when lines arrive back to back. */
val TERMINAL_PASTE_DELAYS: List<Long> = listOf(0L, 50L, 200L, 500L)
const val TERMINAL_PASTE_DEFAULT_DELAY = 50L

/** One transport write: short enough for a slow serial line to react to Stop, never splits a surrogate pair. */
private const val PASTE_CHUNK = 1024
private const val PASTE_BEGIN = "\u001b[200~"
private const val PASTE_END = "\u001b[201~"

enum class TerminalPasteRejection { TOO_LARGE, TOO_MANY_LINES }

sealed interface TerminalPasteCheck {
    class Ready(val paste: TerminalPaste) : TerminalPasteCheck
    data class Rejected(val reason: TerminalPasteRejection) : TerminalPasteCheck
}

class TerminalPastePreview(val head: List<String>, val omitted: Int, val tail: List<String>)

/** [lines] pasted lines travel in [write]; [text] is what the terminal gets, used only for local echo. */
class TerminalPasteStep internal constructor(val lines: Int, val text: String, val write: TerminalPasteWrite)

/**
 * A checked paste. [lines] hold no control character, so the only control bytes that can reach the terminal are the
 * Enter (CR) and the bracketed-paste markers added by [steps]. Not a data class: the text must not leak via toString.
 */
class TerminalPaste internal constructor(
    val lines: List<String>,
    /** The pasted text ended with a line end, so the last line is confirmed with Enter too. */
    val endsWithNewline: Boolean,
    /** A control character other than a line end was replaced by a space. */
    val replacedControls: Boolean,
) {
    val multiline: Boolean get() = endsWithNewline || lines.size > 1

    /** For the input field: line ends become spaces, nothing is sent. */
    val singleLine: String get() = lines.joinToString(" ") + if (endsWithNewline) " " else ""

    fun preview(head: Int = 5, tail: Int = 3, width: Int = 200): TerminalPastePreview {
        fun cut(line: String) = if (line.length <= width) line else line.take(width) + "…"
        return if (lines.size <= head + tail) TerminalPastePreview(lines.map(::cut), 0, emptyList())
        else TerminalPastePreview(lines.take(head).map(::cut), lines.size - head - tail, lines.takeLast(tail).map(::cut))
    }

    /** Line by line with Enter; with bracketed paste on the remote side one block between the markers. */
    fun steps(bracketed: Boolean): List<TerminalPasteStep> {
        if (bracketed) {
            val body = lines.joinToString("\r") + if (endsWithNewline) "\r" else ""
            return listOf(TerminalPasteStep(lines.size, body, TerminalPasteWrite(pasteChunks(PASTE_BEGIN + body), PASTE_END)))
        }
        return lines.mapIndexed { index, line ->
            val text = if (index < lines.lastIndex || endsWithNewline) line + "\r" else line
            TerminalPasteStep(1, text, TerminalPasteWrite(pasteChunks(text)))
        }
    }

    override fun toString(): String = "TerminalPaste(${lines.size} lines)"
}

// ZWNJ (U+200C) and ZWJ (U+200D) preserve script shaping and joined emoji.
internal fun isUnsafeDisplayChar(char: Char): Boolean = when (char.code) {
    in 0..31, in 127..159, 0x00AD, 0x061C, 0x180E, 0x200B, 0x200E, 0x200F,
    in 0x2028..0x202E, in 0x2060..0x206F, 0xFEFF, in 0xFFF9..0xFFFB -> true
    else -> false
}

/** Android paste dialog, including commits from the IME and changes in the fallback input field. */
fun terminalPasteNeedsReview(text: String): Boolean = text.any(::isUnsafeDisplayChar)

fun checkTerminalPaste(text: String): TerminalPasteCheck {
    // Every UTF-16 unit needs at least one byte, so a huge clipboard is refused without walking it.
    if (text.length > TERMINAL_PASTE_MAX_BYTES || utf8Size(text) > TERMINAL_PASTE_MAX_BYTES)
        return TerminalPasteCheck.Rejected(TerminalPasteRejection.TOO_LARGE)
    val lines = mutableListOf<String>()
    val line = StringBuilder()
    var replaced = false
    var index = 0
    while (index < text.length) {
        val char = text[index++]
        if (char == '\r' || char == '\n') {
            if (char == '\r' && index < text.length && text[index] == '\n') index++
            lines += line.toString()
            line.clear()
        } else if (isUnsafeDisplayChar(char)) { line.append(' '); replaced = true }
        else line.append(char)
    }
    val endsWithNewline = lines.isNotEmpty() && line.isEmpty()
    if (!endsWithNewline) lines += line.toString()
    return if (lines.size > TERMINAL_PASTE_MAX_LINES) TerminalPasteCheck.Rejected(TerminalPasteRejection.TOO_MANY_LINES)
    else TerminalPasteCheck.Ready(TerminalPaste(lines, endsWithNewline, replaced))
}

private fun utf8Size(text: String): Int {
    var size = 0
    var index = 0
    while (index < text.length) {
        val char = text[index++]
        size += when {
            char.code < 0x80 -> 1
            char.code < 0x800 -> 2
            char.isHighSurrogate() && index < text.length && text[index].isLowSurrogate() -> { index++; 4 }
            else -> 3
        }
    }
    return size
}

private fun pasteChunks(text: String): List<String> = buildList {
    var start = 0
    while (start < text.length) {
        var end = minOf(start + PASTE_CHUNK, text.length)
        if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        add(text.substring(start, end))
        start = end
    }
}
