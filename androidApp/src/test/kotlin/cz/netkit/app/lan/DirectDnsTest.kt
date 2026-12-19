package cz.netkit.app.lan

import cz.netkit.app.R
import cz.netkit.shared.lan.RecordType
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.*
import kotlinx.coroutines.*
import kotlin.test.*

class DirectDnsTest {
    private val loop = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private fun receiveQuery(socket: DatagramSocket): DatagramPacket {
        socket.soTimeout = 3000
        return DatagramPacket(ByteArray(512), 512).also(socket::receive)
    }
    private fun send(socket: DatagramSocket, destination: DatagramPacket, bytes: ByteArray) =
        socket.send(DatagramPacket(bytes, bytes.size, destination.socketAddress))
    private suspend fun query(port: Int, timeout: Long = 3000) =
        exchangeDns(InetSocketAddress(loop, port), "fixture.test", RecordType.A, {}, {}, timeout)

    @Test fun emptySelectsSystemPathAndDirectRequiresLiteral() {
        assertNull(selectedRecordServer("  "))
        assertEquals("2001:db8::1", selectedRecordServer("2001:db8::1"))
        assertEquals("192.0.2.1", selectedRecordServer("192.0.2.1"))
        for (invalid in listOf("example.test", "192.0.2.1:53", "[2001:db8::1]:5353"))
            assertEquals(R.string.lan73_bad_server, assertFailsWith<DiagnosticFailure> { selectedRecordServer(invalid) }.label)
    }

    @Test fun wrongPeerIdQuestionAndQueryAreIgnoredBeforeValidUdpReply() = runBlocking {
        DatagramSocket(0, loop).use { server ->
            val fixture = launch(Dispatchers.IO) {
                val packet = receiveQuery(server)
                val response = packet.data.copyOf(packet.length).apply { this[2] = 0x85.toByte(); this[3] = 0x83.toByte() }
                val wrong = response.copyOf().apply { this[3] = 2 }
                DatagramSocket(0, loop).use { send(it, packet, wrong) }
                val otherLoopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 2))
                DatagramSocket(server.localPort, otherLoopback).use { send(it, packet, wrong) }
                send(server, packet, wrong.copyOf().apply { this[0] = this[0].inc() })
                send(server, packet, wrong.copyOf().apply { this[13] = 'z'.code.toByte() })
                send(server, packet, wrong.copyOf().apply { this[lastIndex] = 2 })
                send(server, packet, wrong.copyOf().apply { this[lastIndex - 2] = 28 })
                send(server, packet, wrong.copyOf().apply { this[2] = 1 })
                send(server, packet, response)
            }
            val result = query(server.localPort)
            assertEquals("UDP", result.transport)
            assertEquals(3, result.reply.rcode)
            assertEquals(0x8583, result.reply.flags)
            fixture.join()
        }
    }

    @Test fun truncatedUdpRetriesOnceOverTcpWithTheSameQuestion() = runBlocking {
        ServerSocket(0, 1, loop).use { tcp ->
            tcp.soTimeout = 3000
            DatagramSocket(tcp.localPort, loop).use { udp ->
                val fixture = launch(Dispatchers.IO) {
                    val packet = receiveQuery(udp)
                    val query = packet.data.copyOf(packet.length)
                    val truncated = query.copyOf().apply { this[2] = 0x83.toByte(); this[7] = 1 }
                    send(udp, packet, truncated)
                    tcp.accept().use { socket ->
                        socket.soTimeout = 3000
                        val input = DataInputStream(socket.getInputStream())
                        val frame = ByteArray(input.readUnsignedShort()).also(input::readFully)
                        assertContentEquals(query, frame)
                        val reply = frame.copyOf().apply { this[2] = 0x81.toByte(); this[3] = 0x80.toByte() }
                        val output = DataOutputStream(socket.getOutputStream())
                        for (bytes in listOf(reply.copyOf().apply { this[0] = this[0].inc() }, reply)) {
                            output.writeShort(bytes.size)
                            output.write(bytes)
                        }
                    }
                }
                val bound = mutableListOf<String>()
                val result = exchangeDns(InetSocketAddress(loop, udp.localPort), "fixture.test", RecordType.A,
                    { assertFalse(it.isConnected); bound += "UDP" }, { assertFalse(it.isConnected); bound += "TCP" })
                assertEquals(listOf("UDP", "TCP"), bound)
                assertEquals("TCP", result.transport)
                assertEquals(0x8180, result.reply.flags)
                fixture.join()
            }
        }
    }

    @Test fun wrongQuestionTimesOutButMatchedBrokenOrOversizedAnswerIsInvalid() = runBlocking {
        for (mode in listOf("wrong", "broken", "oversize")) DatagramSocket(0, loop).use { udp ->
            val fixture = launch(Dispatchers.IO) {
                val packet = receiveQuery(udp)
                val answer = packet.data.copyOf(if (mode == "oversize") 4097 else packet.length)
                answer[2] = 0x81.toByte()
                if (mode == "wrong") answer[13] = 'z'.code.toByte() else answer[7] = 1
                send(udp, packet, answer)
            }
            val error = assertFailsWith<DiagnosticFailure> { query(udp.localPort, 500) }
            assertEquals(if (mode == "wrong") R.string.lan_dns_timeout else R.string.diag_bad_dns, error.label)
            fixture.join()
        }
    }

    @Test fun cancelClosesUdpWhileReceiveIsBlocked() = runBlocking {
        DatagramSocket(0, loop).use { server ->
            lateinit var client: DatagramSocket
            val lookup = launch {
                exchangeDns(InetSocketAddress(loop, server.localPort), "fixture.test", RecordType.A, { client = it }, {})
            }
            withContext(Dispatchers.IO) { receiveQuery(server) }
            withTimeout(1000) { lookup.cancelAndJoin() }
            assertTrue(client.isClosed)
        }
    }

    @Test fun timeoutClosesTcpWhileReceivingPartialFrame() = runBlocking {
        ServerSocket(0, 1, loop).use { server ->
            server.soTimeout = 3000
            DatagramSocket(server.localPort, loop).use { udp ->
                val fixture = launch(Dispatchers.IO) {
                    val packet = receiveQuery(udp)
                    send(udp, packet, packet.data.copyOf(packet.length).apply { this[2] = 0x83.toByte() })
                    server.accept().use { socket ->
                        socket.soTimeout = 3000
                        val input = DataInputStream(socket.getInputStream())
                        input.readFully(ByteArray(input.readUnsignedShort()))
                        socket.getOutputStream().write(byteArrayOf(0, 50, 0))
                        assertEquals(-1, input.read())
                    }
                }
                val error = assertFailsWith<DiagnosticFailure> { query(udp.localPort, 800) }
                assertEquals(R.string.lan_dns_timeout, error.label)
                fixture.join()
            }
        }
    }

    @Test fun refusedTcpIsReportedSeparately() = runBlocking {
        DatagramSocket(0, loop).use { udp ->
            val fixture = launch(Dispatchers.IO) {
                val packet = receiveQuery(udp)
                send(udp, packet, packet.data.copyOf(packet.length).apply { this[2] = 0x83.toByte() })
            }
            assertEquals(R.string.lan73_dns_refused, assertFailsWith<DiagnosticFailure> { query(udp.localPort) }.label)
            fixture.join()
        }
    }
}
