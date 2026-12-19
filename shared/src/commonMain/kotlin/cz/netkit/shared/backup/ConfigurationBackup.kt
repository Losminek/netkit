package cz.netkit.shared.backup

import cz.netkit.shared.json.JSON_MAX_DEPTH
import cz.netkit.shared.json.jsonNestingDepth
import cz.netkit.shared.lan.*
import cz.netkit.shared.settings.AppColorScheme
import cz.netkit.shared.settings.AppLanguage
import cz.netkit.shared.settings.AppSettings
import cz.netkit.shared.settings.ThemeMode
import cz.netkit.shared.speed.*
import cz.netkit.shared.ssh.*
import cz.netkit.shared.wol.*
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

const val BACKUP_FORMAT = "netkit-backup-v1"
const val BACKUP_BYTES = 4 * 1024 * 1024
const val BACKUP_FILE_BYTES = 6 * 1024 * 1024

const val BACKUP_ENCRYPTED_FORMAT = "netkit-backup-encrypted-v1"
const val BACKUP_KDF = "PBKDF2-HMAC-SHA256"
const val BACKUP_CIPHER = "AES-256-GCM"
const val BACKUP_ROUNDS = 600_000

@Serializable
data class BackupEnvelope(val format: String, val kdf: String, val iterations: Int, val cipher: String,
    val salt: String, val iv: String, val ciphertext: String)

fun encryptedBackup(bytes: ByteArray): Boolean = when (backupDocument(bytes, BACKUP_FILE_BYTES)["format"]) {
    JsonPrimitive(BACKUP_ENCRYPTED_FORMAT) -> true
    JsonPrimitive(BACKUP_FORMAT) -> false
    else -> throw IllegalArgumentException("format")
}

fun encodeEnvelope(salt: String, iv: String, ciphertext: String) = Json.encodeToString(BackupEnvelope(
    BACKUP_ENCRYPTED_FORMAT, BACKUP_KDF, BACKUP_ROUNDS, BACKUP_CIPHER, salt, iv, ciphertext)).encodeToByteArray()

fun decodeEnvelope(bytes: ByteArray): BackupEnvelope {
    val envelope = Json.decodeFromJsonElement<BackupEnvelope>(backupDocument(bytes, BACKUP_FILE_BYTES))
    require(envelope.format == BACKUP_ENCRYPTED_FORMAT && envelope.kdf == BACKUP_KDF &&
        envelope.iterations == BACKUP_ROUNDS && envelope.cipher == BACKUP_CIPHER)
    require(envelope.salt.length == 24 && envelope.iv.length == 16 &&
        envelope.ciphertext.length in 24..((BACKUP_BYTES + 16 + 2) / 3 * 4))
    return envelope
}

enum class BackupSection { SSH, TELNET, SERIAL, SNIPPETS, FORWARDS, KNOWN_HOSTS, WOL, TOOLS, FAVORITES, SERVERS, SETTINGS, INVENTORY }

@Serializable
data class ForwardSettings(val profile: String, val local: List<SshLocalForward>, val dynamicPort: Int?,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER) val tunnelOnly: Boolean = false)

// Only these fields cross the backup boundary. Never serialize a whole application store.
@Serializable
data class BackupTools(val count: String, val seconds: String, val payload: String, val df: Boolean,
    val subnetInput: String?, val ports: String, val mask: MaskInterpretation)
@Serializable
data class BackupServers(val libreSpeed: String?, val iperfHost: String, val iperfPort: Int)
/**
 * Settings section. [colorScheme] and [pureBlack] came with 2.1.0 (zadání 55 §3): a backup written
 * before has neither field and restores the defaults (NetKit, Čistě černá off).
 */
@Serializable
data class BackupSettings(val theme: ThemeMode, val language: AppLanguage, val keepScreenOn: Boolean,
    val colorScheme: AppColorScheme = AppColorScheme.NETKIT, val pureBlack: Boolean = false)

/** The backed-up part of [AppSettings] next to the app language, which the system stores. */
fun AppSettings.toBackup(language: AppLanguage): BackupSettings =
    BackupSettings(theme, language, keepScreenOn, colorScheme, pureBlack)

/** [this] settings file with the restored [backup] fields; the language is not in the file. */
fun AppSettings.restoredFrom(backup: BackupSettings): AppSettings =
    copy(theme = backup.theme, keepScreenOn = backup.keepScreenOn, colorScheme = backup.colorScheme, pureBlack = backup.pureBlack)

/** Whether restoring [after] over [before] changes the settings file (everything but the language). */
fun settingsFileChanges(before: BackupSettings, after: BackupSettings): Boolean =
    before.copy(language = after.language) != after

@Serializable
data class ConfigurationBackup(
    val format: String,
    val ssh: JsonObject, // Existing SSH v2 schema, including alias-scoped snippets.
    val consoles: List<ConsoleProfile>,
    val forwards: List<ForwardSettings>,
    val knownHosts: List<TrustedHostKey>,
    val wol: JsonObject,
    val tools: BackupTools,
    val favorites: List<FavoriteTarget>,
    val servers: BackupServers,
    val settings: BackupSettings,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER) val inventory: List<InventoryNetwork>? = null,
)

private val wire = Json { encodeDefaults = true }

fun backupDocument(bytes: ByteArray, limit: Int): JsonObject {
    require(bytes.size <= limit)
    val text = bytes.decodeToString(throwOnInvalidSequence = true)
    require(jsonNestingDepth(text) <= JSON_MAX_DEPTH)
    return wire.parseToJsonElement(text).jsonObject
}

class BackupContainsCredential : IllegalArgumentException()

// Free-text fields may contain pasted configuration. Catch recognizable credential assignments
// in addition to the wire field allowlists. A bare arbitrary string cannot be classified reliably.
private val credentialText = Regex(
    """-----BEGIN [^-]*PRIVATE KEY-----|\b(?:password|passwd|passphrase|api[_-]?key|token|community|secret)\s*[:=]\s*\S|\bsnmp-server\s+community\s+\S|\bauthorization:\s*(?:basic|bearer)\s+\S""",
    RegexOption.IGNORE_CASE,
)

private fun containsCredential(text: String): Boolean {
    val authority = text.substringAfter("://", "").takeWhile { it != '/' && !it.isWhitespace() }
    return credentialText.containsMatchIn(text) || '@' in authority && ':' in authority.substringBefore('@')
}

/** A broadcast SSID is outside the user's control. Start with a neutral label if it resembles a credential. */
fun initialInventoryLabel(ssid: String): String =
    inventoryText(ssid, 64).takeUnless { it.isBlank() || containsCredential(it) } ?: "Wi-Fi"

private fun checkPortableText(backup: ConfigurationBackup) {
    fun checkText(text: String) {
        if (containsCredential(text)) throw BackupContainsCredential()
    }
    fun check(value: JsonElement) {
        when (value) {
            is JsonObject -> value.values.forEach(::check)
            is JsonArray -> value.forEach(::check)
            is JsonPrimitive -> if (value.isString) checkText(value.content)
        }
    }
    check(wire.encodeToJsonElement(backup.copy(inventory = null)))
    for (network in backup.inventory.orEmpty()) {
        checkText(network.label)
        for (device in network.devices) {
            checkText(device.alias)
            checkText(device.note)
        }
    }
}

fun configurationBackup(ssh: SshData, devices: List<WolDevice>, tools: BackupTools, favorites: List<FavoriteTarget>,
    servers: BackupServers, settings: BackupSettings): ConfigurationBackup {
    require(ssh.profiles.all { resolveSshJumpChain(ssh.profiles, it) is SshJumpResolution.Chain })
    val ids = ssh.profiles.map { it.id }.toSet()
    require(ssh.snippets.all { it.profileId == null || it.profileId in ids })
    // Query strings and fragments of manually starred URLs can contain access tokens.
    val portable = favorites.map { it.copy(value = it.value.substringBefore('?').substringBefore('#')) }
    return ConfigurationBackup(BACKUP_FORMAT,
        backupDocument(encodeSshProfileExport(ssh, "netkit-backup"), SSH_PROFILE_IMPORT_LIMIT),
        ssh.consoles.map { it.copy(skipTelnetWarning = false) },
        ssh.profiles.map { ForwardSettings(it.name, it.localForwards, it.dynamicForwardPort, it.tunnelOnly) },
        ssh.hostKeys, backupDocument(encodeWolExport(devices), WOL_TRANSFER_LIMIT), tools.portable(),
        ToolTargets(favorites = portable).normalized().favorites, servers, settings)
}

/** Defaults of the LAN tool forms (`PingFields`, `LanToolPreferences`); one source for the app and the backup. */
const val TOOL_DEFAULT_PING_COUNT = ""
const val TOOL_DEFAULT_PING_SECONDS = "1"
const val TOOL_DEFAULT_PING_PAYLOAD = "16"
const val TOOL_DEFAULT_PORTS = "22,80,443,445,3389,8080"

/**
 * Tool preferences keep half-edited forms (`1e0` as an interval, a port list with a letter). [decodeBackup] accepts
 * only the characters a form can hold, so such a draft used to fail the export of every section (revize 69 V5).
 * A number the form understands in another notation (`1e0`) is written out plainly; any other field outside that
 * set falls back to the form's default, which a restore can use as is. Valid drafts stay as typed.
 */
fun BackupTools.portable(): BackupTools {
    fun digits(value: String, default: String) = value.takeIf { it.length <= 8 && it.all { c -> c in '0'..'9' } } ?: default
    val plainSeconds = seconds.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }?.toString()
    return copy(
        count = digits(count, TOOL_DEFAULT_PING_COUNT),
        payload = digits(payload, TOOL_DEFAULT_PING_PAYLOAD),
        seconds = listOf(seconds, plainSeconds).firstOrNull { it != null && it.length <= 16 && it.all { c -> c in "0123456789.," } }
            ?: TOOL_DEFAULT_PING_SECONDS,
        ports = ports.takeIf { it.length <= 4096 && it.all { c -> c in "0123456789,- " } } ?: TOOL_DEFAULT_PORTS,
        subnetInput = subnetInput?.takeIf { it.length <= 128 && it.all { c -> c in "0123456789./ " } },
    )
}

class BackupTooLarge : IllegalArgumentException()

fun encodeBackup(backup: ConfigurationBackup): ByteArray =
    wire.encodeToString(backup).encodeToByteArray().also {
        if (it.size > BACKUP_BYTES) throw BackupTooLarge()
        decodeBackup(it)
    }

class ValidatedBackup internal constructor(val file: ConfigurationBackup, val profiles: SshProfileImport, val devices: List<WolDevice>)

fun decodeBackup(bytes: ByteArray): ValidatedBackup {
    val root = backupDocument(bytes, BACKUP_BYTES)
    val file = wire.decodeFromJsonElement<ConfigurationBackup>(root)
    require(file.format == BACKUP_FORMAT && file.ssh["format"] == JsonPrimitive("netkit-ssh-profiles") &&
        file.ssh["schema"] == JsonPrimitive(2))
    val profiles = decodeSshProfileImport(file.ssh.toString().encodeToByteArray())
    require(profiles.skipped.isEmpty())
    val aliases = profiles.profiles.map { it.alias }.toSet()
    require(profiles.profiles.all { it.proxyJump == null || it.proxyJump in aliases })
    require(file.forwards.map { it.profile }.toSet() == aliases && file.forwards.size == aliases.size)
    require(file.forwards.all { validSshForwards(it.local, it.dynamicPort) && (!it.tunnelOnly || it.local.isNotEmpty() || it.dynamicPort != null) })
    require(SshData(consoles = file.consoles, hostKeys = file.knownHosts).valid())
    require(file.consoles.none { it.skipTelnetWarning })
    require(file.knownHosts.all { it.fingerprint.length <= 128 && it.algorithm.length in 1..64 && it.endpoint.none(Char::isISOControl) &&
        it.publicKey.all { c -> c.isLetterOrDigit() && c.code < 128 || c in "+/=" } })
    require(file.favorites == ToolTargets(favorites = file.favorites).normalized().favorites &&
        file.favorites.none { '?' in it.value || '#' in it.value })
    with(file.servers) {
        require(libreSpeed == null || checkLibreSpeedUrl(libreSpeed) is LibreSpeedUrlCheck.Valid)
        require((iperfHost.isEmpty() || validIperf3Host(iperfHost)) && iperfPort in 1..65535)
    }
    // Tool preferences include partially edited forms. Preserve bounded numeric drafts as entered.
    with(file.tools) {
        require(count.length <= 8 && count.all { it in '0'..'9' })
        require(payload.length <= 8 && payload.all { it in '0'..'9' })
        require(seconds.length <= 16 && seconds.all { it in "0123456789.," })
        require(ports.length <= 4096 && ports.all { it in "0123456789,- " })
        require(subnetInput == null || subnetInput.length <= 128 && subnetInput.all { it in "0123456789./ " })
    }
    val devices = decodeWolImport(file.wol.toString().encodeToByteArray())
    file.inventory?.let { encodeInventory(LanInventory(1, it, emptyMap())) }
    checkPortableText(file)
    return ValidatedBackup(file, profiles, devices)
}
