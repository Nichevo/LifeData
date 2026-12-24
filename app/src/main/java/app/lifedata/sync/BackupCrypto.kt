package app.lifedata.sync

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase-based encryption for backups: PBKDF2-SHA256 (310k rounds) -> AES-256-GCM.
 *
 * File layout: "LDB2" | salt(16) | nonce prefix(7) | pieces. Each piece is up to 1 MB of data, sealed
 * on its own with its number and whether it's the last in its nonce, so pieces can't be left out,
 * swapped or cut off unnoticed. That way years of data never have to fit in memory at once. Backups
 * from before that ("LDB1" | salt(16) | iv(12) | everything in one piece) can still be opened.
 * Without the passphrase the backup can't be read, by Dropbox or anyone else.
 */
object BackupCrypto {
    private const val MAGIC = "LDB2"
    private const val MAGIC_ONE_PIECE = "LDB1"
    private const val ROUNDS = 310_000
    private const val PIECE = 1 shl 20
    private const val TAG = 16

    fun encrypt(from: InputStream, to: OutputStream, passphrase: CharArray) {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val prefix = ByteArray(7).also(rnd::nextBytes)
        val key = key(passphrase, salt)
        to.write(MAGIC.toByteArray()); to.write(salt); to.write(prefix)
        var piece = ByteArray(PIECE); var size = from.fill(piece)
        var next = ByteArray(PIECE); var number = 0
        while (true) {
            val nextSize = if (size == PIECE) from.fill(next) else 0
            to.write(cipher(Cipher.ENCRYPT_MODE, key, nonce(prefix, number, last = nextSize == 0)).doFinal(piece, 0, size))
            if (nextSize == 0) return
            piece = next.also { next = piece }; size = nextSize; number++
        }
    }

    /** Throws if the passphrase is wrong or the file was changed. Until it returns, what's in [to] is not to be trusted. */
    fun decrypt(from: InputStream, to: OutputStream, passphrase: CharArray) {
        val input = DataInputStream(from)
        fun take(n: Int) = try { ByteArray(n).also(input::readFully) } catch (e: EOFException) { throw IllegalArgumentException("Not a LifeData backup", e) }
        when (String(take(4), Charsets.ISO_8859_1)) {
            MAGIC_ONE_PIECE -> {
                val key = key(passphrase, take(16))
                to.write(cipher(Cipher.DECRYPT_MODE, key, take(12)).doFinal(input.readBytes()))
            }
            MAGIC -> {
                val key = key(passphrase, take(16)); val prefix = take(7)
                var piece = ByteArray(PIECE + TAG); var size = input.fill(piece)
                var next = ByteArray(PIECE + TAG); var number = 0
                while (true) {
                    if (size < TAG) throw AEADBadTagException("The backup is cut short")
                    val nextSize = if (size == piece.size) input.fill(next) else 0
                    to.write(cipher(Cipher.DECRYPT_MODE, key, nonce(prefix, number, last = nextSize == 0)).doFinal(piece, 0, size))
                    if (nextSize == 0) return
                    piece = next.also { next = piece }; size = nextSize; number++
                }
            }
            else -> throw IllegalArgumentException("Not a LifeData backup")
        }
    }

    /** Encrypts [from] into the file [to]. */
    fun encrypt(from: File, to: File, passphrase: CharArray) =
        from.inputStream().use { i -> to.outputStream().buffered().use { o -> encrypt(i, o, passphrase) } }

    fun decrypt(from: File, to: File, passphrase: CharArray) =
        from.inputStream().buffered().use { i -> to.outputStream().use { o -> decrypt(i, o, passphrase) } }

    /** Reads until [into] is full or there's no more; returns how much was read. */
    private fun InputStream.fill(into: ByteArray): Int {
        var n = 0
        while (n < into.size) { val r = read(into, n, into.size - n); if (r < 0) break; n += r }
        return n
    }

    private fun nonce(prefix: ByteArray, number: Int, last: Boolean) =
        ByteBuffer.allocate(12).put(prefix).putInt(number).put(if (last) 1 else 0).array()

    private fun cipher(mode: Int, key: SecretKeySpec, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(TAG * 8, nonce)) }

    private fun key(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = f.generateSecret(PBEKeySpec(passphrase, salt, ROUNDS, 256)).encoded
        return SecretKeySpec(bytes, "AES")
    }
}
