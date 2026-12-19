package cz.netkit.shared.publicip

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Zadání 74 AC-04 (69 V13): an address survives a provider lookup that runs out of time. Virtual time, no network. */
@OptIn(ExperimentalCoroutinesApi::class)
class PublicIpLookupTest {
    private val v4 = PublicAddress(IpFamily.V4, "203.0.113.7")
    private val v6 = PublicAddress(IpFamily.V6, "2001:db8::7")
    private val originName = cymruOriginQueryName(v4)
    private val asName = cymruAsNameQueryName(64500)
    private val originTxt = listOf("64500 | 203.0.113.0/24 | CZ | ripencc | 2020-01-01")
    private val nameTxt = listOf("64500 | CZ | ripencc | 2020-01-01 | EXAMPLE-AS - Example Net, CZ")

    private suspend fun TestScope.lookup(v4Ms: Long = 100, v6Ms: Long = 5_000, v6Address: PublicAddress? = null,
        txt: suspend (String) -> List<String>?) = lookupPublicIp(nowMs = { currentTime },
        trace = { family -> if (family == IpFamily.V4) { delay(v4Ms); v4 } else { delay(v6Ms); v6Address } }, txt = txt)

    private fun cached(info: PublicIpInfo) = isPublicIpCacheFresh(info, "wifi", "wifi", info.fetchedAtMs)

    @Test fun completeLookupIsCached() = runTest {
        val info = lookup(v6Ms = 200, v6Address = v6) { if (it == originName) originTxt else nameTxt }!!
        assertEquals(listOf(v4, v6), listOf(info.v4, info.v6))
        assertEquals("Example Net", info.provider)
        assertEquals(64500L, info.asn)
        assertFalse(info.providerPending)
        assertTrue(cached(info))
    }

    @Test fun budgetEndsDuringTheAsNameQuery() = runTest {
        // IPv6 5 s + origin 4 s + name 5 s = 14 s: the old code threw the IPv4 away at 12 s.
        val info = lookup { if (it == originName) { delay(4_000); originTxt } else { delay(5_000); nameTxt } }!!
        assertEquals(PUBLIC_IP_LOOKUP_MS, currentTime, "the total limit did not grow")
        assertEquals(v4, info.v4)
        assertEquals(64500L, info.asn)
        assertNull(info.provider)
        assertTrue(info.providerPending)
        assertFalse(cached(info), "the next lookup may add the provider")
    }

    @Test fun originQueryWithoutAnAnswerLeavesTheProviderPending() = runTest {
        val asked = mutableListOf<String>()
        val info = lookup(v6Ms = 100) { asked += it; delay(5_000); null }!!
        assertEquals(5_100, currentTime)
        assertEquals(listOf(originName), asked, "no AS number, no second query")
        assertEquals(v4, info.v4)
        assertNull(info.asn)
        assertTrue(info.providerPending)
        assertFalse(cached(info))
        assertTrue(cached(info.copy(providerPending = false)), "only the pending provider makes it miss")
    }

    @Test fun answerWithoutARecordIsFinal() = runTest {
        val noOrigin = lookup { emptyList() }!!
        assertNull(noOrigin.provider)
        assertFalse(noOrigin.providerPending)
        assertTrue(cached(noOrigin))
        val noName = lookup { if (it == originName) originTxt else emptyList() }!!
        assertEquals(64500L, noName.asn)
        assertFalse(noName.providerPending)
    }

    @Test fun slowFamilyDoesNotDiscardTheAnsweredOne() = runTest {
        val info = lookup(v6Ms = 60_000) { error("no time left for DNS") }!!
        assertEquals(PUBLIC_IP_LOOKUP_MS, currentTime)
        assertEquals(v4, info.v4)
        assertNull(info.v6)
        assertTrue(info.providerPending)
    }

    @Test fun malformedAddressCostsOnlyTheProvider() = runTest {
        val odd = PublicAddress(IpFamily.V4, "not an address")
        val info = lookupPublicIp(nowMs = { currentTime }, trace = { if (it == IpFamily.V4) odd else null }, txt = { error("no query") })!!
        assertEquals(odd, info.v4)
        assertNull(info.provider)
        assertFalse(info.providerPending)
    }

    @Test fun noFamilyMeansNoResultAndNoDns() = runTest {
        assertNull(lookupPublicIp(nowMs = { currentTime }, trace = { delay(5_000); null }, txt = { error("nothing to ask for") }))
        assertEquals(5_000, currentTime)
    }

    @Test fun cancellationStopsTracesAndDns() = runTest {
        val stopped = mutableListOf<String>()
        suspend fun hang(what: String): Nothing = try { awaitCancellation() } catch (e: CancellationException) { stopped += what; throw e }
        var returned = false
        val http = launch {
            lookupPublicIp(nowMs = { currentTime }, trace = { hang(it.name) }, txt = { null })
            returned = true
        }
        runCurrent()
        http.cancelAndJoin()
        assertEquals(setOf("V4", "V6"), stopped.toSet())
        val dns = launch {
            lookupPublicIp(nowMs = { currentTime }, trace = { if (it == IpFamily.V4) v4 else null }, txt = { hang("DNS") })
            returned = true
        }
        runCurrent()
        dns.cancelAndJoin()
        assertTrue("DNS" in stopped)
        assertFalse(returned, "the caller's cancellation is not a partial result")
    }
}
