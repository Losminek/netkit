package cz.netkit.shared.lan

/*
 * `version.bind` CH TXT (zadání 39 §2.4): the version string a DNS server may disclose. Encoding
 * and the bounded parser are the existing DnsMessage codec; this only adds the CHAOS question.
 */

const val DNS_CLASS_CH = 3
private val VERSION_BIND = DnsName(listOf("version", "bind"))

/** Standard query, RD clear, one question `version.bind. CH TXT`. */
fun versionBindQuery(id: Int): ByteArray = encodeDnsQuery(id, listOf(DnsQuestion(VERSION_BIND, DNS_TYPE_TXT, dnsClass = DNS_CLASS_CH)))

/**
 * @property rcode DNS response code (0 = answered; 5 REFUSED / 4 NOTIMP are common and mean "not disclosed").
 * @property version first TXT answer for version.bind in class CH, sanitized; null when none.
 */
data class VersionBindReply(val rcode: Int, val version: String?)

/** A response to our [id] and question; null for anything else (wrong ID, a query, malformed). */
fun parseVersionBind(packet: ByteArray, length: Int, id: Int): VersionBindReply? {
    val message = parseDnsMessage(packet, length) ?: return null
    if (!message.isResponse || message.id != id || message.opcode != 0) return null
    if (message.questions.size != 1 || !message.questions[0].name.matches(VERSION_BIND.labels)) return null
    val text = message.records.firstOrNull { it.type == DNS_TYPE_TXT && it.dnsClass == DNS_CLASS_CH && it.name.matches(VERSION_BIND.labels) }
        ?.let { (it.data as? DnsRecordData.Txt)?.entries?.joinToString("") }
        ?.let { sanitizeLanText(it, 128).trim() }?.takeIf { it.isNotEmpty() }
    return VersionBindReply(message.rcode, text)
}
