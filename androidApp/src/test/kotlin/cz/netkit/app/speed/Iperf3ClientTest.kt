package cz.netkit.app.speed

import cz.netkit.shared.speed.ByteSample
import cz.netkit.shared.speed.Iperf3Protocol
import cz.netkit.shared.speed.Iperf3Options
import cz.netkit.shared.speed.Iperf3ServerFailure
import cz.netkit.shared.speed.Iperf3State
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.channels.ReadableByteChannel
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.coroutines.*
import org.testng.SkipException

class Iperf3ClientTest {
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private suspend fun withFixture(block: suspend (InetSocketAddress, BufferedReader) -> Unit) {
        val root = generateSequence(File(".").absoluteFile) { it.parentFile }
            .map { File(it, "tools/testsrv/iperf3_fixture.py") }.first { it.isFile }
        val server = ProcessBuilder("python3", "-I", root.absolutePath, "--port", "0")
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val output = server.inputStream.bufferedReader()
            val port = output.readLine()?.toInt() ?: error("fixture did not start")
            block(InetSocketAddress(loopback, port), output)
            assertTrue(server.waitFor(5, TimeUnit.SECONDS), "fixture did not finish")
            assertEquals(0, server.exitValue())
        } finally {
            server.destroyForcibly()
            server.waitFor(5, TimeUnit.SECONDS)
        }
    }

    private suspend fun direction(target: InetSocketAddress, reverse: Boolean): Iperf3Measurement {
        val options = Iperf3Options(streams = 2, seconds = 3, reverse = reverse, bitsPerSecond = 2_000_000)
        val seen = mutableListOf<ByteSample>()
        var bound = 0
        val result = Iperf3Client { bound++ }.measure(target, options) { seen.add(it) }
        assertEquals(3, bound)
        assertEquals(2, result.workingStreams)
        if (reverse) assertEquals(seen.last().bytes, result.summary.totalBytes)
        assertTrue(seen.last().elapsedMs in 3000L..5000L)
        assertTrue(seen.size >= 2 && seen.zipWithNext().all { (a,b) -> b.elapsedMs > a.elapsedMs && b.bytes > a.bytes })
        assertTrue(seen.last().bytes in 1_100_000L..1_850_000L, "two paced streams: ${seen.last()}")
        return result
    }

    @Test fun upload() = runBlocking {
        withFixture { target, output ->
            val result = direction(target, false)
            assertNull(result.retransmits)
            val (received, seconds) = output.readLine().split(' ')
            assertEquals(received.toLong(), result.summary.totalBytes)
            assertEquals(received.toDouble() * 8 / seconds.toDouble() / 1e6, result.summary.mbps, 1e-9)
        }
    }

    @Test fun reverse() = runBlocking { withFixture { target, _ -> assertEquals(3L, direction(target, true).retransmits) } }

    private suspend fun cancelTransfer(target: InetSocketAddress, options: Iperf3Options) = coroutineScope {
        val halfway = CompletableDeferred<Unit>()
        val test = launch {
            Iperf3Client {}.measure(target, options) { point ->
                if (point.elapsedMs >= options.seconds * 500L) halfway.complete(Unit)
            }
        }
        withTimeout(options.seconds * 500L + 5_000) { halfway.await() }
        withTimeout(2_000) { test.cancelAndJoin() }
        assertTrue(test.isCancelled)
    }

    @Test fun stopInTransferSendsTerminate() = runBlocking {
        withFixture { target, _ -> cancelTransfer(target, Iperf3Options(seconds = 4, bitsPerSecond = 100_000)) }
    }

    private suspend fun <T> withPeer(peer: (Socket, ServerSocket) -> Unit, client: suspend (InetSocketAddress) -> T): T =
        coroutineScope {
            ServerSocket(0, 9, loopback).use { listener ->
                listener.soTimeout = 5_000
                val server = launch(Dispatchers.IO) {
                    listener.accept().use { control ->
                        control.soTimeout = 15_000
                        DataInputStream(control.getInputStream()).readFully(ByteArray(37))
                        peer(control, listener)
                    }
                }
                client(InetSocketAddress(loopback, listener.localPort)).also { server.join() }
            }
        }

    private suspend fun controlFailure(peer: (Socket, ServerSocket) -> Unit) = withPeer(peer) { target ->
        assertFailsWith<Exception> { Iperf3Client {}.measure(target, Iperf3Options(), {}) }
    }

    private fun startPeer(control: Socket, listener: ServerSocket, streams: Int, run: (List<Socket>) -> Unit) {
        val output = control.getOutputStream()
        val input = DataInputStream(control.getInputStream())
        output.write(9)
        input.readFully(ByteArray(input.readInt()))
        output.write(10)
        val data = mutableListOf<Socket>()
        try {
            repeat(streams) {
                val stream = listener.accept()
                data.add(stream)
                stream.soTimeout = 5_000
                DataInputStream(stream.getInputStream()).readFully(ByteArray(37))
            }
            output.write(byteArrayOf(1, 2))
            run(data)
        } finally {
            data.forEach { it.close() }
        }
    }

    @Test fun minimumRateInForm() {
        val form = Iperf3Form(host = "127.0.0.1", seconds = "3", reverse = true)
        for (rate in listOf("0.01", "0,01")) {
            val options = assertNotNull(form.copy(rateMbps = rate).options)
            assertEquals(10_000L, options.bitsPerSecond)
            assertEquals(7_423L, options.payloadLimitBytes)
        }
        for (rate in listOf("0.000001", "0,009999", "-1", "abc", "1000000.1")) {
            assertNull(form.copy(rateMbps = rate).options, rate)
        }
        for (rate in listOf("", "0")) assertEquals(0L, form.copy(rateMbps = rate).options?.bitsPerSecond)
    }

    @Test fun shortReverseAllowsInitialBlockAnd300msControlRtt() = runBlocking {
        val options = Iperf3Options(streams = 2, seconds = 3, reverse = true, bitsPerSecond = 10_000_000)
        val budget = Iperf3ReceiveBudget(options.payloadLimitBytes)
        // Each stream sends one block at startup and another 125,000 B every 100 ms.
        val block = ByteBuffer.allocate(options.blockBytes)
        repeat(options.streams * (1 + options.seconds * 10)) {
            assertEquals(125_000, budget.read(block) { it.remaining() })
        }
        // Model the extra RTT in virtual time. EXCHANGE_RESULTS arrives after three more blocks per stream.
        val pending = IntArray(options.streams) { 3 * options.blockBytes }
        val streams = pending.indices.map { i ->
            channel { dst -> minOf(pending[i], dst.remaining()).also { pending[i] -= it } }
        }
        val control = channel { dst ->
            if (pending.all { it == 0 }) { dst.put(Iperf3State.EXCHANGE_RESULTS.wire.toByte()); 1 } else 0
        }
        val state = Iperf3Client {}.drainUntilState(control, streams, budget)
        assertEquals(Iperf3State.EXCHANGE_RESULTS.wire.toByte(), state)
    }

    @Test fun ignoringReverseLimitSendsTerminateDuringTransferAndDrain() = runBlocking {
        val options = Iperf3Options(streams = 2, seconds = 3, reverse = true, bitsPerSecond = 10_000)
        for (duringDrain in listOf(false, true)) {
            withPeer({ control, listener ->
                startPeer(control, listener, options.streams) { streams ->
                    // 4.3 seconds of data plus two 1 KiB blocks per stream.
                    streams.forEach { it.getOutputStream().write(ByteArray(7_423)) }
                    if (duringDrain) assertEquals(4, control.getInputStream().read())
                    streams.last().getOutputStream().write(1)
                    assertEquals(12, control.getInputStream().read())
                }
            }) { target ->
                val error = assertFailsWith<SpeedTestFailure> { Iperf3Client {}.measure(target, options, {}) }
                assertEquals(SpeedFailureKind.IPERF_LIMIT_EXCEEDED, error.kind)
            }
        }
    }

    @Test fun reverseBudgetBoundsEachReadAndDetectsOneExtraByte() {
        val budget = Iperf3ReceiveBudget(150)
        val buffer = ByteBuffer.allocate(128)
        assertEquals(128, budget.read(buffer) { it.remaining() })
        assertEquals(22, budget.read(buffer) { assertEquals(23, it.remaining()); 22 })
        val failure = assertFailsWith<SpeedTestFailure> {
            budget.read(buffer) { assertEquals(1, it.remaining()); 1 }
        }
        assertEquals(SpeedFailureKind.IPERF_LIMIT_EXCEEDED, failure.kind)
    }

    private fun channel(readInto: (ByteBuffer) -> Int) = object : ReadableByteChannel {
        override fun read(dst: ByteBuffer) = readInto(dst)
        override fun isOpen() = true
        override fun close() {}
    }

    @Test fun drainDropsBrokenStreamAndCapsUnpacedReadsWhileWaitingForControl() = runBlocking {
        var brokenReads = 0
        val broken = channel { brokenReads++; throw IOException("connection reset") }
        var discarded = 0
        val data = channel { buffer -> buffer.remaining().also { discarded += it } }
        var polls = 0
        val control = channel { buffer ->
            if (++polls > 150) { buffer.put(13); 1 } else 0
        }
        val state = Iperf3Client {}.drainUntilState(control, listOf(broken, data), Iperf3ReceiveBudget(null))
        assertEquals(13.toByte(), state)
        assertEquals(1, brokenReads)
        assertEquals(16 * 1024 * 1024, discarded)
    }

    @Test fun drainUsesOnlyTheRemainingReverseBudget() = runBlocking {
        val budget = Iperf3ReceiveBudget(3300)
        val buffer = ByteBuffer.allocate(3000)
        budget.read(buffer) { it.remaining() } // Payload already counted during the measurement.
        var discarded = 0
        val ignoringLimit = channel { dst -> dst.remaining().also { discarded += it } }
        val failure = assertFailsWith<SpeedTestFailure> {
            Iperf3Client {}.drainUntilState(channel { 0 }, listOf(ignoringLimit), budget)
        }
        assertEquals(301, discarded)
        assertEquals(SpeedFailureKind.IPERF_LIMIT_EXCEEDED, failure.kind)
    }

    @Test fun lowRateUploadFeedsReceiverEarlyAndFallsBackToClientSummary() = runBlocking {
        val options = Iperf3Options(seconds = 3, bitsPerSecond = 100_000)
        withPeer({ control, listener ->
            startPeer(control, listener, 1) { streams ->
                // A receiver waiting for a full negotiated block must see data in the first second.
                val started = System.nanoTime()
                streams.single().soTimeout = 1_000
                DataInputStream(streams.single().getInputStream()).readFully(ByteArray(options.blockBytes))
                assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(1))
                val input = DataInputStream(control.getInputStream())
                assertEquals(4, input.read())
                val output = control.getOutputStream()
                output.write(13)
                input.readFully(ByteArray(input.readInt()))
                val missingTime = Iperf3Protocol.decode("""{"streams":[{"id":1,"bytes":42}]}""".encodeToByteArray())
                output.write(Iperf3Protocol.frame(missingTime) + 14.toByte())
                assertEquals(16, input.read())
            }
        }) { target ->
            val samples = mutableListOf<ByteSample>()
            val result = Iperf3Client {}.measure(target, options) { samples.add(it) }
            assertTrue(samples.first().bytes > 0)
            assertEquals(samples.last().bytes, result.summary.totalBytes)
            assertEquals(samples.last().elapsedMs, result.summary.measuredMs)
            assertEquals(1, result.workingStreams)
        }
    }

    @Test fun incompleteServerErrorIsPreservedBeforeAndDuringTransfer() = runBlocking {
        for (inTransfer in listOf(false, true)) {
            val failure = controlFailure { control, listener ->
                val output = control.getOutputStream()
                fun shortError() {
                    output.write(byteArrayOf(-2, 0, 0))
                    control.shutdownOutput()
                }
                if (inTransfer) {
                    output.write(9)
                    val input = DataInputStream(control.getInputStream())
                    input.readFully(ByteArray(input.readInt()))
                    output.write(10)
                    listener.accept().use { stream ->
                        stream.soTimeout = 5_000
                        DataInputStream(stream.getInputStream()).readFully(ByteArray(37))
                        output.write(byteArrayOf(1, 2))
                        shortError()
                        input.read() // Keep the data channel open until the client processes SERVER_ERROR.
                    }
                } else shortError()
            }
            assertEquals(Iperf3State.SERVER_ERROR, assertIs<Iperf3ServerFailure>(failure).state)
        }
    }

    @Test fun controlErrorsSendTerminate() = runBlocking {
        val unexpectedState = controlFailure { control, _ ->
            control.getOutputStream().write(99)
            assertEquals(12, control.getInputStream().read())
        }
        assertIs<IllegalArgumentException>(unexpectedState)
        val eof = controlFailure { control, _ ->
            control.shutdownOutput()
            assertEquals(12, control.getInputStream().read())
        }
        assertIs<EOFException>(eof)
        val timeout = controlFailure { control, _ -> assertEquals(12, control.getInputStream().read()) }
        assertIs<SocketTimeoutException>(timeout)
        Unit
    }

    /** Opt in only with a real, already running loopback server on this port. */
    @Test fun installedServerInterop() = runBlocking {
        val port = System.getenv("NETKIT_IPERF3_INTEROP_PORT")?.toInt()
            ?: throw SkipException("NETKIT_IPERF3_INTEROP_PORT not set")
        val target = InetSocketAddress(loopback, port)
        direction(target, false)
        delay(500)
        cancelTransfer(target, Iperf3Options(seconds = 4, bitsPerSecond = 100_000))
        delay(500)
        direction(target, true)
        delay(500)
        val unpaced = Iperf3Options(streams = 8, seconds = 3, reverse = true)
        cancelTransfer(target, unpaced.copy(seconds = 4))
        // The standard server must release the cancelled session and accept the next handshake.
        delay(500)
        val result = Iperf3Client {}.measure(target, unpaced) {}
        assertEquals(8, result.workingStreams)
        assertTrue(result.summary.totalBytes > 0 && result.summary.mbps > 0)
    }
}
