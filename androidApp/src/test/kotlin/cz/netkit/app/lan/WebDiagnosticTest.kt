package cz.netkit.app.lan

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ConnectException
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.SocketFactory
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import java.net.InetAddress
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import kotlin.test.*

class WebDiagnosticTest {
    @Test fun urlsAllowOnlyHttpSchemesAndDropFragments() {
        assertNull(diagnosticUrl("file:///example"))
        assertNull(diagnosticUrl("https://user@example.test/"))
        assertEquals("https://example.test/x", diagnosticUrl("https://example.test/x#private").toString())
    }

    @Test fun responseChainConsumesOnlyHeadersAndKeepsRedirectsOnTlsFailure() = runBlocking {
        var reads = 0
        val responses = listOf(
            "HTTP/1.1 302 Found\r\nLocation: /next\r\n\r\n",
            "HTTP/1.1 501 Unsupported\r\n\r\n",
            "HTTP/1.1 103 Early Hints\r\n\r\nHTTP/1.1 302 Found\r\nLocation: https://example.test/secure\r\n\r\n",
        )
        val report = inspectWeb("http://example.test/") { url, method, _, _ ->
            if (url.isHttps) throw javax.net.ssl.SSLHandshakeException("fixture")
            val input = (responses[reads++] + "body").byteInputStream()
            readPlainHeaders(input, url, method, WebTimings(), publicIp) {}.also { assertEquals(4, input.available()) }
        }
        assertEquals(WebError.TLS_HANDSHAKE, report.error)
        assertEquals("https://example.test/secure", report.failedUrl.toString())
        assertEquals(listOf(302, 501, 302), report.hops.map { it.status })
        assertEquals(listOf("HEAD", "HEAD", "GET"), report.hops.map { it.method })
        val limit = inspectWeb("http://example.test/") { url, method, _, _ ->
            WebHop(url, method, 307, WebTimings(), null, null, "/loop", null, publicIp)
        }
        assertEquals(WebError.REDIRECT_LIMIT, limit.error)
        assertEquals(6, limit.hops.size)
    }

    private val publicIp = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
    private val local = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun resolver(resolve: (String) -> List<InetAddress>) = object : Dns {
        override fun lookup(hostname: String) = resolve(hostname)
    }

    private fun sockets(create: () -> Socket) = object : SocketFactory() {
        override fun createSocket() = create()
        override fun createSocket(host: String, port: Int): Socket = error("Expected an unconnected socket")
        override fun createSocket(host: InetAddress, port: Int): Socket = error("Expected an unconnected socket")
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = error("Unexpected bind")
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = error("Unexpected bind")
    }

    private fun memorySocket(onConnect: (InetAddress) -> Unit, reply: (String) -> String) = object : Socket() {
        private val wire = ByteArrayOutputStream()
        override fun setSoTimeout(timeout: Int) = Unit
        override fun connect(endpoint: SocketAddress, timeout: Int) = onConnect((endpoint as InetSocketAddress).address)
        override fun getOutputStream() = wire
        override fun getInputStream() = reply(wire.toString("US-ASCII")).byteInputStream()
    }

    /** Exercise the production DNS and HTTP paths without opening any real socket. */
    private suspend fun publicProbe(response: String, nextAddresses: List<InetAddress>, expectedLookups: Int): WebReport {
        var lookups = 0
        val connections = mutableListOf<InetAddress>()
        val requests = mutableListOf<String>()
        val client = diagnosticClient().newBuilder()
            .dns(resolver { if (lookups++ == 0) listOf(publicIp, local) else nextAddresses })
            .socketFactory(sockets { memorySocket(connections::add) { requests += it; response } }).build()
        val report = inspectWeb("http://example.test/", client)
        assertEquals(listOf(publicIp), connections, "Only the first socket may connect")
        assertContains(requests.single(), "User-Agent: $diagnosticUserAgent\r\n")
        assertEquals(expectedLookups, lookups)
        return report
    }

    @Test fun publicPeerChecksEveryConnectAnswerIncludingSameHostAndGetRetry() = runBlocking {
        val mapped = Inet6Address.getByAddress(null, ByteArray(16).apply {
            this[10] = -1; this[11] = -1; publicIp.address.copyInto(this, 12)
        }, -1)
        for (answers in listOf(listOf(local), listOf(publicIp, local), listOf(mapped),
            listOf(publicIp, InetAddress.getByName("198.18.0.7")), listOf(InetAddress.getByName("64:ff9b::7f00:1")))) {
            for (location in listOf("/next", "https://other.test/next")) {
                val response = "HTTP/1.1 302 Found\r\nLocation: $location\r\n\r\n"
                val report = publicProbe(response, answers, 2)
                assertEquals(WebError.LOCAL_REDIRECT, report.error)
                assertEquals(location, report.hops.single().location)
            }
        }
        val sameHost = publicProbe("HTTP/1.1 302 Found\r\nLocation: /next\r\n\r\n", listOf(InetAddress.getByName("198.18.0.7")), 2)
        assertEquals(WebError.LOCAL_REDIRECT, sameHost.error)
        val fallback = publicProbe("HTTP/1.1 405 Method Not Allowed\r\n\r\n", listOf(local), 2)
        assertEquals(WebError.LOCAL_REDIRECT, fallback.error)
        assertEquals("HEAD", fallback.hops.single().method)
    }

    @Test fun publicRedirectRejectsLocalLiteralsBeforeDnsAndPortChangesBeforeConnect() = runBlocking {
        for (literal in listOf("127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.0.1", "100.64.0.1",
            "169.254.0.1", "0.1.2.3", "224.0.0.1", "[::1]", "[fe80::1]", "[fd00::1]", "[ff02::1]",
            "[::ffff:127.0.0.1]", "[::ffff:8.8.8.8]", "127.1", "198.19.0.1", "[64:ff9b::a00:1]")) {
            for (scheme in listOf("http", "https")) {
                val location = "$scheme://$literal/next"
                val report = publicProbe("HTTP/1.1 302 Found\r\nLocation: $location\r\n\r\n", emptyList(), 1)
                assertEquals(WebError.LOCAL_REDIRECT, report.error, location)
                assertEquals(location, report.hops.single().location)
            }
        }
        val changed = publicProbe("HTTP/1.1 302 Found\r\nLocation: http://example.test:8080/next\r\n\r\n", emptyList(), 1)
        assertEquals(WebError.REDIRECT_PORT, changed.error)
    }

    @Test fun explicitLocalProbeRetainsFallbackAndCanFollowLocalRedirect() = runBlocking {
        val replies = listOf("302 Found\r\nLocation: /next", "405 Method Not Allowed", "200 OK").iterator()
        val methods = mutableListOf<String>()
        val client = diagnosticClient().newBuilder()
            .dns(resolver { listOf(local) })
            .socketFactory(sockets {
                memorySocket({ assertEquals(local, it) }) { request ->
                    methods += request.substringBefore(' ')
                    "HTTP/1.1 ${replies.next()}\r\n\r\n"
                }
            }).build()
        val report = inspectWeb("http://127.0.0.1:8080/", client)
        assertNull(report.error)
        assertEquals(listOf("HEAD", "HEAD", "GET"), methods)
        assertEquals(listOf(302, 405, 200), report.hops.map { it.status })
    }

    @Test fun sameHostRedirectAndGetRetainNat64AndFakeIpRoutes() = runBlocking {
        val custom = WebNat64Prefix(InetAddress.getByName("fd12:3456:789a::"), 48)
        for (route in listOf("64:ff9b::808:808", "fd12:3456:789a:808:8:800::", "198.18.0.7", "198.19.255.254")) {
            val ip = InetAddress.getByName(route)
            val replies = listOf("302 Found\r\nLocation: /next", "405 Method Not Allowed", "200 OK").iterator()
            val client = diagnosticClient().newBuilder()
                .dns(resolver { listOf(ip) })
                .socketFactory(sockets { memorySocket({ assertEquals(ip, it) }) { "HTTP/1.1 ${replies.next()}\r\n\r\n" } })
                .build()
            val url = "http://example.test/"
            val initial = inspectWeb(url, client) { custom }
            val report = if (route.startsWith("198.")) {
                val grant = assertNotNull(initial.confirmation)
                assertEquals(WebRoute.FAKE_IP, grant.route)
                assertTrue(initial.hops.isEmpty())
                inspectWeb(url, client, grant) { custom }
            } else initial
            assertNull(report.error, route)
            assertNull(report.confirmation, route)
            assertEquals(listOf("HEAD", "HEAD", "GET"), report.hops.map { it.method }, route)
            assertEquals(List(3) { ip }, report.hops.map { it.peer }, route)
        }
    }

    @Test fun translatedPrivateAddressStillNeedsConsentAndSameHostCannotSwitchFakePeer() = runBlocking {
        val prefix = WebNat64Prefix(InetAddress.getByName("2001:db8:1234::"), 48)
        val fake = InetAddress.getByName("198.18.0.7")
        val nextFake = InetAddress.getByName("198.18.0.8")
        val translatedLocal = InetAddress.getByName("2001:db8:1234:c0a8:0:100::")
        val noConnect = sockets { error("Unexpected socket") }
        val url = "http://example.test/"
        for (scheme in listOf("http", "https")) {
            val client = diagnosticClient().newBuilder().dns(resolver { listOf(translatedLocal) }).socketFactory(noConnect).build()
            assertEquals(translatedLocal, inspectWeb("$scheme://example.test/", client) { prefix }.confirmation?.address)
        }
        for (nextIp in listOf(local, nextFake, translatedLocal)) {
            var connections = 0
            val client = diagnosticClient().newBuilder()
                .dns(resolver { listOf(if (connections == 0) fake else nextIp) })
                .socketFactory(sockets { memorySocket({ connections++ }) { "HTTP/1.1 302 Found\r\nLocation: /next\r\n\r\n" } })
                .build()
            val grant = assertNotNull(inspectWeb(url, client) { prefix }.confirmation)
            val result = inspectWeb(url, client, grant) { prefix }
            assertEquals(WebError.LOCAL_REDIRECT, result.error)
            assertEquals(1, connections)
        }
    }

    @Test fun fakeIpConsentPrecedesHttpAndTlsAndPinsOneAddress() = runBlocking {
        val fake = InetAddress.getByName("198.18.0.7")
        val other = InetAddress.getByName("198.19.0.8")
        for (scheme in listOf("http", "https")) {
            var answers = listOf(local, fake, other)
            val attempts = mutableListOf<InetAddress>()
            val client = diagnosticClient().newBuilder().dns(resolver { answers })
                .socketFactory(sockets { memorySocket({ attempts += it; throw ConnectException("fixture") }) { error("No request expected") } })
                .build()
            val url = "$scheme://example.test/"
            val grant = assertNotNull(inspectWeb(url, client).confirmation)
            assertEquals(WebRoute.FAKE_IP, grant.route)
            assertEquals(fake, grant.address)
            for (host in listOf("198.19.0.8", "[64:ff9b::c612:7]")) {
                assertEquals(WebRoute.FAKE_IP, inspectWeb("$scheme://$host/", client).confirmation?.route)
            }
            answers = listOf(other)
            assertEquals(other, inspectWeb(url, client, grant).confirmation?.address)
            for (changed in listOf(listOf(local), listOf(fake, publicIp))) {
                answers = changed
                assertEquals(WebError.ROUTE_CHANGED, inspectWeb(url, client, grant).error)
            }
            answers = listOf(other, local, fake)
            assertEquals(WebError.ROUTE_CHANGED, inspectWeb(url, client, grant) {
                WebNat64Prefix(InetAddress.getByName("2001:db8::"), 96)
            }.error)
            assertTrue(attempts.isEmpty())
            assertEquals(WebError.CONNECT, inspectWeb(url, client, grant).error)
            assertEquals(listOf(fake), attempts)
        }
    }

    @Test fun redirectToFakeHostRequiresFreshConsentEvenForIdenticalPeer() = runBlocking {
        val url = "http://example.test/"
        val next = "http://next.example.test/status%20page/detail?view=full"
        val fake = InetAddress.getByName("198.18.0.7")
        val replacement = InetAddress.getByName("198.19.0.8")
        for (first in listOf(publicIp, fake)) {
            var nextAnswers = listOf(fake)
            val connections = mutableListOf<InetAddress>()
            val client = diagnosticClient().newBuilder()
                .dns(resolver { if (it == "example.test") listOf(first) else nextAnswers })
                .socketFactory(sockets { memorySocket(connections::add) { request ->
                    if (request.startsWith("HEAD / ")) "HTTP/1.1 302 Found\r\nLocation: $next\r\n\r\n"
                    else "HTTP/1.1 405 Method Not Allowed\r\n\r\n"
                } }).build()
            val initial = inspectWeb(url, client)
            val redirected = if (first == fake) {
                val firstGrant = assertNotNull(initial.confirmation)
                assertNull(firstGrant.redirectFromHost)
                inspectWeb(url, client, firstGrant)
            } else initial
            val grant = assertNotNull(redirected.confirmation)
            assertEquals("example.test", grant.redirectFromHost)
            assertEquals(next, grant.url.toString())
            assertEquals(fake, grant.address)
            assertEquals(listOf(first), connections)
            assertEquals(302, redirected.hops.single().status)
            assertFalse(redirected.hops.single().fromPreviousRun)
            nextAnswers = listOf(local, fake)
            val failed = inspectWeb(url, client, grant)
            assertEquals(WebError.ROUTE_CHANGED, failed.error)
            assertTrue(failed.hops.single().fromPreviousRun)
            nextAnswers = listOf(replacement)
            val renewed = assertNotNull(inspectWeb(url, client, grant).confirmation)
            assertEquals(grant.redirectFromHost, renewed.redirectFromHost)
            assertEquals(replacement, renewed.address)
            assertEquals(listOf(first), connections)
            val resumed = inspectWeb(url, client, renewed)
            assertNull(resumed.error)
            assertEquals(diagnosticUrl(next), resumed.skippedGet)
            assertEquals(listOf("HEAD", "HEAD"), resumed.hops.map { it.method })
            assertEquals(listOf(true, false), resumed.hops.map { it.fromPreviousRun })
            assertEquals(listOf(first, replacement), connections)
        }
    }

    @Test fun redirectBudgetSurvivesConfirmations() = runBlocking {
        val url = "http://example.test/"
        val fake = InetAddress.getByName("198.18.0.7")
        var requests = 0
        val client = diagnosticClient().newBuilder().dns(resolver { listOf(fake) })
            .socketFactory(sockets { memorySocket({ assertEquals(fake, it) }) {
                "HTTP/1.1 302 Found\r\nLocation: http://hop${++requests}.example.test/\r\n\r\n"
            } }).build()
        var report = inspectWeb(url, client)
        repeat(6) { index ->
            assertEquals(index, requests)
            val grant = assertNotNull(report.confirmation)
            val source = when (index) {
                0 -> null
                1 -> "example.test"
                else -> "hop${index - 1}.example.test"
            }
            assertEquals(source, grant.redirectFromHost)
            report = inspectWeb(url, client, grant)
            assertEquals(List(index) { true } + false, report.hops.map { it.fromPreviousRun })
        }
        assertEquals(WebError.REDIRECT_LIMIT, report.error)
        assertEquals(6, report.hops.size)
        assertEquals(6, requests)
    }

    @Test fun redirectAndPreviousMeasurementLabelsInBothLanguages() {
        val source = "example.test"
        val target = "https://next.example.test/status%20page/detail"
        val address = "192.0.2.7"
        for ((folder, from, previous) in listOf(
            Triple("values", "Přesměrování z", "předchozí měření"),
            Triple("values-en", "Redirect from", "previous measurement"),
        )) {
            val file = File("src/main/res/$folder/strings_lan.xml")
            val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            fun template(name: String) = (0 until strings.length).map(strings::item)
                .single { it.attributes.getNamedItem("name").nodeValue == name }.textContent
            val message = template("diag_fake_ip_redirect_confirmation").format(source, target, address)
            assertContains(message, "$from $source")
            assertContains(message, target)
            assertContains(message, address)
            assertContains(message, "fake-IP")
            assertEquals("HEAD 302 · $previous", template("diag_previous_measurement").format("HEAD 302"))
        }
    }

    @Test fun nat64PrefixChangesAndInvalidReservedOctetCannotOpenPublicRoute() = runBlocking {
        val prefix = WebNat64Prefix(InetAddress.getByName("2001:db8:1234::"), 48)
        val invalid = InetAddress.getByName("2001:db8:1234:808:108:800::")
        val noConnect = diagnosticClient().newBuilder().dns(resolver { listOf(invalid) })
            .socketFactory(sockets { error("Unexpected socket") }).build()
        assertEquals(invalid, inspectWeb("http://nas.test/", noConnect) { prefix }.confirmation?.address)

        var connects = 0
        val client = diagnosticClient().newBuilder().dns(resolver { listOf(publicIp) })
            .socketFactory(sockets { memorySocket({ connects++ }) { "HTTP/1.1 302 Found\r\nLocation: /next\r\n\r\n" } }).build()
        val report = inspectWeb("http://example.test/", client) { if (connects == 0) null else prefix }
        assertEquals(WebError.ROUTE_CHANGED, report.error)
        assertEquals(1, connects)
    }

    @Test fun firstHostnameWithMixedAnswersNeverFallsBackToLan() = runBlocking {
        for (scheme in listOf("http", "https")) {
            val attempted = mutableListOf<InetAddress>()
            val client = diagnosticClient().newBuilder()
                .dns(resolver { listOf(local, publicIp, InetAddress.getByName("198.19.0.1")) })
                .socketFactory(sockets { memorySocket({ attempted += it; throw ConnectException("refused") }) { error("No request expected") } })
                .build()
            val report = inspectWeb("$scheme://example.test/", client)
            assertEquals(WebError.CONNECT, report.error)
            assertNull(report.confirmation)
            assertEquals(listOf(publicIp), attempted)
        }
    }

    @Test fun splitDnsConfirmationPrecedesSocketAndGrantsOnlyDisplayedUrlAndAddress() = runBlocking {
        val url = "http://nas.lan/status"
        val other = InetAddress.getByName("192.168.1.1")
        var answers = listOf(local, other)
        val attempts = mutableListOf<InetAddress>()
        val replies = listOf("405 Method Not Allowed", "200 OK").iterator()
        val client = diagnosticClient().newBuilder().dns(resolver { answers })
            .socketFactory(sockets { memorySocket(attempts::add) { "HTTP/1.1 ${replies.next()}\r\n\r\n" } }).build()
        val pending = inspectWeb(url, client)
        val grant = assertNotNull(pending.confirmation)
        assertEquals(diagnosticUrl(url), grant.url)
        assertEquals(local, grant.address)
        assertTrue(pending.hops.isEmpty())
        answers = listOf(other)
        assertEquals(other, inspectWeb(url, client, confirmed = grant).confirmation?.address)
        for (changed in listOf(listOf(publicIp), listOf(InetAddress.getByName("198.18.0.7")), listOf(local, publicIp))) {
            answers = changed
            assertEquals(WebError.ROUTE_CHANGED, inspectWeb(url, client, confirmed = grant).error)
        }
        answers = listOf(other, local)
        assertNotNull(inspectWeb("$url/changed", client, confirmed = grant).confirmation)
        assertTrue(attempts.isEmpty())
        val allowed = inspectWeb(url, client, confirmed = grant)
        assertNull(allowed.error)
        assertEquals(listOf("HEAD", "GET"), allowed.hops.map { it.method })
        assertEquals(listOf(local, local), allowed.hops.map { it.peer })
        assertEquals(listOf(local, local), attempts)
    }

    @Test fun crossOriginRedirectStaysHeadOnly() = runBlocking {
        for (target in listOf("https://example.test/", "http://other.test:8080/", "http://example.test/")) {
            for (status in listOf(405, 501)) {
                val report = inspectWeb("http://example.test:8080/") { url, method, previous, _ ->
                    if (previous != null) WebHop(url, method, status, WebTimings(), null, null, null, null, publicIp)
                    else WebHop(url, method, 302, WebTimings(), null, null, target, null, publicIp)
                }
                assertNull(report.error)
                assertEquals(listOf("HEAD", "HEAD"), report.hops.map { it.method })
                assertEquals(diagnosticUrl(target), report.skippedGet)
                assertEquals(report.skippedGet, report.prefillUrl)
            }
        }
    }

    @Test fun transportErrorsKeepMachineDetailsSecondary() = runBlocking {
        val cases = listOf(
            SSLPeerUnverifiedException("fixture") to WebError.TLS_NAME,
            SSLHandshakeException("fixture").apply { initCause(CertPathValidatorException()) } to WebError.TLS_TRUST,
            SSLHandshakeException("fixture").apply { initCause(CertPathValidatorException(CertificateExpiredException())) } to WebError.TLS_VALIDITY,
            SSLHandshakeException("fixture").apply { initCause(CertificateNotYetValidException()) } to WebError.TLS_VALIDITY,
            SSLHandshakeException("fixture") to WebError.TLS_HANDSHAKE,
            UnknownHostException("fixture") to WebError.DNS, ConnectException("fixture") to WebError.CONNECT,
            SocketTimeoutException("fixture") to WebError.TIMEOUT,
        )
        for ((exception, expected) in cases) {
            val report = inspectWeb("https://example.test/") { _, _, _, _ -> throw exception }
            assertEquals(expected, report.error)
            assertEquals("fixture", report.reason)
        }
    }

    @Test fun loopbackRedirectFallbackTimingsAndCertificateValidation() = runBlocking {
        val fixture = File("../tools/testsrv/web_diagnostic.py").canonicalPath
        val child = ProcessBuilder("python3", "-I", fixture).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val (http, https, cert) = requireNotNull(child.inputStream.bufferedReader().readLine()) {
                "Loopback fixture did not start"
            }.split(" ", limit = 3)
            val client = diagnosticClient().newBuilder().dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    require(hostname == "example.test")
                    return listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
                }
            }).build()
            // The route seen by the client is public. This test factory wires only that route to the fixture.
            var connects = 0
            val publicClient = trustFixture(client, File(cert)).newBuilder()
                .dns(resolver { host -> assertEquals("example.test", host); listOf(publicIp) })
                .socketFactory(sockets { object : Socket() {
                    override fun connect(endpoint: SocketAddress, timeout: Int) {
                        val route = endpoint as InetSocketAddress
                        assertEquals(publicIp, route.address)
                        connects++
                        super.connect(InetSocketAddress(local, route.port), timeout)
                    }
                } }).build()
            for (origin in listOf("http://example.test:$http", "https://example.test:$https")) {
                val before = connects
                val blocked = inspectWeb("$origin/local-location", publicClient)
                assertEquals(WebError.LOCAL_REDIRECT, blocked.error)
                assertEquals("http://127.0.0.1:${origin.substringAfterLast(':')}/fallback", blocked.hops.single().location)
                assertEquals(before + 1, connects)
                assertEquals(diagnosticUserAgent, inspectWeb("$origin/user-agent", publicClient).hops.single().server)
            }
            suspend fun confirmedProbe(url: String, transport: OkHttpClient): WebReport {
                val grant = assertNotNull(inspectWeb(url, transport).confirmation)
                assertEquals(local, grant.address)
                return inspectWeb(url, transport, confirmed = grant)
            }
            // Simulate the HTTP redirect in memory, then complete a real TLS handshake on the fixture.
            for (route in listOf(InetAddress.getByName("64:ff9b::808:808"), InetAddress.getByName("198.18.0.7"))) {
                var socketCount = 0
                val upgrade = trustFixture(client, File(cert)).newBuilder().dns(resolver { listOf(route) })
                    .socketFactory(sockets {
                        if (socketCount++ == 0) memorySocket({ assertEquals(route, it) }) {
                            "HTTP/1.1 301 Moved\r\nLocation: https://example.test:$https/\r\n\r\n"
                        } else object : Socket() {
                            override fun connect(endpoint: SocketAddress, timeout: Int) {
                                assertEquals(route, (endpoint as InetSocketAddress).address)
                                super.connect(InetSocketAddress(local, endpoint.port), timeout)
                            }
                        }
                    }).build()
                val source = "http://example.test:$https/"
                val initial = inspectWeb(source, upgrade)
                val upgraded = if (route.address.size == 4) {
                    inspectWeb(source, upgrade, assertNotNull(initial.confirmation))
                } else initial
                assertNull(upgraded.error)
                assertEquals(listOf(route, route), upgraded.hops.map { it.peer })
                assertNotNull(upgraded.hops.last().tls)
            }
            val plain = confirmedProbe("http://example.test:$http/redirect", client)
            assertNull(plain.error)
            assertEquals(listOf(302, 405, 200), plain.hops.map { it.status })
            assertEquals(listOf("HEAD", "HEAD", "GET"), plain.hops.map { it.method })
            assertEquals("/fallback", plain.hops.first().location)
            assertTrue(plain.hops.all { it.times.dns != null && it.times.tcp != null && it.times.tls == null })
            assertTrue(requireNotNull(plain.hops.last().times.ttfb) >= 20)
            assertEquals("max-age=300", plain.hops.last().hsts)
            assertNotNull(plain.hops.last().server)
            val loop = confirmedProbe("http://example.test:$http/loop", client)
            assertEquals(WebError.REDIRECT_LIMIT, loop.error)
            assertEquals(6, loop.hops.size)

            val url = "https://example.test:$https/"
            val rejected = confirmedProbe(url, client)
            assertEquals(WebError.TLS_TRUST, rejected.error)
            assertTrue(rejected.hops.isEmpty())
            val verified = confirmedProbe(url, trustFixture(client, File(cert)))
            assertNull(verified.error)
            val hop = verified.hops.single()
            assertTrue(listOf(hop.times.dns, hop.times.tcp, hop.times.tls, hop.times.ttfb).all { it != null && it >= 0 })
            assertEquals(local, hop.peer)
            val leaf = assertNotNull(hop.tls).certificates.single()
            assertContains(leaf.san, "example.test")
            assertEquals(32, leaf.fingerprint.split(':').size)
        } finally {
            child.outputStream.close()
            if (!child.waitFor(5, TimeUnit.SECONDS)) child.destroyForcibly()
        }
    }

    /** Normal PKIX and hostname verification with only this run's generated test trust anchor. */
    private fun trustFixture(client: OkHttpClient, cert: File): OkHttpClient {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("fixture", cert.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) })
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        val trust = factory.trustManagers.filterIsInstance<X509TrustManager>().single()
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return client.newBuilder().sslSocketFactory(tls.socketFactory, trust).build()
    }
}
