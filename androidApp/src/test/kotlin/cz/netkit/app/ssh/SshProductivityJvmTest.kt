package cz.netkit.app.ssh

import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.*

class SshSessionLogTest {
    private val clock = { OffsetDateTime.of(2026, 12, 1, 10, 0, 0, 0, ZoneOffset.ofHours(1)) }

    private fun record(limit: Long, block: (SshSessionLog) -> Unit): Pair<String, SshLogStop> = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val output = ByteArrayOutputStream()
            val stopped = CompletableDeferred<SshLogStop>()
            val log = SshSessionLog(scope, "Router\u001b[31m", open = { output }, onStopped = { stopped.complete(it) },
                limitBytes = limit, now = clock)
            log.start()
            block(log)
            val reason = withTimeout(5000) { stopped.await() }
            output.toString(Charsets.UTF_8) to reason
        } finally { scope.cancel() }
    }

    @Test fun plainTextWithHeaderAndFooter() {
        val (text, reason) = record(1_000_000) { log ->
            log.append("\u001b[1;32mNETKIT_FIXTURE_READY\u001b[0m\r\nfixture> ")
            log.append("netkit-check\r\n\u001b[1;32mNETKIT_TEST_OK\u001b[0m\r\n")
            log.stop(SshLogStop.USER)
        }
        assertEquals(SshLogStop.USER, reason)
        assertFalse('\u001b' in text)
        assertEquals("""
            # NetKit SSH log: Router[31m
            # start: 2026-12-01T10:00:00+01:00
            NETKIT_FIXTURE_READY
            fixture> netkit-check
            NETKIT_TEST_OK
            # end: 2026-12-01T10:00:00+01:00
        """.trimIndent() + "\n", text)
    }

    @Test fun limitStopsWritingAndFooterStillFits() {
        val (text, reason) = record(600) { log ->
            repeat(100) { log.append("line $it with some padding text\r\n") }
            log.stop(SshLogStop.USER)
        }
        assertEquals(SshLogStop.LIMIT, reason)
        assertTrue(text.toByteArray().size <= 600, "size ${text.toByteArray().size}")
        assertTrue(text.endsWith("(size limit 0 MiB reached)\n"))
        assertFalse("line 99" in text)
    }

    /** Review of 41 (P2): a provider that blocks must not keep the log registered forever. */
    private class HangingStream : java.io.OutputStream() {
        val release = java.util.concurrent.CountDownLatch(1)
        @Volatile var closed = false
        var writes = 0
        override fun write(b: Int) { write(byteArrayOf(b.toByte()), 0, 1) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (closed) throw java.io.IOException("closed")
            if (++writes > 1) release.await() // header passes, then the provider hangs until closed
            if (closed) throw java.io.IOException("closed")
        }
        override fun close() { closed = true; release.countDown() }
    }

    @Test fun hangingWriteTimesOutClosesStreamAndReportsOnce() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val stream = HangingStream()
            val reasons = java.util.concurrent.CopyOnWriteArrayList<SshLogStop>()
            val stopped = CompletableDeferred<SshLogStop>()
            val log = SshSessionLog(scope, "x", open = { stream }, onStopped = { reasons += it; stopped.complete(it) }, ioTimeoutMs = 300)
            log.start()
            log.append("first line\r\n")
            delay(100)
            log.append("second line\r\n")
            log.stop(SshLogStop.USER) // stop alone cannot finish: the writer is stuck in the provider
            assertEquals(SshLogStop.WRITE_FAILED, withTimeout(5000) { stopped.await() })
            withTimeout(5000) { while (!stream.closed) delay(10) }
            delay(400) // the released writer thread must not report a second time
            assertEquals(listOf(SshLogStop.WRITE_FAILED), reasons.toList())
            log.append("late") // ignored, no exception
        } finally { scope.cancel() }
    }

    @Test fun hangingOpenIsCancelledAndReported() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val cancelled = java.util.concurrent.CountDownLatch(1)
            val late = HangingStream()
            val stopped = CompletableDeferred<SshLogStop>()
            val log = SshSessionLog(scope, "x", open = { cancelled.await(); late }, onStopped = { stopped.complete(it) },
                cancelOpen = { cancelled.countDown() }, ioTimeoutMs = 300)
            log.start()
            assertEquals(SshLogStop.WRITE_FAILED, withTimeout(5000) { stopped.await() })
            assertEquals(0L, cancelled.count, "the pending open was cancelled")
            withTimeout(5000) { while (!late.closed) delay(10) } // a stream returned after the abort is closed, not used
        } finally { scope.cancel() }
    }

    /** Opravná dávka P3 (polish-p3), adapted to the 42 log API: a failing close is reported, closed once. */
    @Test fun closeFailureIsReportedBeforePublishingStop() = runBlocking {
        var closes = 0
        val output = object : ByteArrayOutputStream() {
            override fun close() { closes++; throw java.io.IOException("fixture") }
        }
        val stopped = CompletableDeferred<SshLogStop>()
        val log = SshSessionLog(this, "fixture", open = { output }, onStopped = { stopped.complete(it) })
        log.start()
        log.stop(SshLogStop.USER)
        assertEquals(SshLogStop.WRITE_FAILED, withTimeout(5000) { stopped.await() })
        assertEquals(1, closes)
    }

    @Test fun appendAfterStopIsIgnoredAndOpenFailureIsReported() {
        val (_, reason) = runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val stopped = CompletableDeferred<SshLogStop>()
                val log = SshSessionLog(scope, "x", open = { throw java.io.IOException("denied") }, onStopped = { stopped.complete(it) })
                log.start()
                log.append("data")
                "" to withTimeout(5000) { stopped.await() }
            } finally { scope.cancel() }
        }
        assertEquals(SshLogStop.WRITE_FAILED, reason)
        val (text, ended) = record(1_000_000) { log -> log.stop(SshLogStop.SESSION_ENDED); log.append("late") }
        assertEquals(SshLogStop.SESSION_ENDED, ended)
        assertFalse("late" in text)
    }
}

class SshSessionLogStartTest {
    @Test fun nothingRunsBeforeStartAndImmediateFailureReportsAfterRegistration() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var opened = false
            val registry = java.util.concurrent.ConcurrentHashMap<String, SshSessionLog>()
            val stopped = CompletableDeferred<Boolean>()
            lateinit var log: SshSessionLog
            log = SshSessionLog(scope, "x", open = { opened = true; throw java.io.IOException("denied") },
                onStopped = { stopped.complete(registry.remove("s", log)) })
            kotlinx.coroutines.delay(100)
            assertFalse(opened, "construction must not start the writer")
            registry["s"] = log
            log.start()
            assertTrue(withTimeout(5000) { stopped.await() }, "stopped log must be removed from the registry")
            assertTrue(registry.isEmpty())
            assertFailsWith<IllegalStateException> { log.start() }
        } finally { scope.cancel() }
    }
}

class SshForwarderJvmTest {
    @Test fun localForwardListensOnlyOnLoopback() {
        LocalForwardServer(0, "127.0.0.1", 80, open = { _, _ -> error("unused") }, slots = java.util.concurrent.Semaphore(1)).use { server ->
            assertTrue(server.address.address.isLoopbackAddress)
            assertEquals(LOOPBACK_V4, server.address.address)
        }
    }

    private fun freePort(): Int = ServerSocket(0, 1, LOOPBACK_V4).use { it.localPort }

    @Test fun socksListensOnLoopbackAndRejectsBadHandshakesWithoutOpeningChannels() {
        var opened = 0
        Socks5Server(freePort(), open = { _, _ -> opened++; error("must not open") }, credentials = null).use { server ->
            server.start()
            assertTrue(server.address.address.isLoopbackAddress)
            fun exchange(vararg bytes: Int, expect: Int): ByteArray = Socket().use { socket ->
                socket.soTimeout = 3000
                socket.connect(server.address, 3000)
                socket.getOutputStream().write(ByteArray(bytes.size) { bytes[it].toByte() })
                val reply = ByteArray(expect)
                var read = 0
                while (read < expect) { val n = socket.getInputStream().read(reply, read, expect - read); if (n < 0) break; read += n }
                assertEquals(-1, socket.getInputStream().read(), "server must close after a rejected request")
                reply.copyOf(read)
            }
            assertContentEquals(byteArrayOf(5, 0xFF.toByte()), exchange(5, 1, 2, expect = 2)) // only username/password offered
            assertContentEquals(byteArrayOf(), exchange(4, 1, 0, expect = 0)) // SOCKS4: closed without reply
            assertContentEquals(byteArrayOf(5, 0, 5, 7, 0, 1, 0, 0, 0, 0, 0, 0), exchange(5, 1, 0, 5, 2, 0, 1, 127, 0, 0, 1, 0, 80, expect = 12)) // BIND
            assertContentEquals(byteArrayOf(5, 0, 5, 8, 0, 1, 0, 0, 0, 0, 0, 0), exchange(5, 1, 0, 5, 1, 0, 9, 0, 0, expect = 12)) // bad ATYP
        }
        assertEquals(0, opened)
    }

    @Test fun socksRefusesNonLoopbackClientsByBindingOnlyToLoopback() {
        val port = freePort()
        Socks5Server(port, open = { _, _ -> error("unused") }, credentials = null).use { server ->
            server.start()
            val external = java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }
            if (external != null) {
                assertFailsWith<java.io.IOException> { Socket().use { it.connect(InetSocketAddress(external, port), 1000) } }
            }
        }
    }

    @Test fun socksCapsConcurrentClients() {
        Socks5Server(freePort(), open = { _, _ -> error("unused") }, credentials = null, maxConnections = 2, handshakeMillis = 5000).use { server ->
            server.start()
            val held = List(2) { Socket().apply { connect(server.address, 3000) } }
            try {
                Thread.sleep(200)
                Socket().use { extra ->
                    extra.soTimeout = 3000; extra.connect(server.address, 3000)
                    assertEquals(-1, extra.getInputStream().read(), "third client must be closed immediately")
                }
            } finally { held.forEach { it.close() } }
        }
    }

    @Test fun socksRequiresPerSessionLoginByDefault() {
        var opened = 0
        val login = cz.netkit.shared.ssh.SshSocksCredentials("netkit", "s3cretValue")
        Socks5Server(freePort(), open = { _, _ -> opened++; error("must not open") }, credentials = login).use { server ->
            server.start()
            fun exchange(vararg bytes: Int, expect: Int): ByteArray = Socket().use { socket ->
                socket.soTimeout = 3000; socket.connect(server.address, 3000)
                socket.getOutputStream().write(ByteArray(bytes.size) { bytes[it].toByte() })
                val reply = ByteArray(expect); var read = 0
                while (read < expect) { val n = socket.getInputStream().read(reply, read, expect - read); if (n < 0) break; read += n }
                assertEquals(-1, socket.getInputStream().read(), "server must close")
                reply.copyOf(read)
            }
            fun userPass(user: String, password: String): IntArray {
                val u = user.encodeToByteArray(); val p = password.encodeToByteArray()
                return (listOf(1, u.size) + u.map { it.toInt() and 0xFF } + listOf(p.size) + p.map { it.toInt() and 0xFF }).toIntArray()
            }
            // A client offering only "no authentication" is refused (05 FF).
            assertContentEquals(byteArrayOf(5, 0xFF.toByte()), exchange(5, 1, 0, expect = 2))
            // Wrong password: method 02 chosen, then RFC 1929 failure and close, no channel.
            assertContentEquals(byteArrayOf(5, 2, 1, 1), exchange(5, 2, 0, 2, *userPass("netkit", "s3cretValuX"), expect = 4))
            assertContentEquals(byteArrayOf(5, 2, 1, 1), exchange(5, 1, 2, *userPass("other", "s3cretValue"), expect = 4))
            // Correct login reaches the request parser (BIND is still refused without opening a channel).
            assertContentEquals(byteArrayOf(5, 2, 1, 0, 5, 7, 0, 1, 0, 0, 0, 0, 0, 0),
                exchange(5, 1, 2, *userPass("netkit", "s3cretValue"), 5, 2, 0, 1, 127, 0, 0, 1, 0, 80, expect = 14))
        }
        assertEquals(0, opened)
        assertFalse("s3cretValue" in login.toString())
    }

    @Test fun localForwardCapsActiveClientsAndReleasesSlots() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val opens = java.util.concurrent.atomic.AtomicInteger()
        val slots = java.util.concurrent.Semaphore(1)
        LocalForwardServer(freePort(), "127.0.0.1", 80, open = { _, _ -> opens.incrementAndGet(); gate.await(); error("no SSH in JVM test") },
            slots = slots).use { server ->
            server.start()
            val first = Socket().apply { connect(server.address, 3000) }
            val deadline = System.nanoTime() + 3_000_000_000L
            while (opens.get() == 0 && System.nanoTime() < deadline) Thread.sleep(20)
            assertEquals(1, opens.get()); assertEquals(0, slots.availablePermits())
            Socket().use { over ->
                over.soTimeout = 3000; over.connect(server.address, 3000)
                assertEquals(-1, over.getInputStream().read(), "client over the limit is closed before any channel")
            }
            assertEquals(1, opens.get())
            gate.countDown() // Channel open fails: the client is closed and its slot released.
            first.soTimeout = 3000
            assertEquals(-1, first.getInputStream().read())
            while (slots.availablePermits() == 0 && System.nanoTime() < deadline + 3_000_000_000L) Thread.sleep(20)
            assertEquals(1, slots.availablePermits())
            first.close()
        }
    }
}
