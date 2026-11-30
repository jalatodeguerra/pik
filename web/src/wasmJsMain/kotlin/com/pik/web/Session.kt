package com.pik.web

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pik.app.domain.PayoffOrder
import com.pik.app.snapshot.PikSettings
import com.pik.app.snapshot.PikSnapshot
import com.pik.app.sync.ChangePusher
import com.pik.app.sync.EditResult
import com.pik.app.sync.RecordEditor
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
import com.pik.app.sync.SyncRecord
import com.pik.app.sync.SyncVault
import com.pik.app.sync.WebSyncCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.js.JsString

const val GOOGLE_CLIENT_ID = "1048735449760-di27oavrt8vn04od4l4d8fobp71ela98.apps.googleusercontent.com"
const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

enum class Phase { SIGNED_OUT, SIGNING_IN, NEEDS_PASSPHRASE, UNLOCKING, LOADING, READY }

/** Where the edits stand: [SAVING] while a change file is being written, [FAILED] until a retry works. */
enum class SaveState { IDLE, SAVING, SAVED, FAILED }

/**
 * Everything the signed-in user has in this tab. The Google access token, the derived key and the decrypted records
 * live in memory only: nothing secret is written to localStorage, IndexedDB or cookies (only the non-secret
 * [settings], the random device id and the last used account). The passphrase is asked every time and dropped as soon
 * as the key is derived.
 *
 * Edits change the records in memory at once and are then pushed to Drive as one change file (after pulling, so
 * merges use the latest data). Edits that are not on Drive yet stay in memory ([unsaved]) and the browser warns
 * before the tab is closed.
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
    private val deviceId = loadDeviceId(crypto)

    var saveState by mutableStateOf(SaveState.IDLE)
        private set
    var saveProblem by mutableStateOf<String?>(null)
        private set

    /** True when the last push failed because Google refused the token: signing in again keeps the edits. */
    var needsReconnect by mutableStateOf(false)
        private set

    /** How many records are changed here and not on Drive yet. */
    var unsaved by mutableStateOf(0)
        private set
    private var pushing = false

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
        val storage = DriveStorage(token ?: return)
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

    /** Pulls again (only what changed) and recalculates. Does not write to Drive. */
    fun refresh() {
        if (refreshing || pushing || phase != Phase.READY) return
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
        val storage = DriveStorage(token ?: throw SyncAuthException())
        // Own change files are read too: with no database of its own, they are the only copy of earlier edits until
        // a phone folds them into the snapshot.
        val engine = SyncEngine(
            storage, store, state, cipher ?: throw SyncAuthException(), deviceId, { jsNow().toLong() },
            readOwnChanges = true,
        )
        engine.pull()
        snapshot = PikSnapshot.from(store.all())
        lastSyncedMillis = jsNow().toLong()
        updateUnsaved()
    }

    fun signOut() {
        if (unsaved > 0 && !jsConfirm(WebText.signOutUnsaved)) return
        token?.let { jsRevokeGoogleToken(it) }
        forget()
        phase = Phase.SIGNED_OUT
        error = null
    }

    // ---- editing ----

    /** The raw record behind a screen row (the edit forms need fields the report models leave out). */
    fun record(table: String, uuid: String): SyncRecord? = store.record(table, uuid)

    /**
     * Runs one edit of the [RecordEditor], shows the result at once and pushes it to Drive in the background.
     * [onResult] gets the result (a rejection says why nothing changed).
     */
    fun edit(onResult: (EditResult) -> Unit = {}, block: suspend RecordEditor.() -> EditResult) {
        if (phase != Phase.READY) return
        scope.launch {
            val editor = RecordEditor(store, deviceId, { jsNow().toLong() }, { newUuid(crypto) })
            val result = try {
                editor.block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EditResult.Rejected(com.pik.app.sync.EditProblem.INVALID)
            }
            if (result is EditResult.Done && result.changed.isNotEmpty()) {
                result.changed.forEach { store.dirty += it.table to it.uuid }
                snapshot = PikSnapshot.from(store.all())
                updateUnsaved()
                requestPush()
            }
            onResult(result)
        }
    }

    private fun updateUnsaved() {
        unsaved = store.dirty.size
        jsSetUnsavedWarning(unsaved > 0)
    }

    /** Pushes the edits now (also the "Retry" button). Only one push runs at a time; edits made meanwhile follow. */
    fun requestPush() {
        if (pushing || phase != Phase.READY || store.dirty.isEmpty()) return
        pushing = true
        saveState = SaveState.SAVING
        saveProblem = null
        needsReconnect = false
        scope.launch {
            try {
                while (store.dirty.isNotEmpty()) pushOnce()
                saveState = SaveState.SAVED
                scope.launch {
                    delay(2500)
                    if (saveState == SaveState.SAVED && store.dirty.isEmpty()) saveState = SaveState.IDLE
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saveState = SaveState.FAILED
                needsReconnect = e is SyncAuthException
                saveProblem = messageFor(e)
            } finally {
                pushing = false
                updateUnsaved()
            }
        }
    }

    private suspend fun pushOnce() {
        pull() // merge what other devices did meanwhile before writing
        val snapshotOfDirty = store.dirty.toList()
        // A record that another device changed later is theirs now: only own versions are pushed.
        val records = snapshotOfDirty.mapNotNull { (table, uuid) -> store.record(table, uuid) }.filter { it.deviceId == deviceId }
        if (records.isNotEmpty()) {
            val known = state.load().lastApplied[deviceId] ?: 0L
            val storage = DriveStorage(token ?: throw SyncAuthException())
            val seq = ChangePusher(storage, cipher ?: throw SyncAuthException(), deviceId, { jsNow().toLong() }).push(records, known)
            val progress = state.load()
            state.save(progress.copy(lastApplied = progress.lastApplied + (deviceId to seq)))
        }
        // Edits made while the file was written stay dirty (their record changed) and go in the next round.
        val pushed = records.associateBy { it.table to it.uuid }
        for (key in snapshotOfDirty) {
            val current = store.record(key.first, key.second)
            if (current == null || pushed[key] == current || current.deviceId != deviceId) store.dirty.remove(key)
        }
        updateUnsaved()
    }

    /** After "session expired": a new Google token (the click opens the popup) and the edits are pushed again. */
    fun reconnect() {
        val answer = jsRequestGoogleToken(GOOGLE_CLIENT_ID, DRIVE_APPDATA_SCOPE, "")
        scope.launch {
            val text = answer.await<JsString>().toString()
            if (!text.startsWith("OK:")) {
                saveProblem = WebText.signInFailed
                return@launch
            }
            token = text.substring(3)
            error = null
            requestPush()
        }
    }

    /** The last account an edit used, remembered in this browser (not secret). */
    var lastAccountUuid: String?
        get() = jsStorageGet(LAST_ACCOUNT_KEY).ifEmpty { null }
        set(value) = jsStorageSet(LAST_ACCOUNT_KEY, value.orEmpty())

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
        saveState = SaveState.IDLE
        saveProblem = null
        needsReconnect = false
        unsaved = 0
        jsSetUnsavedWarning(false)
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

private const val LAST_ACCOUNT_KEY = "pik.web.lastAccount"
private const val DEVICE_ID_KEY = "pik.web.deviceId"

/** A random version 4 UUID, lower case. */
internal fun newUuid(crypto: WebSyncCrypto): String {
    val b = crypto.randomBytes(16)
    b[6] = ((b[6].toInt() and 0x0f) or 0x40).toByte()
    b[8] = ((b[8].toInt() and 0x3f) or 0x80).toByte()
    val hex = b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    return hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-" + hex.substring(16, 20) + "-" + hex.substring(20)
}

/**
 * The id of this browser as a sync device: a random UUID kept in localStorage. It is not secret and losing it is
 * harmless (a new id is just another device that starts at seq 1).
 */
private fun loadDeviceId(crypto: WebSyncCrypto): String {
    val saved = jsStorageGet(DEVICE_ID_KEY)
    if (Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(saved)) return saved
    return newUuid(crypto).also { jsStorageSet(DEVICE_ID_KEY, it) }
}
