package cz.netkit.app.lan

import android.net.Network
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import cz.netkit.shared.lan.ICMPV6_ECHO_REQUEST
import cz.netkit.shared.lan.PingReply
import cz.netkit.shared.lan.matchesIcmpv6EchoReply
import java.io.FileDescriptor
import java.io.IOException
import java.net.Inet6Address
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val echo6Random = SecureRandom()

internal fun echo6Request(payload: Int): ByteArray {
    require(payload in 0..1452)
    return ByteArray(8 + payload).also {
        echo6Random.nextBytes(it)
        it[0] = ICMPV6_ECHO_REQUEST.toByte()
        it[1] = 0
        it[2] = 0
        it[3] = 0
    }
}

/**
 * Unprivileged ICMPv6 echo (zadání 39 §2.3): an `IPPROTO_ICMPV6` datagram ("ping") socket, the
 * IPv6 twin of [WifiIcmp]. Android exposes the constant since API 21 (OsConstants); the kernel
 * sets identifier and checksum and filters by the connected peer. Bound to [network] before
 * connect; a link-local target carries its scope in [address]. No DF/MTU options: IPv6 routers
 * never fragment, and the payload is capped at 1452 B (1500 − 40 − 8).
 */
internal object WifiIcmp6 {
    private val socketErrors = IcmpErrnos(OsConstants.EMSGSIZE,
        setOf(OsConstants.ECONNREFUSED, OsConstants.EHOSTUNREACH, OsConstants.ENETUNREACH))

    private fun failed(error: ErrnoException): PingReply = when (socketErrors.classify(error.errno, df = false)) {
        IcmpError.TOO_LARGE, IcmpError.NO_REPLY -> PingReply(null)
        IcmpError.UNAVAILABLE -> throw IcmpUnavailableException(error)
    }

    private fun socket(): FileDescriptor = Os.socket(OsConstants.AF_INET6,
        OsConstants.SOCK_DGRAM or OsConstants.SOCK_NONBLOCK or OsConstants.SOCK_CLOEXEC, OsConstants.IPPROTO_ICMPV6)

    suspend fun echo(network: Network, address: Inet6Address, timeoutMs: Int, payload: Int = 16): PingReply = withContext(Dispatchers.IO) {
        require(timeoutMs in 100..5000)
        currentCoroutineContext().ensureActive()
        val fd = try { socket() } catch (error: ErrnoException) { throw IcmpUnavailableException(error) }
        try {
            try {
                network.bindSocket(fd)
                Os.connect(fd, address, 0)
            } catch (error: Exception) { throw IcmpUnavailableException(error) }
            val request = echo6Request(payload)
            val start = System.nanoTime()
            val deadline = start + timeoutMs * 1_000_000L
            try { Os.write(fd, request, 0, request.size) } catch (error: ErrnoException) { return@withContext failed(error) }
            val reply = ByteArray(request.size + 1)
            val pollFd = StructPollfd().apply { this.fd = fd; events = OsConstants.POLLIN.toShort() }
            val pollFds = arrayOf(pollFd)
            while (true) {
                currentCoroutineContext().ensureActive()
                val remainingNanos = deadline - System.nanoTime()
                if (remainingNanos <= 0) break
                val waitMs = ((remainingNanos + 999_999L) / 1_000_000L).coerceAtMost(10).toInt()
                try {
                    pollFd.revents = 0
                    if (Os.poll(pollFds, waitMs) == 0) continue
                    currentCoroutineContext().ensureActive()
                    val events = pollFd.revents.toInt()
                    if (events and OsConstants.POLLNVAL != 0) throw IcmpUnavailableException(IOException("ICMP6_SOCKET_INVALID"))
                    if (events and (OsConstants.POLLIN or OsConstants.POLLERR) == 0) {
                        if (events and OsConstants.POLLHUP != 0) return@withContext PingReply(null)
                        continue
                    }
                    val count = Os.read(fd, reply, 0, reply.size)
                    val receivedAt = System.nanoTime()
                    if (receivedAt <= deadline && matchesIcmpv6EchoReply(request, reply, count, allowEmptyPayload = payload == 0)) {
                        return@withContext PingReply((receivedAt - start) / 1_000_000.0)
                    }
                } catch (error: ErrnoException) {
                    if (error.errno != OsConstants.EAGAIN && error.errno != OsConstants.EINTR) return@withContext failed(error)
                }
            }
            PingReply(null)
        } finally { try { Os.close(fd) } catch (_: ErrnoException) { /* Already invalid. */ } }
    }
}
