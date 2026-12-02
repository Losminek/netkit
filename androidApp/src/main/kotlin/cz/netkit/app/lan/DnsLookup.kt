package cz.netkit.app.lan

import android.net.DnsResolver
import cz.netkit.app.R
import java.io.IOException
import java.net.InetAddress

internal class DnsFailure(val resource: Int, val rcode: Int? = null, cause: Throwable? = null) : IOException(cause)

/** The resolver can fail without receiving a DNS response. Only onAnswer carries a wire RCODE. */
internal class LookupCallback(private val complete: (Result<List<InetAddress>>) -> Unit) : DnsResolver.Callback<List<InetAddress>> {
    override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
        val error = when {
            rcode == 3 -> DnsFailure(R.string.lan_dns_nxdomain)
            rcode != 0 -> DnsFailure(R.string.lan_dns_rcode, rcode)
            answer.isEmpty() -> DnsFailure(R.string.lan_dns_no_record)
            else -> null
        }
        complete(if (error == null) Result.success(answer) else Result.failure(error))
    }
    override fun onError(error: DnsResolver.DnsException) {
        complete(Result.failure(DnsFailure(R.string.lan_dns_resolver, cause = error)))
    }
}
