@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package cz.netkit.shared.ssh

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.Json
import kotlin.test.*

class ConsoleTextTest {
    @Test fun enterFollowsTheLineEndingInTypingAndPaste() {
        assertEquals("\r", withLineEnding("\r", ConsoleLineEnding.CR))
        assertEquals("\n", withLineEnding("\r", ConsoleLineEnding.LF))
        assertEquals("\r\n", withLineEnding("\r", ConsoleLineEnding.CRLF))
        assertEquals("show run\n", withLineEnding("show run\r", ConsoleLineEnding.LF))
        assertEquals("a\r\nb\r\n", withLineEnding("a\rb\r", ConsoleLineEnding.CRLF))
        assertEquals("no enter", withLineEnding("no enter", ConsoleLineEnding.CRLF))
        // Telnet: a whole line keeps the NVT newline, not CR NUL.
        assertContentEquals("show run\r\n".encodeToByteArray(),
            TelnetCodec.encode(withLineEnding("show run\r", ConsoleLineEnding.CRLF).encodeToByteArray()))
    }

    @Test fun localEchoShowsTextEnterAndBackspaceOnly() {
        val grid = TerminalBuffer(10, 3)
        val echo = TerminalLocalEcho(grid)
        echo.receive(">")
        echo.echo("abř\u007f\r\b")
        echo.echo("語\be\u0301\u007f\u007f")
        assertFalse(echo.echo("\t\u0003\u001a\u009b"))
        val view = grid.snapshot()
        assertEquals(listOf(">ab", "", ""), view.screen.map { it.text.trimEnd() })
        assertEquals(1, view.cursorRow)
        assertEquals(0, view.cursorColumn)
    }

    @Test fun localEchoSkipsEveryKeySequence() {
        val grid = TerminalBuffer()
        val echo = TerminalLocalEcho(grid)
        for (key in TerminalKey.entries.filter { it != TerminalKey.ENTER && it != TerminalKey.BACKSPACE }) for (application in listOf(false, true))
            for (modifiers in 0..7) assertFalse(echo.echo(terminalKeySequence(key, application,
                control = modifiers and 1 != 0, alt = modifiers and 2 != 0, shift = modifiers and 4 != 0)), "$key $modifiers")
        assertFalse(echo.echo(terminalTextSequence("b", alt = true)))
        assertFalse(echo.echo("\u001b["))
        echo.echo("\u001b[200~a\rb\u001b[201~")
        assertEquals(listOf("a", "b"), grid.snapshot().screen.take(2).map { it.text.trimEnd() })
    }

    @Test fun eraseAtMarginAndAcrossSoftWrapOnTheActualGrid() {
        val grid = TerminalBuffer(10, 2)
        val echo = TerminalLocalEcho(grid)
        echo.echo("1234567890\b")
        assertEquals("123456789 ", grid.snapshot().screen[0].text)
        assertEquals(9, grid.snapshot().cursorColumn)
        echo.echo("0a\u007f\u007f")
        assertEquals(listOf("123456789 ", "          "), grid.snapshot().screen.map { it.text })
        assertEquals(0, grid.snapshot().cursorRow)
        assertEquals(9, grid.snapshot().cursorColumn)
    }

    @Test fun wideGlyphsEraseAcrossWrapAndScrollWithoutErasingThePrompt() {
        val grid = TerminalBuffer(10, 2)
        val echo = TerminalLocalEcho(grid)
        echo.receive("header\r\n>")
        echo.echo("12345678語\b\b")
        assertEquals(listOf(">1234567", ""), grid.snapshot().screen.map { it.text.trimEnd() })
        echo.echo("語\b") // a double-width glyph ending in the last column
        assertEquals(">1234567  ", grid.snapshot().screen.first().text)
        echo.echo("\b".repeat(12))
        assertEquals(">", grid.snapshot().screen.first().text.trimEnd())
        assertEquals(1, grid.snapshot().cursorColumn)
    }

    @Test fun localEchoBetweenRemoteFragmentsPreservesTextColourTitleAndReplies() {
        val grid = TerminalBuffer()
        val echo = TerminalLocalEcho(grid)
        echo.receive("\u001b[3")
        echo.echo("a")
        assertEquals("a", grid.snapshot().screen.first().text.trimEnd())
        echo.receive("1mX\u001b]2;rem")
        echo.echo("b\b")
        echo.receive("ote\u001b")
        echo.echo("c")
        echo.receive("\\\uD83D")
        echo.echo("d")
        assertEquals("\u001b[1;7R", echo.receive("\uDE00\u001b[6n"))
        val view = grid.snapshot()
        assertEquals("remote", view.title)
        assertEquals("aXcd😀", view.screen.first().text.trimEnd())
        assertEquals("a", view.screen.first().runs.first().text)
        assertEquals(1, view.screen.first().runs[1].foreground)
    }

    @Test fun remoteStringsRemainBoundedAndIgnoredAcrossReads() {
        val grid = TerminalBuffer()
        val echo = TerminalLocalEcho(grid)
        for (begin in listOf("\u001b]2;", "\u001bP", "\u001b[", "\u001b_")) {
            echo.receive(begin)
            echo.receive("1".repeat(8192))
            echo.echo("a")
            echo.receive(if (begin.endsWith("[")) "m" else "\u001b\\")
        }
        assertEquals("aaaa", grid.snapshot().screen.first().text.trimEnd())
        assertEquals("", grid.snapshot().title)
    }

    @Test fun fragmentedRemoteOutputHasTheSameScreenAndRepliesWithEchoEnabled() {
        val chunks = listOf("start\u001b[", "4", "\b", ";31mR", "\u001b]2;title", "\u001b", "\\",
            "\u001b(", "0q\u001b(B", "\u001b[2", "\u0018ok", "\u001bPignored", "\u0007",
            "\u001b]2;aborted\u001b", "[0m", "\r\n\uD83D", "\uDE00", "\u001b[6", "n")
        val plain = TerminalBuffer()
        val grid = TerminalBuffer()
        val echo = TerminalLocalEcho(grid)
        for (chunk in chunks) {
            assertEquals(plain.feed(chunk), echo.receive(chunk))
            assertEquals(plain.snapshot(), grid.snapshot())
        }
    }

    @Test fun oldConsoleProfilesKeepDefaultsAndEncoding() {
        val stored = """{"id":"u","name":"USB","kind":"SERIAL"}"""
        val old = Json.decodeFromString<ConsoleProfile>(stored)
        assertEquals(ConsoleLineEnding.CR, old.lineEnding)
        assertFalse(old.localEcho)
        assertTrue(old.valid())
        assertEquals(stored, Json.encodeToString(old))
        // The backup writes defaults; an untouched profile must still look the same to an older version.
        val full = Json { encodeDefaults = true }.encodeToString(old)
        assertFalse("lineEnding" in full || "localEcho" in full)
        for (ending in ConsoleLineEnding.entries) {
            val changed = old.copy(lineEnding = ending, localEcho = true)
            assertTrue(changed.valid())
            assertEquals(changed, Json.decodeFromString<ConsoleProfile>(Json.encodeToString(changed)))
        }
    }

    @Test fun heldKeyRepeatsAfterFourHundredMillisecondsUntilReleased() = runTest {
        var sent = 0
        val held = launch { repeatTerminalKey({ true }) { sent++ } }
        advanceTimeBy(399); runCurrent(); assertEquals(0, sent)
        advanceTimeBy(1); runCurrent(); assertEquals(1, sent)
        advanceTimeBy(59); runCurrent(); assertEquals(1, sent)
        advanceTimeBy(1); runCurrent(); assertEquals(2, sent)
        advanceTimeBy(120); runCurrent(); assertEquals(4, sent)
        held.cancel(); advanceUntilIdle()
        assertEquals(4, sent)
    }

    @Test fun repeatEndsOnDisconnectAndDoesNotResume() = runTest {
        var connected = true
        var sent = 0
        val held = launch { repeatTerminalKey({ connected }) { sent++ } }
        advanceTimeBy(460); runCurrent(); assertEquals(2, sent)
        connected = false
        advanceTimeBy(60); runCurrent()
        assertTrue(held.isCompleted)
        connected = true
        advanceUntilIdle(); assertEquals(2, sent)
        val offline = launch { repeatTerminalKey({ false }) { sent++ } }
        advanceUntilIdle(); assertTrue(offline.isCompleted); assertEquals(2, sent)
        assertEquals(setOf(TerminalKey.UP, TerminalKey.DOWN, TerminalKey.LEFT, TerminalKey.RIGHT, TerminalKey.BACKSPACE), TERMINAL_REPEATING_KEYS)
    }
}
