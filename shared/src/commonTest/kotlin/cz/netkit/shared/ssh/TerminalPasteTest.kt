package cz.netkit.shared.ssh

import kotlin.test.*
import kotlinx.coroutines.test.runTest

internal val unsafeFormatCodes = listOf(0x00AD, 0x061C, 0x180E, 0x200B, 0x200E, 0x200F, 0xFEFF) +
    (0x2028..0x202E) + (0x2060..0x206F) + (0xFFF9..0xFFFB)

class TerminalPasteTest {
    private fun ready(text: String) = assertIs<TerminalPasteCheck.Ready>(checkTerminalPaste(text)).paste
    private fun rejected(text: String) = assertIs<TerminalPasteCheck.Rejected>(checkTerminalPaste(text)).reason
    private fun texts(paste: TerminalPaste) = paste.steps(bracketed = false).map { it.text }

    @Test fun everyLineEndSplitsTheSameAndEmptyLinesStay() {
        for (end in listOf("\r", "\n", "\r\n")) {
            val open = ready(listOf("first", "", "last").joinToString(end))
            assertEquals(listOf("first", "", "last"), open.lines)
            assertFalse(open.endsWithNewline)
            assertEquals(listOf("first\r", "\r", "last"), texts(open))
            val closed = ready(listOf("first", "", "last", "").joinToString(end))
            assertEquals(listOf("first", "", "last"), closed.lines)
            assertTrue(closed.endsWithNewline)
            assertEquals(listOf("first\r", "\r", "last\r"), texts(closed))
        }
        assertEquals(listOf("a", "", "b", "c"), ready("a\n\rb\r\nc").lines)
        assertEquals(listOf("\r", "\r"), texts(ready("\n\n")))
    }

    @Test fun singleLineModeKeepsTextAndNeverContainsEnter() {
        assertEquals("a b  c ", ready("a\r\nb\n\nc\n").singleLine)
        val plain = ready("show version")
        assertFalse(plain.multiline)
        assertEquals("show version", plain.singleLine)
        assertTrue(ready("show version\n").multiline)
        // Longer than the old 16384 cut: nothing is lost.
        assertEquals(40_000, ready("x".repeat(40_000)).singleLine.length)
    }

    @Test fun noControlCharacterReachesTheTerminalInAnyMode() {
        val codes = (0..31) + (127..159)
        for (code in codes) {
            val char = code.toChar()
            val paste = ready("a${char}b")
            val lineEnd = char == '\r' || char == '\n'
            assertEquals(!lineEnd, paste.replacedControls, "code $code")
            assertTrue(paste.lines.all { line -> line.none { it.code in codes } }, "code $code")
            assertEquals("a b", paste.singleLine, "code $code")
            assertEquals(if (lineEnd) listOf("a\r", "b") else listOf("a b"), texts(paste), "code $code")
            assertEquals(if (lineEnd) "a\rb" else "a b", paste.steps(bracketed = true).single().text, "code $code")
        }
        for (marker in listOf("\u001b[201~", "\u009b201~")) {
            val hostile = ready("x${marker}reload\ny")
            assertTrue(hostile.replacedControls)
            assertTrue(hostile.lines.none { '\u001b' in it || '\u009b' in it })
        }
    }

    @Test fun formatControlsAreSpacesAndNeverLineEnds() {
        for (code in unsafeFormatCodes) {
            val value = "a${code.toChar()}b"
            val paste = ready(value)
            assertTrue(terminalPasteNeedsReview(value), "code $code")
            assertTrue(paste.replacedControls, "code $code")
            assertFalse(paste.multiline, "code $code")
            assertEquals("a b", paste.singleLine, "code $code")
            assertEquals(listOf("a b"), paste.preview().head, "code $code")
        }
        // Check both neighbours of every interval, including ZWNJ and ZWJ.
        for (code in unsafeFormatCodes.flatMap { listOf(it - 1, it + 1) } - unsafeFormatCodes.toSet()) {
            val value = "a${code.toChar()}b"
            assertFalse(terminalPasteNeedsReview(value), "code $code")
            assertFalse(ready(value).replacedControls, "code $code")
            assertEquals(value, ready(value).singleLine, "code $code")
        }
    }

    @Test fun previewMatchesActualWritesWithBomBidiAndJoiners() = runTest {
        val paste = ready("\uFEFFshow\u202E clock\r\nA\u200CB\u200DC\u2029")
        val lines = paste.preview().head
        assertEquals(listOf(" show  clock", "A\u200CB\u200DC "), lines)
        assertFalse(paste.endsWithNewline)
        assertEquals(lines.joinToString(" "), paste.singleLine)
        for (bracketed in listOf(false, true)) {
            val writes = StringBuilder()
            for (step in paste.steps(bracketed)) step.write.writeTo { writes.append(it) }
            val body = lines.joinToString("\r")
            assertEquals(if (bracketed) "\u001b[200~${body}\u001b[201~" else body, writes.toString())
        }
    }

    @Test fun limitsAcceptTheBoundaryAndRefuseOneMore() {
        assertEquals(TERMINAL_PASTE_MAX_BYTES, ready("x".repeat(TERMINAL_PASTE_MAX_BYTES)).singleLine.length)
        assertEquals(TerminalPasteRejection.TOO_LARGE, rejected("x".repeat(TERMINAL_PASTE_MAX_BYTES + 1)))
        // 2, 3 and 4 byte characters count by their UTF-8 size, a surrogate pair as one character.
        for ((char, bytes) in listOf("ř" to 2, "€" to 3, "😀" to 4)) {
            assertEquals(bytes, char.encodeToByteArray().size)
            val full = char.repeat(TERMINAL_PASTE_MAX_BYTES / bytes) + "x".repeat(TERMINAL_PASTE_MAX_BYTES % bytes)
            assertEquals(TERMINAL_PASTE_MAX_BYTES, full.encodeToByteArray().size)
            assertEquals(full, ready(full).singleLine)
            assertEquals(TerminalPasteRejection.TOO_LARGE, rejected(full + "x"))
        }
        assertEquals(TERMINAL_PASTE_MAX_LINES, ready("\n".repeat(TERMINAL_PASTE_MAX_LINES)).lines.size)
        assertEquals(TERMINAL_PASTE_MAX_LINES, ready("\n".repeat(TERMINAL_PASTE_MAX_LINES - 1) + "x").lines.size)
        assertEquals(TerminalPasteRejection.TOO_MANY_LINES, rejected("\n".repeat(TERMINAL_PASTE_MAX_LINES) + "x"))
        assertEquals(TerminalPasteRejection.TOO_MANY_LINES, rejected("\n".repeat(TERMINAL_PASTE_MAX_LINES + 1)))
    }

    @Test fun previewShowsBothEndsAndTheOmittedCount() {
        val short = ready((1..8).joinToString("\n")).preview()
        assertEquals((1..8).map { "$it" }, short.head)
        assertEquals(0, short.omitted)
        val long = ready((1..80).joinToString("\n")).preview()
        assertEquals(listOf("1", "2", "3", "4", "5"), long.head)
        assertEquals(72, long.omitted)
        assertEquals(listOf("78", "79", "80"), long.tail)
        assertEquals(201, ready("x".repeat(500)).preview().head.single().length)
    }

    @Test fun contentIsNotPrintedByToString() = assertFalse("enable" in ready("enable\nsecret").toString())
}
