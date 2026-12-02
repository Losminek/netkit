package cz.netkit.app.lan

import android.net.Network
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import cz.netkit.shared.lan.PingReply
import cz.netkit.shared.lan.ipv4Number
import cz.netkit.shared.lan.matchesIcmpEchoReply
import java.io.FileDescriptor
import java.io.IOException
import java.net.InetAddress
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class IcmpUnavailableException(cause: Throwable) : IOException("ICMP_UNAVAILABLE", cause)

internal class DfTooLargeException : IOException("EMSGSIZE")

// Linux UAPI include/uapi/linux/in.h (https://github.com/torvalds/linux/blob/master/include/uapi/linux/in.h).
private const val IP_MTU_DISCOVER = 10
private const val IP_PMTUDISC_DONT = 0
private const val IP_PMTUDISC_DO = 2
private const val DEFAULT_ECHO_PAYLOAD = 16

internal fun configureDf(df: Boolean, payload: Int, setOption: (Int, Int) -> Unit) {
    if (df) {
        setOption(IP_MTU_DISCOVER, IP_PMTUDISC_DO)
    } else if (payload > DEFAULT_ECHO_PAYLOAD) {
        // Prefer fragmentation for larger pings, but keep the socket default if the option is unavailable.
        try {
            setOption(IP_MTU_DISCOVER, IP_PMTUDISC_DONT)
        } catch (_: ErrnoException) {
        } catch (_: SecurityException) {
        }
    }
}

internal enum class IcmpError { TOO_LARGE, NO_REPLY, UNAVAILABLE }

/** Terminal I/O errors, after read-side readiness and transient errors have been handled. */
internal class IcmpErrnos(private val messageTooLarge: Int, private val unreachable: Set<Int>) {
    fun classify(errno: Int, df: Boolean): IcmpError = when (errno) {
        messageTooLarge -> if (df) IcmpError.TOO_LARGE else IcmpError.NO_REPLY
        in unreachable -> IcmpError.NO_REPLY
        else -> IcmpError.UNAVAILABLE
    }
}

private val echoRandom = SecureRandom()
internal fun echoRequest(payload: Int): ByteArray {
    require(payload in 0..1472)
    return ByteArray(8 + payload).also {
        echoRandom.nextBytes(it)
        it[0] = 8
        it[1] = 0
        it[2] = 0
        it[3] = 0
    }
}

/** Unprivileged IPv4 echo socket, explicitly bound before connect. Never falls back to another network. */
internal object WifiIcmp {
    private val socketErrors = IcmpErrnos(OsConstants.EMSGSIZE,
        setOf(OsConstants.ECONNREFUSED, OsConstants.EHOSTUNREACH, OsConstants.ENETUNREACH))

    private fun failedEcho(error: ErrnoException, df: Boolean): PingReply = when (socketErrors.classify(error.errno, df)) {
        IcmpError.TOO_LARGE -> throw DfTooLargeException()
        IcmpError.NO_REPLY -> PingReply(null)
        IcmpError.UNAVAILABLE -> throw IcmpUnavailableException(error)
    }

    private fun socket(): FileDescriptor = Os.socket(OsConstants.AF_INET,
        OsConstants.SOCK_DGRAM or OsConstants.SOCK_NONBLOCK or OsConstants.SOCK_CLOEXEC, OsConstants.IPPROTO_ICMP)

    private fun configureDf(fd: FileDescriptor, df: Boolean, payload: Int = DEFAULT_ECHO_PAYLOAD) = configureDf(df, payload) { option, value ->
        Os.setsockoptInt(fd, OsConstants.IPPROTO_IP, option, value)
    }

    /** Test the real socket option without transmitting any packets. */
    fun supportsDf(): Boolean = try {
        val fd = socket()
        try { configureDf(fd, true); true } finally { Os.close(fd) }
    } catch (_: ErrnoException) { false } catch (_: SecurityException) { false }

    suspend fun echo(network: Network, address: String, timeoutMs: Int, payload: Int = DEFAULT_ECHO_PAYLOAD, df: Boolean = false): PingReply = withContext(Dispatchers.IO) {
        require(ipv4Number(address) != null && timeoutMs in 100..5000)
        currentCoroutineContext().ensureActive()
        val fd = try { socket() }
            catch (error: ErrnoException) { throw IcmpUnavailableException(error) }
        try {
            try {
                configureDf(fd, df, payload)
                network.bindSocket(fd)
                Os.connect(fd, InetAddress.getByAddress(address.split('.').map { it.toInt().toByte() }.toByteArray()), 0)
            } catch (error: Exception) { throw IcmpUnavailableException(error) }
            val request = echoRequest(payload)
            // Kernel ping sockets set the identifier and checksum; sequence + nonce identify our reply.
            val start = System.nanoTime()
            val deadline = start + timeoutMs * 1_000_000L
            try { Os.write(fd, request, 0, request.size) }
            catch (error: ErrnoException) {
                return@withContext failedEcho(error, df)
            }
            // One spare byte distinguishes an oversized datagram from an exact echo.
            val reply = ByteArray(request.size + 1)
            val pollFd = StructPollfd()
            pollFd.fd = fd
            pollFd.events = OsConstants.POLLIN.toShort()
            val pollFds = arrayOf(pollFd)
            while (true) {
                currentCoroutineContext().ensureActive()
                val remainingNanos = deadline - System.nanoTime()
                if (remainingNanos <= 0) break
                // poll wakes immediately on readiness; 10 ms bounds cancellation latency,
                // it does not impose a minimum delay on a successful echo reply.
                val waitMs = ((remainingNanos + 999_999L) / 1_000_000L).coerceAtMost(10).toInt()
                try {
                    pollFd.revents = 0
                    val ready = Os.poll(pollFds, waitMs)
                    currentCoroutineContext().ensureActive()
                    if (ready == 0) continue
                    val events = pollFd.revents.toInt()
                    if (events and OsConstants.POLLNVAL != 0) {
                        throw IcmpUnavailableException(IOException("ICMP_SOCKET_INVALID"))
                    }
                    if (events and (OsConstants.POLLIN or OsConstants.POLLERR) == 0) {
                        if (events and OsConstants.POLLHUP != 0) return@withContext PingReply(null)
                        continue
                    }
                    val count = Os.read(fd, reply, 0, reply.size)
                    val receivedAt = System.nanoTime()
                    if (receivedAt <= deadline && matchesIcmpEchoReply(request, reply, count, allowEmptyPayload = payload == 0)) {
                        return@withContext PingReply((receivedAt - start) / 1_000_000.0)
                    }
                } catch (error: ErrnoException) {
                    if (error.errno != OsConstants.EAGAIN && error.errno != OsConstants.EINTR) {
                        return@withContext failedEcho(error, df)
                    }
                }
            }
            PingReply(null)
        } finally { try { Os.close(fd) } catch (_: ErrnoException) { /* Already invalid. */ } }
    }
}
