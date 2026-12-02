package cz.netkit.app.lan

import cz.netkit.app.BuildConfig
import cz.netkit.shared.lan.ipv4Number
import cz.netkit.shared.publicip.isPublicDiagnosticAddress
import cz.netkit.shared.lan.sanitizeLanText
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.InputStream
import java.net.ConnectException
import java.net.UnknownHostException
import java.net.URISyntaxException
import java.net.URI
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.CertPathValidatorException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLException
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.*

internal val diagnosticUserAgent = "NetKit/${BuildConfig.VERSION_NAME}"

internal data class WebTimings(var dns: Long? = null, var tcp: Long? = null, var tls: Long? = null, var ttfb: Long? = null)

private fun now() = System.nanoTime()
private fun elapsed(start: Long) = (now() - start) / 1_000_000

/** Separate listener per exchange. TLS is excluded from TCP; absent phases stay absent. */
private class WebEvents(val times: WebTimings) : EventListener() {
    lateinit var peer: InetAddress
        private set
    override fun connectionAcquired(call: Call, connection: Connection) {
        peer = connection.route().socketAddress.address
    }
    private var startTcp = 0L
    private var startTls = 0L
    private var sent = 0L
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) { startTcp = now() }
    override fun secureConnectStart(call: Call) { times.tcp = elapsed(startTcp); startTls = now() }
    override fun secureConnectEnd(call: Call, handshake: Handshake?) { times.tls = elapsed(startTls) }
    override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) {
        if (times.tcp == null) times.tcp = elapsed(startTcp)
    }
    override fun requestHeadersEnd(call: Call, request: Request) { sent = now() }
    override fun responseHeadersStart(call: Call) { times.ttfb = elapsed(sent) }
}

internal data class WebCertificate(val subject: String, val issuer: String, val from: String, val until: String,
    val san: String, val fingerprint: String)
internal data class WebTls(val version: String, val cipher: String, val certificates: List<WebCertificate>)
internal data class WebHop(val url: HttpUrl, val method: String, val status: Int, val times: WebTimings,
    val server: String?, val hsts: String?, val location: String?, val tls: WebTls?, val peer: InetAddress,
    val fromPreviousRun: Boolean = false)
internal enum class WebError { URL, REDIRECT_LIMIT, REDIRECT_PORT, LOCAL_REDIRECT, ROUTE_CHANGED, TLS_NAME, TLS_TRUST, TLS_VALIDITY, TLS_HANDSHAKE, TLS, DNS, CONNECT, TIMEOUT, TRANSPORT }
class WebLocalTarget internal constructor(
    val url: HttpUrl, val address: InetAddress, internal val prefix: WebNat64Prefix?,
    internal val hops: List<WebHop>, internal val redirects: Int, internal val allowGet: Boolean,
) {
    internal val route = address.webRoute(prefix)
    internal val redirectFromHost get() = hops.lastOrNull()?.url?.host
}

internal data class WebReport(val hops: List<WebHop>, val error: WebError? = null, val failedUrl: HttpUrl? = null,
    val reason: String? = null, val confirmation: WebLocalTarget? = null, val skippedGet: HttpUrl? = null) {
    val prefillUrl: HttpUrl? get() = skippedGet ?: failedUrl?.takeIf { error == WebError.LOCAL_REDIRECT || error == WebError.REDIRECT_PORT }
}

private fun certificate(cert: X509Certificate) = WebCertificate(
    sanitizeLanText(cert.subjectX500Principal.name, 1024), sanitizeLanText(cert.issuerX500Principal.name, 1024),
    cert.notBefore.toInstant().toString(), cert.notAfter.toInstant().toString(),
    cert.subjectAlternativeNames.orEmpty().mapNotNull { entry ->
        val type = entry.firstOrNull() as? Int ?: return@mapNotNull null
        val value = when (val raw = entry.getOrNull(1)) {
            is String -> sanitizeLanText(raw)
            is ByteArray -> raw.joinToString("") { "%02X".format(it) }
            else -> return@mapNotNull null
        }
        val label = listOf("otherName", "email", "DNS", "x400Address", "directoryName", "ediPartyName",
            "URI", "IP", "registeredID").getOrNull(type) ?: type.toString()
        "$label=$value"
    }.joinToString(", "),
    MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") { "%02X".format(it) },
)

internal fun diagnosticUrl(input: String): HttpUrl? {
    if (input.length > 8192 || input.any { it.code < 32 }) return null
    return input.trim().toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
        ?.newBuilder()?.fragment(null)?.build()
}

internal fun diagnosticClient() = OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY)
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(5, TimeUnit.SECONDS)
    .callTimeout(10, TimeUnit.SECONDS)
    .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
    .fastFallback(false)
    .retryOnConnectionFailure(false)
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

/** Byte-aligned IPv4 embedding layouts from RFC 6052 section 2.2. */
internal data class WebNat64Prefix(private val address: InetAddress, private val length: Int) {
    private val bytes = address.address
    private val size = length / 8

    init { require(bytes.size == 16 && length in setOf(32, 40, 48, 56, 64, 96)) }

    fun route(ip: ByteArray): WebRoute? {
        if (ip.size != 16 || (0 until size).any { ip[it] != bytes[it] }) return null
        // At lengths below /96 the reserved octet at offset 8 interrupts the IPv4 bits.
        if (ip[8] != 0.toByte()) return WebRoute.NON_PUBLIC
        return InetAddress.getByAddress(ByteArray(4) { i ->
            val offset = size + i
            ip[if (size < 12 && offset >= 8) offset + 1 else offset]
        }).nativeWebRoute()
    }
}

private val wellKnownNat64 = WebNat64Prefix(InetAddress.getByName("64:ff9b::"), 96)
internal enum class WebRoute { PUBLIC, FAKE_IP, NON_PUBLIC }

private fun InetAddress.webRoute(prefix: WebNat64Prefix?): WebRoute =
    prefix?.route(address) ?: wellKnownNat64.route(address) ?: nativeWebRoute()

private fun InetAddress.nativeWebRoute(): WebRoute {
    val bytes = address
    return when {
        bytes.size == 4 && bytes[0] == 198.toByte() && bytes[1].toInt() in 18..19 -> WebRoute.FAKE_IP
        isPublicDiagnosticAddress(hostAddress.orEmpty().substringBefore('%')) -> WebRoute.PUBLIC
        else -> WebRoute.NON_PUBLIC
    }
}

private class LocalRedirect : IOException()
private class RouteChanged : IOException()
private class ConfirmLocal(val address: InetAddress, val prefix: WebNat64Prefix?) : IOException()

private fun selectWebAddresses(url: HttpUrl, answers: List<InetAddress>, literal: Boolean, previous: WebHop?,
    confirmed: WebLocalTarget?, prefix: WebNat64Prefix?): List<InetAddress> {
    if (answers.isEmpty()) throw UnknownHostException(url.host)
    val routes = answers.groupBy { it.webRoute(prefix) }
    if (confirmed != null) {
        // Consent covers one URL, one scoped address and the same translation prefix.
        if (url != confirmed.url || prefix != confirmed.prefix) throw RouteChanged()
        val candidates = routes[confirmed.route] ?: throw RouteChanged()
        // Only the first hop can offer a fake-IP from a mixture of fake and other non-public answers.
        val mixedFirstHop = previous == null && confirmed.route == WebRoute.FAKE_IP && WebRoute.PUBLIC !in routes
        if (routes.size > 1 && !mixedFirstHop) throw RouteChanged()
        val pinned = candidates.find { it.hostAddress == confirmed.address.hostAddress }
            ?: throw ConfirmLocal(candidates.first(), prefix)
        return listOf(pinned)
    }
    if (previous != null) {
        // Pin a LAN/fake peer across same-host retries. hostAddress includes the IPv6 interface scope.
        if (url.host == previous.url.host && previous.peer.webRoute(prefix) != WebRoute.PUBLIC) {
            answers.find { it.hostAddress == previous.peer.hostAddress }?.let { return listOf(it) }
        }
        if (!literal && url.host != previous.url.host && routes.keys == setOf(WebRoute.FAKE_IP)) {
            throw ConfirmLocal(answers.first(), prefix)
        }
        if (routes.keys != setOf(WebRoute.PUBLIC)) throw LocalRedirect()
        return answers
    }
    routes[WebRoute.PUBLIC]?.let { return it }
    routes[WebRoute.FAKE_IP]?.let { throw ConfirmLocal(it.first(), prefix) }
    if (literal) return answers
    throw ConfirmLocal(answers.first(), prefix)
}

private fun HttpUrl.sameOrigin(other: HttpUrl) = scheme == other.scheme && host == other.host && port == other.port

/** OkHttp can skip DNS for a literal and canonicalize mapped IPv6 to IPv4. Check its source spelling too. */
private fun unambiguousLiteral(base: HttpUrl, reference: String, target: HttpUrl): Boolean {
    val host = target.host
    if (':' !in host && !host.all { it in '0'..'9' || it == '.' }) return true
    return try {
        val rawHost = base.toUri().resolve(URI(reference)).host
        if (':' in host) rawHost?.startsWith('[') == true else ipv4Number(host) != null && rawHost == host
    } catch (_: URISyntaxException) { false }
}

private fun webError(error: IOException): WebError {
    val causes = generateSequence<Throwable>(error) { it.cause }.take(32).toList()
    val path = causes.filterIsInstance<CertPathValidatorException>().firstOrNull()
    return when {
        causes.any { it is RouteChanged } -> WebError.ROUTE_CHANGED
        causes.any { it is LocalRedirect } -> WebError.LOCAL_REDIRECT
        causes.any { it is CertificateExpiredException || it is CertificateNotYetValidException } ||
            path?.reason == CertPathValidatorException.BasicReason.EXPIRED ||
            path?.reason == CertPathValidatorException.BasicReason.NOT_YET_VALID -> WebError.TLS_VALIDITY
        causes.any { it is SSLPeerUnverifiedException } -> WebError.TLS_NAME
        path != null || causes.any { it is CertificateException } -> WebError.TLS_TRUST
        causes.any { it is UnknownHostException } -> WebError.DNS
        causes.any { it is InterruptedIOException } -> WebError.TIMEOUT
        causes.any { it is ConnectException } -> WebError.CONNECT
        error is SSLHandshakeException -> WebError.TLS_HANDSHAKE
        error is SSLException -> WebError.TLS
        else -> WebError.TRANSPORT
    }
}

internal suspend fun inspectWeb(input: String, client: OkHttpClient, confirmed: WebLocalTarget? = null,
    nat64Prefix: () -> WebNat64Prefix? = { null }): WebReport {
    var initialPrefix = confirmed?.prefix
    return inspectWeb(input, confirmed) { url, method, previous, grant ->
        val literal = ':' in url.host || ipv4Number(url.host) != null
        val times = WebTimings()
        val answers = if (literal) listOf(InetAddress.getByName(url.host)) else withContext(Dispatchers.IO) {
            val start = now()
            client.dns.lookup(url.host).also { times.dns = elapsed(start) }
        }
        val prefix = nat64Prefix()
        if (previous != null && initialPrefix != prefix) throw RouteChanged()
        initialPrefix = prefix
        val addresses = selectWebAddresses(url, answers, literal, previous, grant, prefix)
        if (url.isHttps) {
            // Keep the hostname for SNI and certificate verification. OkHttp receives only approved routes.
            val pinned = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (hostname != url.host) throw UnknownHostException(hostname)
                    return addresses
                }
            }
            tlsExchange(client.newBuilder().dns(pinned).build(), url, method, times)
        } else plainExchange(client, url, method, addresses, times)
    }
}

internal suspend fun inspectWeb(input: String, confirmed: WebLocalTarget? = null,
    exchange: suspend (HttpUrl, String, WebHop?, WebLocalTarget?) -> WebHop): WebReport {
    val initialUrl = diagnosticUrl(input) ?: return WebReport(emptyList(), WebError.URL)
    if (!unambiguousLiteral(initialUrl, input.trim(), initialUrl)) return WebReport(emptyList(), WebError.URL)
    var grant = confirmed?.takeIf { (it.hops.firstOrNull()?.url ?: it.url) == initialUrl }
    var url = grant?.url ?: initialUrl
    val hops = grant?.hops.orEmpty().mapTo(mutableListOf()) { it.copy(fromPreviousRun = true) }
    var method = "HEAD"
    var redirects = grant?.redirects ?: 0
    var allowGet = grant?.allowGet ?: true
    while (true) {
        currentCoroutineContext().ensureActive()
        val hop = try {
            exchange(url, method, hops.lastOrNull(), grant)
        } catch (e: ConfirmLocal) {
            return WebReport(hops, confirmation = WebLocalTarget(url, e.address, e.prefix, hops, redirects, allowGet))
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            return WebReport(hops, webError(e), url, e.message?.let { sanitizeLanText(it, 512) })
        }
        grant = null
        hops += hop
        if (method == "HEAD" && hop.status in setOf(405, 501)) {
            if (!allowGet) return WebReport(hops, skippedGet = url)
            method = "GET"
            continue
        }
        if (hop.status !in setOf(300, 301, 302, 303, 307, 308) || hop.location == null) return WebReport(hops)
        if (redirects++ == 5) return WebReport(hops, WebError.REDIRECT_LIMIT)
        val next = url.resolve(hop.location)?.let { diagnosticUrl(it.toString()) } ?: return WebReport(hops, WebError.URL)
        if (next.port != url.port && next.port != 80 && next.port != 443) return WebReport(hops, WebError.REDIRECT_PORT, next)
        if (!unambiguousLiteral(url, hop.location, next)) return WebReport(hops, WebError.LOCAL_REDIRECT, next)
        allowGet = allowGet && url.sameOrigin(next)
        url = next
        method = "HEAD"
    }
}

/** Close the active call/socket from the cancelling coroutine, even while the IO worker is blocked. */
internal suspend fun <T> diagnosticIo(close: () -> Unit, block: () -> T): T = coroutineScope {
    val work = async(Dispatchers.IO) { block() }
    try { work.await() } finally { close() }
}

private suspend fun tlsExchange(client: OkHttpClient, url: HttpUrl, method: String, times: WebTimings): WebHop {
    val events = WebEvents(times)
    val request = Request.Builder().url(url).method(method, null).header("Accept-Encoding", "identity")
        .header("User-Agent", diagnosticUserAgent).build()
    val call = client.newBuilder().eventListener(events).build().newCall(request)
    return diagnosticIo(call::cancel) {
        call.execute().use { response ->
            val tls = response.handshake?.let { hs ->
                WebTls(hs.tlsVersion.javaName, hs.cipherSuite.javaName, hs.peerCertificates.filterIsInstance<X509Certificate>().map(::certificate))
            }
            // Only metadata is needed. Cancel before close so OkHttp will not drain an unbounded GET body for reuse.
            if (method == "GET") call.cancel()
            WebHop(url, method, response.code, events.times, response.header("Server"), response.header("Strict-Transport-Security"),
                response.header("Location"), tls, events.peer)
        }
    }
}

/**
 * Android denies cleartext to high-level clients app-wide. The explicit HTTP/1.x probe uses
 * only the selected network's resolver/socket factory. Stream through the header terminator,
 * without downloading a GET body or relaxing network_security_config.
 */
private suspend fun plainExchange(client: OkHttpClient, url: HttpUrl, method: String, addresses: List<InetAddress>, times: WebTimings): WebHop {
    val events = WebEvents(times)
    val request = Request.Builder().url(url).method(method, null).build()
    val call = client.newCall(request)
    var failure: IOException? = null
    for (address in addresses) {
        val socket = client.socketFactory.createSocket()
        val endpoint = InetSocketAddress(address, url.port)
        var connected = false
        try {
            return diagnosticIo(socket::close) {
                socket.soTimeout = 5000
                events.connectStart(call, endpoint, Proxy.NO_PROXY)
                socket.connect(endpoint, 5000)
                connected = true
                events.connectEnd(call, endpoint, Proxy.NO_PROXY, Protocol.HTTP_1_1)
                val path = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
                val literal = if (':' in url.host) "[${url.host}]" else url.host
                val host = if (url.port == 80) literal else "$literal:${url.port}"
                val wire = "$method $path HTTP/1.1\r\nHost: $host\r\nConnection: close\r\nUser-Agent: $diagnosticUserAgent\r\nAccept-Encoding: identity\r\n\r\n"
                socket.getOutputStream().write(wire.toByteArray(Charsets.US_ASCII))
                events.requestHeadersEnd(call, request)
                val input = socket.getInputStream().buffered(1024)
                readPlainHeaders(input, url, method, events.times, address) { events.responseHeadersStart(call) }
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            if (connected) throw e
            failure = e
        }
    }
    throw failure ?: IOException("No address")
}

internal fun readPlainHeaders(input: InputStream, url: HttpUrl, method: String, times: WebTimings, peer: InetAddress,
    firstByte: () -> Unit): WebHop {
    var remaining = 65536
    var first = true
    // A server can precede its final response with informational headers (e.g. 103).
    while (true) {
        val bytes = ByteArrayOutputStream()
        var tail = 0
        while (tail != 0x0d0a0d0a) {
            if (remaining-- == 0) throw IOException("HTTP header limit")
            val byte = input.read()
            if (byte < 0) throw IOException("Incomplete HTTP headers")
            if (first) { firstByte(); first = false }
            bytes.write(byte)
            tail = (tail shl 8) or byte
        }
        val lines = bytes.toString("ISO-8859-1").split("\r\n")
        val status = Regex("""HTTP/1\.[01] ([1-5][0-9]{2})(?: .*)?""").matchEntire(lines.first())
            ?.groupValues?.get(1)?.toInt() ?: throw IOException("Invalid HTTP status")
        if (status in 100..199 && status != 101) continue
        fun header(name: String) = lines.drop(1).firstOrNull {
            ':' in it && it.substringBefore(':').equals(name, true)
        }?.substringAfter(':')?.trim()
        return WebHop(url, method, status, times, header("Server"),
            header("Strict-Transport-Security"), header("Location"), null, peer)
    }
}
