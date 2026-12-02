package cz.netkit.app.backup

import cz.netkit.shared.backup.*
import java.util.Base64
import kotlin.test.*
import kotlinx.serialization.json.*

class BackupCryptoTest {
    @Test fun authenticatedRoundTripUsesFreshSaltAndNonceAndRejectsTampering() {
        val pass = java.util.UUID.randomUUID().toString().toCharArray()
        val plain = """{"format":"netkit-backup-v1"}""".encodeToByteArray()
        val sealed = BackupCrypto.seal(plain, pass)
        val header = backupDocument(sealed, BACKUP_FILE_BYTES)
        val second = backupDocument(BackupCrypto.seal(plain, pass), BACKUP_FILE_BYTES)
        assertFalse(encryptedBackup(plain))
        assertTrue(encryptedBackup(sealed))
        assertEquals(JsonPrimitive(600000), header["iterations"])
        for ((key, size) in mapOf("salt" to 16, "iv" to 12)) {
            assertEquals(size, Base64.getDecoder().decode(header.getValue(key).jsonPrimitive.content).size)
            assertNotEquals(header[key], second[key])
        }
        assertContentEquals(plain, BackupCrypto.open(sealed, pass))
        assertFailsWith<BackupAuthenticationFailed> { BackupCrypto.open(sealed, pass.reversedArray()) }
        val payload = Base64.getDecoder().decode(header.getValue("ciphertext").jsonPrimitive.content)
        payload[0] = payload[0].inc()
        fun modified(key: String, value: JsonElement) = JsonObject(header + (key to value)).toString().encodeToByteArray()
        assertFailsWith<BackupAuthenticationFailed> {
            BackupCrypto.open(modified("ciphertext", JsonPrimitive(Base64.getEncoder().encodeToString(payload))), pass)
        }
        for ((key, value) in mapOf("iterations" to JsonPrimitive(Int.MAX_VALUE), "iv" to JsonPrimitive(""),
            "format" to JsonPrimitive("future"), "kdf" to JsonPrimitive("other"), "extra" to JsonPrimitive(1)))
            assertFailsWith<IllegalArgumentException> { BackupCrypto.open(modified(key, value), pass) }
    }
}
