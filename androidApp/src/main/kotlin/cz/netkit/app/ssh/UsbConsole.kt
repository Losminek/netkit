package cz.netkit.app.ssh

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import com.hoho.android.usbserial.driver.*
import cz.netkit.shared.ssh.*
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

data class ConsoleUsbPort(val deviceName: String, val vendor: Int, val product: Int, val number: Int, val label: String)

/** Immutable explicit PendingIntent. Only its unique request URI is consumed.
 * The authoritative result is hasPermission on the originally selected, still-attached device. */
class ConsoleUsbPermissionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.dataString?.let { requests[it]?.complete(Unit) }
    }
    companion object {
        private val requests = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
        internal suspend fun request(context: Context, manager: UsbManager, device: UsbDevice) {
            if (manager.hasPermission(device)) return
            val uri = Uri.Builder().scheme("netkit-usb").authority("permission").appendPath(UUID.randomUUID().toString()).build()
            val signal = CompletableDeferred<Unit>()
            val pending = PendingIntent.getBroadcast(context, 0,
                Intent(context, ConsoleUsbPermissionReceiver::class.java).setData(uri),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            requests[uri.toString()] = signal
            try {
                manager.requestPermission(device, pending)
                withTimeout(60_000) { signal.await() }
                if (!manager.hasPermission(device)) throw SecurityException()
            } finally { requests.remove(uri.toString()); pending.cancel() }
        }
    }
}

internal class UsbConsole(private val context: Context) {
    private val manager get() = context.getSystemService(UsbManager::class.java)
    private fun driver(device: UsbDevice): UsbSerialDriver? {
        fun matches(ids: Map<Int, IntArray>) = ids[device.vendorId]?.contains(device.productId) == true
        return when {
            matches(FtdiSerialDriver.getSupportedDevices()) -> FtdiSerialDriver(device)
            matches(Cp21xxSerialDriver.getSupportedDevices()) -> Cp21xxSerialDriver(device)
            matches(Ch34xSerialDriver.getSupportedDevices()) -> Ch34xSerialDriver(device)
            matches(ProlificSerialDriver.getSupportedDevices()) -> ProlificSerialDriver(device)
            matches(CdcAcmSerialDriver.getSupportedDevices()) || CdcAcmSerialDriver.probe(device) -> CdcAcmSerialDriver(device)
            else -> null
        }
    }

    private fun key(port: UsbSerialPort) = port.device.let {
        ConsoleUsbPort(it.deviceName, it.vendorId, it.productId, port.portNumber,
            "%04X:%04X · %s · #%d".format(java.util.Locale.ROOT, it.vendorId, it.productId, it.deviceName.substringAfterLast('/'), port.portNumber + 1))
    }

    fun ports() = manager?.deviceList.orEmpty().values.flatMap { device -> driver(device)?.ports.orEmpty().map(::key) }
        .sortedBy { it.label }

    suspend fun open(selected: ConsoleUsbPort, config: SerialSettings, lineEnding: ConsoleLineEnding): SerialWire {
        val usb = manager ?: throw IOException()
        val device = usb.deviceList[selected.deviceName] ?: throw IOException()
        val port = driver(device)?.ports?.firstOrNull { key(it) == selected } ?: throw IOException()
        check(claimed.add(selected))
        try {
            ConsoleUsbPermissionReceiver.request(context, usb, device)
            if (usb.deviceList[device.deviceName]?.deviceId != device.deviceId) throw IOException()
            val handle = usb.openDevice(device) ?: throw IOException()
            try { port.open(handle) } catch (e: Exception) { handle.close(); throw e }
        } catch (e: Exception) {
            claimed.remove(selected)
            throw e
        }
        val wire = SerialWire(port, attached = { usb.deviceList.containsKey(device.deviceName) },
            release = { claimed.remove(selected) },
            packetSize = port.readEndpoint?.maxPacketSize?.takeIf { it > 0 } ?: DEFAULT_USB_PACKET_SIZE, lineEnding = lineEnding)
        try { wire.configure(config); return wire }
        catch (e: Exception) { wire.close(); throw e }
    }

    companion object {
        private val claimed = ConcurrentHashMap.newKeySet<ConsoleUsbPort>()
    }
}

/** Full-speed bulk packet; used only if the driver does not expose its read endpoint. */
internal const val DEFAULT_USB_PACKET_SIZE = 64
private const val SERIAL_READ_TARGET = 8192
/** The driver limit of 5 s covers one whole write; at 1200 Bd that is about 600 bytes. */
internal const val SERIAL_WRITE_CHUNK = 256

/** Largest multiple of [packetSize] not above 8 KiB (at least one packet): the driver's read request size. */
internal fun alignedSerialReadSize(packetSize: Int): Int {
    require(packetSize > 0)
    return maxOf(packetSize, SERIAL_READ_TARGET / packetSize * packetSize)
}

internal class SerialWire(
    private val port: UsbSerialPort, private val attached: () -> Boolean, private val release: () -> Unit,
    packetSize: Int = DEFAULT_USB_PACKET_SIZE, private val lineEnding: ConsoleLineEnding = ConsoleLineEnding.CR,
) : ConsoleWire {
    private val closed = AtomicBoolean()
    private var breaking = false
    fun configure(config: SerialSettings) {
        require(config.valid())
        val stop = when (config.stopBits) {
            SerialStopBits.ONE -> UsbSerialPort.STOPBITS_1
            SerialStopBits.ONE_AND_HALF -> UsbSerialPort.STOPBITS_1_5
            SerialStopBits.TWO -> UsbSerialPort.STOPBITS_2
        }
        val parity = when (config.parity) {
            SerialParity.NONE -> UsbSerialPort.PARITY_NONE
            SerialParity.ODD -> UsbSerialPort.PARITY_ODD
            SerialParity.EVEN -> UsbSerialPort.PARITY_EVEN
            SerialParity.MARK -> UsbSerialPort.PARITY_MARK
            SerialParity.SPACE -> UsbSerialPort.PARITY_SPACE
        }
        port.setParameters(config.baud, config.dataBits, stop, parity)
        port.flowControl = if (config.rtsCts) UsbSerialPort.FlowControl.RTS_CTS else UsbSerialPort.FlowControl.NONE
        if (UsbSerialPort.ControlLine.DTR in port.supportedControlLines) port.setDTR(true)
    }

    /*
     * Review P2 (integrace 2.0): the UTF-8 reader of ConsoleConnection asks for odd lengths (e.g. 8191 after a split character, or 1
     * for a single byte), but the drivers need packet-aligned requests: a shorter bulk transfer can lose the rest of a
     * packet during continuous output, and FTDI rejects lengths up to its 2-byte status header. The port is therefore
     * always read into the full aligned [raw] buffer; bytes beyond the caller's `len` stay in [raw] for the next read.
     */
    private val raw = ByteArray(alignedSerialReadSize(packetSize))
    private var pendingStart = 0
    private var pendingEnd = 0
    override val input = object : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (!closed.get()) {
                if (pendingStart < pendingEnd) {
                    val count = minOf(len, pendingEnd - pendingStart)
                    raw.copyInto(b, off, pendingStart, pendingStart + count)
                    pendingStart += count
                    return count
                }
                val n = try { port.read(raw, raw.size, 1000) }
                catch (e: IOException) { if (closed.get() || !attached()) return -1 else throw e }
                if (n > 0) { pendingStart = 0; pendingEnd = n; continue }
                if (!attached()) return -1
            }
            return -1
        }
        override fun available(): Int = pendingEnd - pendingStart
    }
    /**
     * A pulled cable makes the pending write fail: that is the end of the line, not an error (review P3).
     * Close the wire so a blocked read returns EOF at once and the session ends cleanly; any other failure
     * while the adapter is still attached stays an error.
     */
    override fun write(text: String) {
        val bytes = withLineEnding(text, lineEnding).encodeToByteArray()
        try {
            for (start in bytes.indices step SERIAL_WRITE_CHUNK) {
                if (closed.get()) return
                port.write(bytes.copyOfRange(start, minOf(start + SERIAL_WRITE_CHUNK, bytes.size)), 5000)
            }
        }
        catch (e: IOException) {
            if (closed.get()) return
            if (attached()) throw e
            close()
        }
    }
    override suspend fun sendBreak() {
        synchronized(this) {
            check(!closed.get())
            port.setBreak(true)
            breaking = true
        }
        try { delay(250) } finally { clearBreak() }
    }
    @Synchronized private fun clearBreak() {
        if (breaking) {
            port.setBreak(false)
            breaking = false
        }
    }
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { try { clearBreak() } finally { port.close() } } finally { release() }
    }
}
