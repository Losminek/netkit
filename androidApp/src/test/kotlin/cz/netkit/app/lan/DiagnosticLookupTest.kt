package cz.netkit.app.lan

import android.net.DnsResolver
import cz.netkit.app.R
import cz.netkit.shared.lan.LanExport
import cz.netkit.shared.lan.exportLan
import cz.netkit.shared.lan.RecordType
import cz.netkit.shared.lan.RecordReply
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.publicip.RdapInfo
import java.io.IOException
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.*

class DiagnosticLookupTest {
    @Test fun callbackPreservesNegativeReplyAndFlagsAndSeparatesWireErrors() {
        var result: Result<RecordReply>? = null
        val callback = RecordCallback { result = it }
        val negative = ByteArray(12).apply { this[2] = 0x83.toByte(); this[3] = 0x83.toByte() }
        callback.onAnswer(negative, 3)
        val rows = result!!.getOrThrow().rows("example.test", RecordType.A, "VPN")
        assertContains(rows.single().detail, "NXDOMAIN")
        assertContains(rows.single().detail, "AA=0 TC=1 RD=1 RA=1")
        for (format in LanExport.entries) {
            val exported = exportLan(rows, format)
            assertContains(exported, "example.test")
            assertContains(exported, "RCODE=3 NXDOMAIN")
            assertContains(exported, "VPN")
        }
        callback.onAnswer(negative, 0)
        assertEquals(R.string.diag_bad_dns, (result!!.exceptionOrNull() as DnsFailure).resource)
        callback.onAnswer(byteArrayOf(), 0)
        assertTrue(result!!.isFailure)
        callback.onError(DnsResolver.DnsException(DnsResolver.ERROR_SYSTEM, IOException()))
        assertEquals(R.string.lan_dns_resolver, (result!!.exceptionOrNull() as DnsFailure).resource)
    }

    /** The privacy policy states that a custom server address is part of the exported result. */
    @Test fun customServerAddressIsExportedOnlyWhenItWasUsed() {
        val reply = RecordReply(0, 0x8180, emptyList())
        val direct = reply.rows("example.test", RecordType.A, "Wi-Fi", "192.0.2.53 · UDP · 12 ms")
        val system = reply.rows("example.test", RecordType.A, "Wi-Fi")
        for (format in LanExport.entries) {
            assertContains(exportLan(direct, format), "192.0.2.53")
            assertFalse("192.0.2.53" in exportLan(system, format))
        }
    }

    @Test fun onlyExplicitComparisonAddsWifiToTheQueryLoop() {
        val calls = mutableListOf<String>()
        recordRoutes("vpn", NetKind.VPN, "wifi", false).forEach { calls += it.second }
        assertEquals(listOf("vpn"), calls)
        assertEquals(listOf(NetKind.VPN to "vpn", NetKind.WIFI to "wifi"), recordRoutes("vpn", NetKind.VPN, "wifi", true))
        assertTrue(recordRoutes("vpn", NetKind.VPN, null, true).isEmpty())
        assertTrue(recordRoutes("wifi", NetKind.WIFI, "wifi", true).isEmpty())
        assertEquals(listOf(NetKind.CELLULAR to "mobile"), recordRoutes("mobile", NetKind.CELLULAR, "wifi", false))
    }

    @Test fun rdapHttpErrorsAndRetryAfterUseTheResponseFromTheRegistry() = runTest {
        for ((status, label) in listOf(429 to R.string.diag_rdap_limited, 404 to R.string.diag_rdap_unknown,
            403 to R.string.diag_rdap_blocked, 500 to R.string.diag_rdap_response)) {
            for (retryAfter in listOf(null, "23", "Sun, 06 Nov 1994 08:49:37 GMT", "invalid")) {
                val hosts = mutableListOf<String>()
                val client = diagnosticClient().newBuilder().addInterceptor { chain ->
                    val request = chain.request()
                    assertEquals(diagnosticUserAgent, request.header("User-Agent"))
                    hosts += request.url.host
                    val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .message("fixture").body("".toResponseBody())
                    if (hosts.size == 1) response.code(302).header("Location", "https://rdap.arin.net/registry/autnum/123")
                    else {
                        response.code(status)
                        if (retryAfter != null) response.header("Retry-After", retryAfter)
                    }
                    response.build()
                }.build()
                val failure = assertFailsWith<DiagnosticFailure> { fetchRdap("autnum/123", client) { true } }
                assertEquals(label, failure.label)
                val delay = when {
                    status != 429 -> null
                    retryAfter == "23" -> 23L
                    retryAfter?.startsWith("Sun") == true -> 0L
                    else -> null
                }
                assertEquals(delay, failure.retryAfterSeconds)
                assertEquals(listOf("rdap.org", "rdap.arin.net"), hosts)
            }
        }
    }

    @Test fun bootstrapLimitIsReportedWithoutRetry() = runTest {
        var requests = 0
        val client = diagnosticClient().newBuilder().addInterceptor { chain ->
            requests++
            assertEquals("NetKit/${cz.netkit.app.BuildConfig.VERSION_NAME}", chain.request().header("User-Agent"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(429)
                .header("Retry-After", "10").message("fixture").body("".toResponseBody()).build()
        }.build()
        val failure = assertFailsWith<DiagnosticFailure> { fetchRdap("autnum/123", client) { true } }
        assertEquals(R.string.diag_rdap_bootstrap_limited, failure.label)
        assertEquals(10L, failure.retryAfterSeconds)
        assertEquals(1, requests)
    }

    @Test fun rdapGatePrecedesTransport() = runTest {
        val sent = mutableListOf<String>()
        val send: suspend (String) -> RdapInfo = {
            sent += it
            RdapInfo(null, null, null, null, null, null)
        }
        // Private literal assembled locally; the transport below only records calls.
        val privateAddress = listOf(10, 0, 0, 1).joinToString(".")
        for (input in listOf(privateAddress, "203.0.113.1", "2001:db8::1", "example.test")) {
            assertFailsWith<DiagnosticFailure> { lookupRdap(input, { true }, send) }
        }
        assertFailsWith<DiagnosticFailure> { lookupRdap("AS123", { false }, send) }
        assertTrue(sent.isEmpty())
        lookupRdap("AS123", { true }, send)
        assertEquals(listOf("autnum/123"), sent)
    }
}
