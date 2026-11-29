package com.pik.app.sync

import kotlinx.coroutines.test.runTest
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncCryptoTest {
    private val crypto = JvmSyncCrypto()

    @Test
    fun pbkdf2KnownAnswer() = runTest {
        // Widely published vectors for PBKDF2-HMAC-SHA256, password "password", salt "salt".
        assertEquals(
            "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
            HexFormat.of().formatHex(crypto.pbkdf2("password", "salt".encodeToByteArray(), 1)),
        )
        assertEquals(
            "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43",
            HexFormat.of().formatHex(crypto.pbkdf2("password", "salt".encodeToByteArray(), 2)),
        )
    }

    /** Independent PBKDF2 (one block) over HmacSHA256 with the UTF-8 bytes: what the web app computes with WebCrypto. */
    private fun referencePbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password.encodeToByteArray(), "HmacSHA256"))
        var u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val t = u.copyOf()
        repeat(iterations - 1) {
            u = mac.doFinal(u)
            for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
        }
        return t
    }

    @Test
    fun pbkdf2UsesUtf8OfThePassphrase() = runTest {
        val salt = ByteArray(16) { (it * 7).toByte() }
        for (pass in listOf("correct horse", "pässwörd €ñ 日本語")) {
            assertContentEquals(referencePbkdf2(pass, salt, 1000), crypto.pbkdf2(pass, salt, 1000))
        }
    }

    @Test
    fun aesGcmKnownAnswer() = runTest {
        // NIST GCM test case 14-style vector (AES-256, zero key, zero nonce, zero plaintext block).
        val key = ByteArray(32)
        val nonce = ByteArray(12)
        val out = crypto.aesGcmEncrypt(key, nonce, ByteArray(16))
        assertEquals("cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919", HexFormat.of().formatHex(out))
        assertContentEquals(ByteArray(16), crypto.aesGcmDecrypt(key, nonce, out))
    }

    private suspend fun cipher(passphrase: String = "secret"): Pair<SyncHeader, SyncCipher> = SyncVault(crypto).create(passphrase, iterations = 100_000)

    @Test
    fun sealOpenRoundTripWithAndWithoutCompression() = runTest {
        val (_, c) = cipher()
        val text = "{\"hello\":\"wörld ".repeat(500).encodeToByteArray()
        for (compress in listOf(true, false)) {
            val sealed = c.seal(text, compress)
            assertContentEquals("PIK1".encodeToByteArray(), sealed.copyOfRange(0, 4))
            assertContentEquals(text, c.open(sealed))
        }
        assertTrue(c.seal(text, true).size < c.seal(text, false).size)
    }

    @Test
    fun nonceIsFreshEveryTime() = runTest {
        val (_, c) = cipher()
        val a = c.seal("x".encodeToByteArray())
        val b = c.seal("x".encodeToByteArray())
        assertTrue(!a.contentEquals(b))
    }

    @Test
    fun tamperedOrTruncatedOrForeignFilesAreRejected() = runTest {
        val (_, c) = cipher()
        val sealed = c.seal("payload".encodeToByteArray())
        val flipped = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFailsWith<SyncCryptoException> { c.open(flipped) }
        assertFailsWith<SyncCryptoException> { c.open(sealed.copyOf(10)) }
        assertFailsWith<SyncCryptoException> { c.open(sealed.copyOf().also { it[0] = 'X'.code.toByte() }) }
    }

    @Test
    fun wrongPassphraseIsDetectedByTheKeyCheck() = runTest {
        val vault = SyncVault(crypto)
        val (header, created) = vault.create("right one", iterations = 100_000)
        val ok = vault.unlock(header, "right one")
        assertNotNull(ok)
        assertContentEquals(created.exportKey(), ok.exportKey())
        assertNull(vault.unlock(header, "wrong one"))
        assertNull(vault.unlock(header, "Right one"))
    }

    @Test
    fun anotherDevicesFileOpensWithTheSameDerivedKey() = runTest {
        val vault = SyncVault(crypto)
        val (header, created) = vault.create("pw", iterations = 100_000)
        val sealed = created.seal("data".encodeToByteArray())
        // second device: only has the header (as read from Drive) and the passphrase
        val second = vault.unlock(SyncJson.decodeHeader(SyncJson.encodeHeader(header)), "pw")!!
        assertEquals("data", second.open(sealed).decodeToString())
        // a stored key can be restored without the passphrase
        assertNotNull(vault.cipherForKey(created.exportKey(), header))
        assertNull(vault.cipherForKey(ByteArray(32), header))
    }
}
