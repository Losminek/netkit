package cz.netkit.shared.lan

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/*
 * "Identifikovat služby" (zadání 39 §2.4): SNMPv2c sysDescr/sysName, NTP stratum/reference and
 * DNS version.bind for ONE host of the own network. The platform supplies [UdpExchange] (an
 * Android socket bound to the Wi-Fi, a JVM socket in tests); this file owns packets, retries
 * and the result model. Each probe: at most [UDP_PROBE_ATTEMPTS] datagrams, [UDP_PROBE_TIMEOUT_MS] each.
 */

const val UDP_PROBE_TIMEOUT_MS = 1_500L
const val UDP_PROBE_ATTEMPTS = 2

data class UdpServicePorts(val snmp: Int = 161, val ntp: Int = 123, val dns: Int = 53)

/** Result of one datagram exchange. */
sealed interface UdpReply {
    /** First datagram from the target that the caller's filter accepted. */
    class Data(val bytes: ByteArray) : UdpReply
    data object Timeout : UdpReply
    /** ICMP port unreachable (connected socket: ECONNREFUSED): nothing listens there. */
    data object Refused : UdpReply
}

fun interface UdpExchange {
    /** Sends [payload] to [port] of the fixed target and waits up to [timeoutMs] for a datagram that [accept]s. */
    suspend fun exchange(port: Int, payload: ByteArray, timeoutMs: Long, accept: (ByteArray, Int) -> Boolean): UdpReply
}

enum class UdpProbeOutcome {
    /** Valid answer. */
    OK,
    /** Answered, but with an error (SNMP error-status, DNS refusal is still OK with a code). */
    ERROR,
    NO_REPLY,
    /** Port closed (ICMP unreachable). */
    CLOSED,
    /** Not attempted: no community entered, or DNS not known to run on this host. */
    SKIPPED,
}

data class SnmpProbeResult(val outcome: UdpProbeOutcome, val sysName: String? = null, val sysDescr: String? = null, val errorStatus: Int? = null)
data class NtpProbeResult(val outcome: UdpProbeOutcome, val reply: NtpReply? = null)
data class DnsVersionProbeResult(val outcome: UdpProbeOutcome, val reply: VersionBindReply? = null)
data class UdpServicesResult(val snmp: SnmpProbeResult, val ntp: NtpProbeResult, val dns: DnsVersionProbeResult)

/**
 * Runs the three probes concurrently. [community] null or empty skips SNMP (no default such as
 * "public" is ever tried); [dnsAllowed] false skips DNS. [randomBytes] supplies request IDs and the
 * NTP nonce (use a CSPRNG on the platform).
 */
suspend fun probeUdpServices(
    exchange: UdpExchange,
    community: ByteArray?,
    dnsAllowed: Boolean,
    randomBytes: (Int) -> ByteArray,
    ports: UdpServicePorts = UdpServicePorts(),
): UdpServicesResult = coroutineScope {
    val snmp = async { if (community == null || community.isEmpty()) SnmpProbeResult(UdpProbeOutcome.SKIPPED) else probeSnmp(exchange, community, randomBytes, ports.snmp) }
    val ntp = async { probeNtp(exchange, randomBytes, ports.ntp) }
    val dns = async { if (!dnsAllowed) DnsVersionProbeResult(UdpProbeOutcome.SKIPPED) else probeVersionBind(exchange, randomBytes, ports.dns) }
    UdpServicesResult(snmp.await(), ntp.await(), dns.await())
}

private suspend fun attempts(exchange: UdpExchange, port: Int, payload: ByteArray, accept: (ByteArray, Int) -> Boolean): UdpReply {
    repeat(UDP_PROBE_ATTEMPTS) {
        when (val reply = exchange.exchange(port, payload, UDP_PROBE_TIMEOUT_MS, accept)) {
            is UdpReply.Data, UdpReply.Refused -> return reply
            UdpReply.Timeout -> Unit
        }
    }
    return UdpReply.Timeout
}

private fun Int.positive(): Int = this and 0x7fffffff

private fun idFrom(bytes: ByteArray): Int = bytes.fold(0) { value, byte -> (value shl 8) or (byte.toInt() and 0xff) }

private suspend fun probeSnmp(exchange: UdpExchange, community: ByteArray, randomBytes: (Int) -> ByteArray, port: Int): SnmpProbeResult {
    val requestId = idFrom(randomBytes(4)).positive()
    val request = encodeSnmpGet(community, requestId, listOf(SNMP_SYS_DESCR, SNMP_SYS_NAME))
    return when (val reply = attempts(exchange, port, request) { bytes, length -> parseSnmpResponse(bytes, length, community, requestId) != null }) {
        UdpReply.Timeout -> SnmpProbeResult(UdpProbeOutcome.NO_REPLY)
        UdpReply.Refused -> SnmpProbeResult(UdpProbeOutcome.CLOSED)
        is UdpReply.Data -> {
            val response = parseSnmpResponse(reply.bytes, reply.bytes.size, community, requestId) ?: return SnmpProbeResult(UdpProbeOutcome.ERROR)
            if (response.errorStatus != 0) return SnmpProbeResult(UdpProbeOutcome.ERROR, errorStatus = response.errorStatus)
            fun text(oid: List<Int>) = response.varBinds.firstOrNull { it.oid == oid }?.text?.takeIf(String::isNotEmpty)
            SnmpProbeResult(UdpProbeOutcome.OK, sysName = text(SNMP_SYS_NAME), sysDescr = text(SNMP_SYS_DESCR), errorStatus = 0)
        }
    }
}

private suspend fun probeNtp(exchange: UdpExchange, randomBytes: (Int) -> ByteArray, port: Int): NtpProbeResult {
    val nonce = randomBytes(8).also { require(it.size == 8) }
    return when (val reply = attempts(exchange, port, ntpRequest(nonce)) { bytes, length -> parseNtpReply(bytes, length, nonce) != null }) {
        UdpReply.Timeout -> NtpProbeResult(UdpProbeOutcome.NO_REPLY)
        UdpReply.Refused -> NtpProbeResult(UdpProbeOutcome.CLOSED)
        is UdpReply.Data -> parseNtpReply(reply.bytes, reply.bytes.size, nonce)?.let { NtpProbeResult(UdpProbeOutcome.OK, it) }
            ?: NtpProbeResult(UdpProbeOutcome.ERROR)
    }
}

private suspend fun probeVersionBind(exchange: UdpExchange, randomBytes: (Int) -> ByteArray, port: Int): DnsVersionProbeResult {
    val id = idFrom(randomBytes(2)) and 0xffff
    return when (val reply = attempts(exchange, port, versionBindQuery(id)) { bytes, length -> parseVersionBind(bytes, length, id) != null }) {
        UdpReply.Timeout -> DnsVersionProbeResult(UdpProbeOutcome.NO_REPLY)
        UdpReply.Refused -> DnsVersionProbeResult(UdpProbeOutcome.CLOSED)
        is UdpReply.Data -> parseVersionBind(reply.bytes, reply.bytes.size, id)?.let { DnsVersionProbeResult(UdpProbeOutcome.OK, it) }
            ?: DnsVersionProbeResult(UdpProbeOutcome.ERROR)
    }
}

/**
 * The DNS `version.bind` question goes only to a host that is known to run DNS: one of the Wi-Fi's
 * DNS servers ([info]) or a host whose TCP port 53 was found open by the port check.
 */
fun lanDnsProbeAllowed(address: String, info: LanNetworkInfo?, openPorts: List<OpenPort>): Boolean =
    openPorts.any { it.port == 53 } || info?.dnsServers.orEmpty().any { it.substringBefore('%') == address }
