package cz.netkit.shared.wol

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable
enum class TargetMode { AUTO_BROADCAST, LIMITED_BROADCAST, CUSTOM }

@Serializable
data class WolDevice(
    val id: String,
    val name: String,
    val mac: String,
    val targetMode: TargetMode,
    val customTarget: String? = null,
    val port: Int = 9,
    val probeHost: String? = null,
    val probePort: Int? = null,
    val note: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val repeatCount: Int = 3,
    val repeatIntervalMs: Int = 250,
    val probeEnabled: Boolean = false,
    val probeDelaySeconds: Int = 20,
    /**
     * The owner protected this device with a SecureOn password (zadání 39, revize 39/4). Not a secret:
     * it only records that a password is required, independently of whether the encrypted store can
     * produce it now. A wake of a device with the flag never goes out without its bound password.
     * Cleared only by the owner's explicit "remove password".
     */
    val secureOnRequired: Boolean = false,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val allowVpn: Boolean = false,
) {
    // Swift calls the complete original initializer without Kotlin default arguments.
    constructor(id: String, name: String, mac: String, targetMode: TargetMode, customTarget: String?, port: Int,
        probeHost: String?, probePort: Int?, note: String?, createdAt: Long, updatedAt: Long, repeatCount: Int,
        repeatIntervalMs: Int, probeEnabled: Boolean, probeDelaySeconds: Int, secureOnRequired: Boolean) :
        this(id, name, mac, targetMode, customTarget, port, probeHost, probePort, note, createdAt, updatedAt,
            repeatCount, repeatIntervalMs, probeEnabled, probeDelaySeconds, secureOnRequired, false)
}

interface WifiNetworkHandle

data class WifiNetworkInfo(val handle: WifiNetworkHandle, val ipv4: String?, val prefixLength: Int?)
interface NetworkInfoProvider {
    suspend fun currentWifi(): WifiNetworkInfo?
    val vpnRouting: WolVpnRouting? get() = null
}
interface PacketSender {
    suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray)
}
enum class WakeProbeStatus { WAITING, RESPONDS, ALREADY_RESPONDED, NO_RESPONSE, UNAVAILABLE, CANCELLED }
interface WakeProber {
    suspend fun probe(network: WifiNetworkHandle, host: String, port: Int?): WakeProbeStatus
}
interface WolDeviceStore {
    val recoveryArchivePath: String? get() = null
    suspend fun load(): List<WolDevice>
    suspend fun save(devices: List<WolDevice>)
    suspend fun recover(): StoreRecovery = throw UnsupportedOperationException("Recovery unavailable")
}
enum class StoreFailure { IO, CORRUPT, UNSUPPORTED_SCHEMA }
class StoreReadException(val kind: StoreFailure, val schema: Int? = null, cause: Throwable? = null, val archivePath: String? = null) : Exception(kind.name, cause)
data class StoreRecovery(val archivePath: String?, val devices: List<WolDevice>)
/** [SECURE_ON_UNAVAILABLE]: the device has a SecureOn password that cannot be used now; nothing was sent (revize 39/2). */
enum class SendFailure { DNS, TIMEOUT, NETWORK_LOST, IO, CANCELLED, NO_WIFI, NO_BROADCAST, SECURE_ON_UNAVAILABLE, NO_VPN, NO_VPN_ROUTE }
class PacketSendException(val reason: SendFailure, cause: Throwable? = null) : Exception(reason.name, cause)
data class WolSendOutcome(val sent: Boolean, val reason: SendFailure?, val timestamp: Long, val viaVpn: Boolean = false)


data class WolDeviceDraft(
    val id: String? = null,
    val name: String = "",
    val mac: String = "",
    val targetMode: TargetMode = TargetMode.AUTO_BROADCAST,
    val customTarget: String = "",
    val port: String = "9",
    val probeHost: String = "",
    val probePort: String = "",
    val note: String = "",
    val repeatCount: String = "3",
    val repeatIntervalMs: String = "250",
    val probeEnabled: Boolean = false,
    val probeDelaySeconds: String = "20",
    /** New SecureOn password as typed (zadání 39); empty = keep the stored one (or none). Never exported. */
    val secureOn: String = "",
    /** The device already has a stored SecureOn password (the value itself is never loaded into the draft). */
    val secureOnStored: Boolean = false,
    /** Remove the stored password on save. */
    val secureOnRemove: Boolean = false,
    /** A stored password belongs to another MAC/target/port of this ID; sending is blocked until it is entered again. */
    val secureOnStale: Boolean = false,
    val allowVpn: Boolean = false,
) {
    /** The typed password must not leak through logs or crash reports. */
    override fun toString(): String = "WolDeviceDraft(id=$id, name=$name, mac=$mac, targetMode=$targetMode, port=$port, " +
        "secureOn=${if (secureOn.isEmpty()) "" else "***"}, secureOnStored=$secureOnStored, secureOnRemove=$secureOnRemove)"
}

enum class DeviceField { NAME, MAC, CUSTOM_TARGET, PORT, PROBE_HOST, PROBE_PORT, NOTE, REPEAT_COUNT, REPEAT_INTERVAL, PROBE_DELAY, SECURE_ON }
data class DeviceValidation(val errors: Set<DeviceField>) { val isValid: Boolean get() = errors.isEmpty() }
enum class WolMessage { LOAD_FAILED, SAVE_FAILED, SEND_FAILED, NO_WIFI, NO_BROADCAST, SENT, SECURE_ON_UNAVAILABLE }
data class WolUiState(
    val devices: List<WolDevice> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val draft: WolDeviceDraft? = null,
    val errors: Set<DeviceField> = emptySet(),
    val saving: Boolean = false,
    val sendingDeviceId: String? = null,
    val probingDeviceId: String? = null,
    val message: WolMessage? = null,
    val loadFailure: StoreFailure? = null,
    val recoveryConfirmationPending: Boolean = false,
    val recovering: Boolean = false,
    val archivePath: String? = null,
    val outcomes: Map<String, WolSendOutcome> = emptyMap(),
    val probes: Map<String, WakeProbeStatus> = emptyMap(),
    val pendingImport: List<WolDevice>? = null,
    val skippedCount: Int = 0,
    val secureOnDropped: Int = 0,
    /** Devices with a stored SecureOn password (IDs only; zadání 39). */
    val secureOnIds: Set<String> = emptySet(),
    /** The encrypted SecureOn store could not be read; devices may have a password that cannot be used now. */
    val secureOnFailed: Boolean = false,
)
