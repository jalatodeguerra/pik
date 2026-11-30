package com.pik.app.sync

/**
 * Writes the edits of a client that has no sync progress of its own (the web app) as one change file
 * `chg_<deviceId>_<seq>.bin`. It only ever creates change files: never the snapshot, never pik-sync.json, and it
 * deletes nothing (compaction is left to the phone).
 *
 * The next seq is one more than the highest seq this device has, taken from the change files on the storage and
 * from [knownSeq], the highest own seq a snapshot says it contains (a phone that compacted may have deleted all
 * own files; a restart at 1 would then be ignored by every device that already applied them).
 */
class ChangePusher(
    private val storage: SyncStorage,
    private val cipher: SyncCipher,
    private val deviceId: String,
    private val now: () -> Long,
) {
    /** Returns the seq that was written. Nothing is written for an empty list (returns [knownSeq]). */
    suspend fun push(records: List<SyncRecord>, knownSeq: Long = 0L): Long {
        if (records.isEmpty()) return knownSeq
        val ownMax = storage.list().mapNotNull { SyncNames.parseChange(it.name) }
            .filter { it.first == deviceId }.maxOfOrNull { it.second } ?: 0L
        val seq = maxOf(ownMax, knownSeq) + 1
        val batch = ChangeBatch(deviceId, seq, now(), records.sortedBy { SyncSchema.orderOf(it.table) })
        storage.write(SyncNames.change(deviceId, seq), cipher.seal(SyncJson.encodeBatch(batch).encodeToByteArray()))
        return seq
    }
}
