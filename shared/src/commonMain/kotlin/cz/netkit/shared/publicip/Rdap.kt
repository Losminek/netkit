package cz.netkit.shared.publicip

import cz.netkit.shared.json.JSON_MAX_DEPTH
import cz.netkit.shared.json.jsonNestingDepth
import cz.netkit.shared.lan.sanitizeLanText
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

const val RDAP_MAX_BYTES = 256 * 1024

/** This outbound gate also excludes documentation and protocol-assignment ranges. */
fun rdapPath(input: String): String? {
    val value = input.trim()
    if (value.length > 45) return null
    val digits = if (value.startsWith("AS", ignoreCase = true)) value.drop(2) else value
    if (digits.isNotEmpty() && digits.all { it in '0'..'9' }) {
        val asn = digits.toLongOrNull() ?: return null
        if (asn !in 1..4294967294L || asn == 23456L || asn in 64496..65551 || asn >= 4200000000L) return null
        return "autnum/$asn"
    }
    val ip = parseIp(value) ?: return null
    return if (ip.isPublicDiagnosticTarget()) "ip/${ip.text()}" else null
}

/** Numeric public targets for RDAP queries and automatic Web/TLS redirects. */
fun isPublicDiagnosticAddress(value: String): Boolean = parseIp(value)?.isPublicDiagnosticTarget() == true

private fun NumericIp.isPublicDiagnosticTarget(): Boolean {
    if (classifyPublicAddress(text(), family).address == null) return false
    val w = words
    val reserved = if (family == IpFamily.V4) {
        val prefix = text().substringBeforeLast('.')
        prefix in setOf("192.0.0", "192.0.2", "192.88.99", "198.51.100", "203.0.113")
    } else {
        w[0] == 0x2001 && (w[1] < 0x200 || w[1] == 0xdb8) ||
            w[0] == 0x2002 || w[0] == 0x3fff && w[1] < 0x1000
    }
    return !reserved
}

data class RdapInfo(
    val network: String?, val name: String?, val country: String?, val organization: String?,
    val abuseEmail: String?, val asn: String?,
)

private fun JsonElement?.scalar() = (this as? JsonPrimitive)?.contentOrNull?.let { sanitizeLanText(it) }?.takeIf { it.isNotBlank() }
private fun JsonObject.field(key: String) = this[key].scalar()
private fun JsonElement?.items() = this as? JsonArray ?: emptyList<JsonElement>()

/** Prefer the registry's CIDR extension. Some registries supply only inclusive endpoints. */
private fun cidrs(root: JsonObject): String? {
    val prefixes = root["cidr0_cidrs"].items().mapNotNull { item ->
        val entry = item as? JsonObject ?: return@mapNotNull null
        val ip = parseIp(entry.field("v4prefix") ?: entry.field("v6prefix") ?: "") ?: return@mapNotNull null
        val length = entry.field("length")?.toIntOrNull()?.takeIf { it in 0..ip.words.size * 16 } ?: return@mapNotNull null
        "${ip.text()}/$length"
    }
    if (prefixes.isNotEmpty()) return prefixes.joinToString(", ")
    val first = parseIp(root.field("startAddress") ?: "") ?: return null
    val last = parseIp(root.field("endAddress") ?: "") ?: return null
    if (first.family != last.family) return null
    fun bits(ip: NumericIp) = ip.words.joinToString("") { it.toString(2).padStart(16, '0') }
    var cursor = bits(first)
    val end = bits(last)
    if (cursor > end) return null
    // Largest aligned block starting at cursor whose last address still fits in the range.
    return buildList {
        while (true) {
            var prefix = cursor.trimEnd('0')
            while (prefix.padEnd(end.length, '1') > end) prefix += '0'
            val words = cursor.chunked(16).map { it.toInt(2) }
            add("${NumericIp(first.family, words).text()}/${prefix.length}")
            val upper = prefix.padEnd(end.length, '1')
            if (upper == end) break
            cursor = (upper.substringBeforeLast('0') + "1").padEnd(end.length, '0')
        }
    }.joinToString(", ")
}

fun parseRdap(text: String): RdapInfo? {
    if (text.length > RDAP_MAX_BYTES || text.encodeToByteArray().size > RDAP_MAX_BYTES ||
        jsonNestingDepth(text) > JSON_MAX_DEPTH) return null
    val root = try { Json.parseToJsonElement(text) as? JsonObject } catch (_: SerializationException) { null } ?: return null
    var org: String? = null
    var abuse: String? = null
    // JSON_MAX_DEPTH bounds nested entity/vCard traversal before tree construction.
    fun entities(parent: JsonObject) {
        for (element in parent["entities"].items()) {
            val entity = element as? JsonObject ?: continue
            val roles = entity["roles"].items().mapNotNull { it.scalar() }
            val fields = entity["vcardArray"].items().getOrNull(1).items()
            fun card(key: String) = fields.firstNotNullOfOrNull { field ->
                val row = field.items()
                row.getOrNull(3).scalar()?.takeIf { row.firstOrNull().scalar() == key }
            }
            if (org == null && "registrant" in roles) org = card("org") ?: card("fn") ?: entity.field("handle")
            if (abuse == null && "abuse" in roles) abuse = card("email")
            entities(entity)
        }
    }
    entities(root)
    val start = root.field("startAutnum")
    val end = root.field("endAutnum")
    val asn = if (start != null) "AS$start" + (end?.takeIf { it != start }?.let { "–AS$it" } ?: "")
        else root["arin_originas0_originautnums"].items().mapNotNull { it.scalar()?.toLongOrNull() }
            .joinToString(", ") { "AS$it" }.ifEmpty { null }
    return RdapInfo(cidrs(root), root.field("name"), root.field("country"), org, abuse, asn)
}
