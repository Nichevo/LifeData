package app.lifedata.sync

import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase-based encryption for backups: PBKDF2-SHA256 (310k rounds) -> AES-256-GCM.
 * File layout: "LDB1" | salt(16) | iv(12) | ciphertext+tag.
 * Without the passphrase the backup can't be read, by Dropbox or anyone else.
 */
object BackupCrypto {
    private val MAGIC = "LDB1".toByteArray()
    private const val ROUNDS = 310_000

    fun encrypt(plain: ByteArray, passphrase: CharArray): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val iv = ByteArray(12).also(rnd::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(passphrase, salt), GCMParameterSpec(128, iv))
        return ByteArrayOutputStream().apply {
            write(MAGIC); write(salt); write(iv); write(c.doFinal(plain))
        }.toByteArray()
    }

    /** Throws if the passphrase is wrong or the file was changed. */
    fun decrypt(data: ByteArray, passphrase: CharArray): ByteArray {
        require(data.size > 32 && data.copyOfRange(0, 4).contentEquals(MAGIC)) { "Not a LifeData backup" }
        val salt = data.copyOfRange(4, 20)
        val iv = data.copyOfRange(20, 32)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(passphrase, salt), GCMParameterSpec(128, iv))
        return c.doFinal(data, 32, data.size - 32)
    }

    private fun key(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = f.generateSecret(PBEKeySpec(passphrase, salt, ROUNDS, 256)).encoded
        return SecretKeySpec(bytes, "AES")
    }
}
