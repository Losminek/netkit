package cz.netkit.app.ssh

import com.hoho.android.usbserial.driver.UsbSerialPort
import cz.netkit.shared.ssh.*
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.net.Socket
import java.util.Collections
import java.util.EnumSet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** Zadání 72: pasting through the real console queue and wires; the timing rules are in shared TerminalPasteRunTest. */
class TerminalPasteTransportTest {
    /** Peer that takes one write per permit, like a slow serial device. */
    private class SlowWire : ConsoleWire {
        val permits = Semaphore(0)
        val started = Semaphore(0)
        val writes: MutableList<String> = Collections.synchronizedList(mutableListOf())
        private val closed = CountDownLatch(1)
        override val input = object : InputStream() {
            override fun read(): Int { closed.await(); return -1 }
        }
        override fun write(text: String) {
            started.release()
            check(permits.tryAcquire(5, TimeUnit.SECONDS))
            writes += text
        }
        override fun close() { closed.countDown() }
    }

    private fun steps(text: String, bracketed: Boolean = false) =
        assertIs<TerminalPasteCheck.Ready>(checkTerminalPaste(text)).paste.steps(bracketed)

    private fun connected(block: suspend CoroutineScope.(ConsoleConnection, SlowWire, TerminalPasteSessions) -> Unit) = runBlocking {
        withTimeout(20_000) {
            val wire = SlowWire()
            val ready = CompletableDeferred<Unit>()
            val ended = CompletableDeferred<Boolean>()
            val connection = ConsoleConnection(this, { wire }, {}, { ready.complete(Unit) }, { ended.complete(it) })
            connection.start()
            ready.await()
            try { block(connection, wire, TerminalPasteSessions(this)) }
            finally { wire.permits.release(1000); connection.close(); ended.await() }
        }
    }

    @Test fun fullConsoleQueueKeepsEveryLineInOrder() = connected { connection, wire, sessions ->
        assertTrue(connection.send("first"))
        withContext(Dispatchers.IO) { wire.started.acquire() }
        var queued = 0
        while (connection.send("q$queued")) queued++
        assertTrue(queued > 0)
        val lines = (1..100).map { "line $it" }
        assertTrue(sessions.start("s", steps(lines.joinToString("\n", postfix = "\n")), 0, false, connection))
        yield()
        wire.permits.release(1000)
        sessions.state.first { it.isEmpty() }
        assertEquals(listOf("first") + (0 until queued).map { "q$it" } + lines.map { it + "\r" }, wire.writes.toList())
    }

    @Test fun stopLeavesNoPastedLineBehindInTheConsoleQueue() = connected { connection, wire, sessions ->
        assertTrue(connection.send("busy"))
        withContext(Dispatchers.IO) { wire.started.acquire() }
        sessions.start("s", steps("a\nb\nc"), 0, false, connection)
        yield()
        sessions.stop("s")
        assertTrue(connection.send("after"))
        wire.permits.release(1000)
        while (wire.writes.size < 2) delay(5)
        assertEquals(listOf("busy", "after"), wire.writes.toList())
    }

    @Test fun closedConnectionEndsARunningPaste() = connected { connection, wire, sessions ->
        sessions.start("s", steps("a\nb\nc"), 0, false, connection)
        yield()
        withContext(Dispatchers.IO) { wire.started.acquire() }
        connection.close()
        wire.permits.release(1000)
        val end = sessions.state.first { it["s"]?.running == false }.getValue("s")
        assertTrue(end.sent <= 1)
        assertTrue(wire.writes.size <= 1)
        assertFalse(connection.paste(steps("late").single().write))
    }

    @Test fun serialLineEndingAppliesToTypingAndPasteAndLongWritesAreSplit() {
        for ((ending, enter) in listOf(ConsoleLineEnding.CR to "\r", ConsoleLineEnding.LF to "\n", ConsoleLineEnding.CRLF to "\r\n")) {
            val writes = mutableListOf<ByteArray>()
            val port = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(UsbSerialPort::class.java)) { _, method, args ->
                when (method.name) {
                    "write" -> { writes += (args[0] as ByteArray); null }
                    "getSupportedControlLines" -> EnumSet.noneOf(UsbSerialPort.ControlLine::class.java)
                    else -> null
                }
            } as UsbSerialPort
            val wire = SerialWire(port, { true }, {}, lineEnding = ending)
            wire.write("\r")
            wire.write("show run\r")
            assertEquals("${enter}show run$enter", writes.joinToString("") { it.decodeToString() })
            writes.clear()
            val long = "ř".repeat(1000) + "\r"
            wire.write(long)
            assertTrue(writes.all { it.size <= SERIAL_WRITE_CHUNK })
            assertEquals("ř".repeat(1000) + enter, writes.fold(byteArrayOf()) { all, part -> all + part }.decodeToString())
        }
    }

    @Test fun telnetSendsCrLfForAWholePastedLine() {
        val output = ByteArrayOutputStream()
        val socket = object : Socket() {
            override fun getInputStream(): InputStream = byteArrayOf().inputStream()
            override fun getOutputStream(): OutputStream = output
        }
        val wire = TelnetWire(socket)
        wire.write("\r")
        wire.write("show run\r")
        assertEquals("\r\nshow run\r\n", output.toByteArray().decodeToString())
    }
}
