package cz.netkit.shared.publicip

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Longest lookup of the public IP and its provider together, for Přehled and the widgets. */
const val PUBLIC_IP_LOOKUP_MS = 12_000L

/**
 * One lookup of the public IP and provider within [budgetMs] (zadání 74, 69 V13): both families at once, then the
 * origin AS of the IPv4 (else IPv6) and its name. The addresses found so far are always returned. When the time runs
 * out or a DNS query gets no answer, the result has no provider and is marked [PublicIpInfo.providerPending].
 * An answer without a record is final (the prefix has no AS in the database).
 *
 * [trace] returns null when the family did not answer. [txt] returns the TXT answers of a name, empty when the name
 * has none, null without an answer. Both must be cancellable: the budget and the caller's cancellation stop them.
 * Null = neither family answered.
 */
suspend fun lookupPublicIp(
    nowMs: () -> Long,
    trace: suspend (IpFamily) -> PublicAddress?,
    txt: suspend (String) -> List<String>?,
    budgetMs: Long = PUBLIC_IP_LOOKUP_MS,
): PublicIpInfo? {
    var v4: PublicAddress? = null
    var v6: PublicAddress? = null
    var origin: AsnOrigin? = null
    var name: AsnName? = null
    val answered = withTimeoutOrNull(budgetMs) {
        coroutineScope {
            launch { v4 = trace(IpFamily.V4) }
            launch { v6 = trace(IpFamily.V6) }
        }
        val address = v4 ?: v6 ?: return@withTimeoutOrNull true
        // The name builders reject a malformed address or AS number; that costs the provider, never the address.
        val originName = queryName { cymruOriginQueryName(address) } ?: return@withTimeoutOrNull true
        val found = selectCymruOrigin(txt(originName) ?: return@withTimeoutOrNull false)
        origin = found
        val asn = found?.asns?.firstOrNull() ?: return@withTimeoutOrNull true
        val asQuery = queryName { cymruAsNameQueryName(asn) } ?: return@withTimeoutOrNull true
        val names = txt(asQuery) ?: return@withTimeoutOrNull false
        name = names.firstNotNullOfOrNull(::parseCymruAsName)?.takeIf { it.asn == asn }
        true
    } ?: false
    if (v4 == null && v6 == null) return null
    return PublicIpInfo(
        v4 = v4, v6 = v6, asn = origin?.asns?.firstOrNull(), prefix = origin?.prefix,
        provider = name?.name?.let(::shortProviderName)?.takeIf { it.isNotBlank() },
        providerRaw = name?.name, country = name?.country ?: origin?.country,
        fetchedAtMs = nowMs(), providerPending = !answered,
    )
}

private inline fun queryName(build: () -> String): String? = try { build() } catch (_: IllegalArgumentException) { null }
