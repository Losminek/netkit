package cz.netkit.shared.ssh

/**
 * Styled run of one row. Colours: 0–255 xterm palette index or `0x1000000 or rgb` truecolor; 7 and 0 are the
 * theme defaults (SGR 39/49), inverse video is already applied. [columns] counts terminal cells (wide = 2).
 */
data class TerminalRun(
    val text: String, val foreground: Int = 7, val background: Int = 0, val bold: Boolean = false,
    val dim: Boolean = false, val italic: Boolean = false, val underline: Boolean = false,
    val strikethrough: Boolean = false, val hidden: Boolean = false, val columns: Int = text.length,
)

/**
 * Immutable compact row. Styled runs are materialized only when a renderer asks for a row. A row that
 * did not change between two snapshots is the same instance, so renderers can skip it by identity.
 */
class TerminalRow internal constructor(
    internal val cells: IntArray, internal val fg: IntArray, internal val bg: IntArray,
    internal val attrs: ByteArray, internal val extras: Array<String?>?,
) {
    val columns: Int get() = cells.size
    val text: String get() = buildString(cells.size) { for (i in cells.indices) appendCell(i) }
    // Conservative retained-size accounting: payload is 13 bytes/cell; allowance covers array/object headers.
    val retainedBytes: Int get() = cells.size * 16 + 256 + (extras?.sumOf { if (it == null) 8 else 48 + it.length * 2 } ?: 0)
    val runs: List<TerminalRun> get() {
        val result = mutableListOf<TerminalRun>(); var from = 0
        while (from < cells.size) {
            var end = from + 1
            while (end < cells.size && fg[end] == fg[from] && bg[end] == bg[from] && attrs[end] == attrs[from]) end++
            val text = buildString(end - from) { for (i in from until end) appendCell(i) }
            val a = attrs[from].toInt()
            result += TerminalRun(text, fg[from], bg[from], a and BOLD != 0, a and DIM != 0, a and ITALIC != 0,
                a and UNDERLINE != 0, a and STRIKE != 0, a and HIDDEN != 0, end - from)
            from = end
        }
        return result
    }

    /** UTF-16 offset in [text] where [column] starts; the right half of a wide character maps to its start. */
    fun offsetOf(column: Int): Int {
        val limit = column.coerceIn(0, cells.size)
        var offset = 0
        for (i in 0 until limit) offset += cellLength(i)
        if (limit in 1 until cells.size && cells[limit] == WIDE_TAIL) offset -= cellLength(limit - 1)
        return offset
    }

    private fun cellLength(i: Int): Int =
        (if (cells[i] == WIDE_TAIL) 0 else if (cells[i] >= 0x10000) 2 else 1) + (extras?.get(i)?.length ?: 0)

    private fun StringBuilder.appendCell(i: Int) {
        val code = cells[i]
        if (code != WIDE_TAIL) appendCodePoint(code)
        extras?.get(i)?.let { append(it) }
    }

    override fun equals(other: Any?): Boolean = this === other || other is TerminalRow &&
        cells.contentEquals(other.cells) && fg.contentEquals(other.fg) && bg.contentEquals(other.bg) &&
        attrs.contentEquals(other.attrs) && (extras ?: NO_EXTRAS).contentEquals(other.extras ?: NO_EXTRAS)
    override fun hashCode(): Int = 31 * cells.contentHashCode() + fg.contentHashCode() + bg.contentHashCode() + attrs.contentHashCode()

    internal companion object {
        const val WIDE_TAIL = -1
        const val BOLD = 1; const val DIM = 2; const val ITALIC = 4; const val UNDERLINE = 8
        const val STRIKE = 16; const val HIDDEN = 32
        private val NO_EXTRAS = emptyArray<String?>()
    }
}

data class TerminalSnapshot(
    val history: List<TerminalRow>, val screen: List<TerminalRow>, val cursorRow: Int,
    val cursorColumn: Int, val cursorVisible: Boolean, val applicationCursorKeys: Boolean = false,
    /** OSC 0/2 window title: display only, control and bidi characters removed, at most 128 characters. */
    val title: String = "",
    /** DECSET 2004: pastes are wrapped in ESC[200~ … ESC[201~ (see [terminalPastePayload]). */
    val bracketedPaste: Boolean = false,
    val alternateScreen: Boolean = false,
)

internal fun StringBuilder.appendCodePoint(code: Int) {
    if (code < 0x10000) append(code.toChar())
    else { val v = code - 0x10000; append((0xD800 + (v shr 10)).toChar()); append((0xDC00 + (v and 0x3FF)).toChar()) }
}

/**
 * Xterm-compatible screen model: a subset of xterm ctlseqs and ECMA-48, written from the public
 * specifications (sources in docs/zavislosti.md). The parser follows the DEC ANSI parser model
 * (ground, escape, CSI, OSC, ignored strings). Bounds: [MAX_SEQUENCE] characters per escape sequence
 * (a longer one is discarded without effect), scrollback [historyLimit] rows and [historyByteLimit] bytes,
 * grid 10–240 × 2–100. Unknown sequences are dropped silently. Deliberately not implemented:
 * OSC 52 clipboard, title/colour reports, mouse reporting, sixel and other images.
 */
class TerminalBuffer(columns: Int = 80, rows: Int = 24, private val historyLimit: Int = 5000,
    historyByteLimit: Int = MAX_HISTORY_BYTES) {
    private val historyByteLimit = historyByteLimit.coerceIn(0, MAX_HISTORY_BYTES)
    var historyBytes: Int = 0; private set
    companion object {
        const val MAX_HISTORY_BYTES = 8 * 1024 * 1024
        const val MAX_SEQUENCE = 256
        const val MAX_TITLE = 128
        private const val MAX_PARAMS = 32
        private const val MAX_COMBINING = 16
        private const val BLANK = 0x20
        private const val TAIL = TerminalRow.WIDE_TAIL
        // DEC Special Graphics for 0x5F..0x7E (VT100 line drawing set, ESC ( 0).
        private val DEC_GRAPHICS = intArrayOf(0x00A0, 0x25C6, 0x2592, 0x2409, 0x240C, 0x240D, 0x240A, 0x00B0, 0x00B1,
            0x2424, 0x240B, 0x2518, 0x2510, 0x250C, 0x2514, 0x253C, 0x23BA, 0x23BB, 0x2500, 0x23BC, 0x23BD, 0x251C,
            0x2524, 0x2534, 0x252C, 0x2502, 0x2264, 0x2265, 0x03C0, 0x2260, 0x00A3, 0x00B7)
    }
    var columns = columns.coerceIn(10, 240); private set
    var rows = rows.coerceIn(2, 100); private set

    /** Mutable row. Every write drops the cached immutable [TerminalRow], so unchanged rows keep their snapshot. */
    private class Line(size: Int, background: Int = 0) {
        val cells = IntArray(size) { BLANK }; val fg = IntArray(size) { 7 }; val bg = IntArray(size) { background }
        val attrs = ByteArray(size); var extras: Array<String?>? = null
        private var cached: TerminalRow? = null
        val size: Int get() = cells.size
        fun row(): TerminalRow = cached ?: TerminalRow(cells.copyOf(), fg.copyOf(), bg.copyOf(), attrs.copyOf(),
            extras?.takeIf { e -> e.any { it != null } }?.copyOf()).also { cached = it }
        fun set(i: Int, code: Int, foreground: Int, background: Int, attr: Int) {
            cells[i] = code; fg[i] = foreground; bg[i] = background; attrs[i] = attr.toByte()
            extras?.set(i, null); cached = null
        }
        fun blank(i: Int) { cells[i] = BLANK; extras?.set(i, null); cached = null }
        fun erase(from: Int, until: Int, background: Int) {
            for (i in from.coerceAtLeast(0) until until.coerceAtMost(size)) {
                cells[i] = BLANK; fg[i] = 7; bg[i] = background; attrs[i] = 0; extras?.set(i, null)
            }
            cached = null; repair(from - 1, from); repair(until - 1, until)
        }
        fun copy(to: Int, from: Int) {
            cells[to] = cells[from]; fg[to] = fg[from]; bg[to] = bg[from]; attrs[to] = attrs[from]
            extras?.let { it[to] = it[from] }; cached = null
        }
        fun combine(i: Int, text: String) {
            val all = extras ?: arrayOfNulls<String>(size).also { extras = it }
            val old = all[i].orEmpty()
            if (old.length + text.length <= MAX_COMBINING) { all[i] = old + text; cached = null }
        }
        /** Never leave half of a wide character: a lone head or tail in [from, until] becomes a blank. */
        fun repair(from: Int, until: Int) {
            for (i in from.coerceAtLeast(0)..until.coerceAtMost(size - 1)) {
                if (cells[i] == TAIL) { if (i == 0 || cells[i - 1] == TAIL || TerminalWidth.of(cells[i - 1]) != 2) blank(i) }
                else if (cells[i] > 0x7E && TerminalWidth.of(cells[i]) == 2 && (i + 1 >= size || cells[i + 1] != TAIL)) blank(i)
            }
        }
        fun resized(width: Int): Line = Line(width).also { line ->
            for (col in 0 until minOf(width, size)) {
                line.cells[col] = cells[col]; line.fg[col] = fg[col]; line.bg[col] = bg[col]; line.attrs[col] = attrs[col]
                extras?.get(col)?.let { line.combine(col, it) }
            }
            line.repair(width - 1, width - 1)
        }
    }

    private class Saved(val x: Int, val y: Int, val foreground: Int, val background: Int, val attrs: Int, val inverse: Boolean,
        val origin: Boolean, val wrapPending: Boolean, val g0: Boolean, val g1: Boolean, val shifted: Boolean)

    private var screen = MutableList(this.rows) { Line(this.columns) }
    private val history = ArrayDeque<TerminalRow>()
    private var historyView: List<TerminalRow>? = null
    private var primary: MutableList<Line>? = null
    private var primaryCursor = 0 to 0
    private var x = 0; private var y = 0
    private var savedMain: Saved? = null; private var savedAlternate: Saved? = null
    private var foreground = 7; private var background = 0; private var attrs = 0; private var inverse = false
    private var top = 0; private var bottom = this.rows - 1
    private var wrap = true; private var wrapPending = false; private var cursorVisible = true
    private var applicationCursorKeys = false; private var originMode = false; private var insertMode = false
    private var bracketedPaste = false; private var title = ""
    private var g0Graphics = false; private var g1Graphics = false; private var shifted = false
    private var tabs = defaultTabs(this.columns)
    private var lastPrinted = -1

    // Parser state (DEC ANSI parser model).
    private enum class State { GROUND, ESCAPE, ESCAPE_INTERMEDIATE, CSI, CSI_IGNORE, OSC, OSC_ESCAPE, STRING, STRING_ESCAPE }
    private var state = State.GROUND
    private var sequenceLength = 0
    private val params = IntArray(MAX_PARAMS); private val subParam = BooleanArray(MAX_PARAMS)
    private var paramCount = 0; private var paramStarted = false; private var current = -1
    private var privateMarker = NONE; private var intermediate = NONE
    private val osc = StringBuilder(); private var oscOverflow = false
    private var pendingHigh: Char? = null

    fun resize(columns: Int, rows: Int) {
        val w = columns.coerceIn(10, 240); val h = rows.coerceIn(2, 100)
        if (w == this.columns && h == this.rows) return
        resizeScreen(w, h, primary == null)
        this.columns = w; this.rows = h
        val old = tabs
        tabs = BooleanArray(w) { col -> if (col < old.size) old[col] else col % 8 == 0 }
    }
    private fun resizeScreen(w: Int, h: Int, useHistory: Boolean) {
        val oldHeight = screen.size
        // Shift only enough rows to keep the cursor visible. A prompt at the bottom stays there.
        val removed = (y - h + 1).coerceAtLeast(0).coerceAtMost(oldHeight)
        repeat(removed) {
            val line = screen.removeAt(0)
            if (useHistory) rememberLine(line)
        }
        y -= removed
        var restored = 0
        if (h > oldHeight && useHistory && y == oldHeight - 1) {
            restored = minOf(h - oldHeight, history.size)
            repeat(restored) { val row = history.removeLast(); historyBytes -= row.retainedBytes; screen.add(0, fromSnapshot(row)) }
            if (restored > 0) historyView = null
            y += restored
        }
        val old = screen
        screen = MutableList(h) { row -> old.getOrNull(row)?.let { if (it.size == w) it else it.resized(w) } ?: Line(w) }
        x = x.coerceIn(0, w - 1); y = y.coerceIn(0, h - 1)
        if (useHistory) savedMain = savedMain?.let { moved(it, w, h, restored - removed) }
        else savedAlternate = savedAlternate?.let { moved(it, w, h, -removed) }
        top = 0; bottom = h - 1; wrapPending = false
    }
    private fun moved(s: Saved, w: Int, h: Int, shift: Int) = Saved(s.x.coerceIn(0, w - 1), (s.y + shift).coerceIn(0, h - 1),
        s.foreground, s.background, s.attrs, s.inverse, s.origin, false, s.g0, s.g1, s.shifted)
    private fun fromSnapshot(row: TerminalRow): Line = Line(row.columns).also { line ->
        row.cells.copyInto(line.cells); row.fg.copyInto(line.fg); row.bg.copyInto(line.bg); row.attrs.copyInto(line.attrs)
        row.extras?.let { line.extras = it.copyOf() }
    }
    private fun rememberLine(line: Line) {
        if (historyLimit <= 0) return
        val row = line.row()
        history.addLast(row); historyBytes += row.retainedBytes; historyView = null
        while (history.size > historyLimit || historyBytes > historyByteLimit) historyBytes -= history.removeFirst().retainedBytes
    }

    fun snapshot(): TerminalSnapshot {
        val visibleHistory = if (primary == null) historyView ?: history.toList().also { historyView = it } else emptyList()
        return TerminalSnapshot(visibleHistory, screen.map { it.row() }, y, x, cursorVisible, applicationCursorKeys,
            title, bracketedPaste, primary != null)
    }

    /** Feeds decoded UTF-16 output (pairs may be split between calls); returns replies (DSR, DA) for the PTY. */
    fun feed(text: String): String {
        val replies = StringBuilder()
        var i = 0
        while (i < text.length) {
            val char = text[i++]
            val high = pendingHigh
            val code = when {
                high != null -> {
                    pendingHigh = null
                    if (char.isLowSurrogate()) 0x10000 + ((high.code - 0xD800) shl 10) + (char.code - 0xDC00)
                    else { i--; 0xFFFD }
                }
                char.isHighSurrogate() -> { pendingHigh = char; continue }
                char.isLowSurrogate() -> 0xFFFD
                else -> char.code
            }
            step(code, replies)
        }
        return replies.toString()
    }

    private fun step(code: Int, replies: StringBuilder) {
        // CAN and SUB abort any sequence.
        if (code == 0x18 || code == 0x1A) { state = State.GROUND; return }
        when (state) {
            State.GROUND -> if (code == 0x1B) enterEscape() else if (code < 0x20) control(code) else print(code)
            State.ESCAPE -> when {
                code == 0x1B -> enterEscape()
                code < 0x20 -> control(code)
                code in 0x20..0x2F -> { intermediate = code.toChar(); state = State.ESCAPE_INTERMEDIATE }
                else -> { state = State.GROUND; escape(code) }
            }
            State.ESCAPE_INTERMEDIATE -> when {
                code == 0x1B -> enterEscape()
                code < 0x20 -> control(code)
                code in 0x20..0x2F -> if (++sequenceLength > MAX_SEQUENCE) state = State.GROUND
                else -> { state = State.GROUND; escapeIntermediate(intermediate, code) }
            }
            State.CSI -> csiStep(code, replies)
            State.CSI_IGNORE -> when {
                code == 0x1B -> enterEscape()
                code < 0x20 -> control(code)
                code in 0x40..0x7E -> state = State.GROUND
            }
            State.OSC -> when {
                code == 0x07 -> { state = State.GROUND; oscDispatch() }
                code == 0x1B -> state = State.OSC_ESCAPE
                code < 0x20 -> Unit
                ++sequenceLength > MAX_SEQUENCE -> { oscOverflow = true; osc.clear() }
                !oscOverflow -> osc.appendCodePoint(code)
            }
            State.OSC_ESCAPE -> if (code == '\\'.code) { state = State.GROUND; oscDispatch() }
                else { osc.clear(); enterEscape(); step(code, replies) }
            State.STRING -> if (code == 0x07) state = State.GROUND else if (code == 0x1B) state = State.STRING_ESCAPE
            State.STRING_ESCAPE -> state = if (code == '\\'.code) State.GROUND else State.STRING
        }
    }

    private fun enterEscape() { state = State.ESCAPE; sequenceLength = 1; intermediate = NONE }

    private fun addParam(sub: Boolean) {
        if (paramCount < MAX_PARAMS) { params[paramCount] = 0; subParam[paramCount] = sub; current = paramCount; paramCount++ }
        else current = -1
    }

    private fun csiStep(code: Int, replies: StringBuilder) {
        if (code == 0x1B) { enterEscape(); return }
        if (code < 0x20) { control(code); return }
        if (++sequenceLength > MAX_SEQUENCE) {
            state = if (code in 0x40..0x7E) State.GROUND else State.CSI_IGNORE
            return
        }
        when (code) {
            in 0x30..0x39 -> {
                if (intermediate != NONE) { state = State.CSI_IGNORE; return }
                if (!paramStarted) { addParam(false); paramStarted = true }
                if (current >= 0) params[current] = (params[current] * 10 + (code - 0x30)).coerceAtMost(65535)
            }
            0x3B, 0x3A -> {
                if (intermediate != NONE) { state = State.CSI_IGNORE; return }
                if (!paramStarted) { addParam(false); paramStarted = true }
                addParam(code == 0x3A)
            }
            in 0x3C..0x3F -> if (sequenceLength == 3) privateMarker = code.toChar() else state = State.CSI_IGNORE
            in 0x20..0x2F -> if (intermediate == NONE) intermediate = code.toChar() else state = State.CSI_IGNORE
            in 0x40..0x7E -> { state = State.GROUND; csi(code.toChar(), replies) }
            else -> state = State.CSI_IGNORE
        }
    }

    private fun control(code: Int) {
        when (code) {
            0x08 -> { if (x > 0) x--; wrapPending = false }
            0x09 -> { x = nextTab(x, 1); wrapPending = false }
            0x0A, 0x0B, 0x0C -> { linefeed(); wrapPending = false }
            0x0D -> { x = 0; wrapPending = false }
            0x0E -> shifted = true
            0x0F -> shifted = false
            // BEL: no sound or vibration; other C0 controls are ignored.
        }
    }

    private fun escape(final: Int) {
        when (final.toChar()) {
            '[' -> { state = State.CSI; sequenceLength = 2; paramCount = 0; paramStarted = false; current = -1; privateMarker = NONE; intermediate = NONE }
            ']' -> { state = State.OSC; sequenceLength = 2; osc.clear(); oscOverflow = false }
            'P', 'X', '^', '_' -> state = State.STRING // DCS, SOS, PM, APC: consumed until ST, never executed.
            '7' -> saveCursor()
            '8' -> restoreCursor()
            'D' -> { linefeed(); wrapPending = false }
            'E' -> { x = 0; linefeed(); wrapPending = false }
            'H' -> tabs[x] = true
            'M' -> { reverseIndex(); wrapPending = false }
            'c' -> reset()
            else -> Unit // DECKPAM/DECKPNM, SS2/SS3, ST and unknown finals.
        }
    }

    private fun escapeIntermediate(intermediate: Char, final: Int) {
        when (intermediate) {
            '(' -> g0Graphics = final == '0'.code
            ')' -> g1Graphics = final == '0'.code
            '#' -> if (final == '8'.code) { // DECALN screen alignment pattern.
                top = 0; bottom = rows - 1; x = 0; y = 0; wrapPending = false
                screen.forEach { line -> for (col in 0 until line.size) line.set(col, 'E'.code, 7, 0, 0) }
            }
        }
    }

    private fun print(code: Int) {
        val mapped = if ((if (shifted) g1Graphics else g0Graphics) && code in 0x5F..0x7E) DEC_GRAPHICS[code - 0x5F] else code
        if (mapped in 0x7F..0x9F) return
        val width = TerminalWidth.of(mapped)
        if (width == 0) { combine(mapped); return }
        if (wrapPending && wrap) { x = 0; linefeed() }
        wrapPending = false
        if (width == 2 && x == columns - 1) {
            if (wrap) { screen[y].erase(x, x + 1, background); x = 0; linefeed() } else x = columns - 2
        }
        val line = screen[y]
        if (insertMode) insertCells(line, x, width)
        val fgColor = if (inverse) background else foreground
        val bgColor = if (inverse) foreground else background
        if (line.cells[x] == TAIL && x > 0) line.blank(x - 1)
        val end = x + width
        if (end < columns && line.cells[end] == TAIL) line.blank(end)
        line.set(x, mapped, fgColor, bgColor, attrs)
        if (width == 2) line.set(x + 1, TAIL, fgColor, bgColor, attrs)
        lastPrinted = mapped
        if (end >= columns) { x = columns - 1; wrapPending = true } else x = end
    }

    private fun combine(code: Int) {
        var column = if (wrapPending) x else x - 1
        if (column < 0) return
        val line = screen[y]
        if (line.cells[column] == TAIL && column > 0) column--
        line.combine(column, buildString { appendCodePoint(code) })
    }

    private fun insertCells(line: Line, at: Int, count: Int) {
        val n = count.coerceIn(0, columns - at)
        for (i in columns - 1 downTo at + n) line.copy(i, i - n)
        line.erase(at, at + n, background)
        line.repair(0, columns - 1)
    }

    private fun linefeed() { if (y == bottom) scrollUp(1) else if (y < rows - 1) y++ }
    private fun reverseIndex() { if (y == top) scrollDown(1) else if (y > 0) y-- }
    private fun scrollUp(count: Int) { repeat(count.coerceIn(0, bottom - top + 1)) {
        val removed = screen.removeAt(top)
        if (top == 0 && bottom == rows - 1 && primary == null) rememberLine(removed)
        screen.add(bottom, Line(columns, background))
    } }
    private fun scrollDown(count: Int) { repeat(count.coerceIn(0, bottom - top + 1)) {
        screen.removeAt(bottom); screen.add(top, Line(columns, background))
    } }
    private fun erase(row: Int, from: Int = 0, until: Int = columns) = screen[row].erase(from, until, background)
    private fun nextTab(from: Int, count: Int): Int {
        var col = from; var left = count
        while (left > 0 && col < columns - 1) { col++; if (tabs[col]) left-- }
        return col
    }
    private fun previousTab(from: Int, count: Int): Int {
        var col = from; var left = count
        while (left > 0 && col > 0) { col--; if (tabs[col]) left-- }
        return col
    }
    private fun defaultTabs(width: Int) = BooleanArray(width) { it % 8 == 0 }

    private fun saveCursor() {
        val saved = Saved(x, y, foreground, background, attrs, inverse, originMode, wrapPending, g0Graphics, g1Graphics, shifted)
        if (primary == null) savedMain = saved else savedAlternate = saved
    }
    private fun restoreCursor() {
        val saved = if (primary == null) savedMain else savedAlternate
        if (saved == null) { x = 0; y = 0; foreground = 7; background = 0; attrs = 0; inverse = false; originMode = false; wrapPending = false; return }
        x = saved.x.coerceIn(0, columns - 1); y = saved.y.coerceIn(0, rows - 1)
        foreground = saved.foreground; background = saved.background; attrs = saved.attrs; inverse = saved.inverse
        originMode = saved.origin; wrapPending = saved.wrapPending && x == columns - 1
        g0Graphics = saved.g0; g1Graphics = saved.g1; shifted = saved.shifted
    }

    private fun reset() {
        primary = null
        screen = MutableList(rows) { Line(columns) }; x = 0; y = 0
        foreground = 7; background = 0; attrs = 0; inverse = false
        top = 0; bottom = rows - 1; wrap = true; wrapPending = false; cursorVisible = true
        applicationCursorKeys = false; originMode = false; insertMode = false; bracketedPaste = false; title = ""
        g0Graphics = false; g1Graphics = false; shifted = false; tabs = defaultTabs(columns)
        savedMain = null; savedAlternate = null; lastPrinted = -1
    }
    private fun softReset() {
        cursorVisible = true; insertMode = false; originMode = false; applicationCursorKeys = false
        top = 0; bottom = rows - 1; foreground = 7; background = 0; attrs = 0; inverse = false
        g0Graphics = false; g1Graphics = false; shifted = false; savedMain = null; savedAlternate = null
    }

    /** One alternate screen without scrollback; the primary keeps its content and cursor while it is hidden. */
    private fun alternate(on: Boolean) {
        if (on && primary == null) {
            primary = screen; primaryCursor = x to y; screen = MutableList(rows) { Line(columns) }
            savedAlternate = null; top = 0; bottom = rows - 1; wrapPending = false
        } else if (!on && primary != null) {
            screen = primary!!; primary = null
            x = primaryCursor.first; y = primaryCursor.second
            if (screen.size != rows || screen.any { it.size != columns }) resizeScreen(columns, rows, true)
            x = x.coerceIn(0, columns - 1); y = y.coerceIn(0, rows - 1)
            top = 0; bottom = rows - 1; wrapPending = false
        }
    }

    private fun param(index: Int, default: Int = 1): Int {
        val value = if (index < paramCount) params[index] else 0
        return if (value == 0) default else value
    }

    private fun csi(final: Char, replies: StringBuilder) {
        when (privateMarker) {
            NONE -> Unit
            '?' -> { privateCsi(final, replies); return }
            '>' -> { if (final == 'c' && intermediate == NONE && param(0, 0) == 0) replies.append("\u001b[>1;10;0c"); return }
            else -> return
        }
        when (intermediate) {
            NONE -> Unit
            '!' -> { if (final == 'p') softReset(); return }
            else -> return // DECSCUSR, DECRQM, DECSCA and other intermediates: accepted and ignored.
        }
        if (final != 'm' && final != 'b') wrapPending = false
        val minRow = if (originMode) top else 0; val maxRow = if (originMode) bottom else rows - 1
        when (final) {
            '@' -> insertCells(screen[y], x, param(0))
            'A' -> y = (y - param(0)).coerceAtLeast(if (y >= top) top else 0)
            'B', 'e' -> y = (y + param(0)).coerceAtMost(if (y <= bottom) bottom else rows - 1)
            'C', 'a' -> x = (x + param(0)).coerceAtMost(columns - 1)
            'D' -> x = (x - param(0)).coerceAtLeast(0)
            'E' -> { y = (y + param(0)).coerceAtMost(if (y <= bottom) bottom else rows - 1); x = 0 }
            'F' -> { y = (y - param(0)).coerceAtLeast(if (y >= top) top else 0); x = 0 }
            'G', '`' -> x = (param(0) - 1).coerceIn(0, columns - 1)
            'H', 'f' -> { y = (minRow + param(0) - 1).coerceIn(minRow, maxRow); x = (param(1) - 1).coerceIn(0, columns - 1) }
            'I' -> x = nextTab(x, param(0))
            'Z' -> x = previousTab(x, param(0))
            'd' -> y = (minRow + param(0) - 1).coerceIn(minRow, maxRow)
            'J' -> eraseDisplay(param(0, 0))
            'K' -> eraseLine(param(0, 0))
            'X' -> erase(y, x, (x + param(0)).coerceAtMost(columns))
            'P' -> {
                val line = screen[y]; val n = param(0).coerceAtMost(columns - x)
                for (i in x until columns - n) line.copy(i, i + n)
                line.erase(columns - n, columns, background); line.repair(0, columns - 1)
            }
            'L', 'M' -> if (y in top..bottom) {
                repeat(param(0).coerceAtMost(bottom - y + 1)) {
                    if (final == 'L') { screen.removeAt(bottom); screen.add(y, Line(columns, background)) }
                    else { screen.removeAt(y); screen.add(bottom, Line(columns, background)) }
                }
                x = 0
            }
            'S' -> if (paramCount <= 1) scrollUp(param(0))
            'T' -> if (paramCount <= 1) scrollDown(param(0))
            'b' -> if (lastPrinted >= 0) repeat(param(0).coerceAtMost(columns * rows)) { print(lastPrinted) }
            'g' -> when (param(0, 0)) { 0 -> tabs[x] = false; 3 -> tabs.fill(false) }
            'h', 'l' -> for (index in 0 until paramCount) if (params[index] == 4) insertMode = final == 'h'
            'r' -> {
                val a = param(0) - 1; val b = param(1, rows) - 1
                if (a in 0 until b && b < rows) { top = a; bottom = b; x = 0; y = if (originMode) top else 0 }
            }
            's' -> if (paramCount == 0) saveCursor()
            'u' -> if (paramCount == 0) restoreCursor()
            'm' -> sgr()
            'n' -> when (param(0, 0)) {
                5 -> replies.append("\u001b[0n")
                6 -> replies.append("\u001b[${y - minRow + 1};${x + 1}R")
            }
            'c' -> if (param(0, 0) == 0) replies.append("\u001b[?1;2c")
            // 't' window operations (including title reports) and other finals are ignored on purpose.
        }
    }

    private fun privateCsi(final: Char, replies: StringBuilder) {
        if (intermediate != NONE) return
        when (final) {
            'h', 'l' -> for (index in 0 until paramCount) setMode(params[index], final == 'h')
            'J' -> { wrapPending = false; eraseDisplay(param(0, 0)) }
            'K' -> { wrapPending = false; eraseLine(param(0, 0)) }
            'n' -> if (param(0, 0) == 6) replies.append("\u001b[?${y - (if (originMode) top else 0) + 1};${x + 1}R")
        }
    }

    private fun setMode(mode: Int, on: Boolean) {
        when (mode) {
            1 -> applicationCursorKeys = on
            6 -> { originMode = on; x = 0; y = if (on) top else 0; wrapPending = false }
            7 -> { wrap = on; if (!on) wrapPending = false }
            25 -> cursorVisible = on
            47, 1047 -> alternate(on)
            1048 -> if (on) saveCursor() else restoreCursor()
            1049 -> if (on) { if (primary == null) { saveCursor(); alternate(true) } }
                else if (primary != null) { alternate(false); restoreCursor() }
            2004 -> bracketedPaste = on
            // Mouse (9, 1000–1006, 1015), focus (1004), blink (12), DECCOLM (3) and others are ignored on purpose.
        }
    }

    private fun eraseDisplay(mode: Int) = when (mode) {
        0 -> { erase(y, x); for (row in y + 1 until rows) erase(row) }
        1 -> { for (row in 0 until y) erase(row); erase(y, 0, x + 1) }
        2 -> for (row in 0 until rows) erase(row)
        3 -> { history.clear(); historyBytes = 0; historyView = null }
        else -> Unit
    }
    private fun eraseLine(mode: Int) = when (mode) { 0 -> erase(y, x); 1 -> erase(y, 0, x + 1); 2 -> erase(y); else -> Unit }

    private fun sgr() {
        if (paramCount == 0) { foreground = 7; background = 0; attrs = 0; inverse = false; return }
        var i = 0
        while (i < paramCount) {
            val n = params[i]
            // Colon sub-parameters (ITU T.416 style, e.g. 38:2::r:g:b) belong to the parameter before them.
            var subCount = 0
            while (i + 1 + subCount < paramCount && subParam[i + 1 + subCount]) subCount++
            when (n) {
                0 -> { foreground = 7; background = 0; attrs = 0; inverse = false }
                1 -> attrs = attrs or TerminalRow.BOLD
                2 -> attrs = attrs or TerminalRow.DIM
                3 -> attrs = attrs or TerminalRow.ITALIC
                4 -> attrs = if (subCount > 0 && params[i + 1] == 0) attrs and TerminalRow.UNDERLINE.inv() else attrs or TerminalRow.UNDERLINE
                7 -> inverse = true
                8 -> attrs = attrs or TerminalRow.HIDDEN
                9 -> attrs = attrs or TerminalRow.STRIKE
                21 -> attrs = attrs or TerminalRow.UNDERLINE
                22 -> attrs = attrs and (TerminalRow.BOLD or TerminalRow.DIM).inv()
                23 -> attrs = attrs and TerminalRow.ITALIC.inv()
                24 -> attrs = attrs and TerminalRow.UNDERLINE.inv()
                27 -> inverse = false
                28 -> attrs = attrs and TerminalRow.HIDDEN.inv()
                29 -> attrs = attrs and TerminalRow.STRIKE.inv()
                in 30..37 -> foreground = n - 30
                39 -> foreground = 7
                in 40..47 -> background = n - 40
                49 -> background = 0
                in 90..97 -> foreground = n - 90 + 8
                in 100..107 -> background = n - 100 + 8
                38, 48, 58 -> {
                    val color: Int? = if (subCount > 0) {
                        val kind = params[i + 1]
                        when {
                            kind == 5 && subCount >= 2 -> params[i + 2].takeIf { it in 0..255 }
                            kind == 2 && subCount >= 5 -> rgb(params[i + 3], params[i + 4], params[i + 5])
                            kind == 2 && subCount == 4 -> rgb(params[i + 2], params[i + 3], params[i + 4])
                            else -> null
                        }
                    } else {
                        val kind = if (i + 1 < paramCount) params[i + 1] else -1
                        when {
                            kind == 5 && i + 2 < paramCount -> params[i + 2].takeIf { it in 0..255 }.also { i += 2 }
                            kind == 2 && i + 4 < paramCount -> rgb(params[i + 2], params[i + 3], params[i + 4]).also { i += 4 }
                            else -> { i = paramCount; null } // Malformed extended colour: the rest is dropped.
                        }
                    }
                    if (color != null) when (n) { 38 -> foreground = color; 48 -> background = color } // 58: underline colour unsupported.
                }
            }
            i += 1 + subCount
        }
    }
    private fun rgb(r: Int, g: Int, b: Int) = 0x1000000 or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    private fun oscDispatch() {
        if (oscOverflow) { osc.clear(); return }
        val value = osc.toString(); osc.clear()
        val separator = value.indexOf(';')
        if (separator <= 0) return
        when (value.substring(0, separator)) {
            "0", "2" -> title = sanitizeTitle(value.substring(separator + 1))
            // 1 (icon name), 4/10/11 (colours), 7 (cwd), 8 (links), 52 (clipboard) and others are ignored.
        }
    }
    private fun sanitizeTitle(value: String): String {
        val result = StringBuilder()
        for (char in value) {
            if (result.length >= MAX_TITLE) break
            val code = char.code
            if (code < 0x20 || code in 0x7F..0x9F || code in 0x200E..0x200F || code in 0x202A..0x202E || code in 0x2066..0x2069) continue
            result.append(char)
        }
        if (result.isNotEmpty() && result.last().isHighSurrogate()) result.deleteAt(result.length - 1)
        return result.toString().trim()
    }
}

private const val NONE = '\u0000'
