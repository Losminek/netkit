package cz.netkit.app.backup

import android.content.Context
import androidx.datastore.core.Serializer
import cz.netkit.app.lan.*
import cz.netkit.app.settings.AppLanguageSystem
import cz.netkit.app.settings.AppSettingsSerializer
import cz.netkit.app.ssh.SshCrypto
import cz.netkit.app.ssh.SshDataSerializer
import cz.netkit.app.wol.DeviceEnvelope
import cz.netkit.app.wol.DeviceSerializer
import cz.netkit.shared.backup.*
import cz.netkit.shared.lan.*
import cz.netkit.shared.settings.*
import cz.netkit.shared.speed.*
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class InventoryBackupUnavailable(cause: Exception) : Exception(cause)

internal class BackupSnapshot(val state: ConfigurationState, val stamps: Map<ConfigFile, String>,
    val lan: LanToolPreferences, val speed: SpeedStoreData, val language: AppLanguage?,
    /** The settings file as read; a restore rewrites only the backed-up fields of it. */
    val appSettings: AppSettings = AppSettings()) {
    fun export(includeInventory: Boolean = false) = with(state) {
        encodeBackup(configurationBackup(ssh, devices, tools, favorites, servers, settings)
            .copy(inventory = inventory.networks.takeIf { includeInventory && it.isNotEmpty() }))
    }
}

internal class BackupRepository(private val files: RestoreFiles, private val currentLanguage: () -> AppLanguage?) {
    constructor(app: Context) : this(RestoreFiles(app), { AppLanguageSystem.current(app) })

    suspend fun snapshot(includeInventory: Boolean = true): BackupSnapshot = withContext(Dispatchers.IO) {
        // Hash and decode the same bytes. Each existing writer publishes its file by atomic move.
        val bytes = ConfigFile.entries.filterNot { it == ConfigFile.INVENTORY }.associateWith(files::contents).toMutableMap()
        val inventory = if (includeInventory) try {
            val raw = files.contents(ConfigFile.INVENTORY)
            bytes[ConfigFile.INVENTORY] = raw
            raw?.let(::decodeInventory) ?: LanInventory.empty
        } catch (e: Exception) { throw InventoryBackupUnavailable(e) } else LanInventory.empty
        suspend fun <T> read(key: ConfigFile, codec: Serializer<T>) =
            bytes[key]?.inputStream()?.use { codec.readFrom(it) } ?: codec.defaultValue
        val ssh = read(ConfigFile.SSH, SshDataSerializer)
        val devices = read(ConfigFile.WOL, DeviceSerializer).devices
        val lan = read(ConfigFile.LAN, LanPreferencesSerializer)
        val speed = bytes[ConfigFile.SPEED]?.let { SpeedStoreCodec.decode(it.decodeToString(throwOnInvalidSequence = true)) } ?: SpeedStoreData()
        val settings = read(ConfigFile.SETTINGS, AppSettingsSerializer)
        val language = currentLanguage()
        BackupSnapshot(ConfigurationState(ssh, devices,
            with(lan) { BackupTools(ping.count, ping.seconds, ping.payload, ping.df, subnetInput, ports, maskInterpretation) },
            lan.targets.favorites, BackupServers(speed.customUrl, speed.iperfHost, speed.iperfPort),
            settings.toBackup(language ?: AppLanguage.SYSTEM), inventory),
            bytes.mapValues { files.stamp(it.value) }, lan, speed, language, settings)
    }

    fun validate(bytes: ByteArray): ValidatedBackup = decodeBackup(bytes).also { backup ->
        for (host in backup.file.knownHosts) {
            val blob = Base64.getDecoder().decode(host.publicKey)
            require(host.fingerprint == SshCrypto.fingerprint(blob))
            require(blob.size >= 5)
            val length = java.nio.ByteBuffer.wrap(blob).int
            require(length in 1..64 && blob.size > 4 + length && blob.decodeToString(4, 4 + length) == host.algorithm)
        }
    }

    fun plan(snapshot: BackupSnapshot, incoming: ValidatedBackup, selected: Set<BackupSection>): RestorePlan =
        planRestore(snapshot.state, incoming, selected) { UUID.randomUUID().toString() }

    suspend fun stage(snapshot: BackupSnapshot, plan: RestorePlan) = withContext(Dispatchers.IO) {
        require(plan.changes.isNotEmpty())
        val after = plan.state
        val before = snapshot.state
        val filesAfter = mutableMapOf<ConfigFile, ByteArray>()
        suspend fun <T> encode(key: ConfigFile, codec: Serializer<T>, value: T) {
            val buffer = ByteArrayOutputStream()
            codec.writeTo(value, buffer)
            filesAfter[key] = buffer.toByteArray()
        }
        if (after.ssh != before.ssh) encode(ConfigFile.SSH, SshDataSerializer, after.ssh)
        if (after.devices != before.devices || plan.forgetSecureOn.isNotEmpty()) encode(ConfigFile.WOL, DeviceSerializer, DeviceEnvelope(2, after.devices))
        if (after.tools != before.tools || after.favorites != before.favorites) with(after.tools) {
            encode(ConfigFile.LAN, LanPreferencesSerializer, snapshot.lan.copy(
                ping = PingFields(count, seconds, payload, df), subnetInput = subnetInput, ports = ports, maskInterpretation = mask,
                targets = snapshot.lan.targets.copy(favorites = after.favorites)))
        }
        if (after.servers != before.servers) with(after.servers) {
            filesAfter[ConfigFile.SPEED] = SpeedStoreCodec.encode(snapshot.speed.copy(customUrl = libreSpeed,
                iperfHost = iperfHost, iperfPort = iperfPort)).encodeToByteArray()
        }
        if (settingsFileChanges(before.settings, after.settings)) {
            encode(ConfigFile.SETTINGS, AppSettingsSerializer, snapshot.appSettings.restoredFrom(after.settings))
        }
        if (after.inventory != before.inventory) filesAfter[ConfigFile.INVENTORY] = encodeInventory(after.inventory)
        val sections = plan.changes.keys
        val touched = buildSet {
            if (sections.any { it in sshSections }) add(ConfigFile.SSH)
            if (BackupSection.WOL in sections) add(ConfigFile.WOL)
            if (BackupSection.TOOLS in sections || BackupSection.FAVORITES in sections) add(ConfigFile.LAN)
            if (BackupSection.SERVERS in sections) add(ConfigFile.SPEED)
            if (BackupSection.INVENTORY in sections) add(ConfigFile.INVENTORY)
            if (BackupSection.SETTINGS in sections) add(ConfigFile.SETTINGS)
        }
        if (BackupSection.SETTINGS in sections && currentLanguage() != snapshot.language) throw StaleBackupPreview()
        val detachedRefs = before.ssh.profiles.mapNotNull { it.secretRef }.toSet() -
            after.ssh.profiles.mapNotNull { it.secretRef }.toSet() - after.ssh.keys.map { it.id }.toSet() -
            after.ssh.profiles.mapNotNull { it.keyRef }.toSet()
        files.stage(snapshot.stamps.filterKeys { it in touched }, filesAfter, snapshot.language,
            after.settings.language.takeIf { BackupSection.SETTINGS in sections && snapshot.language != null }, plan.forgetSecureOn, detachedRefs)
    }

    private companion object {
        val sshSections = setOf(BackupSection.SSH, BackupSection.SERIAL, BackupSection.TELNET, BackupSection.SNIPPETS,
            BackupSection.FORWARDS, BackupSection.KNOWN_HOSTS)
    }
}
