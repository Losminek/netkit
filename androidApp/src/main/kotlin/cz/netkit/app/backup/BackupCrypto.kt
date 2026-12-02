package cz.netkit.app.backup

import cz.netkit.shared.backup.*
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal class BackupAuthenticationFailed : Exception()
internal object BackupCrypto {
    private val random = SecureRandom()

    private fun crypt(mode: Int, input: ByteArray, password: CharArray, salt: ByteArray, iv: ByteArray): ByteArray {
        require(salt.size == 16 && iv.size == 12 && password.size in 1..1024)
        val spec = PBEKeySpec(password, salt, BACKUP_ROUNDS, 256)
        val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD("$BACKUP_ENCRYPTED_FORMAT|$BACKUP_KDF|$BACKUP_ROUNDS|$BACKUP_CIPHER".encodeToByteArray())
            cipher.doFinal(input)
        } catch (_: BadPaddingException) { throw BackupAuthenticationFailed() }
        finally { key.fill(0) }
    }

    fun seal(plain: ByteArray, password: CharArray): ByteArray {
        require(plain.size <= BACKUP_BYTES)
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val b64 = Base64.getEncoder()
        return encodeEnvelope(b64.encodeToString(salt), b64.encodeToString(iv),
            b64.encodeToString(crypt(Cipher.ENCRYPT_MODE, plain, password, salt, iv)))
    }

    fun open(bytes: ByteArray, password: CharArray): ByteArray {
        val header = decodeEnvelope(bytes)
        val b64 = Base64.getDecoder()
        val cipher = b64.decode(header.ciphertext)
        require(cipher.size in 16..BACKUP_BYTES + 16)
        return crypt(Cipher.DECRYPT_MODE, cipher, password, b64.decode(header.salt), b64.decode(header.iv))
    }
}
