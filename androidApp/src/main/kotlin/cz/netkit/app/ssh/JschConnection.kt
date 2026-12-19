package cz.netkit.app.ssh

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import cz.netkit.shared.ssh.SshPromptPolicy
import cz.netkit.shared.ssh.SshAlgorithmMismatch
import cz.netkit.shared.ssh.SshFailure
import cz.netkit.shared.ssh.TerminalPasteWrite
import cz.netkit.shared.ssh.TerminalWritePump
import cz.netkit.shared.ssh.HostKeyDecision
import cz.netkit.shared.ssh.SecretStore
import cz.netkit.shared.ssh.SshAuthentication
import cz.netkit.shared.ssh.SshProfile
import cz.netkit.shared.ssh.SSH_MAX_JUMP_HOPS
import cz.netkit.shared.ssh.SshForwardKind
import cz.netkit.shared.ssh.SshForwardState
import cz.netkit.shared.ssh.SshForwardStatus
import cz.netkit.shared.ssh.SshSocksCredentials
import cz.netkit.shared.ssh.TrustedHostKey
import cz.netkit.shared.ssh.hostKeyDecision
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout

interface SshInteraction {
    suspend fun confirmHost(offered: TrustedHostKey, previous: TrustedHostKey?): Boolean
    suspend fun authenticate(name: String, instruction: String, prompts: List<String>, echo: List<Boolean>): List<String>?
    /** Per-hop identity for ProxyJump chains; the default keeps single-hop implementations unchanged. */
    suspend fun authenticateHop(hop: SshProfile, name: String, instruction: String, prompts: List<String>, echo: List<Boolean>): List<String>? =
        authenticate(name, instruction, prompts, echo)
}

/**
 * One JSch instance per hop; no shared identities, auth responses, logger, or permissive verifier.
 * [jumps] are ProxyJump hops in connection order; each is verified (known host key) and authenticated
 * with its own profile before the next hop's SSH stream is opened through it. Forwards of [profile]
 * start after the final hop is authenticated and listen on 127.0.0.1 only.
 */
class JschConnection(
    private val profile: SshProfile,
    private val store: SshStore,
    private val secrets: SecretStore,
    private val interaction: SshInteraction,
    private val scope: CoroutineScope,
    private val onText: (String) -> Unit,
    private val onConnected: () -> Unit,
    private val onEnd: (Boolean) -> Unit,
    private val onFailure: (SshFailure) -> Unit = {},
    private val jumps: List<SshProfile> = emptyList(),
    private val onForwards: (List<SshForwardStatus>) -> Unit = {},
    /** Vlna 6 F5: sanitized detail of a failed algorithm negotiation, delivered before [onFailure]. */
    private val onAlgorithmMismatch: (SshAlgorithmMismatch, SshProfile) -> Unit = { _, _ -> },
    private val resolveHost: suspend (String) -> List<java.net.InetAddress> = ::resolveSshHost,
) : TerminalConnection {
    private val closed = AtomicBoolean(false)
    private val outcome = SshConnectionOutcome(onFailure)
    private val socket = AtomicReference<Socket?>()
    private val sessions = CopyOnWriteArrayList<Session>()
    private val channel = AtomicReference<ChannelShell?>()
    /** Authenticated session of [profile] (last hop); SFTP channels open on it (zadání 42). */
    private val target = AtomicReference<Session?>()
    private val sftpChannels = CopyOnWriteArrayList<ChannelSftp>()
    private val socks = AtomicReference<Socks5Server?>()
    /** `-L` listeners; at most 32 forwarded clients per session at a time (each is a channel + 2 threads). */
    private val localForwards = CopyOnWriteArrayList<LocalForwardServer>()
    private val localForwardSlots = java.util.concurrent.Semaphore(32)
    private val input = TerminalWritePump(scope)
    private var job: Job? = null
    private var writer: Job? = null
    @Volatile private var columns = 80
    @Volatile private var rows = 24

    /** Every address a forward of this connection listens on (all loopback by construction). */
    val listeningAddresses: List<InetSocketAddress> get() = localForwards.map { it.address } + listOfNotNull(socks.get()?.address)

    override fun start() {
        check(job == null)
        job = scope.launch(Dispatchers.IO) {
            val instances = mutableListOf<JSch>()
            try {
                require(profile.valid() && jumps.size <= SSH_MAX_JUMP_HOPS && jumps.all { it.valid() } &&
                    (jumps + profile).map { it.id }.distinct().size == jumps.size + 1)
                SshCrypto.configure()
                var via: Session? = null
                for (hop in jumps + profile) {
                    if (closed.get()) throw CancellationException()
                    val jsch = JSch(); instances += jsch
                    via = try { connectHop(jsch, hop, via) }
                    catch (e: Exception) {
                        if (!closed.get()) sshAlgorithmMismatchOf(e)?.let { onAlgorithmMismatch(it, hop) }
                        throw e
                    }
                }
                val transport = requireNotNull(via)
                if (closed.get()) throw CancellationException()
                target.set(transport)
                startForwards(transport)
                if (profile.tunnelOnly) {
                    if (closed.get()) throw CancellationException()
                    onConnected()
                    while (!closed.get() && transport.isConnected) delay(200)
                    return@launch
                }
                val shell = transport.openChannel("shell") as ChannelShell; channel.set(shell)
                shell.setPtyType("xterm-256color", columns, rows, 0, 0)
                val reader = shell.inputStream.bufferedReader(Charsets.UTF_8)
                val output = shell.outputStream
                withTimeout(20000) { runInterruptible { shell.connect(15000) } }
                if (closed.get()) throw CancellationException()
                onConnected()
                writer = scope.launch(Dispatchers.IO) {
                    consumeSshWrites(input,
                        text = { text -> runInterruptible { output.write(text.toByteArray(Charsets.UTF_8)); output.flush() } },
                        resize = { width, height -> runInterruptible { shell.setPtySize(width, height, 0, 0) } },
                        onWriteFailure = { if (!closed.get()) outcome.record(SshFailure.CONNECTION); close() },
                    )
                }
                if (profile.startupCommand.isNotBlank()) send(profile.startupCommand + "\r")
                val buffer = CharArray(8192)
                while (!closed.get()) {
                    val count = runInterruptible { reader.read(buffer) }
                    if (count < 0) break
                    onText(buffer.concatToString(0, count))
                }
            } catch (e: TimeoutCancellationException) { if (!closed.get()) recordFailure(e) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (!closed.get()) recordFailure(e) }
            finally {
                closeTransport(); instances.forEach { it.removeAllIdentity() }; onEnd(outcome.failed)
            }
        }
    }

    private fun recordFailure(error: Exception) {
        val failure = classifySshFailure(error)
        outcome.record(failure)
    }

    /** Opens, verifies and authenticates one hop. The first hop uses a socket; later hops tunnel through [via]. */
    private suspend fun connectHop(jsch: JSch, hop: SshProfile, via: Session?): Session {
        var passwordBytes: ByteArray? = null; var privateKey: ByteArray? = null
        try {
            jsch.hostKeyRepository = verifier(hop)
            if (hop.authentication == SshAuthentication.KEY) {
                privateKey = secrets.get(requireNotNull(hop.keyRef)); require(privateKey != null)
                jsch.addIdentity("NetKit", privateKey, null, null)
            } else if (hop.authentication == SshAuthentication.PASSWORD) {
                passwordBytes = hop.secretRef?.let { secrets.get(it) }
            }
            val transport = jsch.getSession(hop.username, hop.host, hop.port)
            sessions += transport
            if (closed.get()) throw CancellationException()
            transport.setConfig("StrictHostKeyChecking", "yes")
            val savedAlgorithm = store.read().hostKeys.find { it.endpoint == hop.endpoint }?.algorithm
            for ((key, value) in hopAlgorithmConfig(hop, savedAlgorithm)) transport.setConfig(key, value)
            transport.setConfig("PreferredAuthentications", when (hop.authentication) {
                SshAuthentication.KEY -> "publickey"
                SshAuthentication.PASSWORD -> "password"
                SshAuthentication.INTERACTIVE -> "keyboard-interactive"
            })
            transport.setConfig("MaxAuthTries", "3")
            transport.setConfig("FingerprintHash", "sha256")
            transport.setConfig("enable_strict_kex", "yes")
            transport.setConfig("prefer_known_host_key_types", "no")
            transport.setServerAliveInterval(hop.keepaliveSeconds * 1000)
            transport.setServerAliveCountMax(3)
            transport.userInfo = authentication(hop)
            passwordBytes?.let { transport.setPassword(it) }
            if (via == null) {
                val addresses = resolveHost(hop.host)
                transport.setSocketFactory(object : SocketFactory {
                    override fun createSocket(host: String, port: Int): Socket {
                        val deadline = System.nanoTime() + 15_000_000_000L
                        var failure: Exception = java.io.IOException("Connection failed")
                        for (address in addresses) {
                            val remaining = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
                            if (remaining <= 0 || closed.get()) break
                            val value = Socket(); socket.set(value)
                            if (closed.get()) { value.close(); throw java.io.IOException("Closed") }
                            try {
                                value.connect(InetSocketAddress(address, port), minOf(5000, remaining))
                                if (closed.get()) { value.close(); throw java.io.IOException("Closed") }
                                return value
                            } catch (e: Exception) { value.close(); failure = e }
                        }
                        throw failure
                    }
                    override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
                    override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
                })
            } else {
                // The jump server resolves and connects; this hop still gets its own host key check and login.
                transport.setProxy(JumpProxy(via, 15000))
            }
            // Each network stage and UI challenge is bounded; cancellation also closes the raw socket.
            withTimeout(SshPromptPolicy.HANDSHAKE_TIMEOUT_MILLIS) { runInterruptible { transport.connect(20000) } }
            if (closed.get()) throw CancellationException()
            return transport
        } finally { passwordBytes?.fill(0); privateKey?.fill(0) }
    }

    /** -L and -D of the target profile; a busy port marks that rule only, the shell still opens. */
    private fun startForwards(transport: Session) {
        if (profile.localForwards.isEmpty() && profile.dynamicForwardPort == null) return
        val statuses = mutableListOf<SshForwardStatus>()
        for (rule in profile.localForwards) {
            val state = try {
                val server = LocalForwardServer(rule.localPort, rule.host, rule.port,
                    open = { host, port -> transport.getStreamForwarder(host, port) }, slots = localForwardSlots)
                localForwards += server
                if (closed.get()) server.close() else server.start()
                SshForwardState.ACTIVE
            } catch (e: Exception) { forwardFailure(e) }
            statuses += SshForwardStatus(SshForwardKind.LOCAL, rule.localPort, rule.target, state)
        }
        profile.dynamicForwardPort?.let { port ->
            // Default: RFC 1929 login with a fresh random secret for this session only (never stored), so
            // another app on the phone cannot use the tunnel without it. No-auth only by explicit profile choice.
            val credentials = if (profile.dynamicForwardNoAuth) null else java.security.SecureRandom().let { random ->
                SshSocksCredentials.generate { bound -> random.nextInt(bound) }
            }
            val state = try {
                val server = Socks5Server(port, open = { host, target -> transport.getStreamForwarder(host, target) }, credentials = credentials)
                socks.set(server)
                if (closed.get()) server.close() else server.start()
                SshForwardState.ACTIVE
            } catch (e: Exception) { forwardFailure(e) }
            statuses += SshForwardStatus(SshForwardKind.DYNAMIC, port, null, state, credentials.takeIf { state == SshForwardState.ACTIVE })
        }
        onForwards(statuses.toList())
    }
    private fun forwardFailure(error: Exception): SshForwardState =
        if (generateSequence<Throwable>(error) { it.cause }.take(6).any { it is java.net.BindException }) SshForwardState.PORT_IN_USE
        else SshForwardState.FAILED

    /**
     * Opens an SFTP channel on the already authenticated target session (same host key check and login
     * as the shell, no new connection). Blocking; call off the main thread. The caller disconnects it;
     * closing the connection disconnects it too.
     */
    fun openSftp(): ChannelSftp {
        val transport = target.get()
        check(transport != null && transport.isConnected && !closed.get()) { "Session not connected" }
        val sftp = transport.openChannel("sftp") as ChannelSftp
        sftpChannels.removeAll { it.isClosed } // closed by the server or a peer without releaseSftp
        sftpChannels += sftp
        try { sftp.connect(15000) } catch (e: Exception) { releaseSftp(sftp); throw e }
        if (closed.get()) { releaseSftp(sftp); throw java.io.IOException("Closed") }
        return sftp
    }

    /** Closes [channel] and forgets it, so a long session (kept by the service) does not collect closed channels. */
    fun releaseSftp(channel: ChannelSftp) { sftpChannels -= channel; channel.disconnect() }

    /** Registered SFTP channels (tests: closed ones must not accumulate). */
    internal val sftpChannelCount: Int get() = sftpChannels.size

    override fun send(text: String): Boolean = !profile.tunnelOnly && text.length <= 16384 && !closed.get() && input.send(text)
    override suspend fun paste(write: TerminalPasteWrite): Boolean = !profile.tunnelOnly && !closed.get() && input.paste(write)
    override fun resize(columns: Int, rows: Int) {
        if (profile.tunnelOnly) return
        this.columns = columns.coerceIn(10, 240); this.rows = rows.coerceIn(2, 100)
        input.resize(this.columns, this.rows)
    }
    override fun close() { closeTransport(); job?.cancel() }
    private fun closeTransport() {
        closed.set(true); input.close(); writer?.cancel()
        socks.get()?.close(); localForwards.forEach { it.close() }
        try { socket.getAndSet(null)?.close() } catch (_: Exception) { }
        channel.getAndSet(null)?.disconnect()
        sftpChannels.forEach { it.disconnect() }; sftpChannels.clear(); target.set(null)
        // Innermost first: the target session (and its -L listeners), then each jump host.
        sessions.reversed().forEach { it.disconnect() }; sessions.clear()
    }
    private fun verifier(hop: SshProfile) = object : HostKeyRepository {
        override fun check(host: String, key: ByteArray): Int = runBlocking {
            if (closed.get()) return@runBlocking HostKeyRepository.CHANGED
            val algorithm = HostKey(hop.endpoint, key).type
            val offered = TrustedHostKey(hop.endpoint, algorithm, Base64.getEncoder().encodeToString(key), SshCrypto.fingerprint(key))
            val previous = store.read().hostKeys.find { it.endpoint == hop.endpoint }
            when (hostKeyDecision(previous, offered)) {
                HostKeyDecision.TRUSTED -> HostKeyRepository.OK
                HostKeyDecision.CHANGED -> {
                    outcome.record(SshFailure.HOST_KEY_CHANGED)
                    store.recordRejected(offered)
                    SshPromptPolicy.await { interaction.confirmHost(offered, previous) }
                    HostKeyRepository.CHANGED // Never accept changed keys in an auth dialog.
                }
                HostKeyDecision.UNKNOWN -> {
                    if (SshPromptPolicy.await { interaction.confirmHost(offered, null) } && !closed.get()) {
                        store.trustNew(offered); HostKeyRepository.OK
                    } else {
                        if (!closed.get()) outcome.record(SshFailure.HOST_KEY_REJECTED)
                        store.recordRejected(offered); HostKeyRepository.NOT_INCLUDED
                    }
                }
            }
        }
        override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
        override fun remove(host: String?, type: String?) = Unit
        override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
        override fun getKnownHostsRepositoryID() = "NetKit verified hosts"
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
    }
    private fun authentication(hop: SshProfile) = object : UserInfo, UIKeyboardInteractive {
        private var answer: String? = null
        override fun getPassphrase(): String? = null
        override fun getPassword(): String? = answer.also { answer = null }
        override fun promptPassphrase(message: String?) = false
        override fun promptPassword(message: String?): Boolean {
            if (closed.get()) return false
            answer = runBlocking { SshPromptPolicy.await { interaction.authenticateHop(hop, hop.name, "", listOf("Password"), listOf(false))?.singleOrNull() } }
            return answer != null
        }
        override fun promptYesNo(message: String?) = false
        override fun showMessage(message: String?) = Unit // Never echo potentially sensitive server messages to logs.
        override fun promptKeyboardInteractive(destination: String?, name: String?, instruction: String?, prompt: Array<out String>?, echo: BooleanArray?): Array<String>? {
            if (closed.get() || prompt == null || prompt.size > 8) return null
            return runBlocking { SshPromptPolicy.await {
                interaction.authenticateHop(hop, name.orEmpty().take(200), instruction.orEmpty().take(1000), prompt.map { it.take(200) }, prompt.indices.map { echo?.getOrNull(it) == true })?.toTypedArray()
            } }
        }
    }
}
