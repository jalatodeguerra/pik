package com.pik.app.data.repo

import com.pik.app.data.db.LEGACY_DEVICE_ID
import com.pik.app.data.db.PikDatabase
import com.pik.app.data.db.SYNC_TABLES
import com.pik.app.data.prefs.PikPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** What every write stamps on a record: when it happened and which device made it. */
data class WriteStamp(val at: Long, val deviceId: String)

/**
 * Hands out the stamp (time and device id) that repositories write into updatedAt and deviceId whenever
 * they insert, update or soft delete a record. The device id is read once from [PikPreferences] and
 * then cached; the clock is injectable for tests.
 */
@Singleton
class SyncStamp(
    private val deviceIdSource: suspend () -> String,
    private val clock: () -> Long,
) {
    @Inject
    constructor(prefs: PikPreferences) : this({ prefs.deviceId() }, { System.currentTimeMillis() })

    @Volatile
    private var cachedDeviceId: String? = null

    suspend fun deviceId(): String = cachedDeviceId ?: deviceIdSource().also { cachedDeviceId = it }

    /** The current time and this device's id. */
    suspend fun now(): WriteStamp = WriteStamp(clock(), deviceId())
}

/**
 * Rows that were created before the device had an id (the version 7 migration, an old backup file) carry the
 * placeholder [LEGACY_DEVICE_ID]. [claim] replaces it with this device's id. It does not touch updatedAt:
 * nothing about the record changed. Safe to run any number of times.
 */
@Singleton
class LegacyDeviceIdClaimer @Inject constructor(
    private val db: PikDatabase,
    private val stamp: SyncStamp,
) {
    suspend fun claim() {
        val id = stamp.deviceId()
        withContext(Dispatchers.IO) {
            val sqlite = db.openHelper.writableDatabase
            for (table in SYNC_TABLES) {
                sqlite.execSQL("UPDATE `$table` SET `deviceId` = ? WHERE `deviceId` = ?", arrayOf<Any>(id, LEGACY_DEVICE_ID))
            }
        }
    }
}
