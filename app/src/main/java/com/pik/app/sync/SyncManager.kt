package com.pik.app.sync

import androidx.room.InvalidationTracker
import com.pik.app.data.db.PikDatabase
import com.pik.app.data.db.SYNC_TABLES
import com.pik.app.data.prefs.PikPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** How turning sync on ended. */
enum class EnableResult { OK, WRONG_PASSPHRASE, DATA_EXISTS, DATA_MISSING, NEEDS_SIGN_IN, NETWORK, ERROR }

/**
 * Everything the app does with sync: the one-at-a-time sync itself (pull, push, compact), turning it on and off, and
 * the triggers. The data and the format rules are in the shared module ([SyncEngine]); this class connects them to
 * Room, Google Drive, the Keystore and WorkManager.
 */
@Singleton
class SyncManager @Inject constructor(
    private val db: PikDatabase,
    private val store: RoomRecordStore,
    private val prefs: SyncPreferences,
    private val pikPrefs: PikPreferences,
    private val authorizer: DriveAuthorizer,
    private val keyWrapper: SyncKeyWrapper,
    private val scheduler: SyncScheduler,
) {
    private val crypto = JvmSyncCrypto()
    private val vault = SyncVault(crypto)
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var enabledCache = false
    @Volatile private var syncing = false

    /** Call once at app start: follows the on/off switch, watches local writes and schedules the background work. */
    fun start() {
        scope.launch {
            prefs.enabled.collect { enabled ->
                enabledCache = enabled
                if (enabled) scheduler.schedulePeriodic() else scheduler.cancelAll()
            }
        }
        // A write to any synced table, after a short pause, starts a sync (the pause is the scheduler's debounce).
        db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(SYNC_TABLES.toTypedArray()) {
            override fun onInvalidated(tables: Set<String>) {
                if (enabledCache && !syncing) scheduler.requestSoon()
            }
        })
    }

    /** The app came to the foreground: sync at once (when sync is on). */
    fun onForeground() {
        if (enabledCache) scheduler.requestSoon(0)
    }

    /** "Sync now": runs in the app's scope, so leaving the screen does not cancel it. */
    fun syncNowInBackground() {
        scope.launch { sync() }
    }

    /** Runs one sync, unless one is running already (then it waits and runs after it). Returns how it ended. */
    suspend fun sync(): SyncStatus = mutex.withLock {
        if (!prefs.isEnabled()) return SyncStatus.IDLE
        syncing = true
        try {
            prefs.setStatus(SyncStatus.SYNCING)
            val status = try {
                runSync()
                prefs.setSynced(System.currentTimeMillis())
                SyncStatus.OK
            } catch (e: CancellationException) {
                withContext(NonCancellable) { prefs.setStatus(SyncStatus.IDLE) }
                throw e
            } catch (e: SyncAuthException) {
                SyncStatus.NEEDS_SIGN_IN
            } catch (e: SyncNetworkException) {
                SyncStatus.NETWORK
            } catch (e: SyncNotConfiguredException) {
                SyncStatus.DATA_MISSING
            } catch (e: SyncCryptoException) {
                SyncStatus.WRONG_KEY
            } catch (e: SyncFormatException) {
                if (e.unsupported) SyncStatus.NEEDS_UPDATE else SyncStatus.ERROR
            } catch (e: Exception) {
                SyncStatus.ERROR
            }
            if (status != SyncStatus.OK) prefs.setStatus(status)
            status
        } finally {
            syncing = false
        }
    }

    private suspend fun runSync() {
        val key = prefs.wrappedKey()?.let(keyWrapper::unwrap) ?: throw SyncCryptoException("The stored key is gone")
        val token = (authorizer.authorize() as? DriveAuth.Granted)?.token ?: throw SyncAuthException()
        val storage = DriveStorage(token)
        val header = SyncSetup(storage, vault).readHeader() ?: throw SyncNotConfiguredException()
        val cipher = vault.cipherForKey(key, header) ?: throw SyncCryptoException("The passphrase on Drive changed")
        SyncEngine(storage, store, prefs, cipher, pikPrefs.deviceId(), System::currentTimeMillis).sync()
    }

    // ---- turning on and off ----

    /** Asks Google for access. [DriveAuth.NeedsUser] has to be shown by an Activity. */
    suspend fun authorize(): DriveAuth = authorizer.authorize()

    /** True when pik-sync.json already exists on Drive (then the user enters the existing passphrase). */
    suspend fun remoteDataExists(token: String): Boolean =
        SyncSetup(DriveStorage(token), vault).readHeader() != null

    /**
     * Turns sync on. With [createNew] a new passphrase protects new data on Drive; otherwise [passphrase] must open
     * the data that is already there. The derived key (not the passphrase) is stored wrapped by the Keystore.
     */
    suspend fun enable(token: String, passphrase: String, createNew: Boolean): EnableResult = mutex.withLock {
        try {
            val setup = SyncSetup(DriveStorage(token), vault)
            val header = setup.readHeader()
            val cipher = withContext(Dispatchers.Default) {
                if (createNew) {
                    if (header != null) return@withContext null
                    setup.create(passphrase)
                } else {
                    if (header == null) return@withContext null
                    vault.unlock(header, passphrase)
                }
            }
            if (cipher == null) {
                return@withLock when {
                    createNew -> EnableResult.DATA_EXISTS
                    header == null -> EnableResult.DATA_MISSING
                    else -> EnableResult.WRONG_PASSPHRASE
                }
            }
            prefs.enable(keyWrapper.wrap(cipher.exportKey()))
            EnableResult.OK
        } catch (e: CancellationException) {
            throw e
        } catch (e: SyncAuthException) {
            EnableResult.NEEDS_SIGN_IN
        } catch (e: SyncNetworkException) {
            EnableResult.NETWORK
        } catch (e: Exception) {
            EnableResult.ERROR
        }
    }.also { if (it == EnableResult.OK) syncNowInBackground() }

    /** Stops syncing on this phone and forgets the key. The data on Drive stays. */
    suspend fun disable() = mutex.withLock {
        scheduler.cancelAll()
        keyWrapper.deleteKey()
        prefs.disable()
    }

    /** Deletes every sync file from Drive, then turns sync off here. Other devices will report "data missing". */
    suspend fun deleteRemoteData(token: String): Boolean = mutex.withLock {
        try {
            SyncSetup(DriveStorage(token), vault).deleteAll()
            scheduler.cancelAll()
            keyWrapper.deleteKey()
            prefs.disable()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }
}
