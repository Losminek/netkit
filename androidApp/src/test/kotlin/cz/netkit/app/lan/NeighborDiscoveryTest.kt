package cz.netkit.app.lan

import cz.netkit.shared.lan.NeighborProtocol
import java.io.Closeable
import java.io.IOException
import java.net.BindException
import kotlinx.coroutines.*
import kotlin.test.*

class NeighborDiscoveryTest {
    private class Fixture {
        var lock = false
        val open = mutableSetOf<NeighborProtocol>()
        val requests = mutableListOf<Pair<NeighborProtocol, Long>>()
        var count = 0
        var now = 0L
        suspend fun run(busy: Boolean = false, receive: (NeighborProtocol) -> ByteArray?): NeighborSearch =
            searchNeighbors(acquire = {
                check(!lock)
                lock = true
                Closeable { assertTrue(open.isEmpty()); lock = false }
            }, open = { protocol ->
                if (busy && protocol == NeighborProtocol.MNDP) throw BindException()
                assertTrue(open.add(protocol))
                object : NeighborSocket {
                    override fun request() { requests += protocol to now }
                    override fun receive(waitMs: Int): ByteArray? {
                        count++
                        return receive(protocol)
                    }
                    override fun close() { assertTrue(open.remove(protocol)) }
                }
            }, now = { now })
    }

    @Test fun countEveryDatagramAndReleaseBothSocketsBeforeLock() = runBlocking {
        val fixture = Fixture()
        val result = fixture.run { ByteArray(1501) }
        assertEquals(512, fixture.count)
        assertTrue(result.devices.isEmpty())
        assertEquals(NeighborProtocol.entries.map { it to 0L }, fixture.requests)
        assertFalse(fixture.lock)
    }

    @Test fun lostFirstBroadcastIsRetriedOnceOnBothSockets() = runBlocking {
        val fixture = Fixture()
        val announcement = byteArrayOf(0, 0, 0, 0, 0, 1, 0, 6, 2, 0, 0, 0, 0, 1)
        val result = fixture.run { protocol ->
            fixture.now += 50_000_000
            announcement.takeIf { protocol == NeighborProtocol.MNDP && fixture.requests.size == 4 }
        }
        assertEquals(listOf(0L, 3_000_000_000L).flatMap { time -> NeighborProtocol.entries.map { it to time } }, fixture.requests)
        assertEquals("02:00:00:00:00:01", result.devices.single().mac)
        assertEquals(10_000_000_000L, fixture.now)
        assertFalse(fixture.lock)
    }

    @Test fun busyMndpStillRunsUbiquitiUntilDeadline() = runBlocking {
        val fixture = Fixture()
        val result = fixture.run(busy = true) { fixture.now += 1_000_000_000; null }
        assertEquals(10, fixture.count)
        assertEquals(listOf(NeighborProtocol.UBIQUITI to 0L, NeighborProtocol.UBIQUITI to 3_000_000_000L), fixture.requests)
        assertTrue(result.mndpBusy)
        assertFalse(fixture.lock)
    }

    @Test fun deviceLimitAndMerging() = runBlocking {
        val fixture = Fixture()
        val result = fixture.run { protocol ->
            val mac = byteArrayOf(2, 0, 0, 0, 0, ((fixture.count - 1) / 2).toByte())
            if (protocol == NeighborProtocol.MNDP) ByteArray(4) + byteArrayOf(0, 1, 0, 6) + mac
            else byteArrayOf(1, 0, 0, 9, 1, 0, 6) + mac
        }
        assertEquals(128, result.devices.size)
        assertEquals(255, fixture.count)
        assertEquals(NeighborProtocol.entries.toSet(), result.devices.first().sources)
        assertFalse(fixture.lock)
    }

    @Test fun errorAndCancellationReleaseSocketsAndLock() = runBlocking {
        val failed = Fixture()
        assertFailsWith<IOException> { failed.run { throw IOException() } }
        assertFalse(failed.lock)
        val stopped = Fixture()
        val job = launch {
            stopped.run { cancel(); null }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(stopped.lock)
        assertEquals(1, stopped.count)
    }
}
