package cz.netkit.app.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.MainActivity
import cz.netkit.app.ssh.AndroidSecretStore
import cz.netkit.app.ssh.JschConnection
import cz.netkit.app.ssh.SshInteraction
import cz.netkit.app.ssh.SshLogStop
import cz.netkit.app.ssh.SshStore
import cz.netkit.app.ssh.SshViewModel
import cz.netkit.shared.ssh.*
import java.io.File
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

private fun InputStream.readExactly(count: Int): ByteArray {
    val bytes = ByteArray(count); var read = 0
    while (read < count) { val n = read(bytes, read, count - read); check(n >= 0) { "EOF" }; read += n }
    return bytes
}

private fun echoThrough(socket: Socket, payload: String) {
    socket.soTimeout = 8000
    socket.getOutputStream().apply { write(payload.encodeToByteArray()); flush() }
    check(socket.getInputStream().readExactly(payload.length).decodeToString() == payload)
}

/** RFC 1929 login, then SOCKS5 CONNECT by hand; returns the reply code and leaves the socket open on success. */
private fun socksConnect(socket: Socket, request: ByteArray, login: SshSocksCredentials): Int {
    socket.soTimeout = 15000
    val output = socket.getOutputStream(); val input = socket.getInputStream()
    output.write(byteArrayOf(5, 1, 2)); output.flush()
    check(input.readExactly(2).contentEquals(byteArrayOf(5, 2)))
    val user = login.username.encodeToByteArray(); val secretBytes = login.password.encodeToByteArray()
    output.write(byteArrayOf(1, user.size.toByte()) + user + byteArrayOf(secretBytes.size.toByte()) + secretBytes); output.flush()
    check(input.readExactly(2).contentEquals(byteArrayOf(1, 0)))
    output.write(request); output.flush()
    val reply = input.readExactly(10)
    check(reply[0].toInt() == 5)
    return reply[1].toInt()
}

private fun port(value: Int) = byteArrayOf((value shr 8).toByte(), value.toByte())

/**
 * AC-003/004/005 against the loopback fixture: -L and -D carry data to the fixture echo through the SSH
 * session, listeners are loopback-only, and ProxyJump verifies each hop's key before reaching the second server.
 */
suspend fun sshForwardEvidence(app: M1TestApplication, config: JsonObject, runId: String, marker: (String) -> Unit) = withContext(Dispatchers.IO) {
    val server = config.getValue("server").jsonObject
    val username = server.getValue("username").jsonPrimitive.content
    val credential = config.getValue("client").jsonObject.getValue("password").jsonPrimitive.content
    val echoPort = server.getValue("tcpEchoPort").jsonPrimitive.int
    val jumpTargetPort = server.getValue("jumpTargetSshPort").jsonPrimitive.int
    check(echoPort == 18084 && jumpTargetPort == 22223)
    val namespace = "test-fwd-$runId"
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val secrets = AndroidSecretStore(app, namespace)
    val directory = File(app.filesDir, "ssh-forward").apply { check(isDirectory || mkdirs()) }
    val connections = mutableListOf<JschConnection>()
    val occupied = ServerSocket(28085, 1, LOOPBACK)
    try {
        val bytes = credential.encodeToByteArray()
        try { secrets.put("pw", bytes) } finally { bytes.fill(0) }
        class Run(val store: SshStore) {
            lateinit var connection: JschConnection
            val output = MutableStateFlow("")
            val connected = CompletableDeferred<Unit>()
            val ended = CompletableDeferred<Boolean>()
            val failure = CompletableDeferred<SshFailure>()
            val forwards = CompletableDeferred<List<SshForwardStatus>>()
            val offered = CopyOnWriteArrayList<Pair<TrustedHostKey, TrustedHostKey?>>()
            val hopsAuthenticated = CopyOnWriteArrayList<String>()
        }
        suspend fun open(name: String, profile: SshProfile, jumps: List<SshProfile> = emptyList(), known: List<TrustedHostKey> = emptyList()): Run {
            val store = SshStore(app, scope, File(directory, "$name.json"))
            known.forEach { store.trustNew(it) }
            val run = Run(store)
            run.connection = JschConnection(profile, store, secrets, object : SshInteraction {
                override suspend fun confirmHost(offered: TrustedHostKey, previous: TrustedHostKey?): Boolean {
                    run.offered += offered to previous; return true
                }
                override suspend fun authenticate(name: String, instruction: String, prompts: List<String>, echo: List<Boolean>): List<String>? = null
                override suspend fun authenticateHop(hop: SshProfile, name: String, instruction: String, prompts: List<String>, echo: List<Boolean>): List<String>? {
                    run.hopsAuthenticated += hop.id; return null // Stored passwords must suffice; a prompt here is a failure.
                }
            }, scope, onText = { text -> run.output.update { (it + text).takeLast(65536) } },
                onConnected = { run.connected.complete(Unit) }, onEnd = { run.ended.complete(it) },
                onFailure = { run.failure.complete(it) }, jumps = jumps, onForwards = { run.forwards.complete(it) })
            connections += run.connection
            run.connection.start()
            return run
        }

        // --- -L and -D ------------------------------------------------------------------------
        val profile = SshProfile("fwd", "Forward fixture", "10.0.2.2", 22222, username, secretRef = "pw",
            localForwards = listOf(SshLocalForward(28084, "127.0.0.1", echoPort), SshLocalForward(28085, "127.0.0.1", echoPort)),
            dynamicForwardPort = 21080)
        check(profile.valid())
        val forward = open("forward", profile)
        withTimeout(15000) { forward.connected.await() }
        val statuses = withTimeout(5000) { forward.forwards.await() }
        val login = checkNotNull(statuses.single { it.kind == SshForwardKind.DYNAMIC }.credentials) { "SOCKS login must be on by default" }
        check(login.password.length == 20)
        check(statuses.map { it.kind to it.localPort to it.state } == listOf(
            SshForwardKind.LOCAL to 28084 to SshForwardState.ACTIVE,
            SshForwardKind.LOCAL to 28085 to SshForwardState.PORT_IN_USE,
            SshForwardKind.DYNAMIC to 21080 to SshForwardState.ACTIVE)) { "statuses $statuses" }
        marker("SSH_FWD:FORWARDS_STATUS:PASS")
        marker("SSH_FWD:PORT_IN_USE_REPORTED:PASS")
        val listening = forward.connection.listeningAddresses
        check(listening.map { it.port }.sorted() == listOf(21080, 28084) && listening.all { it.address.isLoopbackAddress }) { "listening $listening" }
        val external = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
        check(external.isNotEmpty()) { "emulator has no external IPv4 to probe" }
        for (address in external) for (localPort in listOf(28084, 21080)) {
            var refused = false
            try { Socket().use { it.connect(InetSocketAddress(address, localPort), 1500) } } catch (_: java.io.IOException) { refused = true }
            check(refused) { "forward reachable on ${address.hostAddress}:$localPort" }
        }
        marker("SSH_FWD:LISTEN_LOOPBACK_ONLY:PASS")
        Socket().use { socket -> socket.connect(InetSocketAddress(LOOPBACK, 28084), 3000); echoThrough(socket, "netkit-local-forward") }
        marker("SSH_FWD:LOCAL_ECHO:PASS")
        Socket().use { socket ->
            // Request then EOF of the sending side: the reply must still arrive (revize P2 half-close).
            socket.connect(InetSocketAddress(LOOPBACK, 28084), 3000); socket.soTimeout = 8000
            socket.getOutputStream().apply { write("netkit-half-close".encodeToByteArray()); flush() }
            socket.shutdownOutput()
            check(socket.getInputStream().readBytes().decodeToString() == "netkit-half-close")
        }
        marker("SSH_FWD:HALF_CLOSE_REPLY:PASS")
        Socket().use { socket ->
            socket.connect(InetSocketAddress(LOOPBACK, 21080), 3000); socket.soTimeout = 8000
            socket.getOutputStream().apply { write(byteArrayOf(5, 1, 0)); flush() }
            check(socket.getInputStream().readExactly(2).contentEquals(byteArrayOf(5, 0xFF.toByte())))
        }
        Socket().use { socket ->
            socket.connect(InetSocketAddress(LOOPBACK, 21080), 3000); socket.soTimeout = 8000
            val output = socket.getOutputStream(); val input = socket.getInputStream()
            output.write(byteArrayOf(5, 1, 2)); output.flush()
            check(input.readExactly(2).contentEquals(byteArrayOf(5, 2)))
            val wrong = (login.password.dropLast(1) + if (login.password.last() == 'a') "b" else "a").encodeToByteArray()
            output.write(byteArrayOf(1, 6) + "netkit".encodeToByteArray() + byteArrayOf(wrong.size.toByte()) + wrong); output.flush()
            check(input.readExactly(2).contentEquals(byteArrayOf(1, 1)) && input.read() == -1)
        }
        marker("SSH_FWD:SOCKS_AUTH_REQUIRED:PASS")
        Socket().use { socket ->
            socket.connect(InetSocketAddress(LOOPBACK, 21080), 3000)
            check(socksConnect(socket, byteArrayOf(5, 1, 0, 1, 127, 0, 0, 1) + port(echoPort), login) == 0)
            echoThrough(socket, "netkit-socks-ipv4")
        }
        marker("SSH_FWD:SOCKS_CONNECT_ECHO:PASS")
        Socket().use { socket ->
            socket.connect(InetSocketAddress(LOOPBACK, 21080), 3000)
            val name = "localhost".encodeToByteArray()
            check(socksConnect(socket, byteArrayOf(5, 1, 0, 3, name.size.toByte()) + name + port(echoPort), login) == 0)
            echoThrough(socket, "netkit-socks-domain")
        }
        marker("SSH_FWD:SOCKS_DOMAIN_ECHO:PASS")
        Socket().use { socket ->
            socket.connect(InetSocketAddress(LOOPBACK, 21080), 3000)
            check(socksConnect(socket, byteArrayOf(5, 2, 0, 1, 127, 0, 0, 1) + port(echoPort), login) == Socks5Reply.COMMAND_NOT_SUPPORTED.code)
        }
        marker("SSH_FWD:SOCKS_BIND_REJECTED:PASS")
        Socket().use { socket ->
            socket.connect(InetSocketAddress(LOOPBACK, 21080), 3000)
            // The fixture refuses direct-tcpip outside its own echo/jump ports; the client gets a refusal, no data.
            check(socksConnect(socket, byteArrayOf(5, 1, 0, 1, 127, 0, 0, 1) + port(22), login) == Socks5Reply.CONNECTION_REFUSED.code)
        }
        marker("SSH_FWD:SOCKS_DENIED_TARGET:PASS")
        forward.connection.close()
        withTimeout(5000) { forward.ended.await() }
        for (localPort in listOf(28084, 21080)) {
            var refused = false
            withTimeout(5000) {
                while (!refused) {
                    try { Socket().use { it.connect(InetSocketAddress(LOOPBACK, localPort), 500) }; delay(100) } catch (_: java.io.IOException) { refused = true }
                }
            }
        }
        marker("SSH_FWD:CLOSE_RELEASES_PORTS:PASS")

        // --- ProxyJump ------------------------------------------------------------------------
        val jump = SshProfile("jump", "Jump fixture", "10.0.2.2", 22222, username, secretRef = "pw")
        val target = SshProfile("target", "Jump target", "127.0.0.1", jumpTargetPort, username, secretRef = "pw", jumpProfileId = "jump")
        val chain = resolveSshJumpChain(listOf(jump, target), target)
        check(chain == SshJumpResolution.Chain(listOf(jump)))
        val jumped = open("jump", target, (chain as SshJumpResolution.Chain).hops)
        withTimeout(20000) { jumped.connected.await() }
        val endpoints = jumped.offered.map { it.first.endpoint to it.first.fingerprint }
        check(endpoints == listOf("[10.0.2.2]:22222" to server.getValue("hostKeyFingerprint").jsonPrimitive.content,
            "[127.0.0.1]:22223" to server.getValue("jumpTargetHostKeyFingerprint").jsonPrimitive.content)) { "offered $endpoints" }
        check(jumped.offered.all { it.second == null } && jumped.hopsAuthenticated.isEmpty())
        check(jumped.store.read().hostKeys.map { it.endpoint }.toSet() == setOf("[10.0.2.2]:22222", "[127.0.0.1]:22223"))
        marker("SSH_JUMP:PER_HOP_TOFU:PASS")
        withTimeout(5000) { jumped.output.first { it.contains("NETKIT_FIXTURE_READY") } }
        check(jumped.connection.send("netkit-check\r"))
        withTimeout(5000) { jumped.output.first { it.contains("NETKIT_TEST_OK") } }
        jumped.connection.close(); withTimeout(5000) { jumped.ended.await() }
        marker("SSH_JUMP:TARGET_SHELL:PASS")

        // The jump host is known; the target's saved key differs: the chain stops at the target, before its login.
        val primary = TrustedHostKey("[10.0.2.2]:22222", server.getValue("hostKeyAlgorithm").jsonPrimitive.content,
            server.getValue("hostKeyPublicKey").jsonPrimitive.content, server.getValue("hostKeyFingerprint").jsonPrimitive.content)
        val realTarget = server.getValue("jumpTargetHostKeyPublicKey").jsonPrimitive.content
        val tampered = Base64.getDecoder().decode(realTarget).also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val wrongTarget = TrustedHostKey("[127.0.0.1]:22223", server.getValue("jumpTargetHostKeyAlgorithm").jsonPrimitive.content,
            Base64.getEncoder().encodeToString(tampered), "SHA256:tampered")
        val changed = open("jump-changed", target, listOf(jump), known = listOf(primary, wrongTarget))
        check(withTimeout(20000) { changed.ended.await() })
        check(!changed.connected.isCompleted)
        check(withTimeout(2000) { changed.failure.await() } == SshFailure.HOST_KEY_CHANGED)
        check(changed.offered.map { it.first.endpoint } == listOf("[127.0.0.1]:22223") && changed.offered.single().second == wrongTarget)
        check(changed.store.read().hostKeys.single { it.endpoint == "[127.0.0.1]:22223" } == wrongTarget)
        marker("SSH_JUMP:TARGET_CHANGED_KEY_REJECTED:PASS")

        val cyclic = listOf(jump.copy(jumpProfileId = "target"), target)
        check(resolveSshJumpChain(cyclic, target) == SshJumpResolution.Cycle)
        check(resolveSshJumpChain(listOf(target), target) == SshJumpResolution.Missing("jump"))
        marker("SSH_JUMP:CYCLE_REJECTED:PASS")
    } finally {
        connections.forEach { it.close() }
        occupied.close()
        withContext(NonCancellable) {
            scope.coroutineContext[Job]!!.cancelAndJoin()
            val encrypted = File(app.noBackupFilesDir, "$namespace-secrets")
            try {
                check(!encrypted.exists() || encrypted.deleteRecursively())
                check(!directory.exists() || directory.deleteRecursively())
            } finally {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("netkit.$namespace.aes.v1"); check(!containsAlias("netkit.$namespace.aes.v1")) }
            }
        }
    }
}

/** AC-001 (UI send of a snippet) and AC-002 (session log through the SAF result path) on the real screen. */
suspend fun sshSnippetLogEvidence(test: Instrumentation, app: M1TestApplication, config: JsonObject,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val server = config.getValue("server").jsonObject
    val credential = config.getValue("client").jsonObject.getValue("password").jsonPrimitive.content
    val profile = SshProfile("m1-snippet-profile", "M1 snippet fixture", "10.0.2.2", 22222,
        server.getValue("username").jsonPrimitive.content, secretRef = "ui-password")
    val snippet = SshSnippet("snip-check", "check", "netkit-check", sendEnter = true)
    val own = SshSnippet("snip-own", "own", "uptime", sendEnter = false, profileId = profile.id)
    withContext(Dispatchers.IO) {
        val bytes = credential.encodeToByteArray()
        try { app.createSshSecretStore().put("ui-password", bytes) } finally { bytes.fill(0) }
        // Zadání 36: one DataStore per file — seed through the application singleton, never a second instance.
        app.sshStore.update { SshData(profiles = listOf(profile), snippets = listOf(snippet, own)) }
    }
    val ui = SshEvidenceUi(test)
    val activity = test.startActivityNoIdle(Intent(app, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }) as MainActivity
    lateinit var model: SshViewModel
    test.runOnMainSync { model = ViewModelProvider(activity)[SshViewModel::class.java] }
    val logFile = File(app.filesDir, "m1-evidence/ssh-session-log.txt").apply { parentFile!!.mkdirs(); delete() }
    var requested: Intent? = null
    val monitor = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            if (intent.action != Intent.ACTION_CREATE_DOCUMENT) return null
            requested = intent
            // Stands in for the document picker: the app writes through ContentResolver exactly as with a SAF Uri.
            return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(logFile)))
        }
    }
    test.addMonitor(monitor)
    try {
        withTimeout(8000) { model.state.first { it.loaded } }
        ui.clickTag("tab_ssh")
        ui.clickTag("ssh_connect_${profile.id}")
        ui.clickTag("ssh_confirm")
        ui.clickTag("ssh_trust")
        withTimeout(15000) { model.state.first { s -> s.sessions.any { it.connected } } }
        val sessionId = model.state.value.sessions.single().id
        withTimeout(8000) { model.state.first { s -> s.sessions.single().terminal.screen.any { it.text.contains("NETKIT_FIXTURE_READY") } } }
        ui.await { it.viewIdResourceName == "ssh_snippet_${snippet.id}" }
        ui.await { it.viewIdResourceName == "ssh_snippet_${own.id}" }
        marker("SSH_SNIPPET:BAR_VISIBLE:PASS")

        ui.clickTag("ssh_options")
        ui.clickTag("ssh_log_start")
        ui.await { it.viewIdResourceName == "ssh_log_warning" }
        screenshot("ssh-log-warning.png")
        marker("SSH_LOG:WARNING_SHOWN:PASS")
        ui.clickTag("ssh_log_confirm")
        withTimeout(8000) { while (requested == null) delay(25) }
        check(requested!!.type == "text/plain" && requested!!.getStringExtra(Intent.EXTRA_TITLE)?.startsWith("netkit-ssh-") == true)
        withTimeout(8000) { model.state.first { s -> s.sessions.single().logging } }
        ui.await { it.viewIdResourceName == "ssh_log_active" }
        marker("SSH_LOG:SAF_DESTINATION:PASS")

        screenshot("ssh-snippet-bar.png")
        ui.clickTag("ssh_snippet_${snippet.id}")
        withTimeout(8000) { model.state.first { s -> s.sessions.single().terminal.let { t -> (t.history + t.screen).any { it.text.contains("NETKIT_TEST_OK") } } } }
        screenshot("ssh-snippet-sent.png")
        marker("SSH_SNIPPET:SENT_FROM_BAR:PASS")

        ui.clickTag("ssh_options")
        ui.clickTag("ssh_log_stop")
        withTimeout(8000) { model.state.first { s -> s.sessions.single().let { !it.logging && it.logStop == SshLogStop.USER } } }
        val text = logFile.readText()
        check(text.startsWith("# NetKit SSH log: M1 snippet fixture\n# start: ")) { "header" }
        check("netkit-check" in text && "NETKIT_TEST_OK" in text) { "content" }
        check(text.trimEnd().lines().last().startsWith("# end: ")) { "footer" }
        check(text.none { it == '\u001b' || it == '\r' || it.code in 0x80..0x9f }) { "escape sequences in log" }
        marker("SSH_LOG:SAF_FILE_PLAIN_TEXT:PASS")
        check(model.state.value.sessions.single().id == sessionId)
        ui.clickTag("ssh_close")
        ui.clickTag("ssh_confirm")
        ui.await { it.viewIdResourceName == "ssh_connect_${profile.id}" && it.isEnabled }
    } catch (failure: Throwable) {
        try { screenshot("ssh-snippet-log-failure.png") } catch (_: Throwable) { }
        throw failure
    } finally {
        test.removeMonitor(monitor)
        withContext(NonCancellable) {
            test.runOnMainSync { activity.finish() }
            withTimeout(3000) { while (!activity.isDestroyed) delay(50) }
        }
    }
}
