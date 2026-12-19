package cz.netkit.app.ssh

import cz.netkit.shared.ssh.*
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.testng.SkipException
import kotlin.test.*

/** Opt-in: use the M1 loopback fixture's private config, fixed ports and per-run host fingerprint. */
class SshTunnelFixtureTest {
    @Test fun forwardsWithoutSessionChannelAndEndsOnServerDisconnect() = runBlocking {
        val fixture = System.getenv("NETKIT_TEST_SSH_FIXTURE")
            ?: throw SkipException("Set NETKIT_TEST_SSH_FIXTURE to a fresh M1 fixture directory")
        val config = Json.parseToJsonElement(File(fixture, "m1-fixture.json").readText()).jsonObject
        val server = config.getValue("server").jsonObject
        val fingerprint = server.getValue("hostKeyFingerprint").jsonPrimitive.content
        val echoPort = server.getValue("tcpEchoPort").jsonPrimitive.int
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val temporary = Files.createTempDirectory("netkit-tunnel-test").toFile()
        val log = File(temporary, "fixture-events")
        val script = File("../tools/testsrv/m1_fixture.py").canonicalFile
        val process = ProcessBuilder("python3", "-I", script.path, "serve", "--fixture-dir", fixture,
            "--host-key", "legacy", "--duration", "45").redirectOutput(log).start()
        var connection: JschConnection? = null
        try {
            withTimeout(8000) {
                while (!log.readText().contains("\"event\": \"started\"")) { check(process.isAlive); delay(50) }
            }
            val port = ServerSocket(0, 1, LOOPBACK_V4).use { it.localPort }
            val profile = SshProfile("p1", "Test", "127.0.0.1", server.getValue("sshPort").jsonPrimitive.int,
                server.getValue("username").jsonPrimitive.content, secretRef = "vault", keepaliveSeconds = 2,
                tunnelOnly = true, legacyAlgorithms = true, startupCommand = "netkit-check",
                localForwards = listOf(SshLocalForward(port, "127.0.0.1", echoPort)))
            val secrets = object : SecretStore {
                override suspend fun put(id: String, secret: ByteArray) = error("Unexpected write")
                override suspend fun delete(id: String) = error("Unexpected delete")
                override suspend fun get(id: String) = config.getValue("client").jsonObject.getValue("password").jsonPrimitive.content.encodeToByteArray()
            }
            val interaction = object : SshInteraction {
                override suspend fun confirmHost(offered: TrustedHostKey, previous: TrustedHostKey?) =
                    offered.fingerprint == fingerprint && previous == null
                override suspend fun authenticate(name: String, instruction: String, prompts: List<String>, echo: List<Boolean>) = null
            }
            val connected = CompletableDeferred<Unit>()
            val ended = CompletableDeferred<Boolean>()
            val gotText = AtomicBoolean(false)
            connection = JschConnection(profile, SshStore(File(temporary, "store.json"), scope), secrets, interaction, scope,
                onText = { gotText.set(true) }, onConnected = { connected.complete(Unit) }, onEnd = { ended.complete(it) },
                onFailure = { connected.completeExceptionally(AssertionError(it.name)) }, resolveHost = { listOf(LOOPBACK_V4) })
            connection.start()
            withTimeout(15000) { connected.await() }
            assertFalse(connection.send("x"))
            Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress(LOOPBACK_V4, port), 3000)
                socket.soTimeout = 4000
                socket.getOutputStream().write(71)
                assertEquals(71, socket.getInputStream().read())
            }
            process.destroy()
            withTimeout(8000) { ended.await() }
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
            val events = log.readLines()
            assertTrue("SSH_DIRECT_TCPIP:$echoPort" in events)
            assertFalse("SSH_SESSION_CHANNEL" in events)
            assertFalse(gotText.get())
            ServerSocket(port, 1, LOOPBACK_V4).use { assertTrue(it.isBound) }
        } finally {
            connection?.close()
            process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
            scope.coroutineContext[Job]!!.cancelAndJoin()
            temporary.deleteRecursively()
        }
        Unit
    }
}
