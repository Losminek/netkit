package cz.netkit.shared.ssh

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable
enum class ConsoleKind { TELNET, SERIAL }

@Serializable
enum class SerialParity { NONE, ODD, EVEN, MARK, SPACE }

@Serializable
enum class SerialStopBits { ONE, ONE_AND_HALF, TWO }

@Serializable
data class SerialSettings(
    val baud: Int = 9600, val dataBits: Int = 8, val parity: SerialParity = SerialParity.NONE,
    val stopBits: SerialStopBits = SerialStopBits.ONE, val rtsCts: Boolean = false,
) {
    fun valid() = baud in 1200..921600 && dataBits in 5..8
    companion object {
        val enterprise = SerialSettings()
        val mikrotik = SerialSettings(baud = 115200)
    }
}

/** Local profile. USB ports are selected on each connection. No credential fields. */
@Serializable
data class ConsoleProfile(
    override val id: String, override val name: String, val kind: ConsoleKind, override val host: String = "", val port: Int = 23,
    val serial: SerialSettings = SerialSettings(), val skipTelnetWarning: Boolean = false,
    override val group: String? = null,
    /** Zadání 72: Enter on a serial line. Ignored for Telnet, which keeps CR LF. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lineEnding: ConsoleLineEnding = ConsoleLineEnding.CR,
    /** Zadání 72: show typed characters of a device that does not echo. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val localEcho: Boolean = false,
) : TerminalProfile {
    fun valid() = validReference(id) && validProfileGroup(group) && name.isNotBlank() && name.length <= 100 && name.none { it.isISOControl() } &&
        serial.valid() && port in 1..65535 && when (kind) {
            ConsoleKind.SERIAL -> host.isEmpty() && !skipTelnetWarning
            ConsoleKind.TELNET -> host.length in 1..253 && host.none { it.isWhitespace() || it.isISOControl() || it in "/\\@?#[]" }
        }
}
