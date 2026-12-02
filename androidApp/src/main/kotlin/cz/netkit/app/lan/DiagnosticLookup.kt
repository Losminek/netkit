package cz.netkit.app.lan

import android.net.DnsResolver
import android.net.Network
import android.os.CancellationSignal
import cz.netkit.app.R
import cz.netkit.app.speed.readBounded
import cz.netkit.shared.lan.*
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.publicip.*
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.Executor

/** No implicit fallback. A missing participant invalidates a requested comparison. */
internal fun <T> recordRoutes(active: T, kind: NetKind, wifi: T?, compare: Boolean): List<Pair<NetKind, T>> =
    when {
        !compare -> listOf(kind to active)
        kind == NetKind.VPN && wifi != null && wifi != active -> listOf(kind to active, NetKind.WIFI to wifi)
        else -> emptyList()
    }

internal class RecordCallback(private val complete: (Result<RecordReply>) -> Unit) : DnsResolver.Callback<ByteArray> {
    override fun onAnswer(answer: ByteArray, rcode: Int) {
        val reply = parseRecordReply(answer)
        complete(if (reply != null && (reply.rcode and 15) == (rcode and 15)) Result.success(reply)
            else Result.failure(DnsFailure(R.string.diag_bad_dns)))
    }
    override fun onError(error: DnsResolver.DnsException) {
        complete(Result.failure(DnsFailure(R.string.lan_dns_resolver, cause = error)))
    }
}

internal suspend fun queryRecords(network: Network, name: String, type: RecordType): RecordReply = withTimeout(5000) {
    suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        DnsResolver.getInstance().rawQuery(network, name, DnsResolver.CLASS_IN, type.code, DnsResolver.FLAG_NO_CACHE_LOOKUP,
            Executor { it.run() }, signal, RecordCallback { continuation.resumeWith(it) })
    }
}

internal class DiagnosticFailure(val label: Int, val retryAfterSeconds: Long? = null) : IOException()

internal suspend fun lookupRdap(input: String, enabled: () -> Boolean, request: suspend (String) -> RdapInfo): RdapInfo {
    if (!enabled()) throw DiagnosticFailure(R.string.diag_rdap_disabled)
    val path = rdapPath(input) ?: throw DiagnosticFailure(R.string.diag_rdap_invalid)
    return request(path)
}

private val rirHosts = setOf("rdap.arin.net", "rdap.db.ripe.net", "rdap.apnic.net", "rdap.lacnic.net", "rdap.afrinic.net")

internal suspend fun fetchRdap(path: String, client: OkHttpClient, enabled: () -> Boolean): RdapInfo {
    var url = "https://rdap.org/$path".toHttpUrl()
    repeat(6) { hop ->
        if (!enabled()) throw DiagnosticFailure(R.string.diag_rdap_disabled)
        val call = client.newCall(Request.Builder().url(url).header("Accept", "application/rdap+json, application/json")
            .header("User-Agent", diagnosticUserAgent).build())
        var location: String? = null
        val result = diagnosticIo(call::cancel) {
            call.execute().use { response ->
                if (response.isRedirect) {
                    location = response.header("Location")
                    null
                } else {
                    when (response.code) {
                        403 -> throw DiagnosticFailure(R.string.diag_rdap_blocked)
                        404 -> throw DiagnosticFailure(R.string.diag_rdap_unknown)
                        429 -> {
                            val delay = response.header("Retry-After")?.takeIf { it.all { c -> c in '0'..'9' } }?.toLongOrNull()
                                ?: response.headers.getDate("Retry-After")?.let {
                                    (it.toInstant().epochSecond - java.time.Instant.now().epochSecond).coerceAtLeast(0)
                                }
                            val label = if (url.host == "rdap.org") R.string.diag_rdap_bootstrap_limited else R.string.diag_rdap_limited
                            throw DiagnosticFailure(label, delay)
                        }
                    }
                    if (!response.isSuccessful) throw DiagnosticFailure(R.string.diag_rdap_response)
                    val body = readBounded(response.body, RDAP_MAX_BYTES) ?: throw DiagnosticFailure(R.string.diag_rdap_response)
                    parseRdap(body) ?: throw DiagnosticFailure(R.string.diag_rdap_response)
                }
            }
        }
        if (result != null) return result
        url = location?.let(url::resolve)?.takeIf {
            hop < 5 && it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() && it.host in rirHosts
        } ?: throw DiagnosticFailure(R.string.diag_rdap_redirect)
    }
    throw DiagnosticFailure(R.string.diag_rdap_redirect)
}
