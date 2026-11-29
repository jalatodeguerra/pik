package com.pik.app.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Changes one device made since its last push: written as chg_<deviceId>_<seq>.bin. */
data class ChangeBatch(val deviceId: String, val seq: Long, val createdAt: Long, val records: List<SyncRecord>)

/** The whole state, plus for every device the highest change file seq that is included. */
data class Snapshot(val deviceId: String, val createdAt: Long, val seqs: Map<String, Long>, val records: List<SyncRecord>)

/** What this device remembers between two syncs (device local, never uploaded). */
data class SyncProgress(
    val initialPushDone: Boolean = false,
    val lastPushedAt: Long = 0,
    val nextSeq: Long = 1,
    val lastApplied: Map<String, Long> = emptyMap(),
    val snapshotVersion: String? = null,
    val pending: List<SyncRecord> = emptyList(),
)

/** JSON text of every sync file (before encryption). The exact format is described in docs/sync-format.md. */
object SyncJson {
    const val FORMAT_VERSION = 1
    private const val KIND_CHANGES = "changes"
    private const val KIND_SNAPSHOT = "snapshot"

    private val json = Json

    // ---- records ----

    private fun recordToJson(r: SyncRecord): JsonObject = buildJsonObject {
        put("table", r.table)
        put("uuid", r.uuid)
        put("updatedAt", r.updatedAt)
        put("deviceId", r.deviceId)
        put("deleted", r.deleted)
        put("fields", r.fields)
    }

    private fun recordFromJson(e: JsonElement): SyncRecord {
        val o = e as? JsonObject ?: throw SyncFormatException("Record is not an object")
        return SyncRecord(
            table = o.str("table"),
            uuid = o.str("uuid"),
            updatedAt = o.long("updatedAt"),
            deviceId = o.str("deviceId"),
            deleted = o.bool("deleted"),
            fields = o["fields"] as? JsonObject ?: throw SyncFormatException("Missing fields"),
        )
    }

    private fun recordsToJson(records: List<SyncRecord>) = JsonArray(records.map(::recordToJson))

    private fun recordsFromJson(e: JsonElement?): List<SyncRecord> =
        (e as? JsonArray ?: throw SyncFormatException("Missing records")).map(::recordFromJson)

    private fun parseRoot(text: String, kind: String): JsonObject {
        val root = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw SyncFormatException("Not JSON")
        val version = root.int("formatVersion")
        if (version > FORMAT_VERSION) throw SyncFormatException("Newer format $version", unsupported = true)
        if (root.str("kind") != kind) throw SyncFormatException("Unexpected file kind")
        return root
    }

    // ---- change batch and snapshot ----

    fun encodeBatch(b: ChangeBatch): String = buildJsonObject {
        put("formatVersion", FORMAT_VERSION)
        put("kind", KIND_CHANGES)
        put("deviceId", b.deviceId)
        put("seq", b.seq)
        put("createdAt", b.createdAt)
        put("records", recordsToJson(b.records))
    }.toString()

    fun decodeBatch(text: String): ChangeBatch {
        val root = parseRoot(text, KIND_CHANGES)
        return ChangeBatch(root.str("deviceId"), root.long("seq"), root.long("createdAt"), recordsFromJson(root["records"]))
    }

    fun encodeSnapshot(s: Snapshot): String = buildJsonObject {
        put("formatVersion", FORMAT_VERSION)
        put("kind", KIND_SNAPSHOT)
        put("deviceId", s.deviceId)
        put("createdAt", s.createdAt)
        put("seqs", JsonObject(s.seqs.mapValues { JsonPrimitive(it.value) }))
        put("records", recordsToJson(s.records))
    }.toString()

    fun decodeSnapshot(text: String): Snapshot {
        val root = parseRoot(text, KIND_SNAPSHOT)
        val seqs = (root["seqs"] as? JsonObject ?: throw SyncFormatException("Missing seqs"))
            .mapValues { it.value.let { v -> (v as? JsonPrimitive)?.content?.toLongOrNull() ?: throw SyncFormatException("Bad seq") } }
        return Snapshot(root.str("deviceId"), root.long("createdAt"), seqs, recordsFromJson(root["records"]))
    }

    // ---- pik-sync.json ----

    fun encodeHeader(h: SyncHeader): String = buildJsonObject {
        put("formatVersion", FORMAT_VERSION)
        put("kdf", "PBKDF2-HMAC-SHA256")
        put("iterations", h.iterations)
        put("salt", h.salt.toBase64())
        put("cipher", "AES-256-GCM")
        put("keyCheck", h.keyCheck.toBase64())
    }.toString()

    fun decodeHeader(text: String): SyncHeader {
        val root = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw SyncFormatException("Not JSON")
        if (root.int("formatVersion") > FORMAT_VERSION) throw SyncFormatException("Newer format", unsupported = true)
        if (root.str("kdf") != "PBKDF2-HMAC-SHA256" || root.str("cipher") != "AES-256-GCM") {
            throw SyncFormatException("Unknown algorithm", unsupported = true)
        }
        val iterations = root.int("iterations")
        if (iterations !in SyncVault.MIN_ITERATIONS..SyncVault.MAX_ITERATIONS) throw SyncFormatException("Bad iteration count")
        val salt = root.str("salt").fromBase64()
        if (salt.size < 8) throw SyncFormatException("Salt too short")
        return SyncHeader(iterations, salt, root.str("keyCheck").fromBase64())
    }

    // ---- device local progress ----

    fun encodeProgress(p: SyncProgress): String = buildJsonObject {
        put("initialPushDone", p.initialPushDone)
        put("lastPushedAt", p.lastPushedAt)
        put("nextSeq", p.nextSeq)
        put("lastApplied", JsonObject(p.lastApplied.mapValues { JsonPrimitive(it.value) }))
        put("snapshotVersion", p.snapshotVersion?.let { JsonPrimitive(it) } ?: JsonNull)
        put("pending", recordsToJson(p.pending))
    }.toString()

    fun decodeProgress(text: String?): SyncProgress {
        if (text.isNullOrBlank()) return SyncProgress()
        return try {
            val root = json.parseToJsonElement(text) as JsonObject
            SyncProgress(
                initialPushDone = root.bool("initialPushDone"),
                lastPushedAt = root.long("lastPushedAt"),
                nextSeq = root.long("nextSeq"),
                lastApplied = (root["lastApplied"] as JsonObject).mapValues { (it.value as JsonPrimitive).content.toLong() },
                snapshotVersion = root.strOrNull("snapshotVersion"),
                pending = recordsFromJson(root["pending"]),
            )
        } catch (e: Exception) {
            // unreadable progress: start again (everything is merged by the newest-wins rule, so this is safe)
            SyncProgress()
        }
    }
}
