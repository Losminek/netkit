package cz.netkit.app.lan

import cz.netkit.shared.lan.NtpReferenceKind
import cz.netkit.shared.lan.UdpProbeOutcome
import cz.netkit.shared.lan.UdpServicePorts
import cz.netkit.shared.lan.probeUdpServices
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Integration (zadání 39 AC-004): the production [DatagramUdpExchange] and shared codecs against
 * the stdlib loopback fixture `tools/testsrv/udp_services.py`. Synthetic community and values only.
 */
class UdpServicesFixtureTest {
    private val script = File("../tools/testsrv/udp_services.py").absoluteFile
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun <T> withFixture(community: String, body: (UdpServicePorts) -> T): T {
        check(script.isFile) { "fixture missing: $script" }
        val process = ProcessBuilder("python3", "-I", script.path, "--community", community, "--duration", "30")
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val ready = process.inputStream.bufferedReader().readLine()?.split(' ') ?: error("fixture did not start")
            assertEquals("READY", ready[0])
            val ports = ready.drop(1).associate { it.substringBefore('=') to it.substringAfter('=').toInt() }
            return body(UdpServicePorts(ports.getValue("snmp"), ports.getValue("ntp"), ports.getValue("dns")))
        } finally {
            process.destroy()
            process.waitFor(5, TimeUnit.SECONDS)
        }
    }

    @Test fun allThreeServicesAnswerOverLoopback() = withFixture("lab-community") { ports ->
        val result = runBlocking {
            probeUdpServices(DatagramUdpExchange(loopback), "lab-community".encodeToByteArray(), dnsAllowed = true,
                randomBytes = { Random.nextBytes(it) }, ports = ports)
        }
        assertEquals(UdpProbeOutcome.OK, result.snmp.outcome)
        assertEquals("netkit-fixture", result.snmp.sysName)
        assertEquals("NetKit fixture SNMP agent (synthetic)", result.snmp.sysDescr)
        assertEquals(UdpProbeOutcome.OK, result.ntp.outcome)
        assertEquals(2, result.ntp.reply!!.stratum)
        assertEquals(NtpReferenceKind.UPSTREAM_ADDRESS to "192.0.2.1", result.ntp.reply!!.referenceKind to result.ntp.reply!!.reference)
        assertEquals(UdpProbeOutcome.OK, result.dns.outcome)
        assertEquals("netkit-fixture", result.dns.reply!!.version)
    }

    @Test fun wrongCommunityIsSilentAndClosedPortIsReported() = withFixture("lab-community") { ports ->
        // A port with nothing bound on loopback answers with ICMP port unreachable.
        val closed = DatagramSocket(0, loopback).use { it.localPort }
        val started = System.nanoTime()
        val result = runBlocking {
            probeUdpServices(DatagramUdpExchange(loopback), "guess".encodeToByteArray(), dnsAllowed = true,
                randomBytes = { Random.nextBytes(it) }, ports = ports.copy(dns = closed))
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(UdpProbeOutcome.NO_REPLY, result.snmp.outcome)
        assertEquals(UdpProbeOutcome.OK, result.ntp.outcome)
        assertEquals(UdpProbeOutcome.CLOSED, result.dns.outcome)
        // Two attempts of 1.5 s in parallel with the others: bounded, not serial.
        assertTrue(elapsedMs in 2_900..4_500, "elapsed $elapsedMs ms")
    }

    @Test fun cancellationClosesTheSocketWithoutWaitingForTheTimeout() {
        // A bound but silent peer: receive() blocks until the 5 s timeout unless the socket is closed.
        DatagramSocket(0, loopback).use { silent ->
            var socket: DatagramSocket? = null
            val exchange = DatagramUdpExchange(loopback, bind = { socket = it })
            val elapsedMs = runBlocking {
                val job = launch(Dispatchers.Default) { exchange.exchange(silent.localPort, byteArrayOf(1, 2, 3), 5_000) { _, _ -> false } }
                delay(300)
                val started = System.nanoTime()
                job.cancelAndJoin()
                (System.nanoTime() - started) / 1_000_000
            }
            assertTrue(elapsedMs < 1_000, "cancel took $elapsedMs ms")
            assertTrue(assertNotNull(socket).isClosed, "the cancellation hook closed the socket right away")
        }
    }
}
