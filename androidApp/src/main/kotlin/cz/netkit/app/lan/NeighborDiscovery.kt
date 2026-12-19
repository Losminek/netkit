package cz.netkit.app.lan

import android.content.Context
import android.net.wifi.WifiManager
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import cz.netkit.shared.lan.*
import java.io.Closeable
import java.net.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal interface NeighborSocket : Closeable {
    fun request()
    fun receive(waitMs: Int): ByteArray?
}

internal data class NeighborSearch(val devices: List<LanNeighbor>, val mndpBusy: Boolean)

/** One short receive turn per protocol. Count every datagram, even unrecognised or oversized input. */
internal suspend fun searchNeighbors(acquire: () -> Closeable, open: (NeighborProtocol) -> NeighborSocket,
    now: () -> Long = System::nanoTime): NeighborSearch {
    val deadline = now() + 10_000_000_000L
    val devices = linkedMapOf<String, LanNeighbor>()
    var mndpBusy = false
    currentCoroutineContext().ensureActive()
    acquire().use {
        val mndp = try { open(NeighborProtocol.MNDP) } catch (_: BindException) { mndpBusy = true; null }
        mndp.use {
            open(NeighborProtocol.UBIQUITI).use { ubiquiti ->
                val sockets = listOfNotNull(mndp?.let { NeighborProtocol.MNDP to it }, NeighborProtocol.UBIQUITI to ubiquiti)
                suspend fun requestAll() {
                    for ((_, socket) in sockets) {
                        currentCoroutineContext().ensureActive()
                        if (deadline - now() <= 0) return
                        socket.request()
                    }
                }
                requestAll()
                val retryAt = now() + 3_000_000_000L
                var retried = false
                var count = 0
                search@ while (true) for ((protocol, socket) in sockets) {
                    currentCoroutineContext().ensureActive()
                    val current = now()
                    val remainingMs = (deadline - current) / 1_000_000
                    if (remainingMs <= 0 || count >= 512 || devices.size >= 128) break@search
                    if (!retried && current - retryAt >= 0) {
                        requestAll()
                        retried = true
                        continue@search
                    }
                    val packet = socket.receive(minOf(50, remainingMs).toInt()) ?: continue
                    count++
                    val row = parseNeighbor(protocol, packet) ?: continue
                    devices[row.mac] = devices[row.mac]?.merge(row) ?: row
                }
            }
        }
    }
    return NeighborSearch(devices.values.toList(), mndpBusy)
}

internal suspend fun discoverNeighbors(context: Context, wifi: LanWifi): NeighborSearch = searchNeighbors(acquire = {
    val lock = context.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("netkit:neighbors")
    lock.acquire()
    Closeable { lock.release() }
}, open = { protocol -> openNeighborSocket(wifi, protocol) })

private fun openNeighborSocket(wifi: LanWifi, protocol: NeighborProtocol): NeighborSocket {
    val socket = DatagramSocket(null)
    try {
        socket.bind(InetSocketAddress(protocol.port))
        wifi.network.bindSocket(socket)
        socket.broadcast = true
        ParcelFileDescriptor.fromDatagramSocket(socket).use {
            Os.setsockoptInt(it.fileDescriptor, OsConstants.IPPROTO_IP, OsConstants.IP_TTL, 1)
        }
        val broadcast = InetAddress.getByAddress(ByteArray(4) { -1 })
        val query = byteArrayOf(if (protocol == NeighborProtocol.MNDP) 0 else 1, 0, 0, 0)
        return object : NeighborSocket {
            private val packet = DatagramPacket(ByteArray(NEIGHBOR_PACKET_LIMIT + 1), NEIGHBOR_PACKET_LIMIT + 1)
            override fun request() = socket.send(DatagramPacket(query, query.size, broadcast, protocol.port))
            override fun receive(waitMs: Int): ByteArray? {
                socket.soTimeout = waitMs
                packet.length = packet.data.size
                return try {
                    socket.receive(packet)
                    packet.data.copyOf(packet.length)
                } catch (_: SocketTimeoutException) { null }
            }
            override fun close() = socket.close()
        }
    } catch (e: Exception) {
        socket.close()
        throw e
    }
}
