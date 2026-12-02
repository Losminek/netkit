package cz.netkit.app.wol

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import cz.netkit.app.ssh.AndroidSecretStore
import cz.netkit.shared.wol.SecureOnEntry
import cz.netkit.shared.wol.WolSecureOnStore
import cz.netkit.shared.wol.decodeSecureOnVault
import cz.netkit.shared.wol.encodeSecureOnVault

/**
 * SecureOn passwords (zadání 39 §2.5) in the same encrypted store as SSH secrets: one AES-GCM
 * ciphertext under a non-exportable Android Keystore key (namespace `wol`, `noBackupFilesDir`).
 * The device list ([AndroidDeviceStore]) and its JSON/CSV export never contain them.
 */
class AndroidWolSecureOnStore(private val secrets: AndroidSecretStore, private val revocations: File? = null) : WolSecureOnStore {
    private suspend fun revokeImported() = withContext(Dispatchers.IO) {
        val file = revocations?.takeIf { it.exists() } ?: return@withContext
        val ids = Json.decodeFromString<Set<String>>(file.readText())
        val current = read()
        if (current.keys.any { it in ids }) write(current - ids)
        java.nio.file.Files.delete(file.toPath())
    }

    override suspend fun load() = lock.withLock {
        revokeImported()
        read()
    }

    override suspend fun save(entries: Map<String, SecureOnEntry>) = lock.withLock {
        revokeImported()
        write(entries)
    }

    private suspend fun read(): Map<String, SecureOnEntry> = secrets.get(REFERENCE)?.let { bytes ->
        try { decodeSecureOnVault(bytes) } finally { bytes.fill(0) }
    } ?: emptyMap()

    private suspend fun write(entries: Map<String, SecureOnEntry>) {
        if (entries.isEmpty()) { secrets.delete(REFERENCE); return }
        val bytes = encodeSecureOnVault(entries)
        try { secrets.put(REFERENCE, bytes) } finally { bytes.fill(0) }
    }

    private companion object {
        const val REFERENCE = "wol-secureon"
        val lock = Mutex()
    }
}
