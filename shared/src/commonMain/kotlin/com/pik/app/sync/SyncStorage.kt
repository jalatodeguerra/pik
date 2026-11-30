package com.pik.app.sync

/** A file in the sync folder. [version] changes whenever the content changes (Drive: the modified time). */
data class RemoteFile(val name: String, val modifiedMillis: Long, val version: String, val size: Long = 0)

/**
 * The flat folder that holds the sync files (Drive appDataFolder). Names are unique: [write] replaces a file with
 * the same name. Errors are reported as [SyncAuthException] and [SyncNetworkException].
 */
interface SyncStorage {
    suspend fun list(): List<RemoteFile>

    /** The content, or null when no file has this name. */
    suspend fun read(name: String): ByteArray?

    /** Creates the file or replaces its content. */
    suspend fun write(name: String, data: ByteArray): RemoteFile

    /** Deletes the file; a missing file is not an error. */
    suspend fun delete(name: String)
}

/** The file names used in the sync folder. */
object SyncNames {
    const val HEADER = "pik-sync.json"
    const val SNAPSHOT = "snapshot.bin"
    private val CHANGE = Regex("""chg_(.+)_(\d+)\.bin""")

    fun change(deviceId: String, seq: Long): String = "chg_${deviceId}_$seq.bin"

    /** (deviceId, seq) of a change file name, or null when the name is not a change file. */
    fun parseChange(name: String): Pair<String, Long>? {
        val m = CHANGE.matchEntire(name) ?: return null
        val seq = m.groupValues[2].toLongOrNull() ?: return null
        return m.groupValues[1] to seq
    }
}
