package com.pik.web

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pik.app.domain.PayoffOrder
import com.pik.app.snapshot.PikSettings
import com.pik.app.snapshot.PikSnapshot
import com.pik.app.sync.SyncAuthException
import com.pik.app.sync.SyncCipher
import com.pik.app.sync.SyncCryptoException
import com.pik.app.sync.SyncEngine
import com.pik.app.sync.SyncFormatException
import com.pik.app.sync.SyncHeader
import com.pik.app.sync.SyncJson
import com.pik.app.sync.SyncNames
import com.pik.app.sync.SyncNetworkException
import com.pik.app.sync.SyncNotConfiguredException
import com.pik.app.sync.SyncVault
import com.pik.app.sync.WebSyncCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.js.JsString

const val GOOGLE_CLIENT_ID = "1048735449760-di27oavrt8vn04od4l4d8fobp71ela98.apps.googleusercontent.com"
const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

enum class Phase { SIGNED_OUT, SIGNING_IN, NEEDS_PASSPHRASE, UNLOCKING, LOADING, READY }

/**
 * Everything the signed-in user has in this tab. The Google access token, the derived key and the decrypted records
 * live in memory only: nothing is written to localStorage, IndexedDB or cookies (only the non-secret [settings]).
 * The passphrase is asked every time and dropped as soon as the key is derived.
 */
class Session(private val scope: CoroutineScope) {
    var phase by mutableStateOf(Phase.SIGNED_OUT)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var snapshot by mutableStateOf(PikSnapshot.EMPTY)
        private set
    var lastSyncedMillis by mutableStateOf<Long?>(null)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var settings by mutableStateOf(loadSettings())
        private set

    private val crypto = WebSyncCrypto()
    private val vault = SyncVault(crypto)
    private var token: String? = null
    private var header: SyncHeader? = null
    private var cipher: SyncCipher? = null
    private var store = MemoryRecordStore()
    private var state = MemoryStateStore()
    private val deviceId = "web-" + crypto.randomBytes(8).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** Call from the click handler of the sign-in button, so the browser allows Google's popup. */
    fun signIn() {
        if (phase == Phase.SIGNING_IN) return
        error = null
        phase = Phase.SIGNING_IN
        val answer = jsRequestGoogleToken(GOOGLE_CLIENT_ID, DRIVE_APPDATA_SCOPE, "")
        scope.launch {
            val text = answer.await<JsString>().toString()
            if (!text.startsWith("OK:")) {
                phase = Phase.SIGNED_OUT
                error = when (text.removePrefix("ERR:")) {
                    "gsi_not_loaded" -> WebText.gsiMissing
                    "popup_closed", "popup_failed_to_open" -> WebText.signInBlocked
                    else -> WebText.signInFailed
                }
                return@launch
            }
            token = text.substring(3)
            readHeader()
        }
    }

    private suspend fun readHeader() {
        val storage = ReadOnlyDriveStorage(token ?: return)
        try {
            storage.list()
            val bytes = storage.read(SyncNames.HEADER)
            if (bytes == null) {
                fail(WebText.noSyncData, toSignedOut = true)
                return
            }
            header = SyncJson.decodeHeader(bytes.decodeToString())
            phase = Phase.NEEDS_PASSPHRASE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(messageFor(e), toSignedOut = e is SyncAuthException || e !is SyncNetworkException)
        }
    }

    /** Derives the key from [passphrase] (slow on purpose), checks it against the header and loads the data. */
    fun unlock(passphrase: String) {
        val h = header ?: return
        if (phase != Phase.NEEDS_PASSPHRASE) return
        error = null
        phase = Phase.UNLOCKING
        scope.launch {
            try {
                val opened = vault.unlock(h, passphrase)
                if (opened == null) {
                    error = WebText.wrongPassphrase
                    phase = Phase.NEEDS_PASSPHRASE
                    return@launch
                }
                cipher = opened
                phase = Phase.LOADING
                pull()
                phase = Phase.READY
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(messageFor(e), toSignedOut = e is SyncAuthException)
            }
        }
    }

    /** Pulls again (only what changed) and recalculates. Never writes to Drive. */
    fun refresh() {
        if (refreshing || phase != Phase.READY) return
        refreshing = true
        error = null
        scope.launch {
            try {
                pull()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SyncAuthException) fail(messageFor(e), toSignedOut = true) else error = messageFor(e)
            } finally {
                refreshing = false
            }
        }
    }

    private suspend fun pull() {
        val storage = ReadOnlyDriveStorage(token ?: throw SyncAuthException())
        val engine = SyncEngine(storage, store, state, cipher ?: throw SyncAuthException(), deviceId, { jsNow().toLong() })
        engine.pull()
        snapshot = PikSnapshot.from(store.all())
        lastSyncedMillis = jsNow().toLong()
    }

    fun signOut() {
        token?.let { jsRevokeGoogleToken(it) }
        forget()
        phase = Phase.SIGNED_OUT
        error = null
    }

    private fun fail(message: String, toSignedOut: Boolean) {
        error = message
        if (toSignedOut) {
            forget()
            phase = Phase.SIGNED_OUT
        } else {
            phase = if (header != null && cipher == null) Phase.NEEDS_PASSPHRASE else if (cipher != null) Phase.READY else Phase.SIGNED_OUT
        }
    }

    private fun forget() {
        token = null
        header = null
        cipher = null
        store = MemoryRecordStore()
        state = MemoryStateStore()
        snapshot = PikSnapshot.EMPTY
        lastSyncedMillis = null
    }

    private fun messageFor(e: Throwable): String = when (e) {
        is SyncAuthException -> WebText.sessionExpired
        is SyncNotConfiguredException -> WebText.noSyncData
        is SyncCryptoException -> WebText.damaged
        is SyncFormatException -> if (e.unsupported) WebText.newerFormat else WebText.damaged
        is SyncNetworkException -> WebText.network
        else -> WebText.network
    }

    fun updateSettings(value: PikSettings) {
        settings = value
        saveSettings(value)
    }
}

// ---- the few non-secret settings (month start day, expected income, extra debt payment, payoff order) ----

private const val SETTINGS_KEY = "pik.web.settings.v1"

private fun loadSettings(): PikSettings {
    val parts = jsStorageGet(SETTINGS_KEY).split("|")
    if (parts.size != 4) return PikSettings()
    return PikSettings(
        monthStartDay = (parts[0].toIntOrNull() ?: 1).coerceIn(1, 28),
        expectedIncomeCents = parts[1].toLongOrNull(),
        extraPerMonthCents = (parts[2].toLongOrNull() ?: 0L).coerceAtLeast(0L),
        payoffOrder = if (parts[3] == "SMALLEST_BALANCE") PayoffOrder.SMALLEST_BALANCE else PayoffOrder.HIGHEST_INTEREST,
    )
}

private fun saveSettings(s: PikSettings) {
    jsStorageSet(SETTINGS_KEY, "${s.monthStartDay}|${s.expectedIncomeCents ?: ""}|${s.extraPerMonthCents}|${s.payoffOrder.name}")
}
