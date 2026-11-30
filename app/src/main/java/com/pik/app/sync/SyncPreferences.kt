package com.pik.app.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

// File: files/datastore/pik_sync.preferences_pb. Device specific (the wrapped key only opens on this phone, the
// progress belongs to this installation's device id), so it is excluded from the backup rules.
private val Context.syncDataStore: DataStore<Preferences> by preferencesDataStore(name = "pik_sync")

/** What the last sync attempt ended with. */
enum class SyncStatus {
    /** Never ran, or sync is off. */
    IDLE,
    SYNCING,
    OK,

    /** Google wants the user to agree again; open Settings and turn sync on again. */
    NEEDS_SIGN_IN,

    /** The passphrase does not match the data on Drive (or the stored key is gone). */
    WRONG_KEY,

    /** No network, or Drive was busy. Retried automatically. */
    NETWORK,

    /** The synced data was deleted from Drive (by another device). */
    DATA_MISSING,

    /** The files come from a newer version of Pik. */
    NEEDS_UPDATE,
    ERROR,
}

/** Device local sync settings and progress. Also the [SyncStateStore] of the engine. */
@Singleton
class SyncPreferences @Inject constructor(
    @ApplicationContext private val context: Context,
) : SyncStateStore {
    private val store: DataStore<Preferences> get() = context.syncDataStore

    val enabled: Flow<Boolean> = store.data.map { it[KEY_ENABLED] ?: false }
    val status: Flow<SyncStatus> = store.data.map { prefs ->
        prefs[KEY_STATUS]?.let { name -> SyncStatus.entries.firstOrNull { it.name == name } } ?: SyncStatus.IDLE
    }

    /** Epoch millis of the last sync that finished well, or null. */
    val lastSyncAt: Flow<Long?> = store.data.map { it[KEY_LAST_SYNC_AT] }

    suspend fun isEnabled(): Boolean = enabled.first()

    /** The sync key wrapped by the Keystore (see [SyncKeyWrapper]), or null when sync is off. */
    suspend fun wrappedKey(): String? = store.data.first()[KEY_WRAPPED_KEY]

    /** Turns sync on with a fresh start (nothing pushed, nothing applied). */
    suspend fun enable(wrappedKey: String) {
        store.edit {
            it[KEY_ENABLED] = true
            it[KEY_WRAPPED_KEY] = wrappedKey
            it[KEY_STATUS] = SyncStatus.IDLE.name
            it.remove(KEY_PROGRESS)
            it.remove(KEY_LAST_SYNC_AT)
        }
    }

    /** Turns sync off and forgets the key and the progress. */
    suspend fun disable() {
        store.edit {
            it[KEY_ENABLED] = false
            it.remove(KEY_WRAPPED_KEY)
            it.remove(KEY_PROGRESS)
            it.remove(KEY_LAST_SYNC_AT)
            it[KEY_STATUS] = SyncStatus.IDLE.name
        }
    }

    suspend fun setStatus(status: SyncStatus) {
        store.edit { it[KEY_STATUS] = status.name }
    }

    suspend fun setSynced(at: Long) {
        store.edit {
            it[KEY_STATUS] = SyncStatus.OK.name
            it[KEY_LAST_SYNC_AT] = at
        }
    }

    override suspend fun load(): SyncProgress = SyncJson.decodeProgress(store.data.first()[KEY_PROGRESS])

    override suspend fun save(progress: SyncProgress) {
        store.edit { it[KEY_PROGRESS] = SyncJson.encodeProgress(progress) }
    }

    private companion object {
        val KEY_ENABLED = booleanPreferencesKey("enabled")
        val KEY_WRAPPED_KEY = stringPreferencesKey("wrappedKey")
        val KEY_STATUS = stringPreferencesKey("status")
        val KEY_LAST_SYNC_AT = longPreferencesKey("lastSyncAt")
        val KEY_PROGRESS = stringPreferencesKey("progress")
    }
}
