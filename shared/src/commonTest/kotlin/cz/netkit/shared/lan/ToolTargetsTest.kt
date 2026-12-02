package cz.netkit.shared.lan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class ToolTargetsTest {
    private fun ToolTargets.starred(value: String, label: String = "") = assertIs<FavoriteChange.Updated>(star(value, label)).targets

    @Test fun recentIsMostRecentFirstDeduplicatedAndLimitedToTen() {
        var targets = ToolTargets()
        (1..12).forEach { targets = targets.remember("192.0.2.$it") }
        assertEquals((12 downTo 3).map { "192.0.2.$it" }, targets.recent)
        targets = targets.remember(" 192.0.2.5 ")
        assertEquals("192.0.2.5", targets.recent.first())
        assertEquals(TARGET_RECENT_LIMIT, targets.recent.size)
        assertEquals(1, targets.recent.count { it == "192.0.2.5" })
        // Hostnames compare without case; the newest spelling wins.
        targets = targets.remember("Router.Example.COM").remember("router.example.com")
        assertEquals(listOf("router.example.com"), targets.recent.filter { it.equals("router.example.com", true) })
    }

    @Test fun invalidValuesAreNeverStored() {
        val empty = ToolTargets()
        listOf("", "   ", "host name", "a\u0000b", "bad‮host", "x".repeat(TARGET_VALUE_LIMIT + 1), "host;rm", "ftp://example.com/")
            .forEach { assertEquals(empty, empty.remember(it), it); assertIs<FavoriteChange.Invalid>(empty.star(it), it) }
    }

    @Test fun urlHistoryDropsQueryAndFragmentButFavouriteKeepsWhatWasStarred() {
        val url = "https://example.com/status?token=abc#top"
        val targets = ToolTargets().remember(url)
        assertEquals(listOf("https://example.com/status"), targets.recent)
        assertEquals(url, targets.starred(url).favorites.single().value)
    }

    @Test fun favouritesHaveLabelsLimitAndUnstar() {
        var targets = ToolTargets()
        (1..TARGET_FAVORITE_LIMIT).forEach { targets = targets.starred("198.51.100.$it", "AP $it") }
        assertEquals(TARGET_FAVORITE_LIMIT, targets.favorites.size)
        assertIs<FavoriteChange.Limit>(targets.star("203.0.113.1"))
        // Renaming an existing favourite is allowed at the limit.
        targets = targets.starred("198.51.100.1", "  Core\nswitch  " + "x".repeat(60))
        val renamed = targets.favorites.first()
        assertEquals("198.51.100.1", renamed.value)
        assertEquals(TARGET_LABEL_LIMIT, renamed.label.length)
        assertTrue(renamed.label.startsWith("Core switch"))
        assertTrue(targets.isFavorite("198.51.100.1"))
        targets = targets.unstar("198.51.100.1")
        assertFalse(targets.isFavorite("198.51.100.1"))
        assertEquals(TARGET_FAVORITE_LIMIT - 1, targets.favorites.size)
    }

    @Test fun suggestionsAreSharedButFilteredByWhatTheToolAccepts() {
        val targets = ToolTargets()
            .remember("192.0.2.10").remember("example.com").remember("https://example.com/").remember("AS13335").remember("AS64511").remember("2001:db8::1")
            .starred("gw.example.net", "Brána").starred("8.8.8.8")
        fun values(field: TargetField) = targets.suggestions(field).map { it.value }
        assertEquals(listOf("gw.example.net", "8.8.8.8", "2001:db8::1", "example.com", "192.0.2.10"), values(TargetField.HOST))
        assertEquals(listOf("gw.example.net", "8.8.8.8", "2001:db8::1", "example.com", "192.0.2.10"), values(TargetField.DNS_NAME))
        assertEquals(listOf("https://example.com/"), values(TargetField.URL))
        // RDAP takes public IPs and ASNs only (documentation ranges and private ASNs are refused);
        // an ASN is never offered as a hostname.
        assertEquals(listOf("8.8.8.8", "AS13335"), values(TargetField.RDAP))
        val first = targets.suggestions(TargetField.HOST).first()
        assertEquals(TargetSuggestion("gw.example.net", "Brána", true), first)
        // A favourite is not repeated among recent entries.
        assertEquals(1, targets.remember("8.8.8.8").suggestions(TargetField.HOST).count { it.value == "8.8.8.8" })
    }

    @Test fun clearHistoryKeepsFavourites() {
        val targets = ToolTargets().remember("192.0.2.1").starred("192.0.2.2").clearHistory()
        assertEquals(emptyList(), targets.recent)
        assertEquals(listOf("192.0.2.2"), targets.favorites.map { it.value })
    }

    @Test fun storedDataIsNormalizedWhenRead() {
        val stored = """{"recent":[${(1..15).joinToString(",") { "\"192.0.2.$it\"" }},"192.0.2.1","bad host","https://example.com/a?x=1"],
            |"favorites":[${(1..35).joinToString(",") { "{\"value\":\"198.51.100.$it\",\"label\":\"L\\u0007$it\"}" }},{"value":"198.51.100.1"}]}""".trimMargin()
        val targets = Json.decodeFromString<ToolTargets>(stored).normalized()
        assertEquals((1..10).map { "192.0.2.$it" }, targets.recent)
        assertEquals(TARGET_FAVORITE_LIMIT, targets.favorites.size)
        assertEquals("L 1", targets.favorites.first().label)
        assertEquals(targets, targets.normalized())
        // Round trip through the serializer the DataStore uses.
        assertEquals(targets, Json.decodeFromString<ToolTargets>(Json.encodeToString(ToolTargets.serializer(), targets)))
    }
}
