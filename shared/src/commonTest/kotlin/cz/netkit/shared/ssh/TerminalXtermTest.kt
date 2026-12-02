package cz.netkit.shared.ssh

import kotlin.random.Random
import kotlin.test.*
import kotlin.time.TimeSource

/** Zadání 43: sequences from xterm ctlseqs / ECMA-48, wide characters, bounds and fuzz. */
class TerminalXtermTest {
    private fun TerminalBuffer.row(index: Int) = snapshot().screen[index]
    private fun TerminalRow.cell(column: Int) = runs.let { runs ->
        var start = 0
        runs.first { run -> (column < start + run.columns).also { if (!it) start += run.columns } }
    }

    @Test fun sgrPaletteTruecolorAndAttributes() {
        val t = TerminalBuffer(40, 4)
        t.feed("\u001b[38;5;196;48;5;21mA\u001b[38;2;1;2;3mB\u001b[38:2::4:5:6mC\u001b[48:5:200mD\u001b[0m")
        t.feed("\u001b[1;2;3;4;9mE\u001b[22;23;24;29mF\u001b[7mG\u001b[27;8mH\u001b[28;4:0mI\u001b[97;101mJ\u001b[39;49mK")
        val row = t.row(0)
        assertEquals(196, row.cell(0).foreground); assertEquals(21, row.cell(0).background)
        assertEquals(0x1000000 or 0x010203, row.cell(1).foreground)
        assertEquals(0x1000000 or 0x040506, row.cell(2).foreground)
        assertEquals(200, row.cell(3).background)
        row.cell(4).let { assertTrue(it.bold && it.dim && it.italic && it.underline && it.strikethrough) }
        row.cell(5).let { assertFalse(it.bold || it.dim || it.italic || it.underline || it.strikethrough) }
        row.cell(6).let { assertEquals(0, it.foreground); assertEquals(7, it.background) } // inverse of defaults
        assertTrue(row.cell(7).hidden); assertEquals(7, row.cell(7).foreground)
        assertFalse(row.cell(8).hidden); assertFalse(row.cell(8).underline)
        row.cell(9).let { assertEquals(15, it.foreground); assertEquals(9, it.background) }
        row.cell(10).let { assertEquals(7, it.foreground); assertEquals(0, it.background) }
        // Malformed extended colours are dropped without touching the previous state.
        t.feed("\r\n\u001b[31m\u001b[38;5mX\u001b[38;5;999mY\u001b[38;2;1mZ")
        assertEquals(1, t.row(1).cell(0).foreground)
        assertEquals(1, t.row(1).cell(2).foreground)
    }

    @Test fun alternateScreenSwitchAndRestoreKeepsPrimaryCursorAndAttributes() {
        val t = TerminalBuffer(20, 5)
        t.feed("one\r\ntwo\u001b[32m")
        val primary = t.snapshot()
        t.feed("\u001b[?1049h")
        assertTrue(t.snapshot().alternateScreen)
        assertTrue(t.snapshot().screen.all { it.text.isBlank() })
        t.feed("\u001b[0;35m\u001b[3;3HALT\u001b[?1049l")
        val back = t.snapshot()
        assertFalse(back.alternateScreen)
        assertEquals(primary.screen, back.screen)
        assertEquals(1, back.cursorRow); assertEquals(3, back.cursorColumn)
        t.feed("X")
        assertEquals(2, t.row(1).cell(3).foreground) // DECSC/DECRC restored SGR 32 with the cursor.
        // 47 and 1047 switch buffers as well; the primary content comes back unchanged.
        val before = t.snapshot().screen
        t.feed("\u001b[?47hA\u001b[?47l"); assertEquals(before, t.snapshot().screen)
        t.feed("\u001b[?1047hB\u001b[?1047l"); assertEquals(before, t.snapshot().screen)
        // Alternate output never reaches the scrollback.
        t.feed("\u001b[?1049h" + (1..20).joinToString("\r\n") { "alt$it" } + "\u001b[?1049l")
        assertTrue(t.snapshot().history.none { it.text.startsWith("alt") })
    }

    @Test fun scrollRegionIndexReverseIndexAndOriginMode() {
        val t = TerminalBuffer(10, 6)
        t.feed((0..5).joinToString("\r\n") { "r$it" })
        t.feed("\u001b[2;4r") // rows 2..4 (1-based)
        assertEquals(0, t.snapshot().cursorRow)
        t.feed("\u001b[4;1H\nX")
        assertEquals(listOf("r0", "r2", "r3", "X", "r4", "r5"), t.snapshot().screen.map { it.text.trim() })
        assertTrue(t.snapshot().history.isEmpty())
        t.feed("\u001b[2;1H\u001bM")
        assertEquals(listOf("r0", "", "r2", "r3", "r4", "r5"), t.snapshot().screen.map { it.text.trim() })
        t.feed("\u001b[?6h\u001b[1;1HO\u001b[99;1HP")
        assertEquals("O", t.row(1).text.trim()); assertEquals("P", t.row(3).text.trim().take(1))
        assertEquals("\u001b[3;2R", t.feed("\u001b[6n"))
        t.feed("\u001b[?6l\u001b[r\u001b[6;1H\n")
        assertEquals(1, t.snapshot().history.size)
    }

    @Test fun insertDeleteLinesAndCharacters() {
        val t = TerminalBuffer(10, 5)
        t.feed("a\r\nb\r\nc\r\nd\r\ne")
        t.feed("\u001b[2;1H\u001b[2L")
        assertEquals(listOf("a", "", "", "b", "c"), t.snapshot().screen.map { it.text.trim() })
        t.feed("\u001b[2M")
        assertEquals(listOf("a", "b", "c", "", ""), t.snapshot().screen.map { it.text.trim() })
        t.feed("\u001b[1;1H\u001b[2K0123456789\u001b[1;3H\u001b[2@")
        assertEquals("01  234567", t.row(0).text)
        t.feed("\u001b[3P"); assertEquals("0134567   ", t.row(0).text)
        t.feed("\u001b[1;2H\u001b[3X"); assertEquals("0   567   ", t.row(0).text)
        t.feed("\u001b[4h\u001b[1;1HZ\u001b[4l"); assertEquals("Z0   567  ", t.row(0).text)
        t.feed("\u001b[1;1H\u001b[1K"); assertEquals(" 0   567  ", t.row(0).text)
    }

    @Test fun wideCharactersOccupyTwoCellsAndWrapAsAUnit() {
        val t = TerminalBuffer(10, 3)
        t.feed("中文ab")
        val row = t.row(0)
        assertEquals("中文ab    ", row.text)
        assertEquals(10, row.columns)
        assertEquals(6, t.snapshot().cursorColumn)
        assertEquals(1, row.offsetOf(2)); assertEquals(0, row.offsetOf(1)); assertEquals(3, row.offsetOf(5))
        // A wide character never splits at the right margin.
        t.feed("\r\n123456789字x")
        assertEquals("123456789 ", t.row(1).text)
        assertEquals("字x", t.row(2).text.trimEnd())
        // Overwriting half of a wide character blanks the other half.
        t.feed("\u001b[1;2HZ")
        assertEquals(" Z文ab", t.row(0).text.trimEnd())
        // Emoji (surrogate pair split between feeds) and a combining mark.
        t.feed("\u001b[3;1H\u001b[2K\uD83D"); t.feed("\uDE00é!")
        assertEquals("😀é!", t.row(2).text.trimEnd())
        assertEquals(4, t.snapshot().cursorColumn)
        assertEquals(2, t.row(2).offsetOf(2))
        // Erase, insert and delete keep wide pairs intact or blank both halves.
        t.feed("\u001b[1;1H\u001b[2K中文中文中\u001b[1;2H\u001b[P")
        assertEquals(" 文中文中 ", t.row(0).text)
        t.feed("\u001b[1;4H\u001b[X")
        assertEquals(" 文  文中 ", t.row(0).text)
    }

    @Test fun resizeWithWideCharacterAtTheEdgeAndWindowSize() {
        val t = TerminalBuffer(12, 3)
        t.feed("0123456789中")
        t.resize(11, 3)
        assertEquals("0123456789 ", t.row(0).text)
        t.resize(30, 10)
        assertEquals(30, t.row(0).columns); assertEquals(10, t.snapshot().screen.size)
        assertEquals("\u001b[1;11R", t.feed("\u001b[6n"))
    }

    @Test fun decSpecialGraphicsAndShiftOut() {
        val t = TerminalBuffer(20, 2)
        t.feed("\u001b(0lqk\u001b(Bq\u001b)0\u000ex\u000fx")
        assertEquals("┌─┐q│x", t.row(0).text.trimEnd())
    }

    @Test fun titleIsDisplayOnlySanitizedAndBounded() {
        val t = TerminalBuffer(20, 2)
        t.feed("\u001b]0;host: ~/src\u0007")
        assertEquals("host: ~/src", t.snapshot().title)
        t.feed("\u001b]2;a‮b\u0001c\u001b\\")
        assertEquals("abc", t.snapshot().title)
        t.feed("\u001b]2;" + "x".repeat(200) + "\u0007")
        assertEquals(TerminalBuffer.MAX_TITLE, t.snapshot().title.length)
        t.feed("\u001b]2;" + "y".repeat(400) + "\u0007ok")
        assertEquals("x".repeat(128), t.snapshot().title) // Over the sequence limit: discarded.
        assertEquals("ok", t.row(0).text.trim())
        // Clipboard, colour queries, title reports and links: no effect and no reply.
        assertEquals("", t.feed("\u001b]52;c;c2VjcmV0\u0007\u001b]11;?\u0007\u001b[21t\u001b]8;;https://example.invalid\u0007"))
        assertEquals("ok", t.row(0).text.trim())
    }

    @Test fun bracketedPasteModeAndPayload() {
        val t = TerminalBuffer()
        assertFalse(t.snapshot().bracketedPaste)
        t.feed("\u001b[?2004h"); assertTrue(t.snapshot().bracketedPaste)
        assertEquals("\u001b[200~ls -l rm\u001b[201~", terminalPastePayload("ls -l\nrm", true))
        assertEquals("a  [201~b", terminalPastePayload("a\n\u001b[201~b", false))
        assertEquals("\u001b[200~a  [201~b\u001b[201~", terminalPastePayload("a\n\u001b[201~b", true))
        assertEquals("", terminalPastePayload("", true))
        t.feed("\u001b[?2004l"); assertFalse(t.snapshot().bracketedPaste)
    }

    @Test fun csiLengthLimitIncludesTheFinalByte() {
        val t = TerminalBuffer()
        val prefix = "\u001b[" + "0".repeat(TerminalBuffer.MAX_SEQUENCE - 3)
        t.feed("\u001b[31m" + prefix + "mA") // Exactly at the limit: SGR 0 resets red.
        assertEquals(7, t.row(0).cell(0).foreground)

        t.feed("\u001b[31m" + prefix + "0")
        t.feed("mOK") // One byte over: discard SGR 0 and resume printing immediately.
        assertEquals("AOK", t.row(0).text.trimEnd())
        assertEquals(1, t.row(0).cell(1).foreground)
    }

    @Test fun overlongAndUnknownSequencesAreDroppedWithoutEffect() {
        val t = TerminalBuffer(20, 3)
        t.feed("\u001b[" + "1;".repeat(200) + "31mA")
        assertEquals(7, t.row(0).cell(0).foreground); assertEquals("A", t.row(0).text.trim())
        t.feed("\u001b[?9999h\u001b[>5;5m\u001b[5 q\u001b[!pB\u001bPqdata\u001b\\C\u001b_apc\u0007D\u001b%GE\u001b[1;2\u0018F")
        assertEquals("ABCDEF", t.row(0).text.trim())
        assertEquals("\u001b[>1;10;0c", t.feed("\u001b[>c"))
        assertEquals("\u001b[?1;2c", t.feed("\u001b[c"))
    }

    @Test fun tabsRepeatAndSavedCursorDefaults() {
        val t = TerminalBuffer(30, 3)
        t.feed("a\tb\u001b[3g\u001b[1;5H\u001bH\r\tc\u001b[2;1H-\u001b[5b")
        assertEquals("a   c   b", t.row(0).text.substring(0, 9))
        assertEquals("------", t.row(1).text.trim())
        t.feed("\u001b[2;1H\u001b[Z\u001b[I"); assertEquals(4, t.snapshot().cursorColumn)
    }

    @Test fun unchangedRowsKeepTheirSnapshotInstance() {
        val t = TerminalBuffer(20, 5)
        t.feed("one\r\ntwo\r\nthree")
        val first = t.snapshot()
        t.feed("!")
        val second = t.snapshot()
        assertSame(first.screen[0], second.screen[0]); assertSame(first.screen[1], second.screen[1])
        assertNotSame(first.screen[2], second.screen[2])
        assertSame(first.history, second.history)
    }

    @Test fun fuzzRandomInputNeverBreaksInvariants() {
        val random = Random(43)
        val alphabet = "\u001b[]();:?>!\" 0123456789mHJKLMPX@hlrsu\u0007\u0018\\\r\n\t\b中😀́abc"
        val t = TerminalBuffer(30, 8, historyLimit = 50)
        repeat(4000) { round ->
            val chunk = buildString {
                repeat(random.nextInt(1, 300)) {
                    when (random.nextInt(4)) {
                        0 -> append(random.nextInt(0, 0x110000).let { if (it in 0xD800..0xDFFF) 'x'.code else it }.let { code ->
                            buildString { appendCodePoint(code) } })
                        1 -> append(random.nextInt(0, 0x10000).toChar()) // includes lone surrogates
                        else -> append(alphabet[random.nextInt(alphabet.length)])
                    }
                }
            }
            t.feed(chunk)
            if (round % 97 == 0) t.resize(random.nextInt(5, 60), random.nextInt(1, 30))
            val s = t.snapshot()
            assertEquals(t.rows, s.screen.size)
            assertTrue(s.screen.all { it.columns == t.columns })
            assertTrue(s.cursorRow in 0 until t.rows && s.cursorColumn in 0 until t.columns)
            assertTrue(s.history.size <= 50)
            assertTrue(s.title.length <= TerminalBuffer.MAX_TITLE)
            s.screen.forEach { row -> assertEquals(row.columns, row.runs.sumOf { it.columns }) }
        }
        // Random bytes interpreted as Latin-1 (what a broken decoder could deliver).
        repeat(200) { t.feed(random.nextBytes(512).map { (it.toInt() and 0xFF).toChar() }.joinToString("")) }
        assertEquals(t.rows, t.snapshot().screen.size)
    }

    @Test fun fixtureColorDemoMatchesExpectedCells() {
        // Same bytes as tools/testsrv/m1_fixture.py "netkit-xterm-colors" (printf of 256 background swatches).
        val demo = xtermColorDemo()
        var fnv = 0x811C9DC5.toInt()
        for (byte in demo.encodeToByteArray()) fnv = (fnv xor (byte.toInt() and 0xFF)) * 0x01000193
        assertEquals(0x9A12C5C8.toInt() to 3459, fnv to demo.encodeToByteArray().size) // Same pin as test_m1_fixture.py.
        val t = TerminalBuffer(40, 24)
        t.feed(demo)
        val screen = t.snapshot().screen
        val header = screen.indexOfFirst { it.text.startsWith("256 colors") }
        assertTrue(header >= 0)
        for (line in 0 until 16) for (column in 0 until 16) {
            assertEquals(line * 16 + column, screen[header + 1 + line].cell(column * 2).background)
        }
        val styles = screen[header + 17]
        assertEquals(0x1000000 or 0xFF6400, styles.cell(0).foreground)
        assertTrue(screen.any { it.text.startsWith("NETKIT_XTERM_COLORS_OK") })
    }

    @Test fun throughputOfTypicalAndRandomOutput() {
        val typical = buildString {
            var n = 0
            while (length < 1_000_000) {
                append("\u001b[01;34mdirectory-$n\u001b[0m  \u001b[01;32mscript.sh\u001b[0m  plain-file-$n.txt  ")
                append("\u001b[38;5;${n % 256}mcolour\u001b[0m \u001b[38;2;10;20;${n % 256}mtrue\u001b[0m 中文\r\n")
                if (n % 25 == 0) append("\u001b[H\u001b[2J\u001b[?25l\u001b[5;10H\u001b[K\u001b[?25h")
                n++
            }
        }
        val random = Random(7)
        val noisy = buildString { while (length < 1_000_000) append(random.nextInt(0x20, 0x7F).toChar()); }
        val t = TerminalBuffer(120, 40)
        val mark = TimeSource.Monotonic.markNow()
        repeat(5) { t.feed(typical); t.feed(noisy) }
        val elapsed = mark.elapsedNow().inWholeMilliseconds
        val megabytes = 10.0
        println("TERMINAL_THROUGHPUT chars=10000000 ms=$elapsed mbPerSecond=${(megabytes * 1000 / elapsed.coerceAtLeast(1) * 10).toLong() / 10.0}")
        assertTrue(elapsed < 20_000, "10 MB took $elapsed ms")
    }

    @Test fun paletteMatchesXtermAndKeepsContrastOnTheTerminalBackground() {
        val background = 0xFF05090C.toInt()
        assertEquals(0xFF000000.toInt(), TerminalPalette.argb(16))
        assertEquals(0xFF5F87AF.toInt(), TerminalPalette.argb(67))
        assertEquals(0xFFFFFFFF.toInt(), TerminalPalette.argb(231))
        assertEquals(0xFF080808.toInt(), TerminalPalette.argb(232))
        assertEquals(0xFFEEEEEE.toInt(), TerminalPalette.argb(255))
        assertEquals(0xFF123456.toInt(), TerminalPalette.argb(0x1123456))
        for (index in 1..15) {
            val minimum = if (index == 8) 3.0 else 4.5
            assertTrue(TerminalPalette.contrast(TerminalPalette.argb(index), background) >= minimum, "index $index")
        }
        val text = 0xFFB8F5E9.toInt()
        assertEquals(TerminalColors(text, background), TerminalPalette.resolve(TerminalRun("a"), text, background))
        assertEquals(TerminalColors(background, text), TerminalPalette.resolve(TerminalRun("a", 0, 7), text, background))
        val dim = TerminalPalette.resolve(TerminalRun("a", dim = true), text, background).foreground
        assertTrue(TerminalPalette.contrast(dim, background) < TerminalPalette.contrast(text, background))
        assertEquals(background, TerminalPalette.resolve(TerminalRun("a", hidden = true), text, background).foreground)
    }
}

/** Mirrors tools/testsrv/m1_fixture.py XTERM_COLORS (kept byte-identical; see TerminalXtermTest). */
internal fun xtermColorDemo(): String = buildString {
    append("\r\n256 colors\r\n")
    for (line in 0 until 16) {
        for (column in 0 until 16) append("\u001b[48;5;${line * 16 + column}m  ")
        append("\u001b[0m\r\n")
    }
    append("\u001b[38;2;255;100;0mTRUE\u001b[0m \u001b[1mBOLD\u001b[0m \u001b[2mDIM\u001b[0m \u001b[3mITAL\u001b[0m ")
    append("\u001b[4mUNDER\u001b[0m \u001b[7mINV\u001b[0m 中文\r\n")
    append("NETKIT_XTERM_COLORS_OK\r\nfixture> ")
}
