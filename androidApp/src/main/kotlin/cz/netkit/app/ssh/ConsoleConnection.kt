package cz.netkit.app.ssh

import cz.netkit.shared.ssh.ConsoleLineEnding
import cz.netkit.shared.ssh.SshSession
import cz.netkit.shared.ssh.TelnetCodec
import cz.netkit.shared.ssh.TerminalPasteTransport
import cz.netkit.shared.ssh.TerminalPasteWrite
import cz.netkit.shared.ssh.submitTerminalPaste
import cz.netkit.shared.ssh.withLineEnding
import java.io.Closeable
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okio.buffer
import okio.sink

interface TerminalConnection : SshSession, TerminalPasteTransport { fun start() }

internal interface ConsoleWire : Closeable {
    val input: InputStream
    fun write(text: String)
    fun resize(columns: Int, rows: Int) {}
    suspend fun sendBreak() { throw UnsupportedOperationException() }
}

/** Reader and single ordered writer. Closing the wire wakes a blocked platform read. */
internal class ConsoleConnection(
    private val scope: CoroutineScope,
    private val open: suspend () -> ConsoleWire,
    private val onText: (String) -> Unit, private val onConnected: () -> Unit,
    private val onEnd: (Boolean) -> Unit,
) : TerminalConnection {
    private sealed interface Command {
        data class Text(val text: String) : Command
        data object Resize : Command
        data object Break : Command
        class Paste(val write: TerminalPasteWrite) : Command
    }
    private val writes = Channel<Command>(32, onUndeliveredElement = { if (it is Command.Paste) it.write.stop() })
    private val closed = AtomicBoolean()
    private val wire = AtomicReference<ConsoleWire?>()
    @Volatile private var size = 80 to 24
    private var job: Job? = null

    override fun start() {
        check(job == null)
        val failed = AtomicBoolean()
        job = scope.launch(Dispatchers.IO) {
            try {
                val port = open()
                wire.set(port)
                ensureActive()
                if (closed.get()) return@launch
                size.let { port.resize(it.first, it.second) }
                onConnected()
                coroutineScope {
                    val writer = launch(Dispatchers.IO) {
                        try {
                            for (command in writes) {
                                size.let { port.resize(it.first, it.second) }
                                when (command) {
                                    is Command.Text -> port.write(command.text)
                                    is Command.Paste -> command.write.writeTo { port.write(it) }
                                    Command.Break -> port.sendBreak()
                                    Command.Resize -> Unit
                                }
                            }
                        } finally { closeWire() }
                    }
                    try {
                        val reader = port.input.reader(Charsets.UTF_8)
                        val chars = CharArray(4096)
                        while (isActive) {
                            val count = reader.read(chars)
                            if (count < 0) break
                            if (count > 0) onText(String(chars, 0, count))
                        }
                    } finally { writer.cancel(); closeWire() }
                }
            } catch (_: TimeoutCancellationException) {
                failed.set(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.set(!closed.get())
            } finally {
                closeWire()
            }
        }
        // A cancelled job can finish before the IO dispatcher starts its body.
        job?.invokeOnCompletion {
            closed.set(true)
            writes.cancel()
            onEnd(failed.get())
        }
    }

    override fun send(text: String) = !closed.get() && text.length <= 16384 && writes.trySend(Command.Text(text)).isSuccess
    override suspend fun paste(write: TerminalPasteWrite) =
        !closed.get() && submitTerminalPaste(write) { writes.send(Command.Paste(write)) }
    fun sendBreak() = !closed.get() && writes.trySend(Command.Break).isSuccess
    override fun resize(columns: Int, rows: Int) {
        size = columns to rows
        // Every queued write is bounded. If full, the writer applies the latest size before the next write.
        writes.trySend(Command.Resize)
    }
    private fun closeWire() { wire.getAndSet(null)?.let { runCatching { it.close() } } }
    override fun close() {
        closed.set(true)
        job?.cancel()
        writes.cancel()
        scope.launch(Dispatchers.IO + NonCancellable) { closeWire() }
    }
}

internal class TelnetWire(private val socket: Socket) : ConsoleWire {
    private val codec = TelnetCodec()
    private val sink = socket.sink().also { it.timeout().timeout(5, TimeUnit.SECONDS) }.buffer()
    private val source = socket.getInputStream()
    private val raw = ByteArray(8192)
    override val input = object : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (true) {
                val count = source.read(raw, 0, minOf(len, raw.size))
                if (count < 0) return -1
                val result = synchronized(codec) { codec.receive(raw, count).also { transmit(it.reply) } }
                if (result.data.isNotEmpty()) {
                    result.data.copyInto(b, off)
                    return result.data.size
                }
            }
        }
    }
    private fun transmit(bytes: ByteArray) { if (bytes.isNotEmpty()) { sink.write(bytes); sink.flush() } }
    override fun write(text: String) = synchronized(codec) {
        // The shared terminal marks Enter as CR, alone or at the end of a pasted line or snippet.
        transmit(TelnetCodec.encode(withLineEnding(text, ConsoleLineEnding.CRLF).encodeToByteArray()))
    }
    override fun resize(columns: Int, rows: Int) = synchronized(codec) { transmit(codec.resize(columns, rows)) }
    override fun close() = socket.close()
}

internal suspend fun openTelnet(host: String, port: Int): TelnetWire {
    var last: java.io.IOException? = null
    for (address in resolveSshHost(host)) {
        currentCoroutineContext().ensureActive()
        val socket = Socket()
        try {
            suspendCancellableCoroutine<Unit> { connected ->
                connected.invokeOnCancellation { socket.close() }
                try {
                    socket.connect(InetSocketAddress(address, port), 3500)
                    connected.resume(Unit)
                } catch (e: java.io.IOException) { connected.resumeWithException(e) }
            }
            socket.tcpNoDelay = true
            return TelnetWire(socket)
        } catch (e: java.io.IOException) { last = e; socket.close() }
        catch (e: Exception) { socket.close(); throw e }
    }
    throw last ?: java.net.UnknownHostException()
}
