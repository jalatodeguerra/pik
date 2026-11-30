package com.pik.app.sync

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * Merges incoming records into the local database: newest wins per uuid (see [SyncMerge]), parents before children,
 * references kept valid. A record whose parent is unknown here is returned as pending, to be tried again after the
 * next pull. A parent that exists but is deleted is brought back (a change that uses it is newer information than
 * the deletion), unless the record itself is a tombstone.
 */
class RecordApplier(
    private val store: RecordStore,
    private val deviceId: String,
    private val now: () -> Long,
) {
    data class Result(val applied: Int, val pending: List<SyncRecord>)

    suspend fun apply(incoming: List<SyncRecord>): Result {
        // One record per (table, uuid): the winner of everything received.
        val best = LinkedHashMap<Pair<String, String>, SyncRecord>()
        for (r in incoming) {
            if (SyncSchema.orderOf(r.table) < 0) continue // a table of a newer version: ignored
            val key = r.table to r.uuid
            val current = best[key]
            best[key] = if (current == null) r else SyncMerge.winner(current, r)
        }
        val ordered = best.values.sortedBy { SyncSchema.orderOf(it.table) }
        var applied = 0
        val pending = mutableListOf<SyncRecord>()
        store.inTransaction {
            for (record in ordered) {
                when (applyOne(record)) {
                    Outcome.APPLIED -> applied++
                    Outcome.PENDING -> pending += record
                    Outcome.SKIPPED -> Unit
                }
            }
        }
        return Result(applied, pending)
    }

    private enum class Outcome { APPLIED, PENDING, SKIPPED }

    private suspend fun applyOne(original: SyncRecord): Outcome {
        val local = store.meta(original.table, original.uuid)
        var replaceUuid: String? = null
        if (local != null) {
            if (!SyncMerge.incomingWins(original.updatedAt, original.deviceId, local.updatedAt, local.deviceId)) return Outcome.SKIPPED
        } else {
            val natural = store.naturalConflict(original)
            if (natural != null) {
                if (!SyncMerge.incomingWins(original.updatedAt, original.deviceId, natural.updatedAt, natural.deviceId)) {
                    return Outcome.SKIPPED
                }
                replaceUuid = natural.uuid
            }
        }

        // References: look at all of them before changing anything.
        val refs = SyncSchema.REFS[original.table].orEmpty()
        val fields = original.fields.toMutableMap()
        val toUndelete = mutableListOf<Pair<String, String>>()
        for (ref in refs) {
            val parentUuid = original.fields.strOrNull(ref.field) ?: continue
            val parent = store.meta(ref.table, parentUuid)
            if (parent == null) {
                if (ref.hard) return Outcome.PENDING
                fields[ref.field] = JsonNull
            } else if (parent.deleted && !original.deleted && ref.hard) {
                toUndelete += ref.table to parentUuid
            }
        }
        for ((table, uuid) in toUndelete) store.undelete(table, uuid, now(), deviceId)
        store.write(original.copy(fields = JsonObject(fields)), replaceUuid)
        return Outcome.APPLIED
    }
}
