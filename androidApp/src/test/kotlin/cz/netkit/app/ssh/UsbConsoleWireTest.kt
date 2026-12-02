package cz.netkit.app.ssh

import com.hoho.android.usbserial.driver.UsbSerialPort
import cz.netkit.shared.ssh.*
import java.lang.reflect.Proxy
import java.util.EnumSet
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlin.test.*

class UsbConsoleWireTest {
    @Test fun closingTabUnblocksReaderAndReleasesWireOnce() = runBlocking {
        val reading = CountDownLatch(1)
        val released = CountDownLatch(1)
        val closes = AtomicInteger()
        val finished = CompletableDeferred<Boolean>()
        val fake = object : ConsoleWire {
            override val input = object : InputStream() {
                override fun read(): Int {
                    reading.countDown()
                    check(released.await(5, TimeUnit.SECONDS))
                    return -1
                }
            }
            override fun write(text: String) {}
            override fun close() { closes.incrementAndGet(); released.countDown() }
        }
        val session = ConsoleConnection(this, { fake }, {}, {}, { finished.complete(it) })
        session.start()
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            session.close()
            assertFalse(withTimeout(5000) { finished.await() })
            assertFalse(session.send("after-close"))
            assertEquals(1, closes.get())
        } finally { session.close() }
    }

    @Test fun configuredPortReadsWritesBreaksAndEndsOnDetach() = runBlocking {
        var attached = true
        var released = 0
        val calls = mutableListOf<String>()
        val fake = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(UsbSerialPort::class.java)) { _, method, args ->
            when (method.name) {
                "setParameters", "setFlowControl", "setDTR", "setBreak" -> { calls += method.name + args.joinToString(); null }
                "getSupportedControlLines" -> EnumSet.of(UsbSerialPort.ControlLine.DTR)
                "read" -> if (attached) { (args[0] as ByteArray)[0] = 65; 1 } else 0
                "write" -> { calls += (args[0] as ByteArray).decodeToString(); null }
                "close" -> { calls += "closed"; null }
                else -> error(method.name)
            }
        } as UsbSerialPort
        val wire = SerialWire(fake, { attached }, { released++ })
        wire.configure(SerialSettings(115200,7,SerialParity.EVEN,SerialStopBits.TWO,true))
        assertEquals(65, wire.input.read())
        wire.write("ok")
        wire.sendBreak()
        attached = false
        assertEquals(-1, wire.input.read())
        wire.close()
        wire.close()
        assertEquals(listOf("setParameters115200, 7, 2, 2","setFlowControlRTS_CTS","setDTRtrue","ok",
            "setBreaktrue","setBreakfalse","closed"), calls)
        assertEquals(1, released)
    }
    /** Fake port for the cable-pull cases (review P3): a read blocks until the port closes, writes fail once detached. */
    private class PulledPort {
        @Volatile var attached = true
        @Volatile var closed = false
        val released = AtomicInteger()
        val port = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(UsbSerialPort::class.java)) { _, method, args ->
            when (method.name) {
                "setParameters", "setFlowControl", "setDTR", "setBreak" -> null
                "getSupportedControlLines" -> EnumSet.of(UsbSerialPort.ControlLine.DTR)
                "read" -> { while (!closed) Thread.sleep(10); throw IOException("closed") }
                "write" -> { if (closed || !attached) throw IOException("USB write failed"); null }
                "close" -> { closed = true; null }
                else -> error(method.name)
            }
        } as UsbSerialPort
        val wire = SerialWire(port, { attached }, { released.incrementAndGet() })
    }

    @Test fun writeAfterCablePullEndsTheWireAsEof() {
        val pulled = PulledPort()
        pulled.wire.write("before")
        pulled.attached = false
        pulled.wire.write("after pull")   // no exception: the line is gone, not broken
        assertTrue(pulled.closed, "the port is closed so a blocked read wakes up")
        assertEquals(1, pulled.released.get())
        assertEquals(-1, pulled.wire.input.read())
        pulled.wire.write("late")         // writes after the end are ignored
        pulled.wire.close()
        assertEquals(1, pulled.released.get())
    }

    @Test fun writeFailureWhileAttachedStaysAnError() {
        val failing = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(UsbSerialPort::class.java)) { _, method, _ ->
            if (method.name == "write") throw IOException("stall") else if (method.name == "close") null else error(method.name)
        } as UsbSerialPort
        val wire = SerialWire(failing, { true }, {})
        assertFailsWith<IOException> { wire.write("x") }
        wire.close()
    }

    @Test fun sessionEndsCleanlyWhenTheCableIsPulledDuringWrite() = runBlocking {
        val pulled = PulledPort()
        val finished = CompletableDeferred<Boolean>()
        val session = ConsoleConnection(this, { pulled.wire }, {}, {}, { finished.complete(it) })
        session.start()
        try {
            pulled.attached = false
            assertTrue(session.send("show running-config\r"))
            assertFalse(withTimeout(5000) { finished.await() }, "cable pull is EOF, not a failure")
            assertEquals(1, pulled.released.get())
        } finally { session.close() }
    }
    /** Review P2: every driver read is one full packet-aligned buffer, and UTF-8 split across packets stays intact. */
    @Test fun readsArePacketAlignedAndUtf8SurvivesPacketBoundaries() {
        val text = buildString { repeat(400) { append("Příliš žluťoučký kůň úpěl ďábelské ódy 🐴 #$it\r\n") } }
        val bytes = text.encodeToByteArray()
        val packets = ArrayDeque((bytes.indices step 64).map { bytes.copyOfRange(it, minOf(it + 64, bytes.size)) })
        val requested = mutableListOf<Int>()
        var attached = true
        val port = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(UsbSerialPort::class.java)) { _, method, args ->
            when (method.name) {
                "read" -> {
                    val dest = args[0] as ByteArray
                    val length = args[1] as Int
                    requested += length
                    check(length <= dest.size)
                    val packet = packets.removeFirstOrNull()
                    if (packet == null) { attached = false; 0 } else { packet.copyInto(dest); packet.size }
                }
                "close" -> null
                else -> error(method.name)
            }
        } as UsbSerialPort
        val wire = SerialWire(port, { attached }, {}, packetSize = 64)
        // The same decoder as ConsoleConnection, with its 4096-char reads (odd byte lengths after split characters).
        val reader = wire.input.reader(Charsets.UTF_8)
        val chars = CharArray(4096)
        val received = StringBuilder()
        while (true) { val n = reader.read(chars); if (n < 0) break; received.appendRange(chars, 0, n) }
        assertEquals(text, received.toString())
        assertTrue(requested.isNotEmpty())
        assertTrue(requested.all { it == alignedSerialReadSize(64) }, "requests: ${requested.distinct()}")
        // A single-byte read also asks the driver for the full aligned buffer (FTDI rejects lengths <= 2).
        val single = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(UsbSerialPort::class.java)) { _, method, args ->
            when (method.name) {
                "read" -> { assertEquals(512 * 16, args[1] as Int); "AB".encodeToByteArray().copyInto(args[0] as ByteArray); 2 }
                "close" -> null
                else -> error(method.name)
            }
        } as UsbSerialPort
        val one = SerialWire(single, { true }, {}, packetSize = 512)
        assertEquals('A'.code, one.input.read())
        assertEquals('B'.code, one.input.read()) // served from the held-back bytes, no second driver read needed
        wire.close(); one.close()
        assertEquals(listOf(8192, 8192, 8000, 10000), listOf(64, 512, 1000, 10000).map(::alignedSerialReadSize))
    }
}
