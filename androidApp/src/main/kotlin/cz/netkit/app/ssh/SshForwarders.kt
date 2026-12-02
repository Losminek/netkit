package cz.netkit.app.ssh

import com.jcraft.jsch.Channel
import com.jcraft.jsch.Proxy
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import cz.netkit.shared.ssh.Socks5
import cz.netkit.shared.ssh.Socks5Parse
import cz.netkit.shared.ssh.Socks5Reply
import cz.netkit.shared.ssh.SshSocksCredentials
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** 127.0.0.1 as a literal: never resolved, never a wildcard or an external interface. */
internal val LOOPBACK_V4: InetAddress = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))

/**
 * `-L` listener on 127.0.0.1:[port] → [host]:[targetPort] through the SSH session. Own accept loop
 * instead of JSch `setPortForwardingL`: JSch disconnects the channel as soon as the local client sends
 * EOF, which drops the reply of a request–response client (revize P2); [startTunnel] half-closes instead.
 * Every client holds one of the session's [slots] (shared by all rules) until its tunnel ends; a client
 * over the limit is closed at once, before any channel or thread exists for it.
 */
internal class LocalForwardServer(
    port: Int,
    private val host: String,
    private val targetPort: Int,
    private val open: (host: String, port: Int) -> Channel,
    private val slots: Semaphore,
    private val connectMillis: Int = 15_000,
) : Closeable {
    private val server = ServerSocket(port, 16, LOOPBACK_V4)
    val address: InetSocketAddress get() = server.localSocketAddress as InetSocketAddress
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val closed = AtomicBoolean(false)

    fun start() {
        Thread({
            while (!closed.get()) {
                val client = try { server.accept() } catch (_: Exception) { break }
                if (!slots.tryAcquire()) { try { client.close() } catch (_: Exception) { }; continue }
                clients += client
                Thread({ handle(client) }, "netkit-forward-client").apply { isDaemon = true }.start()
            }
        }, "netkit-forward-accept").apply { isDaemon = true }.start()
    }

    private fun release(client: Socket) { if (clients.remove(client)) slots.release() }

    private fun handle(client: Socket) {
        var opened: Channel? = null
        var tunneled = false
        try {
            client.tcpNoDelay = true
            val channel = open(host, targetPort)
            opened = channel
            val fromRemote = channel.inputStream; val toRemote = channel.outputStream
            channel.connect(connectMillis)
            if (closed.get()) return
            tunneled = true
            startTunnel("netkit-forward-tunnel", client, channel, toRemote, fromRemote) { release(client) }
        } catch (_: Exception) {
        } finally {
            if (!tunneled) { try { client.close() } catch (_: Exception) { }; opened?.disconnect(); release(client) }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { server.close() } catch (_: Exception) { }
        clients.toList().forEach { try { it.close() } catch (_: Exception) { } }
    }
}

/**
 * ProxyJump transport: the next hop's SSH stream runs inside a direct-tcpip channel of the previous
 * session. The jump server resolves [host], as OpenSSH -J does. No local socket exists for this hop.
 */
internal class JumpProxy(private val via: Session, private val timeoutMillis: Int) : Proxy {
    @Volatile private var channel: Channel? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    override fun connect(factory: SocketFactory?, host: String, port: Int, timeout: Int) {
        val forwarder = via.getStreamForwarder(host, port)
        input = forwarder.inputStream; output = forwarder.outputStream
        channel = forwarder
        forwarder.connect(if (timeout > 0) minOf(timeout, timeoutMillis) else timeoutMillis)
    }
    override fun getInputStream(): InputStream? = input
    override fun getOutputStream(): OutputStream? = output
    override fun getSocket(): Socket? = null
    override fun close() { channel?.disconnect(); channel = null }
}

/**
 * Copies both directions on plain threads (Dispatchers.IO stays free). EOF of one direction only
 * half-closes the other side (SSH channel EOF / TCP shutdownOutput), so a request–response client that
 * shuts down its sending side still receives the reply. An error or both EOFs close everything once.
 */
internal fun startTunnel(name: String, client: Socket, channel: Channel, toRemote: OutputStream, fromRemote: InputStream, onClosed: () -> Unit) {
    val closed = AtomicBoolean(false)
    val finished = java.util.concurrent.atomic.AtomicInteger(0)
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { client.close() } catch (_: Exception) { }
        channel.disconnect()
        onClosed()
    }
    fun pump(input: InputStream, output: OutputStream, halfClose: () -> Unit) = Thread({
        val buffer = ByteArray(16384)
        try {
            while (!closed.get()) {
                val count = input.read(buffer)
                if (count < 0) {
                    halfClose()
                    if (finished.incrementAndGet() == 2) close()
                    return@Thread
                }
                output.write(buffer, 0, count); output.flush()
            }
        } catch (_: Exception) { close() }
    }, name).apply { isDaemon = true }
    // Closing JSch's channel output stream sends SSH_MSG_CHANNEL_EOF without closing the channel.
    val up = pump(client.getInputStream(), toRemote) { try { toRemote.close() } catch (_: Exception) { } }
    val down = pump(fromRemote, client.getOutputStream()) { try { client.shutdownOutput() } catch (_: Exception) { close() } }
    up.start(); down.start()
}

/**
 * `-D`: minimal SOCKS5 server (no authentication, CONNECT only) on 127.0.0.1:[port]. Each accepted
 * request opens a direct-tcpip channel through the SSH session; the SSH server resolves domain names.
 * Bounded: [maxConnections] concurrent clients, handshake within [handshakeMillis], bounded buffers.
 */
internal class Socks5Server(
    port: Int,
    private val open: (host: String, port: Int) -> Channel,
    /** Null only after the user explicitly chose "no authentication" in the profile. */
    private val credentials: SshSocksCredentials?,
    private val maxConnections: Int = 32,
    private val handshakeMillis: Int = 10_000,
    private val connectMillis: Int = 15_000,
) : Closeable {
    private val server = ServerSocket(port, 16, LOOPBACK_V4)
    val address: InetSocketAddress get() = server.localSocketAddress as InetSocketAddress
    private val slots = Semaphore(maxConnections)
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val closed = AtomicBoolean(false)

    fun start() {
        Thread({
            while (!closed.get()) {
                val client = try { server.accept() } catch (_: Exception) { break }
                if (!slots.tryAcquire()) { try { client.close() } catch (_: Exception) { }; continue }
                clients += client
                Thread({ handle(client) }, "netkit-socks-client").apply { isDaemon = true }.start()
            }
        }, "netkit-socks-accept").apply { isDaemon = true }.start()
    }

    private fun release(client: Socket) { if (clients.remove(client)) slots.release() }

    private fun handle(client: Socket) {
        var tunneled = false
        var opened: Channel? = null
        try {
            client.soTimeout = handshakeMillis; client.tcpNoDelay = true
            val input = client.getInputStream(); val output = client.getOutputStream()
            val buffer = ByteArray(Socks5.MAX_GREETING + Socks5.MAX_USERPASS + Socks5.MAX_REQUEST)
            var length = 0
            fun fill(): Boolean {
                if (length == buffer.size) return false
                val count = input.read(buffer, length, buffer.size - length)
                if (count < 0) return false
                length += count; return true
            }
            fun consume(count: Int) { System.arraycopy(buffer, count, buffer, 0, length - count); length -= count }
            val method = if (credentials == null) Socks5.METHOD_NO_AUTH else Socks5.METHOD_USERNAME_PASSWORD
            while (true) {
                when (val greeting = Socks5.parseGreeting(buffer, length, method)) {
                    is Socks5Parse.Done -> {
                        output.write(if (credentials == null) Socks5.NO_AUTH_REPLY else Socks5.USERNAME_PASSWORD_REPLY); output.flush()
                        consume(greeting.consumed); break
                    }
                    is Socks5Parse.Invalid -> {
                        if (greeting.reply == Socks5Reply.NO_ACCEPTABLE_METHOD) { output.write(Socks5.NO_ACCEPTABLE_METHOD_REPLY); output.flush() }
                        return
                    }
                    Socks5Parse.NeedMore -> if (!fill()) return
                }
            }
            if (credentials != null) while (true) {
                when (val login = Socks5.parseUserPass(buffer, length)) {
                    is Socks5Parse.Done -> {
                        consume(login.consumed)
                        val ok = Socks5.constantTimeEquals(login.value.username, credentials.username.encodeToByteArray()) and
                            Socks5.constantTimeEquals(login.value.password, credentials.password.encodeToByteArray())
                        login.value.password.fill(0)
                        output.write(if (ok) Socks5.AUTH_SUCCESS_REPLY else Socks5.AUTH_FAILURE_REPLY); output.flush()
                        if (!ok) return // RFC 1929: failure closes the connection.
                        break
                    }
                    is Socks5Parse.Invalid -> return
                    Socks5Parse.NeedMore -> if (!fill()) return
                }
            }
            val request: cz.netkit.shared.ssh.Socks5Request
            while (true) {
                when (val parsed = Socks5.parseRequest(buffer, length)) {
                    is Socks5Parse.Done -> { request = parsed.value; consume(parsed.consumed); break }
                    is Socks5Parse.Invalid -> {
                        if (parsed.reply.code >= 0) { output.write(Socks5.reply(parsed.reply)); output.flush() }
                        return
                    }
                    Socks5Parse.NeedMore -> if (!fill()) return
                }
            }
            val channel: Channel; val fromRemote: InputStream; val toRemote: OutputStream
            try {
                // Streams must exist before connect, otherwise early server data is lost (JSch stream forwarder contract).
                channel = open(request.host, request.port)
                opened = channel
                fromRemote = channel.inputStream; toRemote = channel.outputStream
                channel.connect(connectMillis)
            } catch (_: Exception) {
                // The SSH server refused or could not reach the target; its message is never forwarded.
                output.write(Socks5.reply(Socks5Reply.CONNECTION_REFUSED)); output.flush(); return
            }
            output.write(Socks5.reply(Socks5Reply.SUCCEEDED)); output.flush()
            if (length > 0) { toRemote.write(buffer, 0, length); toRemote.flush() } // Optimistic data.
            client.soTimeout = 0
            tunneled = true
            startTunnel("netkit-socks-tunnel", client, channel, toRemote, fromRemote) { release(client) }
        } catch (_: Exception) {
        } finally {
            // Any failure before the hand-over (including writing the success reply) must not leak the channel.
            if (!tunneled) { try { client.close() } catch (_: Exception) { }; opened?.disconnect(); release(client) }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { server.close() } catch (_: Exception) { }
        clients.toList().forEach { try { it.close() } catch (_: Exception) { } }
    }
}
