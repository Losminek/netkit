package cz.netkit.shared.lan

import cz.netkit.shared.publicip.parseIp
import cz.netkit.shared.publicip.rdapPath
import kotlinx.serialization.Serializable

/**
 * Zadání 48: shared history and favourite targets of the single-target tools (Ping, TCP ping,
 * Traceroute, Ports, DNS, DNS records, Web/TLS, RDAP). Only local (the tool DataStore).
 *
 * One list is shared by all tools; each tool offers only the entries its input accepts
 * ([targetFits]), so a host pinged earlier is offered to Traceroute or TCP ping, an IP address
 * to RDAP, and a URL only to Web/TLS.
 */
enum class TargetField { HOST, DNS_NAME, URL, RDAP }

const val TARGET_RECENT_LIMIT = 10
const val TARGET_FAVORITE_LIMIT = 30
const val TARGET_LABEL_LIMIT = 40
const val TARGET_VALUE_LIMIT = 2048

@Serializable
data class FavoriteTarget(val value: String, val label: String = "")

/** One entry of the menu at a tool's target field. */
data class TargetSuggestion(val value: String, val label: String, val favorite: Boolean)

sealed interface FavoriteChange {
    data class Updated(val targets: ToolTargets) : FavoriteChange
    /** [TARGET_FAVORITE_LIMIT] favourites exist and [value] is not one of them. */
    data object Limit : FavoriteChange
    /** The value is not a target of any tool (empty, too long, control characters). */
    data object Invalid : FavoriteChange
}

@Serializable
data class ToolTargets(
    /** Most recently used first, at most [TARGET_RECENT_LIMIT]. */
    val recent: List<String> = emptyList(),
    /** In the order they were starred, at most [TARGET_FAVORITE_LIMIT]. */
    val favorites: List<FavoriteTarget> = emptyList(),
) {
    /** A run started with [value]: it moves to the top of the history (a URL without query and fragment). */
    fun remember(value: String): ToolTargets {
        val clean = cleanTarget(value)?.let(::historyForm) ?: return this
        val key = targetKey(clean)
        return copy(recent = (listOf(clean) + recent.filterNot { targetKey(it) == key }).take(TARGET_RECENT_LIMIT))
    }

    fun isFavorite(value: String): Boolean {
        val key = cleanTarget(value)?.let(::targetKey) ?: return false
        return favorites.any { targetKey(it.value) == key }
    }

    /** Stars [value] (exactly as entered) or renames an existing favourite. */
    fun star(value: String, label: String = ""): FavoriteChange {
        val clean = cleanTarget(value) ?: return FavoriteChange.Invalid
        val key = targetKey(clean)
        val name = cleanLabel(label)
        val index = favorites.indexOfFirst { targetKey(it.value) == key }
        if (index >= 0) return FavoriteChange.Updated(copy(favorites = favorites.toMutableList().also { it[index] = it[index].copy(label = name) }))
        if (favorites.size >= TARGET_FAVORITE_LIMIT) return FavoriteChange.Limit
        return FavoriteChange.Updated(copy(favorites = favorites + FavoriteTarget(clean, name)))
    }

    fun unstar(value: String): ToolTargets {
        val key = cleanTarget(value)?.let(::targetKey) ?: return this
        return copy(favorites = favorites.filterNot { targetKey(it.value) == key })
    }

    /** "Vymazat historii": the recent list only; favourites are kept, they were starred on purpose. */
    fun clearHistory(): ToolTargets = copy(recent = emptyList())

    /** Favourites first (in their order), then recent entries that are not favourites. */
    fun suggestions(field: TargetField): List<TargetSuggestion> {
        val starred = favorites.filter { targetFits(field, it.value) }
        val keys = favorites.mapTo(HashSet()) { targetKey(it.value) }
        return starred.map { TargetSuggestion(it.value, it.label, true) } +
            recent.filter { targetKey(it) !in keys && targetFits(field, it) }.map { TargetSuggestion(it, "", false) }
    }

    /**
     * Stored data is re-checked when read: a damaged or hand-edited file can carry too many,
     * duplicated or unsafe entries; the limits and cleaning of [remember]/[star] hold again.
     */
    fun normalized(): ToolTargets {
        val recentKeys = HashSet<String>()
        val cleanRecent = recent.asSequence().mapNotNull { cleanTarget(it)?.let(::historyForm) }
            .filter { recentKeys.add(targetKey(it)) }.take(TARGET_RECENT_LIMIT).toList()
        val favoriteKeys = HashSet<String>()
        val cleanFavorites = favorites.asSequence().mapNotNull { favorite ->
            cleanTarget(favorite.value)?.let { FavoriteTarget(it, cleanLabel(favorite.label)) }
        }.filter { favoriteKeys.add(targetKey(it.value)) }.take(TARGET_FAVORITE_LIMIT).toList()
        return ToolTargets(cleanRecent, cleanFavorites)
    }
}

/** Whether [value] is an input of a tool with [field] (no DNS, no network). */
fun targetFits(field: TargetField, value: String): Boolean {
    val text = value.trim()
    return when (field) {
        TargetField.HOST -> !asnText(text) && validLanTarget(text)
        TargetField.DNS_NAME -> !asnText(text) && (recordQueryName(text, RecordType.A) != null || parseIp(text) != null)
        TargetField.URL -> webTargetUrl(text)
        TargetField.RDAP -> rdapPath(text) != null
    }
}

/** Trimmed [value] if it can be a target at all; control and format characters are refused, not replaced. */
internal fun cleanTarget(value: String): String? {
    val text = value.trim()
    if (text.isEmpty() || text.length > TARGET_VALUE_LIMIT) return null
    if (text.any { it.isWhitespace() } || sanitizeLanText(text, TARGET_VALUE_LIMIT) != text) return null
    return text.takeIf { candidate -> TargetField.entries.any { targetFits(it, candidate) } }
}

/** `AS64496` style text is an RDAP autonomous system, not a hostname, in the shared list. */
private fun asnText(text: String): Boolean =
    text.length > 2 && text.startsWith("AS", ignoreCase = true) && text.drop(2).all { it in '0'..'9' }

private fun cleanLabel(label: String): String = sanitizeLanText(label.trim(), TARGET_LABEL_LIMIT).trim()

/** http(s) URL with a host; the Web tool itself parses it strictly (OkHttp) before any request. */
private fun webTargetUrl(text: String): Boolean {
    val lower = text.lowercase()
    val rest = when {
        lower.startsWith("https://") -> text.substring(8)
        lower.startsWith("http://") -> text.substring(7)
        else -> return false
    }
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    return authority.isNotEmpty() && '@' !in authority
}

/** Query strings and fragments can carry tokens; the automatic history keeps scheme, host and path. */
private fun historyForm(value: String): String =
    if (webTargetUrl(value)) value.substringBefore('#').substringBefore('?') else value

/** Hostnames and addresses compare without case; URL paths are case-sensitive, so URLs compare exactly. */
private fun targetKey(value: String): String = if (webTargetUrl(value)) value else value.lowercase()
