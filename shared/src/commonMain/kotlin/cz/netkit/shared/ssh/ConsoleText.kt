package cz.netkit.shared.ssh

import kotlinx.serialization.Serializable

/** What Enter sends on a serial line. Telnet always uses CR LF (RFC 854). */
@Serializable
enum class ConsoleLineEnding(val text: String) { CR("\r"), LF("\n"), CRLF("\r\n") }

/** The terminal marks Enter as CR everywhere (keyboard, key bar, snippet, paste); the wire gets [ending] instead. */
fun withLineEnding(text: String, ending: ConsoleLineEnding): String =
    if (ending == ConsoleLineEnding.CR) text else text.replace("\r", ending.text)

/**
 * Local echo for a device that does not echo. Shows typed characters, Enter and Backspace; key sequences (arrows,
 * function keys, paste markers, Alt+key) and other control characters are left out. One instance per connection.
 */
class TerminalLocalEcho(private val buffer: TerminalBuffer) {
    private val remote = ConsoleRemoteOutput()

    // Only locally written spans on visible rows may be erased. Row identity survives scrolling.
    private class Span(var row: TerminalRow, val start: Int, var end: Int)
    private val typed = ArrayDeque<Span>()

    fun receive(text: String): String {
        val complete = remote.complete(text)
        if (complete.isEmpty()) return ""
        if (typed.isEmpty()) return buffer.feed(complete)
        val before = buffer.snapshot()
        val reply = buffer.feed(complete)
        val after = buffer.snapshot()
        if (before.cursorRow != after.cursorRow || before.cursorColumn != after.cursorColumn ||
            before.screen[before.cursorRow] !== after.screen[after.cursorRow]) typed.clear()
        return reply
    }

    /** Caller serializes remote output, local writes and resize on this connection's grid. */
    fun echo(sent: String): Boolean {
        var changed = false
        var index = 0
        while (index < sent.length) {
            val char = sent[index]
            when {
                char == '\u001b' -> { index = afterEscape(sent, index); continue }
                char == '\r' -> { buffer.feed("\r\n"); typed.clear(); changed = true }
                char == '\u007f' || char == '\b' -> if (erase()) changed = true
                char.code < 32 || char.code in 127..159 -> Unit
                else -> { index = printRun(sent, index); changed = true; continue }
            }
            index++
        }
        return changed
    }

    /** Batch printable input up to one row. At the right margin the grid decides whether to wrap. */
    private fun printRun(text: String, start: Int): Int {
        val before = buffer.snapshot()
        val column = before.cursorColumn
        val room = buffer.columns - column
        var cells = 0
        var end = start
        while (end < text.length) {
            val char = text[end]
            if (char.code < 32 || char.code in 127..159) break
            val pair = char.isHighSurrogate() && end + 1 < text.length && text[end + 1].isLowSurrogate()
            val code = if (pair) 0x10000 + ((char.code - 0xD800) shl 10) + text[end + 1].code - 0xDC00 else char.code
            val width = TerminalWidth.of(code)
            if (end > start && (cells + width > room || cells == 0 && width > 0)) break
            cells += width
            end += if (pair) 2 else 1
            if (cells >= room) break
        }
        // Never leave an unmatched local high surrogate in the remote parser.
        val run = text.substring(start, end)
        buffer.feed(if (run.last().isHighSurrogate()) run.dropLast(1) + "\uFFFD" else run)
        val after = buffer.snapshot()
        val oldRow = before.screen[before.cursorRow]
        val newRow = after.screen[after.cursorRow]
        val wrapped = column == buffer.columns - 1 && cells > 0 && after.cursorColumn < column
        val first = if (wrapped) 0 else minOf(column, buffer.columns - cells)
        val last = typed.lastOrNull()
        if (wrapped && last != null && last.row === oldRow) {
            val previous = after.cursorRow - 1
            if (previous < 0 || before.screen[previous] === after.screen[previous] && before.cursorRow == after.cursorRow) {
                // Below a scroll region the cursor can wrap in place, overwriting the same row.
                typed.clear()
            } else {
                // Wrapping a wide glyph may blank the last cell, giving the previous row a new identity.
                last.row = after.screen[previous]
            }
        }
        if (!wrapped && last != null && last.row === oldRow && after.cursorRow == before.cursorRow &&
            (cells == 0 || first in last.start..last.end)) {
            last.row = newRow
            if (cells > 0) last.end = first + cells
        } else if (cells > 0) {
            typed.addLast(Span(newRow, first, first + cells))
            if (typed.size > buffer.rows) typed.removeFirst()
        }
        return end
    }

    private fun erase(): Boolean {
        val span = typed.lastOrNull() ?: return false
        val view = buffer.snapshot()
        val row = view.screen.indexOfLast { it === span.row }
        if (row < 0 || row > view.cursorRow) { typed.clear(); return false }
        val width = if (span.row.cells[span.end - 1] == TerminalRow.WIDE_TAIL) 2 else 1
        val column = span.end - width
        val up = view.cursorRow - row
        // CHA clears delayed wrap. ECH erases cells in place, including the last column.
        if (up > 0) buffer.feed("\u001b[${up}A")
        buffer.feed("\u001b[${column + 1}G\u001b[${width}X")
        span.end = column
        if (column == span.start) typed.removeLast()
        else span.row = buffer.snapshot().screen[row]
        return true
    }

    private fun afterEscape(text: String, escape: Int): Int = when (text.getOrNull(escape + 1)) {
        // Alt puts its own ESC before the sequence of the key (Alt+Shift+Tab is ESC ESC [ Z).
        null, '\u001b' -> escape + 1
        '[' -> {
            var index = escape + 2
            while (index < text.length && text[index] !in '@'..'~') index++
            index + 1
        }
        'O' -> escape + 3
        else -> escape + 2
    }
}
