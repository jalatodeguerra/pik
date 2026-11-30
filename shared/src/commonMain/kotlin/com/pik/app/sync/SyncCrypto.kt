package com.pik.app.sync

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The primitives the sync format needs. The JVM implementation (javax.crypto) lives in jvmMain; the web app uses
 * WebCrypto (wasmJsMain), which is asynchronous, so everything except [randomBytes] suspends.
 */
interface SyncCrypto {
    fun randomBytes(size: Int): ByteArray

    /** PBKDF2-HMAC-SHA256 of the UTF-8 bytes of [passphrase]; 32 bytes. */
    suspend fun pbkdf2(passphrase: String, salt: ByteArray, iterations: Int): ByteArray

    /** AES-256-GCM, 128 bit tag, no associated data. Returns ciphertext followed by the tag. */
    suspend fun aesGcmEncrypt(key: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray

    /** Throws [SyncCryptoException] when the tag does not match (wrong key or damaged data). */
    suspend fun aesGcmDecrypt(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray

    suspend fun gzip(data: ByteArray): ByteArray
    suspend fun gunzip(data: ByteArray): ByteArray
}

/** The contents of pik-sync.json (plaintext): everything needed to derive the key from the passphrase. */
data class SyncHeader(val iterations: Int, val salt: ByteArray, val keyCheck: ByteArray) {
    override fun equals(other: Any?): Boolean =
        other is SyncHeader && iterations == other.iterations && salt.contentEquals(other.salt) && keyCheck.contentEquals(other.keyCheck)

    override fun hashCode(): Int = iterations * 31 + salt.contentHashCode()
}

/** A derived key plus the file container: "PIK1" + 12 byte nonce + AES-GCM ciphertext and tag. */
class SyncCipher(private val crypto: SyncCrypto, private val key: ByteArray) {
    init {
        require(key.size == KEY_BYTES) { "key must be 32 bytes" }
    }

    /** The raw key, for storing it wrapped by the platform's key store. Never write it anywhere in the clear. */
    fun exportKey(): ByteArray = key.copyOf()

    /** Encrypts [plain]; gzip is applied first unless [compress] is false. */
    suspend fun seal(plain: ByteArray, compress: Boolean = true): ByteArray {
        val payload = if (compress) crypto.gzip(plain) else plain
        val nonce = crypto.randomBytes(NONCE_BYTES)
        val encrypted = crypto.aesGcmEncrypt(key, nonce, payload)
        return MAGIC + nonce + encrypted
    }

    /** Decrypts a file written by [seal]. Gzip is detected by its 1f 8b header. Throws [SyncCryptoException]. */
    suspend fun open(file: ByteArray): ByteArray {
        if (file.size < MAGIC.size + NONCE_BYTES + TAG_BYTES) throw SyncCryptoException("File too short")
        for (i in MAGIC.indices) if (file[i] != MAGIC[i]) throw SyncCryptoException("Not a Pik sync file")
        val nonce = file.copyOfRange(MAGIC.size, MAGIC.size + NONCE_BYTES)
        val body = file.copyOfRange(MAGIC.size + NONCE_BYTES, file.size)
        val payload = crypto.aesGcmDecrypt(key, nonce, body)
        val gzipped = payload.size >= 2 && payload[0] == 0x1f.toByte() && payload[1] == 0x8b.toByte()
        return if (gzipped) crypto.gunzip(payload) else payload
    }

    companion object {
        val MAGIC = byteArrayOf('P'.code.toByte(), 'I'.code.toByte(), 'K'.code.toByte(), '1'.code.toByte())
        const val NONCE_BYTES = 12
        const val TAG_BYTES = 16
        const val KEY_BYTES = 32
    }
}

/** Creating and opening the passphrase protected key. */
class SyncVault(private val crypto: SyncCrypto) {

    /** A new header (random salt) and the key for [passphrase]. */
    suspend fun create(passphrase: String, iterations: Int = ITERATIONS): Pair<SyncHeader, SyncCipher> {
        val salt = crypto.randomBytes(SALT_BYTES)
        val key = crypto.pbkdf2(passphrase, salt, iterations)
        val cipher = SyncCipher(crypto, key)
        val check = cipher.seal(KEY_CHECK_TEXT.encodeToByteArray(), compress = false)
        return SyncHeader(iterations, salt, check) to cipher
    }

    /** The key for [passphrase], or null when the passphrase is wrong. Takes about as long as [create]. */
    suspend fun unlock(header: SyncHeader, passphrase: String): SyncCipher? {
        val key = crypto.pbkdf2(passphrase, header.salt, header.iterations)
        return cipherForKey(key, header)
    }

    /** Checks a key that was derived earlier against the header (null when the header belongs to another key). */
    suspend fun cipherForKey(key: ByteArray, header: SyncHeader): SyncCipher? {
        val cipher = SyncCipher(crypto, key)
        val text = try {
            cipher.open(header.keyCheck).decodeToString()
        } catch (e: SyncCryptoException) {
            return null
        }
        return if (text == KEY_CHECK_TEXT) cipher else null
    }

    companion object {
        const val ITERATIONS = 600_000
        const val SALT_BYTES = 16
        const val KEY_CHECK_TEXT = "pik-sync-key-check-v1"
        const val MIN_ITERATIONS = 100_000
        const val MAX_ITERATIONS = 10_000_000
    }
}

@OptIn(ExperimentalEncodingApi::class)
internal fun ByteArray.toBase64(): String = Base64.encode(this)

@OptIn(ExperimentalEncodingApi::class)
internal fun String.fromBase64(): ByteArray = try {
    Base64.decode(this)
} catch (e: IllegalArgumentException) {
    throw SyncFormatException("Invalid base64")
}
