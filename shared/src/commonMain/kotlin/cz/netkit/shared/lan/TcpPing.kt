package cz.netkit.shared.lan

/**
 * Zadání 48: TCP ping — repeated TCP connects to host:port, one connection at a time, one attempt
 * per [TCP_PING_INTERVAL_MS]. A completed handshake is a reply with its connect time; a refusal
 * (RST), a timeout or an error is a lost sample. Statistics are [pingStatistics] over the samples.
 */
const val TCP_PING_INTERVAL_MS = 1000L
const val TCP_PING_DEFAULT_PORT = 443
const val TCP_PING_MAX_COUNT = 1000

/** [count] null = until stopped (like ping without a count). */
data class TcpPingOptions(val port: Int, val count: Int?)

fun tcpPingOptions(port: String, count: String): TcpPingOptions? {
    val number = port.trim().takeIf { text -> text.isNotEmpty() && text.length <= 5 && text.all { it in '0'..'9' } }
        ?.toInt()?.takeIf { it in 1..65535 } ?: return null
    val countText = count.trim()
    val limit = if (countText.isEmpty()) null else countText.takeIf { text -> text.length <= 4 && text.all { it in '0'..'9' } }
        ?.toInt()?.takeIf { it in 1..TCP_PING_MAX_COUNT } ?: return null
    return TcpPingOptions(number, limit)
}

/** Result rows as for ping: newest 600 kept, sequence and elapsed time strictly growing. */
fun appendTcpPingResult(previous: List<LanResult>, address: String, port: Int, sequence: Long, elapsedMs: Long,
    rtt: Double?, status: ProbeStatus): List<LanResult> {
    require(sequence > (previous.lastOrNull()?.sequence ?: 0) && elapsedMs >= (previous.lastOrNull()?.elapsedMs ?: 0))
    val reply = if (status == ProbeStatus.OPEN) rtt else null
    // The status names the reason of a lost sample in the export; a reply needs none.
    val detail = if (reply != null) "" else status.name
    return (previous + LanResult(address, method = "TCP", milliseconds = reply, port = port, detail = detail,
        sequence = sequence, elapsedMs = elapsedMs)).takeLast(600)
}
