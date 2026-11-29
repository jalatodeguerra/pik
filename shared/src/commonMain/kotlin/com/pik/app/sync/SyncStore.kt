package com.pik.app.sync

/** What the local database says about a record. */
data class RecordMeta(val uuid: String, val updatedAt: Long, val deviceId: String, val deleted: Boolean)

/**
 * The local database as the sync engine sees it. Implemented on Android over Room; the tests use an in-memory
 * version. Records are written exactly as received: updatedAt and deviceId are not restamped.
 */
interface RecordStore {
    /** The record with this uuid (soft deleted ones included), or null. */
    suspend fun meta(table: String, uuid: String): RecordMeta?

    /**
     * A local record that has the same natural key as [record] but another uuid (budget: category and period;
     * import item: sourceKey; merchant rule: merchantKey). Null when there is none or the table has no natural key.
     */
    suspend fun naturalConflict(record: SyncRecord): RecordMeta?

    /**
     * Inserts the record, or updates the existing row with the same uuid. With [replaceUuid] the existing row with
     * that other uuid is overwritten in place and takes the uuid of [record]. All hard references are present.
     */
    suspend fun write(record: SyncRecord, replaceUuid: String?)

    /** Clears the deleted flag of a record and stamps it as a local change. */
    suspend fun undelete(table: String, uuid: String, updatedAt: Long, deviceId: String)

    /** Records changed by this device after [updatedAfter] (tombstones included). */
    suspend fun changedSince(deviceId: String, updatedAfter: Long): List<SyncRecord>

    /** Every record including tombstones. */
    suspend fun all(): List<SyncRecord>

    /** Runs [block] as one all-or-nothing database transaction. */
    suspend fun inTransaction(block: suspend () -> Unit)
}

/** Device local storage of [SyncProgress]. */
interface SyncStateStore {
    suspend fun load(): SyncProgress
    suspend fun save(progress: SyncProgress)
}
