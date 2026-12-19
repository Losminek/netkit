package cz.netkit.shared.lan

/**
 * Zadání 48: MAC addresses from one address or pasted switch/router output
 * (`show mac address-table`, `display mac-address`, `/interface bridge host print`).
 *
 * Accepted forms: `xxxx.xxxx.xxxx` (Cisco), `xxxx-xxxx-xxxx` (Huawei), `xx:xx:xx:xx:xx:xx` and
 * `xx-xx-xx-xx-xx-xx` (one separator kind). A candidate glued to another hex digit or to a
 * separator followed by a hex digit (a longer address, an IPv6 literal, a hex dump) is not a MAC.
 * Bare 12-digit hex is not accepted: in pasted output it is far more often something else.
 */
const val MAC_INPUT_MAX_BYTES = 64 * 1024
const val MAC_INPUT_MAX_LINES = 2000

enum class MacInputError { TOO_LARGE, TOO_MANY_LINES }

data class MacFound(
    /** Canonical `AA:BB:CC:DD:EE:FF`. */
    val text: String,
    val value: Long,
    /** U/L bit (0x02 of the first octet): randomised or assigned locally, no IEEE owner. */
    val locallyAdministered: Boolean,
    /** I/G bit (0x01 of the first octet): group address, no IEEE owner of a device. */
    val multicast: Boolean,
    /** How many times the address occurs in the input. */
    val occurrences: Int,
)

data class MacExtraction(val macs: List<MacFound>, val error: MacInputError? = null)

/** Unique MACs in order of first occurrence; over the limits nothing is parsed. */
fun extractMacAddresses(input: String): MacExtraction {
    // Every char is at least one UTF-8 byte, so a longer string is over the limit without encoding it.
    if (input.length > MAC_INPUT_MAX_BYTES || input.encodeToByteArray().size > MAC_INPUT_MAX_BYTES)
        return MacExtraction(emptyList(), MacInputError.TOO_LARGE)
    val lines = input.count { it == '\n' } + if (input.isEmpty() || input.endsWith('\n')) 0 else 1
    if (lines > MAC_INPUT_MAX_LINES) return MacExtraction(emptyList(), MacInputError.TOO_MANY_LINES)
    val found = LinkedHashMap<Long, Int>()
    var index = 0
    while (index < input.length) {
        val length = macAt(input, index)
        if (length == 0) { index++; continue }
        val value = macValue(input, index, length)
        found[value] = (found[value] ?: 0) + 1
        index += length
    }
    return MacExtraction(found.map { (value, count) ->
        val first = (value ushr 40).toInt()
        MacFound(macText(value), value, first and 0x02 != 0, first and 0x01 != 0, count)
    })
}

private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
private fun Char.isMacSeparator() = this == ':' || this == '-' || this == '.'

/** Length of a MAC starting exactly at [start] (with clean boundaries on both sides), or 0. */
private fun macAt(text: String, start: Int): Int {
    if (!text[start].isHex()) return 0
    // Left boundary: not inside a longer hex run or a longer separated group.
    if (start > 0) {
        val before = text[start - 1]
        if (before.isHex()) return 0
        // A separator glued to more address text (`1:`, `::` of compressed IPv6) continues something longer.
        if (before.isMacSeparator() && start > 1 && (text[start - 2].isHex() || text[start - 2].isMacSeparator())) return 0
    }
    val length = when {
        groups(text, start, 4, 3, '.') -> 14
        groups(text, start, 4, 3, '-') -> 14
        groups(text, start, 2, 6, ':') -> 17
        groups(text, start, 2, 6, '-') -> 17
        else -> return 0
    }
    val end = start + length
    if (end < text.length) {
        val after = text[end]
        if (after.isHex()) return 0
        if (after.isMacSeparator() && end + 1 < text.length && (text[end + 1].isHex() || text[end + 1].isMacSeparator())) return 0
    }
    return length
}

/** [count] groups of [width] hex digits joined by [separator], starting at [start]. */
private fun groups(text: String, start: Int, width: Int, count: Int, separator: Char): Boolean {
    val length = width * count + count - 1
    if (start + length > text.length) return false
    for (offset in 0 until length) {
        val char = text[start + offset]
        val isSeparator = (offset + 1) % (width + 1) == 0
        if (isSeparator) { if (char != separator) return false } else if (!char.isHex()) return false
    }
    return true
}

private fun macValue(text: String, start: Int, length: Int): Long {
    var value = 0L
    for (offset in 0 until length) {
        val char = text[start + offset]
        if (!char.isHex()) continue
        value = (value shl 4) or char.digitToInt(16).toLong()
    }
    return value
}

internal fun canonicalMacLiteral(input: String): String? {
    if (input.length !in listOf(14, 17) || macAt(input, 0) != input.length) return null
    return macText(macValue(input, 0, input.length))
}

private fun macText(value: Long): String =
    (5 downTo 0).joinToString(":") { ((value ushr (it * 8)) and 0xff).toString(16).padStart(2, '0').uppercase() }

/** A found MAC with its IEEE owner (null: unknown, locally administered or multicast). */
data class MacVendorRow(val mac: MacFound, val vendor: String?)

fun macVendorRows(macs: List<MacFound>, database: cz.netkit.shared.wifi.OuiDatabase): List<MacVendorRow> =
    macs.map { MacVendorRow(it, database.vendorFor(it.text)) }

/**
 * Rows for the shared LAN export (text/CSV/JSON): the MAC as address, the vendor as name and the
 * flags as stable English tokens in the detail column (not localized, so exports stay comparable).
 */
fun macExportRows(rows: List<MacVendorRow>): List<LanResult> = rows.map { row ->
    val flags = listOfNotNull(
        "locally-administered".takeIf { row.mac.locallyAdministered },
        "multicast".takeIf { row.mac.multicast },
        "count=${row.mac.occurrences}".takeIf { row.mac.occurrences > 1 },
    )
    LanResult(row.mac.text, name = row.vendor.orEmpty(), method = "OUI", detail = flags.joinToString(" "))
}
