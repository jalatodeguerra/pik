package com.pik.app.sync

/** What one sync did. */
data class SyncReport(
    val pulledFiles: Int,
    val appliedRecords: Int,
    val pushedRecords: Int,
    val snapshotWritten: Boolean,
    val pendingRecords: Int,
)

/**
 * One sync: pull (snapshot and change files of other devices), push (this device's changes), then compact when
 * there are many change files or the snapshot is old. Platform neutral: the database, the storage and the key come in
 * as interfaces. Not thread safe: the caller runs one sync at a time.
 */
class SyncEngine(
    private val storage: SyncStorage,
    private val store: RecordStore,
    private val stateStore: SyncStateStore,
    private val cipher: SyncCipher,
    private val deviceId: String,
    private val now: () -> Long,
    private val maxChangeFiles: Int = DEFAULT_MAX_CHANGE_FILES,
    private val snapshotIntervalMillis: Long = DEFAULT_SNAPSHOT_INTERVAL_MILLIS,
    /**
     * A client that keeps no database between runs (the web app) must also read the change files and the snapshot
     * entries of its own device, which are the only copy of its earlier edits until a phone compacts them.
     */
    private val readOwnChanges: Boolean = false,
    /** Merge duplicate accounts and categories after every pull (see [SyncDedupe]). */
    private val dedupe: Boolean = true,
) {
    /** Everything the pull phase learned, which the push and compact phases continue with. */
    private class Pulled(
        val progress: SyncProgress,
        val files: List<RemoteFile>,
        val snapshotFile: RemoteFile?,
        val changeFiles: List<Triple<String, Long, RemoteFile>>,
        val incoming: List<SyncRecord>,
        val result: RecordApplier.Result,
        val pulledFiles: Int,
    )

    /**
     * Pull only: reads the snapshot and the change files of the other devices into the store and never writes to
     * (or deletes from) the storage. For a read-only client such as the web app.
     */
    suspend fun pull(): SyncReport {
        val pulled = pullPhase()
        return SyncReport(pulled.pulledFiles, pulled.result.applied, 0, false, pulled.progress.pending.size)
    }

    suspend fun sync(): SyncReport {
        val pulled = pullPhase()
        var progress = pulled.progress
        val files = pulled.files
        val snapshotFile = pulled.snapshotFile
        val changeFiles = pulled.changeFiles
        val incoming = pulled.incoming
        val result = pulled.result
        val pulledFiles = pulled.pulledFiles
        val applied = progress.lastApplied.toMutableMap()

        // ---- push ----
        val records = if (progress.initialPushDone) {
            store.changedSince(deviceId, progress.lastPushedAt)
        } else {
            // First sync of this device: upload everything, except what was just read from Drive unchanged.
            val known = incoming.mapTo(HashSet()) { "${it.table}|${it.uuid}|${it.updatedAt}|${it.deviceId}" }
            store.all().filter { "${it.table}|${it.uuid}|${it.updatedAt}|${it.deviceId}" !in known }
        }
        var pushed = 0
        var writtenChangeFile: String? = null
        if (records.isNotEmpty()) {
            val ownRemoteMax = changeFiles.filter { it.first == deviceId }.maxOfOrNull { it.second } ?: 0L
            val seq = maxOf(progress.nextSeq, ownRemoteMax + 1, applied[deviceId]?.plus(1) ?: 1L)
            val batch = ChangeBatch(deviceId, seq, now(), records)
            val name = SyncNames.change(deviceId, seq)
            storage.write(name, cipher.seal(SyncJson.encodeBatch(batch).encodeToByteArray()))
            writtenChangeFile = name
            pushed = records.size
            applied[deviceId] = seq
            progress = progress.copy(
                initialPushDone = true,
                lastPushedAt = records.filter { it.deviceId == deviceId }.maxOfOrNull { it.updatedAt }
                    ?.let { maxOf(it, progress.lastPushedAt) } ?: progress.lastPushedAt,
                nextSeq = seq + 1,
                lastApplied = applied,
            )
            stateStore.save(progress)
        } else if (!progress.initialPushDone) {
            progress = progress.copy(initialPushDone = true)
            stateStore.save(progress)
        }

        // ---- compact ----
        var snapshotWritten = false
        val changeCount = changeFiles.size + if (writtenChangeFile != null) 1 else 0
        if (progress.pending.isEmpty() && changeCount > 0) {
            val base = snapshotFile?.modifiedMillis ?: changeFiles.minOfOrNull { it.third.modifiedMillis } ?: now()
            val due = changeCount > maxChangeFiles || now() - base > snapshotIntervalMillis
            if (due) {
                val seqs = progress.lastApplied
                val snapshot = Snapshot(deviceId, now(), seqs, store.all())
                val written = storage.write(SyncNames.SNAPSHOT, cipher.seal(SyncJson.encodeSnapshot(snapshot).encodeToByteArray()))
                snapshotWritten = true
                progress = progress.copy(snapshotVersion = written.version)
                stateStore.save(progress)
                // Only delete when nobody replaced the snapshot in the meantime (it must still be mine).
                val after = storage.list()
                if (after.firstOrNull { it.name == SyncNames.SNAPSHOT }?.version == written.version) {
                    for (f in after) {
                        val (device, seq) = SyncNames.parseChange(f.name) ?: continue
                        if (seq <= (seqs[device] ?: 0L)) storage.delete(f.name)
                    }
                }
            }
        }
        return SyncReport(pulledFiles, result.applied, pushed, snapshotWritten, progress.pending.size)
    }

    private suspend fun pullPhase(): Pulled {
        var progress = stateStore.load()
        val files = storage.list()
        if (files.none { it.name == SyncNames.HEADER }) throw SyncNotConfiguredException()

        // ---- pull ----
        val incoming = ArrayList<SyncRecord>(progress.pending)
        val applied = progress.lastApplied.toMutableMap()
        var snapshotVersion = progress.snapshotVersion
        var pulledFiles = 0

        val snapshotFile = files.firstOrNull { it.name == SyncNames.SNAPSHOT }
        if (snapshotFile != null && snapshotFile.version != progress.snapshotVersion) {
            val bytes = storage.read(SyncNames.SNAPSHOT)
            if (bytes != null) {
                val snapshot = SyncJson.decodeSnapshot(cipher.open(bytes).decodeToString())
                incoming += snapshot.records
                for ((device, seq) in snapshot.seqs) {
                    if (device != deviceId || readOwnChanges) applied[device] = maxOf(applied[device] ?: 0L, seq)
                }
                snapshotVersion = snapshotFile.version
                pulledFiles++
            }
        }

        val changeFiles = files.mapNotNull { f -> SyncNames.parseChange(f.name)?.let { (d, s) -> Triple(d, s, f) } }
        val others = changeFiles.filter { it.first != deviceId || readOwnChanges }
            .sortedWith(compareBy({ it.first }, { it.second }))
        val blocked = mutableSetOf<String>() // a device whose next file vanished (compacted): its snapshot comes next time
        for ((device, seq, file) in others) {
            if (device in blocked || seq <= (applied[device] ?: 0L)) continue
            val bytes = storage.read(file.name)
            if (bytes == null) {
                blocked += device
                continue
            }
            val batch = SyncJson.decodeBatch(cipher.open(bytes).decodeToString())
            incoming += batch.records
            applied[device] = seq
            pulledFiles++
        }

        val result = RecordApplier(store, deviceId, now).apply(incoming)
        if (dedupe) RecordDeduper(store, deviceId, now).run()
        progress = progress.copy(lastApplied = applied, snapshotVersion = snapshotVersion, pending = result.pending)
        stateStore.save(progress)
        return Pulled(progress, files, snapshotFile, changeFiles, incoming, result, pulledFiles)
    }

    companion object {
        const val DEFAULT_MAX_CHANGE_FILES = 50
        const val DEFAULT_SNAPSHOT_INTERVAL_MILLIS = 7L * 24 * 60 * 60 * 1000
    }
}

/** Creating, opening and removing the sync data on the storage (used by the settings screen). */
class SyncSetup(private val storage: SyncStorage, private val vault: SyncVault) {

    /** The header on the storage, or null when sync was never set up (or the data was deleted). */
    suspend fun readHeader(): SyncHeader? = storage.read(SyncNames.HEADER)?.let { SyncJson.decodeHeader(it.decodeToString()) }

    /** Writes a new header for [passphrase]. Call only when [readHeader] is null. */
    suspend fun create(passphrase: String): SyncCipher {
        val (header, cipher) = vault.create(passphrase)
        storage.write(SyncNames.HEADER, SyncJson.encodeHeader(header).encodeToByteArray())
        return cipher
    }

    /** Deletes every sync file. */
    suspend fun deleteAll() {
        // header last: while it exists the other devices still know sync is set up
        val names = storage.list().map { it.name }
        for (name in names.filter { it != SyncNames.HEADER }) storage.delete(name)
        storage.delete(SyncNames.HEADER)
    }
}
