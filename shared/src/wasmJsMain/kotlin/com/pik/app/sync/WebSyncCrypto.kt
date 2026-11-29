package com.pik.app.sync

import kotlinx.coroutines.await
import kotlin.js.JsString
import kotlin.js.Promise

/**
 * [SyncCrypto] over WebCrypto (SubtleCrypto, CompressionStream, DecompressionStream). Bytes cross the Kotlin/JS
 * boundary as standard base64 text; every asynchronous call answers "OK:<base64>" or "ERR:<reason>" and never rejects.
 */
class WebSyncCrypto : SyncCrypto {

    override fun randomBytes(size: Int): ByteArray {
        jsInstall()
        return jsRandomBytes(size).fromBase64()
    }

    override suspend fun pbkdf2(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        jsInstall()
        return jsPbkdf2(passphrase, salt.toBase64(), iterations).bytes("Key derivation failed")
    }

    override suspend fun aesGcmEncrypt(key: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray {
        jsInstall()
        return jsAesGcm(true, key.toBase64(), nonce.toBase64(), plaintext.toBase64()).bytes("Encryption failed")
    }

    override suspend fun aesGcmDecrypt(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray {
        jsInstall()
        return jsAesGcm(false, key.toBase64(), nonce.toBase64(), data.toBase64()).bytes("Wrong key or damaged file")
    }

    override suspend fun gzip(data: ByteArray): ByteArray {
        jsInstall()
        return jsGzip(true, data.toBase64()).bytes("Compression failed")
    }

    override suspend fun gunzip(data: ByteArray): ByteArray {
        jsInstall()
        return jsGzip(false, data.toBase64()).bytes("Damaged data")
    }

    private suspend fun Promise<JsString>.bytes(failure: String): ByteArray {
        val answer = await<JsString>().toString()
        if (!answer.startsWith("OK:")) throw SyncCryptoException(failure)
        return answer.substring(3).fromBase64()
    }
}

@JsFun(
    """() => {
  if (globalThis.__pikCrypto) return;
  const b64ToBytes = (s) => { const bin = atob(s); const out = new Uint8Array(bin.length); for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i); return out; };
  const bytesToB64 = (u8) => { let s = ''; const n = 0x8000; for (let i = 0; i < u8.length; i += n) s += String.fromCharCode.apply(null, u8.subarray(i, i + n)); return btoa(s); };
  globalThis.__pikCrypto = { b64ToBytes, bytesToB64 };
}""",
)
private external fun jsInstall()

@JsFun(
    """(n) => { const u = new Uint8Array(n); crypto.getRandomValues(u); return globalThis.__pikCrypto.bytesToB64(u); }""",
)
private external fun jsRandomBytes(n: Int): String

@JsFun(
    """(pass, salt, iterations) => (async () => {
  try {
    const h = globalThis.__pikCrypto;
    const k = await crypto.subtle.importKey('raw', new TextEncoder().encode(pass), 'PBKDF2', false, ['deriveBits']);
    const bits = await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt: h.b64ToBytes(salt), iterations: iterations }, k, 256);
    return 'OK:' + h.bytesToB64(new Uint8Array(bits));
  } catch (e) { return 'ERR:' + e; }
})()""",
)
private external fun jsPbkdf2(pass: String, salt: String, iterations: Int): Promise<JsString>

@JsFun(
    """(encrypt, key, nonce, data) => (async () => {
  try {
    const h = globalThis.__pikCrypto;
    const k = await crypto.subtle.importKey('raw', h.b64ToBytes(key), 'AES-GCM', false, [encrypt ? 'encrypt' : 'decrypt']);
    const params = { name: 'AES-GCM', iv: h.b64ToBytes(nonce), tagLength: 128 };
    const out = encrypt ? await crypto.subtle.encrypt(params, k, h.b64ToBytes(data)) : await crypto.subtle.decrypt(params, k, h.b64ToBytes(data));
    return 'OK:' + h.bytesToB64(new Uint8Array(out));
  } catch (e) { return 'ERR:' + e; }
})()""",
)
private external fun jsAesGcm(encrypt: Boolean, key: String, nonce: String, data: String): Promise<JsString>

@JsFun(
    """(compress, data) => (async () => {
  try {
    const h = globalThis.__pikCrypto;
    const ts = compress ? new CompressionStream('gzip') : new DecompressionStream('gzip');
    const out = await new Response(new Blob([h.b64ToBytes(data)]).stream().pipeThrough(ts)).arrayBuffer();
    return 'OK:' + h.bytesToB64(new Uint8Array(out));
  } catch (e) { return 'ERR:' + e; }
})()""",
)
private external fun jsGzip(compress: Boolean, data: String): Promise<JsString>
