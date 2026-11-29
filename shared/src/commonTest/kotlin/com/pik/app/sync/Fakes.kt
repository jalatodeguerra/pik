package com.pik.app.sync

import kotlinx.serialization.json.JsonObject

/** An in-memory database: records by (table, uuid). Natural keys: merchant_rules.merchantKey, budgets, import_items.sourceKey. */
class FakeStore : RecordStore {
    val rows = LinkedHashMap<Pair<String, String>, SyncRecord>()
    var transactions = 0
    val undeleted = mutableListOf<Pair<String, String>>()

    private fun natural(r: SyncRecord): String? = when (r.table) {
        SyncSchema.MERCHANT_RULES -> r.fields.strOrNull("merchantKey")
        SyncSchema.IMPORT_ITEMS -> r.fields.strOrNull("sourceKey")
        SyncSchema.BUDGETS -> r.fields.strOrNull("categoryUuid") + "|" + r.fields.strOrNull("startPeriod")
        else -> null
    }

    fun put(r: SyncRecord) { rows[r.table to r.uuid] = r }

    /** A local edit: stamps like a repository would. */
    fun edit(table: String, uuid: String, at: Long, device: String, deleted: Boolean? = null, fields: JsonObject? = null) {
        val r = rows.getValue(table to uuid)
        rows[table to uuid] = r.copy(updatedAt = at, deviceId = device, deleted = deleted ?: r.deleted, fields = fields ?: r.fields)
    }

    private fun meta(r: SyncRecord) = RecordMeta(r.uuid, r.updatedAt, r.deviceId, r.deleted)

    override suspend fun meta(table: String, uuid: String) = rows[table to uuid]?.let(::meta)

    override suspend fun naturalConflict(record: SyncRecord): RecordMeta? {
        val key = natural(record) ?: return null
        return rows.values.firstOrNull { it.table == record.table && it.uuid != record.uuid && natural(it) == key }?.let(::meta)
    }

    override suspend fun write(record: SyncRecord, replaceUuid: String?) {
        if (replaceUuid != null) rows.remove(record.table to replaceUuid)
        // hard references must exist, like the foreign keys of the real database
        for (ref in SyncSchema.REFS[record.table].orEmpty()) {
            val target = record.fields.strOrNull(ref.field) ?: continue
            if (ref.hard) check(rows.containsKey(ref.table to target)) { "FK violation ${record.table}.${ref.field}" }
        }
        rows[record.table to record.uuid] = record
    }

    override suspend fun undelete(table: String, uuid: String, updatedAt: Long, deviceId: String) {
        undeleted += table to uuid
        edit(table, uuid, updatedAt, deviceId, deleted = false)
    }

    override suspend fun changedSince(deviceId: String, updatedAfter: Long) =
        rows.values.filter { it.deviceId == deviceId && it.updatedAt > updatedAfter }

    override suspend fun all() = rows.values.toList()

    override suspend fun inTransaction(block: suspend () -> Unit) {
        transactions++
        block()
    }
}

class FakeStorage : SyncStorage {
    val files = LinkedHashMap<String, ByteArray>()
    val versions = LinkedHashMap<String, Int>()
    var clock = 1_000L
    private val times = HashMap<String, Long>()
    var failWith: SyncException? = null

    override suspend fun list(): List<RemoteFile> {
        failWith?.let { throw it }
        return files.map { (n, d) -> RemoteFile(n, times[n] ?: clock, "v${versions[n] ?: 1}", d.size.toLong()) }
    }

    override suspend fun read(name: String): ByteArray? {
        failWith?.let { throw it }
        return files[name]
    }

    override suspend fun write(name: String, data: ByteArray): RemoteFile {
        failWith?.let { throw it }
        files[name] = data
        versions[name] = (versions[name] ?: 0) + 1
        times[name] = clock
        return RemoteFile(name, clock, "v${versions.getValue(name)}", data.size.toLong())
    }

    override suspend fun delete(name: String) {
        files.remove(name)
        versions.remove(name)
        times.remove(name)
    }
}

class FakeState : SyncStateStore {
    var progress = SyncProgress()
    override suspend fun load() = progress
    override suspend fun save(progress: SyncProgress) { this.progress = progress }
}

fun rec(
    table: String, uuid: String, at: Long, device: String = "A", deleted: Boolean = false, fields: JsonObject = syncFields { put("x", 1) },
) = SyncRecord(table, uuid, at, device, deleted, fields)

fun account(uuid: String, at: Long, device: String = "A", name: String = "Cash", deleted: Boolean = false) =
    rec(SyncSchema.ACCOUNTS, uuid, at, device, deleted, syncFields { put("name", name) })

fun category(uuid: String, at: Long, device: String = "A", name: String = "Food", deleted: Boolean = false) =
    rec(SyncSchema.CATEGORIES, uuid, at, device, deleted, syncFields { put("name", name) })

fun tx(uuid: String, at: Long, account: String, category: String?, device: String = "A", deleted: Boolean = false, recurring: String? = null) =
    rec(
        SyncSchema.TRANSACTIONS, uuid, at, device, deleted,
        syncFields {
            put("accountUuid", account); put("toAccountUuid", null as String?); put("categoryUuid", category)
            put("debtUuid", null as String?); put("recurringUuid", recurring); put("amountCents", 100L)
        },
    )
