package com.pik.web

import com.pik.app.sync.RecordMeta
import com.pik.app.sync.RecordStore
import com.pik.app.sync.RemoteFile
import com.pik.app.sync.SyncAuthException
import com.pik.app.sync.SyncNetworkException
import com.pik.app.sync.SyncProgress
import com.pik.app.sync.SyncRecord
import com.pik.app.sync.SyncStateStore
import com.pik.app.sync.SyncStorage
import com.pik.app.sync.strOrNull
import kotlinx.coroutines.await
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.pik.app.sync.SyncSchema
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.js.JsString

/**
 * Drive's appDataFolder over fetch, for reading only. [write] and [delete] throw: this app never changes anything in
 * Drive. Several files can have one name; the newest wins ([jsDriveList] answers newest first).
 */
internal class ReadOnlyDriveStorage(private val token: String) : SyncStorage {
    private var ids: Map<String, String> = emptyMap()

    override suspend fun list(): List<RemoteFile> {
        val answer = jsDriveList(token).await<JsString>().toString()
        val body = ok(answer)
        val array = try {
            Json.parseToJsonElement(body) as JsonArray
        } catch (e: Exception) {
            throw SyncNetworkException("Bad answer from Drive")
        }
        val newest = LinkedHashMap<String, JsonObject>()
        for (element in array) {
            val file = element as? JsonObject ?: continue
            val name = file.strOrNull("name") ?: continue
            if (name !in newest) newest[name] = file
        }
        ids = newest.mapValues { it.value.strOrNull("id").orEmpty() }
        return newest.map { (name, file) ->
            val modified = file.strOrNull("modifiedTime")?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() } ?: 0L
            val version = file.strOrNull("md5Checksum") ?: file.strOrNull("modifiedTime").orEmpty()
            RemoteFile(name, modified, version, file.strOrNull("size")?.toLongOrNull() ?: 0L)
        }
    }

    override suspend fun read(name: String): ByteArray? {
        val id = ids[name] ?: return null
        val answer = jsDriveGet(token, id).await<JsString>().toString()
        if (answer == "ERR:404") return null
        return decodeBase64(ok(answer))
    }

    override suspend fun write(name: String, data: ByteArray): RemoteFile =
        throw UnsupportedOperationException("The web app is read-only")

    override suspend fun delete(name: String): Unit =
        throw UnsupportedOperationException("The web app is read-only")

    private fun ok(answer: String): String {
        if (answer.startsWith("OK:")) return answer.substring(3)
        when (val reason = answer.removePrefix("ERR:")) {
            "401", "403" -> throw SyncAuthException("Google refused access ($reason)")
            else -> throw SyncNetworkException("Drive request failed ($reason)")
        }
    }
}

@OptIn(ExperimentalEncodingApi::class)
private fun decodeBase64(text: String): ByteArray =
    try {
        Base64.decode(text)
    } catch (e: IllegalArgumentException) {
        throw SyncNetworkException("Bad file content from Drive")
    }

/** The records pulled from Drive, in memory only. Nothing is persisted: closing the tab forgets everything. */
internal class MemoryRecordStore : RecordStore {
    private val rows = LinkedHashMap<Pair<String, String>, SyncRecord>()

    private fun natural(r: SyncRecord): String? = when (r.table) {
        SyncSchema.MERCHANT_RULES -> r.fields.strOrNull("merchantKey")
        SyncSchema.IMPORT_ITEMS -> r.fields.strOrNull("sourceKey")
        SyncSchema.BUDGETS -> r.fields.strOrNull("categoryUuid") + "|" + r.fields.strOrNull("startPeriod")
        else -> null
    }

    private fun meta(r: SyncRecord) = RecordMeta(r.uuid, r.updatedAt, r.deviceId, r.deleted)

    override suspend fun meta(table: String, uuid: String) = rows[table to uuid]?.let(::meta)

    override suspend fun naturalConflict(record: SyncRecord): RecordMeta? {
        val key = natural(record) ?: return null
        return rows.values.firstOrNull { it.table == record.table && it.uuid != record.uuid && natural(it) == key }?.let(::meta)
    }

    override suspend fun write(record: SyncRecord, replaceUuid: String?) {
        if (replaceUuid != null) rows.remove(record.table to replaceUuid)
        rows[record.table to record.uuid] = record
    }

    override suspend fun undelete(table: String, uuid: String, updatedAt: Long, deviceId: String) {
        val r = rows[table to uuid] ?: return
        rows[table to uuid] = r.copy(deleted = false, updatedAt = updatedAt, deviceId = deviceId)
    }

    override suspend fun changedSince(deviceId: String, updatedAfter: Long) =
        rows.values.filter { it.deviceId == deviceId && it.updatedAt > updatedAfter }

    override suspend fun all() = rows.values.toList()

    override suspend fun inTransaction(block: suspend () -> Unit) = block()
}

internal class MemoryStateStore : SyncStateStore {
    private var progress = SyncProgress()
    override suspend fun load() = progress
    override suspend fun save(progress: SyncProgress) {
        this.progress = progress
    }
}
