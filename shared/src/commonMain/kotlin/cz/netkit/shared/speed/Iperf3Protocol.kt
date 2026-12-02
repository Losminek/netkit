package cz.netkit.shared.speed

import cz.netkit.shared.lan.validLanHost
import cz.netkit.shared.net.ipv6Bytes
import cz.netkit.shared.json.JSON_MAX_DEPTH
import cz.netkit.shared.json.jsonNestingDepth
import kotlinx.serialization.json.*

fun validIperf3Host(host: String): Boolean = validLanHost(host) ||
    (host.length <= 45 && '%' !in host && '[' !in host && ipv6Bytes(host) != null)

data class Iperf3Options(val streams: Int = 1, val seconds: Int = 10, val reverse: Boolean = false, val bitsPerSecond: Long = 0) {
    /** Aim for a tenth of a second per TCP block at the negotiated per-stream rate. */
    val blockBytes: Int get() = if (bitsPerSecond == 0L) Iperf3Protocol.BLOCK_BYTES
        else (bitsPerSecond / 80).coerceIn(1024L, Iperf3Protocol.BLOCK_BYTES.toLong()).toInt()

    /** Reverse allows for pacing (10%), control RTT (1 s) and two buffered blocks per stream. */
    val payloadLimitBytes: Long? get() {
        if (bitsPerSecond == 0L) return null
        val aggregateRate = bitsPerSecond * streams
        if (!reverse) return aggregateRate * seconds / 8
        val windowTenths = seconds * 11 + 10
        return aggregateRate * windowTenths / 80 + 2L * blockBytes * streams
    }

    init {
        require(streams in 1..8 && seconds in 3..30 && bitsPerSecond in 0..1_000_000_000_000L)
    }
}

enum class Iperf3State(val wire: Int) {
    PARAM_EXCHANGE(9), CREATE_STREAMS(10), TEST_START(1), TEST_RUNNING(2), TEST_END(4),
    EXCHANGE_RESULTS(13), DISPLAY_RESULTS(14), IPERF_DONE(16),
    ACCESS_DENIED(-1), SERVER_ERROR(-2), SERVER_TERMINATE(11), CLIENT_TERMINATE(12)
}

class Iperf3ServerFailure(val state: Iperf3State) : Exception(state.name)

data class Iperf3Receiver(val bytes: Long, val elapsedMs: Double, val workingStreams: Int) {
    val mbps: Double get() = requireNotNull(megabitsPerSecond(bytes.toDouble(), elapsedMs))
}

/** A single-use session. The client owns TEST_END and IPERF_DONE in both directions. */
class Iperf3Handshake {
    private val sequence = listOf(Iperf3State.PARAM_EXCHANGE, Iperf3State.CREATE_STREAMS, Iperf3State.TEST_START,
        Iperf3State.TEST_RUNNING, Iperf3State.TEST_END, Iperf3State.EXCHANGE_RESULTS, Iperf3State.DISPLAY_RESULTS, Iperf3State.IPERF_DONE)
    private var next = 0
    fun receive(byte: Byte): Iperf3State {
        val state = Iperf3State.entries.firstOrNull { it.wire == byte.toInt() }
        if (state == Iperf3State.ACCESS_DENIED || state == Iperf3State.SERVER_TERMINATE || state == Iperf3State.SERVER_ERROR) {
            next = sequence.size
            throw Iperf3ServerFailure(state)
        }
        require(state != null && state != Iperf3State.TEST_END && state != Iperf3State.IPERF_DONE && sequence.getOrNull(next) == state)
        next++
        return state
    }

    fun send(state: Iperf3State): Byte {
        require((state == Iperf3State.TEST_END || state == Iperf3State.IPERF_DONE) && sequence.getOrNull(next) == state)
        next++
        return state.wire.toByte()
    }
}

object Iperf3Protocol {
    const val BLOCK_BYTES = 128 * 1024
    const val MAX_JSON_BYTES = 64 * 1024

    fun cookie(identifier: String): ByteArray {
        require(identifier.length == 36 && identifier.all { it in '!'..'~' })
        return identifier.encodeToByteArray() + 0.toByte()
    }

    fun parameters(options: Iperf3Options): JsonObject = buildJsonObject {
        put("tcp", true)
        put("omit", 0)
        put("time", options.seconds)
        put("parallel", options.streams)
        put("len", options.blockBytes)
        if (options.reverse) put("reverse", true)
        if (options.bitsPerSecond > 0) put("bandwidth", options.bitsPerSecond)
    }

    fun frame(json: JsonObject): ByteArray {
        val payload = json.toString().encodeToByteArray()
        require(payload.size in 1..MAX_JSON_BYTES)
        return ByteArray(4) { (payload.size ushr (24 - 8 * it)).toByte() } + payload
    }

    /** Validate before allocating or reading the payload, including unsigned lengths above 2 GiB. */
    fun payloadLength(header: ByteArray): Int {
        require(header.size == 4)
        return header.fold(0) { n, b -> (n shl 8) or (b.toInt() and 255) }.also { require(it in 1..MAX_JSON_BYTES) }
    }

    fun decode(payload: ByteArray): JsonObject {
        require(payload.size in 1..MAX_JSON_BYTES)
        val text = payload.decodeToString(throwOnInvalidSequence = true)
        require(jsonNestingDepth(text) <= JSON_MAX_DEPTH)
        return Json.parseToJsonElement(text).jsonObject
    }

    // IDs assigned in stream creation order, as observed on the control channel.
    private fun streamId(index: Int) = if (index == 0) 1 else index + 2

    fun results(options: Iperf3Options, bytes: LongArray, elapsedMs: Long): JsonObject = buildJsonObject {
        require(bytes.size == options.streams && elapsedMs > 0)
        // No portable per-connection TCP_INFO or process CPU measurement on this client.
        put("cpu_util_total", 0)
        put("cpu_util_user", 0)
        put("cpu_util_system", 0)
        put("sender_has_retransmits", if (options.reverse) -1 else 0)
        putJsonArray("streams") {
            bytes.forEachIndexed { index, count ->
                addJsonObject {
                    put("id", streamId(index))
                    put("bytes", count)
                    put("start_time", 0)
                    put("end_time", elapsedMs / 1000.0)
                    put("retransmits", -1)
                    put("jitter", 0)
                    put("errors", 0)
                    put("omitted_errors", 0)
                    put("packets", 0)
                    put("omitted_packets", 0)
                }
            }
        }
    }

    /** Parallel streams share the test epoch. Unusable receiver data falls back to the client's samples. */
    fun receiver(result: JsonObject, options: Iperf3Options): Iperf3Receiver? {
        val streams = result["streams"] as? JsonArray ?: return null
        if (streams.size != options.streams) return null
        val validTimes = options.seconds * 0.5..options.seconds * 2.0
        var total = 0L
        var endSeconds = 0.0
        var workingStreams = 0
        for (stream in streams) {
            val row = stream as? JsonObject ?: return null
            val bytes = (row["bytes"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
            val end = (row["end_time"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
            if (bytes !in 0..(Long.MAX_VALUE - total) || end !in validTimes) return null
            total += bytes
            if (bytes > 0) workingStreams++
            endSeconds = maxOf(endSeconds, end)
        }
        return Iperf3Receiver(total, endSeconds * 1000, workingStreams)
    }

    /** Count only when every expected stream supplies a counter. -1 denotes unavailable. */
    fun retransmits(result: JsonObject, count: Int): Long? {
        require(count in 1..8)
        val streams = result["streams"] as? JsonArray ?: return null
        if (streams.size != count) return null
        val expected = (0 until count).map(::streamId).toSet()
        val ids = streams.map { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.intOrNull }
        if (ids.toSet() != expected) return null
        var total = 0L
        for (stream in streams) {
            val value = (stream.jsonObject["retransmits"] as? JsonPrimitive)?.longOrNull ?: return null
            if (value !in 0..(Long.MAX_VALUE - total)) return null
            total += value
        }
        return total
    }
}
