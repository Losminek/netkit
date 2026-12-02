package cz.netkit.shared.wol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One stored SecureOn password (zadání 39 §2.5) and the device it was set for. [binding] is
 * [secureOnBinding] of that device when the owner typed the password (or edited it locally):
 * MAC, target mode, custom target and port. A password is used only while the device still has
 * the same binding, so a device replaced under the same ID (import) never gets another card's password.
 */
class SecureOnEntry(val password: ByteArray, val binding: String) {
    init { require((password.size == 4 || password.size == 6) && binding.isNotEmpty() && binding.length <= 600) }
    override fun equals(other: Any?): Boolean = other is SecureOnEntry && password.contentEquals(other.password) && binding == other.binding
    override fun hashCode(): Int = password.contentHashCode() * 31 + binding.hashCode()
    /** Never prints the password. */
    override fun toString(): String = "SecureOnEntry(binding=$binding, password=***)"
}

/** Identity of a device for its SecureOn password: normalized MAC, target mode, custom target (lower case) and port. */
fun secureOnBinding(device: WolDevice): String =
    listOf(parseMac(device.mac)?.toString() ?: device.mac.uppercase(), device.targetMode.name,
        device.customTarget.orEmpty().trim().lowercase(), device.port.toString()).joinToString("|")

/** Password for [device] only when its entry is bound to the same MAC and target; otherwise null. */
fun secureOnPasswordFor(device: WolDevice, vault: Map<String, SecureOnEntry>): ByteArray? =
    vault[device.id]?.takeIf { it.binding == secureOnBinding(device) }?.password

/**
 * Encrypted SecureOn entries by device ID. Platform code encrypts the bytes of
 * [encodeSecureOnVault] (Android Keystore AES-GCM); this layer never sees ciphertext.
 * [load] returns an empty map when nothing was stored and throws when the stored data cannot be read.
 */
interface WolSecureOnStore {
    suspend fun load(): Map<String, SecureOnEntry>
    suspend fun save(entries: Map<String, SecureOnEntry>)
}

@Serializable private data class SecureOnVaultEntry(val h: String, val b: String)
@Serializable private data class SecureOnVault(val v: Int, val p: Map<String, SecureOnVaultEntry>)
private val vaultJson = Json { ignoreUnknownKeys = false }
const val SECURE_ON_VAULT_MAX_BYTES = 262_144
/** Version 2 binds each password to its device (revize 39/1); v1 existed only in the unreleased branch. */
private const val SECURE_ON_VAULT_VERSION = 2

fun encodeSecureOnVault(entries: Map<String, SecureOnEntry>): ByteArray {
    require(entries.keys.all { it.isNotEmpty() && it.length <= 256 })
    val encoded = entries.mapValues { (_, entry) ->
        SecureOnVaultEntry(entry.password.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }, entry.binding)
    }
    return vaultJson.encodeToString(SecureOnVault.serializer(), SecureOnVault(SECURE_ON_VAULT_VERSION, encoded)).encodeToByteArray()
        .also { require(it.size <= SECURE_ON_VAULT_MAX_BYTES) }
}

/** Strict: any malformed entry rejects the whole vault (IllegalArgumentException), nothing is salvaged silently. */
fun decodeSecureOnVault(bytes: ByteArray): Map<String, SecureOnEntry> {
    require(bytes.size <= SECURE_ON_VAULT_MAX_BYTES)
    val vault = try { vaultJson.decodeFromString(SecureOnVault.serializer(), bytes.decodeToString(throwOnInvalidSequence = true)) }
        catch (error: Exception) { throw IllegalArgumentException("SECURE_ON_VAULT", error) }
    require(vault.v == SECURE_ON_VAULT_VERSION)
    return vault.p.mapValues { (id, entry) ->
        val hex = entry.h
        require(id.isNotEmpty() && id.length <= 256 && (hex.length == 8 || hex.length == 12) && hex.all { it in '0'..'9' || it in 'a'..'f' })
        SecureOnEntry(ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }, entry.b)
    }
}

/**
 * Fail-closed password lookup for sending (revize 39/2–3, used by the app and the widget):
 * - an entry bound to the device's current MAC/target/port → its password;
 * - an entry bound to another configuration → [SendFailure.SECURE_ON_UNAVAILABLE], nothing is sent;
 * - no entry → plain packet, unless [expectProtected] (default: the device's persistent
 *   [WolDevice.secureOnRequired]) → blocked;
 * - unreadable store → blocked when [protectedOnFailure] (default: the same flag), otherwise plain.
 */
suspend fun secureOnPasswordForSend(device: WolDevice, store: WolSecureOnStore?, protectedOnFailure: Boolean = device.secureOnRequired,
    expectProtected: Boolean = device.secureOnRequired): ByteArray? {
    if (store == null) {
        if (device.secureOnRequired) throw PacketSendException(SendFailure.SECURE_ON_UNAVAILABLE)
        return null
    }
    val vault = try { store.load() }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (error: Exception) {
        if (protectedOnFailure) throw PacketSendException(SendFailure.SECURE_ON_UNAVAILABLE, error)
        return null
    }
    if (vault[device.id] == null) {
        if (expectProtected) throw PacketSendException(SendFailure.SECURE_ON_UNAVAILABLE)
        return null
    }
    return secureOnPasswordFor(device, vault) ?: throw PacketSendException(SendFailure.SECURE_ON_UNAVAILABLE)
}

