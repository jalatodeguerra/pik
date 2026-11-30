package com.pik.app.sync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Natural key deduplication of accounts and categories (see docs/sync-format.md, "Duplicates"). Pure: it looks at the
 * merged records only, so every device that has the same data computes the same result without talking to the others.
 *
 * - Accounts: live accounts with the same type and the same name (trimmed, inner whitespace collapsed, case
 *   insensitive) are one. Categories: same kind and same name. (Categories have no parent.)
 * - The canonical record of a group is the one with the smallest uuid (plain string compare). The others become
 *   tombstones, and every live record that referenced one of them is changed to reference the canonical one. All
 *   changed records are stamped (updatedAt = max(now, old + 1), deviceId = this device) so that they sync.
 * - Starting balance of accounts: the canonical keeps its own. Exception: when no live transaction or recurring rule
 *   uses the canonical account but one of the other accounts is used, the canonical takes the starting balance of the
 *   most used one (ties: smallest uuid). Balances are never added up: the usual cause is the same real opening
 *   balance typed on two installs.
 * - A group is archived only when every member is archived.
 * - Budgets that end up on the same category and month: one is kept (the one that already sits on the canonical
 *   category, else the smallest uuid), the others become tombstones.
 * - Nothing is ever deleted for real, and a second run changes nothing.
 */
object SyncDedupe {

    fun normalizeName(name: String): String = name.trim().split(Regex("\\s+")).joinToString(" ").lowercase()

    /** The records that have to be written (changed or tombstoned), parents first. Empty when nothing is duplicated. */
    fun plan(records: List<SyncRecord>, deviceId: String, now: Long): List<SyncRecord> {
        val rows = LinkedHashMap<Pair<String, String>, SyncRecord>()
        for (r in records) rows[r.table to r.uuid] = r
        val changed = LinkedHashMap<Pair<String, String>, SyncRecord>()

        fun put(r: SyncRecord, fields: JsonObject = r.fields, deleted: Boolean = r.deleted) {
            val updated = r.copy(fields = fields, deleted = deleted, updatedAt = maxOf(now, r.updatedAt + 1), deviceId = deviceId)
            rows[r.table to r.uuid] = updated
            changed[r.table to r.uuid] = updated
        }

        fun live(table: String) = rows.values.filter { it.table == table && !it.deleted }

        // How many live records use each account (for the starting balance rule).
        val accountUse = HashMap<String, Int>()
        for (r in rows.values) {
            if (r.deleted) continue
            when (r.table) {
                SyncSchema.TRANSACTIONS -> {
                    r.fields.strOrNull("accountUuid")?.let { accountUse[it] = (accountUse[it] ?: 0) + 1 }
                    r.fields.strOrNull("toAccountUuid")?.let { accountUse[it] = (accountUse[it] ?: 0) + 1 }
                }
                SyncSchema.RECURRING_RULES -> r.fields.strOrNull("accountUuid")?.let { accountUse[it] = (accountUse[it] ?: 0) + 1 }
            }
        }

        val remap = mapOf(SyncSchema.ACCOUNTS to HashMap<String, String>(), SyncSchema.CATEGORIES to HashMap<String, String>())

        fun groups(table: String, keyOf: (SyncRecord) -> String?): List<List<SyncRecord>> =
            live(table).mapNotNull { r -> keyOf(r)?.let { it to r } }
                .groupBy({ it.first }, { it.second })
                .entries.sortedBy { it.key }
                .map { it.value }
                .filter { it.size > 1 }
                .map { g -> g.sortedBy { it.uuid } }

        fun merge(table: String, group: List<SyncRecord>) {
            val canonical = group.first()
            val others = group.drop(1)
            val patch = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
            if (canonical.fields.bool("archived") && others.any { !it.fields.bool("archived") }) patch["archived"] = JsonPrimitive(false)
            if (table == SyncSchema.ACCOUNTS && (accountUse[canonical.uuid] ?: 0) == 0) {
                val source = others.filter { (accountUse[it.uuid] ?: 0) > 0 }
                    .maxWithOrNull(compareBy<SyncRecord>({ accountUse[it.uuid] ?: 0 }).thenByDescending { it.uuid })
                if (source != null && source.fields.long("startingBalanceCents") != canonical.fields.long("startingBalanceCents")) patch["startingBalanceCents"] = JsonPrimitive(source.fields.long("startingBalanceCents"))
            }
            if (patch.isNotEmpty()) put(canonical, JsonObject(canonical.fields + patch))
            for (o in others) {
                remap.getValue(table)[o.uuid] = canonical.uuid
                put(o, deleted = true)
            }
        }

        for (g in groups(SyncSchema.ACCOUNTS) { r ->
            val name = r.fields.strOrNull("name") ?: return@groups null
            val type = r.fields.strOrNull("type") ?: return@groups null
            "$type|${normalizeName(name)}".takeIf { normalizeName(name).isNotEmpty() }
        }) merge(SyncSchema.ACCOUNTS, g)
        for (g in groups(SyncSchema.CATEGORIES) { r ->
            val name = r.fields.strOrNull("name") ?: return@groups null
            val kind = r.fields.strOrNull("kind") ?: return@groups null
            "$kind|${normalizeName(name)}".takeIf { normalizeName(name).isNotEmpty() }
        }) merge(SyncSchema.CATEGORIES, g)

        if (remap.values.any { it.isNotEmpty() } || live(SyncSchema.BUDGETS).size > 1) {
            dedupeBudgets(rows, remap.getValue(SyncSchema.CATEGORIES)) { r, f, d -> put(r, f, d) }
            // Every other live record that pointed to a merged-away account or category.
            for (r in rows.values.toList()) {
                if (r.deleted || r.table == SyncSchema.BUDGETS) continue
                var fields: MutableMap<String, kotlinx.serialization.json.JsonElement>? = null
                for (ref in SyncSchema.REFS[r.table].orEmpty()) {
                    val map = remap[ref.table] ?: continue
                    val target = r.fields.strOrNull(ref.field)?.let { map[it] } ?: continue
                    if (fields == null) fields = r.fields.toMutableMap()
                    fields[ref.field] = JsonPrimitive(target)
                }
                if (fields != null) put(r, JsonObject(fields))
            }
        }
        return changed.values.sortedBy { SyncSchema.orderOf(it.table) }
    }

    private fun dedupeBudgets(
        rows: Map<Pair<String, String>, SyncRecord>,
        categoryRemap: Map<String, String>,
        put: (SyncRecord, JsonObject, Boolean) -> Unit,
    ) {
        val budgets = rows.values.filter { it.table == SyncSchema.BUDGETS }
        fun slot(category: String, period: String) = "$category|$period"
        val liveBySlot = budgets.filter { !it.deleted }.mapNotNull { b ->
            val cat = b.fields.strOrNull("categoryUuid") ?: return@mapNotNull null
            val period = b.fields.strOrNull("startPeriod") ?: return@mapNotNull null
            slot(categoryRemap[cat] ?: cat, period) to b
        }.groupBy({ it.first }, { it.second })
        val deadBySlot = budgets.filter { it.deleted }.mapNotNull { b ->
            val cat = b.fields.strOrNull("categoryUuid") ?: return@mapNotNull null
            val period = b.fields.strOrNull("startPeriod") ?: return@mapNotNull null
            slot(cat, period) to b
        }.groupBy({ it.first }, { it.second })

        for ((key, group0) in liveBySlot.entries.sortedBy { it.key }) {
            val group = group0.sortedBy { it.uuid }
            val effective = key.substringBefore('|')
            val atSlot = group.firstOrNull { it.fields.strOrNull("categoryUuid") == effective }
            if (atSlot != null) {
                for (b in group) if (b !== atSlot) put(b, b.fields, true)
                continue
            }
            // Every member comes from a merged-away category.
            val winner = group.first()
            val moved = JsonObject(winner.fields + ("categoryUuid" to JsonPrimitive(effective)))
            val occupant = deadBySlot[key]?.minByOrNull { it.uuid }
            if (occupant != null) {
                // A tombstone already sits on that category and month (unique index): it is brought back with the winner's data.
                put(occupant, JsonObject(winner.fields + ("categoryUuid" to JsonPrimitive(effective))), false)
                put(winner, winner.fields, true)
            } else {
                put(winner, moved, false)
            }
            for (b in group.drop(1)) put(b, b.fields, true)
        }
    }
}

/** Runs [SyncDedupe] on a store: after every pull, so that duplicates (also old ones) are cleaned up and synced. */
class RecordDeduper(
    private val store: RecordStore,
    private val deviceId: String,
    private val now: () -> Long,
) {
    /** Returns how many records were changed. */
    suspend fun run(): Int {
        val changed = SyncDedupe.plan(store.all(), deviceId, now())
        if (changed.isEmpty()) return 0
        store.inTransaction { for (r in changed) store.write(r, null) }
        return changed.size
    }
}
