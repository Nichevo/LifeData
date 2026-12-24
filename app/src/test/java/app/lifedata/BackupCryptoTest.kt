package app.lifedata

import app.lifedata.sync.BackupCrypto
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class BackupCryptoTest {
    private val pass get() = "correct horse".toCharArray()
    private val mb = 1 shl 20
    private fun data(size: Int) = Random(1).nextBytes(size)
    private fun seal(b: ByteArray) = ByteArrayOutputStream().also { BackupCrypto.encrypt(b.inputStream(), it, pass) }.toByteArray()
    private fun open(b: ByteArray, with: CharArray = pass) = ByteArrayOutputStream().also { BackupCrypto.decrypt(b.inputStream(), it, with) }.toByteArray()

    @Test fun `what goes in comes out, whatever its size`() {
        for (size in listOf(0, 1, mb - 1, mb, mb + 1, 2 * mb, 3 * mb + 5)) data(size).let { assertContentEquals(it, open(seal(it)), "$size bytes") }
    }

    @Test fun `the wrong passphrase, a cut or a change is refused`() {
        val sealed = seal(data(2 * mb + 100))
        val head = 27; val piece = mb + 16
        assertFailsWith<GeneralSecurityException> { open(sealed, "wrong horse".toCharArray()) }
        // Cut in the middle of a piece, and cleanly between two.
        assertFailsWith<GeneralSecurityException> { open(sealed.copyOf(sealed.size - 10)) }
        assertFailsWith<GeneralSecurityException> { open(sealed.copyOf(head + 2 * piece)) }
        assertFailsWith<GeneralSecurityException> { open(sealed.copyOf(head)) }
        // Two pieces swapped round, and one byte changed.
        val swapped = sealed.copyOf(head) + sealed.copyOfRange(head + piece, head + 2 * piece) + sealed.copyOfRange(head, head + piece) + sealed.copyOfRange(head + 2 * piece, sealed.size)
        assertFailsWith<GeneralSecurityException> { open(swapped) }
        assertFailsWith<GeneralSecurityException> { open(sealed.copyOf().also { it[head + 5] = (it[head + 5] + 1).toByte() }) }
        assertFailsWith<IllegalArgumentException> { open("something else entirely".toByteArray()) }
        assertFailsWith<IllegalArgumentException> { open(ByteArray(2)) }
    }

    @Test fun `backups made before pieces still open`() {
        val plain = data(5000); val salt = data(16); val iv = data(12)
        val key = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pass, salt, 310_000, 256)).encoded, "AES")
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)); doFinal(plain) }
        assertContentEquals(plain, open("LDB1".toByteArray() + salt + iv + sealed))
    }
}
