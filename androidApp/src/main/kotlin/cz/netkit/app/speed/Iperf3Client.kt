package cz.netkit.app.speed

import android.net.Network
import cz.netkit.shared.speed.ByteSample
import cz.netkit.shared.speed.Iperf3Handshake
import cz.netkit.shared.speed.Iperf3Options
import cz.netkit.shared.speed.Iperf3Protocol
import cz.netkit.shared.speed.Iperf3ServerFailure
import cz.netkit.shared.speed.Iperf3State
import cz.netkit.shared.speed.ThroughputSummary
import cz.netkit.shared.speed.summarizeThroughput

import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.channels.ReadableByteChannel
import java.nio.channels.SocketChannel
import java.util.UUID
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class Iperf3Measurement(val summary: ThroughputSummary, val retransmits: Long?, val workingStreams: Int)

/** Both reverse phases read from the same budget. One extra byte distinguishes excess from an exact fit. */
internal class Iperf3ReceiveBudget(limitBytes: Long?) {
    private var remaining = limitBytes ?: Long.MAX_VALUE

    inline fun read(buffer: ByteBuffer, readInto: (ByteBuffer) -> Int): Int {
        if (remaining < buffer.remaining()) buffer.limit(buffer.position() + remaining.toInt() + 1)
        val bytes = readInto(buffer)
        if (bytes > remaining) throw SpeedTestFailure(SpeedFailureKind.IPERF_LIMIT_EXCEEDED)
        if (bytes > 0) remaining -= bytes.toLong()
        return bytes
    }
}

/** Only the JVM fixture uses the unbound constructor. The application supplies its selected Network. */
internal class Iperf3Client(private val bind: (java.net.Socket) -> Unit) {
    constructor(network: Network) : this(network::bindSocket)

    suspend fun measure(target: InetSocketAddress, options: Iperf3Options, sample: (ByteSample) -> Unit): Iperf3Measurement =
        withContext(Dispatchers.IO) {
            require(!target.isUnresolved && target.port > 0)
            val cookie = Iperf3Protocol.cookie(UUID.randomUUID().toString())
            val machine = Iperf3Handshake()
            SocketChannel.open().use { control ->
                val streams = mutableListOf<SocketChannel>()
                try {
                    connect(control, target, cookie)
                    readState(control, machine)
                    write(control, Iperf3Protocol.frame(Iperf3Protocol.parameters(options)))
                    readState(control, machine)
                    controlStep {
                        repeat(options.streams) {
                            val stream = SocketChannel.open()
                            streams.add(stream)
                            connect(stream, target, cookie)
                        }
                    }
                    readState(control, machine)
                    readState(control, machine)
                    val counts = LongArray(options.streams)
                    val budget = Iperf3ReceiveBudget(options.payloadLimitBytes)
                    val samples = transfer(control, machine, streams, options, counts, budget, sample)
                    write(control, byteArrayOf(machine.send(Iperf3State.TEST_END)))
                    if (options.reverse) receiveState(control, machine, drainUntilState(control, streams, budget))
                    else readState(control, machine)
                    write(control, Iperf3Protocol.frame(Iperf3Protocol.results(options, counts, samples.last().elapsedMs)))
                    val result = controlStep {
                        val size = Iperf3Protocol.payloadLength(read(control, 4))
                        Iperf3Protocol.decode(read(control, size))
                    }
                    val retransmits = Iperf3Protocol.retransmits(result, options.streams)
                    val local = requireNotNull(summarizeThroughput(samples, minWarmupMs = 0, maxWarmupMs = 0))
                    val receiver = if (options.reverse) null else Iperf3Protocol.receiver(result, options)
                    val measurement = if (receiver == null) {
                        Iperf3Measurement(local, retransmits, counts.count { it > 0 })
                    } else {
                        val summary = local.copy(mbps = receiver.mbps, measuredMs = receiver.elapsedMs.roundToLong(),
                            totalBytes = receiver.bytes)
                        Iperf3Measurement(summary, retransmits, receiver.workingStreams)
                    }
                    readState(control, machine)
                    write(control, byteArrayOf(machine.send(Iperf3State.IPERF_DONE)))
                    measurement
                } catch (failure: Exception) {
                    if (control.isConnected && failure !is Iperf3ServerFailure) {
                        // One nonblocking attempt even on cancellation, control timeout or malformed results.
                        runCatching { control.write(ByteBuffer.wrap(byteArrayOf(Iperf3State.CLIENT_TERMINATE.wire.toByte()))) }
                    }
                    throw failure
                } finally {
                    streams.forEach { it.close() }
                }
            }
        }

    private suspend fun connect(channel: SocketChannel, target: InetSocketAddress, cookie: ByteArray) = controlStep {
        channel.configureBlocking(false)
        bind(channel.socket())
        if (!channel.connect(target)) while (!channel.finishConnect()) delay(2)
        write(channel, cookie)
    }

    private suspend fun readState(control: SocketChannel, machine: Iperf3Handshake) =
        receiveState(control, machine, read(control, 1).single())

    internal suspend fun drainUntilState(control: ReadableByteChannel, streams: List<ReadableByteChannel>,
        budget: Iperf3ReceiveBudget): Byte = controlStep {
        // Unblock a pending server write, even if a different stream is already closed.
        val active = streams.toMutableList()
        val discard = ByteBuffer.allocateDirect(Iperf3Protocol.BLOCK_BYTES)
        // Bound discarded data even without -b. Once drained, wait only on the control channel.
        var drainLeft = 8 * 1024 * 1024 * streams.size
        val next = ByteBuffer.allocate(1)
        while (next.hasRemaining()) {
            currentCoroutineContext().ensureActive()
            when (control.read(next)) {
                -1 -> throw EOFException()
                0 -> {
                    var progressed = false
                    val iterator = active.iterator()
                    while (iterator.hasNext() && drainLeft > 0) {
                        val stream = iterator.next()
                        discard.clear()
                        discard.limit(minOf(discard.capacity(), drainLeft))
                        val bytes = budget.read(discard) { buffer ->
                            runCatching { stream.read(buffer) }.getOrElse { if (it is IOException) -1 else throw it }
                        }
                        if (bytes < 0) iterator.remove()
                        if (bytes > 0) {
                            drainLeft -= bytes
                            progressed = true
                        }
                    }
                    if (!progressed) delay(2)
                }
            }
        }
        next.get(0)
    }

    private suspend fun receiveState(control: SocketChannel, machine: Iperf3Handshake, state: Byte) {
        if (state.toInt() == Iperf3State.SERVER_ERROR.wire) {
            try {
                read(control, 8)
            } catch (_: IOException) {
                // The state is authoritative even when the two diagnostic integers are truncated.
            }
        }
        machine.receive(state)
    }

    private suspend fun read(channel: SocketChannel, size: Int): ByteArray = controlStep {
        val buffer = ByteBuffer.allocate(size)
        while (buffer.hasRemaining()) {
            when (channel.read(buffer)) {
                -1 -> throw EOFException()
                0 -> delay(2)
            }
        }
        buffer.array()
    }

    private suspend fun write(channel: SocketChannel, bytes: ByteArray) = controlStep {
        val buffer = ByteBuffer.wrap(bytes)
        while (buffer.hasRemaining()) if (channel.write(buffer) == 0) delay(2)
    }

    private suspend fun <T : Any> controlStep(block: suspend () -> T): T =
        withTimeoutOrNull(10_000) { block() } ?: throw SocketTimeoutException()

    /** All streams progress concurrently on a single IO worker. A blocked stream never holds the timer. */
    private suspend fun transfer(control: SocketChannel, machine: Iperf3Handshake, streams: List<SocketChannel>,
        options: Iperf3Options, counts: LongArray, budget: Iperf3ReceiveBudget, sample: (ByteSample) -> Unit): List<ByteSample> {
        val buffer = ByteBuffer.allocateDirect(options.blockBytes)
        if (!options.reverse) buffer.put(Random.nextBytes(buffer.capacity()))
        val state = ByteBuffer.allocate(1)
        val samples = ArrayList<ByteSample>(options.seconds)
        val start = System.nanoTime()
        var nextSample = 1_000L
        val duration = options.seconds * 1_000L
        while (true) {
            currentCoroutineContext().ensureActive()
            val elapsed = (System.nanoTime() - start) / 1_000_000
            if (elapsed >= nextSample || elapsed >= duration) {
                val point = ByteSample(elapsed, counts.sum())
                samples.add(point)
                sample(point)
                nextSample = (elapsed / 1_000 + 1) * 1_000
            }
            if (elapsed >= duration) return samples
            when (control.read(state)) {
                -1 -> throw EOFException()
                1 -> receiveState(control, machine, state.get(0))
            }

            var progressed = false
            for ((index, stream) in streams.withIndex()) {
                buffer.clear()
                if (!options.reverse && options.bitsPerSecond > 0) {
                    // -b is per stream. Use at most 5 ms of credit ahead of the clock.
                    val allowance = options.bitsPerSecond * minOf(duration, elapsed + 5) / 8_000 - counts[index]
                    if (allowance <= 0) continue
                    buffer.limit(minOf(buffer.capacity().toLong(), allowance).toInt())
                }
                val bytes = if (options.reverse) budget.read(buffer, stream::read) else stream.write(buffer)
                if (bytes < 0) throw EOFException()
                counts[index] += bytes.toLong()
                if (bytes > 0) progressed = true
            }
            if (!progressed) delay(2)
        }
    }
}
