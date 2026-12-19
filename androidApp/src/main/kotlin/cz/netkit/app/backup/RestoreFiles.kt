package cz.netkit.app.backup

import android.content.Context
import cz.netkit.shared.lan.INVENTORY_BYTES
import cz.netkit.app.ssh.readBytesBounded
import cz.netkit.shared.settings.AppLanguage
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal enum class ConfigFile(val filename: String) {
    SSH("ssh.json"), WOL("wol-devices.json"), LAN("lan-tools.json"), SPEED("speedtest.json"), SETTINGS("settings.json"),
    INVENTORY("lan-inventory.json");

    fun resolve(context: Context): File = RestoreFiles(context).resolve(this)
}

internal class StaleBackupPreview : Exception()

/**
 * DataStore instances own their paths for the life of a process. Stage new files beside the
 * stores, then switch a single map at cold start, before creating any DataStore or ViewModel.
 * Each generation contains only the stores that changed. Old paths stay usable until activation.
 */
internal class RestoreFiles(private val files: File, private val privateDir: File) {
    constructor(context: Context) : this(context.filesDir, context.noBackupFilesDir)

    private val root = privateDir.resolve("configuration-restore")
    private val active = root.resolve("active.json")
    private val pending = root.resolve("pending.json")
    private val mapReset = root.resolve("map-reset.flag")

    @Serializable private data class Active(val id: String, val locations: Map<ConfigFile, String>)
    @Serializable private data class Pending(val id: String, val before: Map<ConfigFile, String>,
        val after: Map<ConfigFile, String>, val oldLanguage: AppLanguage?, val language: AppLanguage?,
        val detachedRefs: Set<String>)

    /**
     * Every store resolves its path here, so a damaged map must never stop the app (revize 51, kolo 2):
     * set it aside, fall back to the default store paths and leave a one-time flag for Settings.
     * Generation directories stay on disk until the next confirmed restore cleans them up.
     */
    private fun locations(): Active = synchronized(lock) {
        if (!active.exists()) return Active("", emptyMap())
        try {
            Json.decodeFromString<Active>(active.readBytes().decodeToString(throwOnInvalidSequence = true)).also { map ->
                (map.locations.values + map.id.takeIf { it.isNotEmpty() }).filterNotNull().forEach(::generation)
            }
        } catch (_: Exception) {
            val aside = root.resolve("active.corrupt-${System.currentTimeMillis()}.json")
            if (!active.renameTo(aside)) active.delete()
            try { mapReset.createNewFile() } catch (_: java.io.IOException) { }
            Active("", emptyMap())
        }
    }

    /** Check the map before any store exists; true once after a damaged map was set aside. */
    fun recoverDamagedMap(): Boolean = synchronized(lock) {
        locations()
        mapReset.exists().also { if (it) mapReset.delete() }
    }

    private fun generation(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return root.resolve(id)
    }

    private fun legacy(key: ConfigFile) = if (key == ConfigFile.SPEED) privateDir.resolve(key.filename)
        else files.resolve("datastore").resolve(key.filename)

    fun resolve(key: ConfigFile): File =
        locations().locations[key]?.let { generation(it).resolve(key.filename) } ?: legacy(key)

    private fun digest(bytes: ByteArray) = java.util.Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
    // A restore invalidates the vault entries of imported IDs, even when the binding matches.
    // The sidecar becomes visible in the very same switch as the restored device list.
    fun wolRevocations(): File? = locations().locations[ConfigFile.WOL]?.let { generation(it).resolve("forget-wol.json") }

    fun stamp(bytes: ByteArray?) = bytes?.let(::digest) ?: "absent"
    fun contents(key: ConfigFile): ByteArray? = resolve(key).let { file ->
        if (!file.exists()) null else file.inputStream().use { stream ->
            if (key == ConfigFile.INVENTORY) stream.readBytesBounded(INVENTORY_BYTES) else stream.readBoundedConfig()
        }
    }

    private fun syncDirectory(dir: File) = FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
    private fun write(file: File, bytes: ByteArray) = FileOutputStream(file).use { it.write(bytes); it.fd.sync() }
    private fun publish(file: File, text: String) {
        val temp = File.createTempFile("publish", ".tmp", root)
        try {
            write(temp, text.encodeToByteArray())
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            syncDirectory(root)
        } finally { temp.delete() }
    }

    fun stage(before: Map<ConfigFile, String>, replacements: Map<ConfigFile, ByteArray>,
        oldLanguage: AppLanguage?, language: AppLanguage?, importedWolIds: Set<String> = emptySet(),
        detachedRefs: Set<String> = emptySet()) = synchronized(lock) {
        check(!pending.exists())
        require(replacements.keys.all { it in before })
        if (before.any { (key, hash) -> stamp(contents(key)) != hash }) throw StaleBackupPreview()
        check(root.isDirectory || root.mkdirs())
        val id = UUID.randomUUID().toString()
        val dir = generation(id)
        check(dir.mkdir())
        try {
            replacements.forEach { (key, data) -> write(dir.resolve(key.filename), data) }
            if (ConfigFile.WOL in replacements) {
                val outstanding = wolRevocations()?.takeIf { it.exists() }?.let { Json.decodeFromString<Set<String>>(it.readText()) }.orEmpty()
                val ids = importedWolIds + outstanding
                if (ids.isNotEmpty()) write(dir.resolve("forget-wol.json"), Json.encodeToString(ids).encodeToByteArray())
            }
            syncDirectory(dir)
            publish(pending, Json.encodeToString(Pending(id, before, replacements.mapValues { digest(it.value) }, oldLanguage, language, detachedRefs)))
        } finally {
            // A failed prepare has no committed owner. Never remove a published generation.
            if (!pending.exists()) dir.deleteRecursively()
        }
    }

    /** Idempotent after interruption on either side of the atomic move or the Android locale setter. */
    fun activate(currentLanguage: () -> AppLanguage?, forgetSsh: (Set<String>) -> Unit = {}, setLanguage: (AppLanguage) -> Unit): Boolean? = synchronized(lock) {
        if (!pending.exists()) return null
        val request = Json.decodeFromString<Pending>(pending.readText())
        val previous = locations()
        if (previous.id != request.id) {
            val fresh = request.before.all { (key, hash) -> stamp(contents(key)) == hash } &&
                (request.language == null || request.oldLanguage == currentLanguage()) &&
                request.after.all { (key, hash) -> generation(request.id).resolve(key.filename).let { file ->
                    file.isFile && file.inputStream().use { digest(it.readBoundedConfig()) } == hash
                } }
            if (!fresh) {
                Files.delete(pending.toPath())
                generation(request.id).deleteRecursively()
                return false
            }
            val locations = previous.locations + request.after.keys.associateWith { request.id }
            publish(active, Json.encodeToString(Active(request.id, locations)))
        }
        request.language?.takeIf { it != currentLanguage() }?.let(setLanguage)
        if (request.detachedRefs.isNotEmpty()) forgetSsh(request.detachedRefs)
        Files.delete(pending.toPath())
        syncDirectory(root)
        // The atomic switch is durable. Discard retired copies of private configuration.
        val current = locations().locations
        current.keys.forEach { legacy(it).delete() }
        root.listFiles()?.filter { it.isDirectory && runCatching { UUID.fromString(it.name) }.isSuccess }?.forEach { dir ->
            ConfigFile.entries.filter { current[it] != dir.name }.forEach { dir.resolve(it.filename).delete() }
            if (current[ConfigFile.WOL] != dir.name) dir.resolve("forget-wol.json").delete()
            dir.delete() // Only empty directories are removed.
        }
        true
    }

    private companion object { val lock = Any() }
}

private fun java.io.InputStream.readBoundedConfig() = readBytesBounded(4 * 1024 * 1024)
