package com.pik.app.sync

import com.pik.app.domain.DefaultCategoryCatalog
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SyncDedupeTest {
    private fun acc(uuid: String, name: String = "Cash", type: String = "CASH", balance: Long = 1000, archived: Boolean = false,
                    deleted: Boolean = false, at: Long = 10, device: String = "A") =
        rec(SyncSchema.ACCOUNTS, uuid, at, device, deleted, syncFields {
            put("name", name); put("type", type); put("startingBalanceCents", balance); put("archived", archived)
        })

    private fun cat(uuid: String, name: String = "Food", kind: String = "EXPENSE", archived: Boolean = false, deleted: Boolean = false,
                    at: Long = 10, device: String = "A") =
        rec(SyncSchema.CATEGORIES, uuid, at, device, deleted, syncFields {
            put("name", name); put("kind", kind); put("archived", archived)
        })

    private fun budget(uuid: String, category: String?, period: String = "2026-01", limit: Long = 5000, deleted: Boolean = false) =
        rec(SyncSchema.BUDGETS, uuid, 10, "A", deleted, syncFields {
            put("categoryUuid", category); put("startPeriod", period); put("limitCents", limit)
        })

    private fun merchant(uuid: String, category: String) =
        rec(SyncSchema.MERCHANT_RULES, uuid, 10, "A", false, syncFields { put("merchantKey", "k$uuid"); put("categoryUuid", category) })

    private fun apply(records: List<SyncRecord>, device: String = "me", now: Long = 100): Map<Pair<String, String>, SyncRecord> {
        val m = LinkedHashMap<Pair<String, String>, SyncRecord>()
        for (r in records) m[r.table to r.uuid] = r
        for (c in SyncDedupe.plan(records, device, now)) m[c.table to c.uuid] = c
        return m
    }

    private fun Map<Pair<String, String>, SyncRecord>.rec(table: String, uuid: String) = getValue(table to uuid)

    @Test
    fun accountsWithSameNameAndTypeMergeToSmallestUuidAndReferencesMove() {
        val m = apply(listOf(
            acc("b"), acc("a", name = "  cash "),
            category("c", 1),
            tx("t1", 10, "b", "c"),
            tx("t2", 10, "a", "c").let { it.copy(fields = JsonObjectPlus(it, "toAccountUuid", "b")) },
        ))
        assertFalse(m.rec("accounts", "a").deleted)
        assertTrue(m.rec("accounts", "b").deleted)
        assertEquals("me", m.rec("accounts", "b").deviceId)
        assertEquals(100, m.rec("accounts", "b").updatedAt)
        assertEquals("a", m.rec("transactions", "t1").fields.strOrNull("accountUuid"))
        assertEquals("a", m.rec("transactions", "t2").fields.strOrNull("toAccountUuid"))
        assertEquals("me", m.rec("transactions", "t1").deviceId)
    }

    private fun JsonObjectPlus(r: SyncRecord, key: String, value: String) =
        kotlinx.serialization.json.JsonObject(r.fields + (key to kotlinx.serialization.json.JsonPrimitive(value)))

    @Test
    fun noFalseMerges() {
        val records = listOf(
            acc("a", type = "CASH"), acc("b", type = "BANK"), acc("c", name = "Cash 2"),
            cat("x", kind = "EXPENSE", name = "Other"), cat("y", kind = "INCOME", name = "Other"),
            acc("d", deleted = true), cat("z", name = "Other", kind = "EXPENSE", deleted = true),
        )
        assertTrue(SyncDedupe.plan(records, "me", 100).isEmpty())
    }

    @Test
    fun deletedDuplicatesAreIgnored() {
        assertTrue(SyncDedupe.plan(listOf(acc("a"), acc("b", deleted = true)), "me", 100).isEmpty())
    }

    @Test
    fun categoriesMergeAndAllReferencesMove() {
        val rule = rec(SyncSchema.RECURRING_RULES, "r", 10, "A", false, syncFields {
            put("accountUuid", "acc"); put("categoryUuid", "k2"); put("debtUuid", null as String?)
        })
        val item = rec(SyncSchema.IMPORT_ITEMS, "i", 10, "A", false, syncFields {
            put("accountUuid", "acc"); put("transferAccountUuid", null as String?); put("suggestedCategoryUuid", "k2")
            put("transactionUuid", null as String?)
        })
        val m = apply(listOf(
            acc("acc"), cat("k1", "Spesa"), cat("k2", "spesa"), tx("t", 10, "acc", "k2"), rule, item, merchant("m", "k2"),
        ))
        assertTrue(m.rec("categories", "k2").deleted)
        assertEquals("k1", m.rec("transactions", "t").fields.strOrNull("categoryUuid"))
        assertEquals("k1", m.rec("recurring_rules", "r").fields.strOrNull("categoryUuid"))
        assertEquals("k1", m.rec("import_items", "i").fields.strOrNull("suggestedCategoryUuid"))
        assertEquals("k1", m.rec("merchant_rules", "m").fields.strOrNull("categoryUuid"))
    }

    @Test
    fun archivedOnlyWhenAllMembersAre() {
        val m = apply(listOf(cat("a", archived = true), cat("b", archived = false)))
        assertEquals(false, m.rec("categories", "a").fields.get("archived").toString().toBoolean())
        val n = apply(listOf(cat("a", archived = true), cat("b", archived = true)))
        assertEquals(10, n.rec("categories", "a").updatedAt) // untouched
    }

    @Test
    fun canonicalKeepsItsStartingBalanceNormally() {
        val m = apply(listOf(acc("a", balance = 500), acc("b", balance = 900), category("c", 1), tx("t", 10, "a", "c"), tx("u", 10, "b", "c")))
        assertEquals(500L, m.rec("accounts", "a").fields.long("startingBalanceCents"))
    }

    @Test
    fun canonicalWithoutTransactionsTakesBalanceOfTheUsedDuplicate() {
        val m = apply(listOf(acc("a", balance = 0), acc("b", balance = 900), acc("c", balance = 700), category("k", 1),
            tx("t", 10, "b", "k"), tx("u", 10, "c", "k"), tx("v", 10, "c", "k")))
        assertEquals(700L, m.rec("accounts", "a").fields.long("startingBalanceCents")) // c is the most used
        assertEquals("a", m.rec("transactions", "t").fields.strOrNull("accountUuid"))
    }

    @Test
    fun budgetsOnSameCategoryAndMonthKeepOne() {
        val m = apply(listOf(cat("k1"), cat("k2", "food"), budget("b1", "k1"), budget("b2", "k2"), budget("b3", "k2", period = "2026-02")))
        assertFalse(m.rec("budgets", "b1").deleted)
        assertTrue(m.rec("budgets", "b2").deleted)
        assertFalse(m.rec("budgets", "b3").deleted)
        assertEquals("k1", m.rec("budgets", "b3").fields.strOrNull("categoryUuid"))
    }

    @Test
    fun budgetOnLoserMovesWhenSlotIsFreeAndRevivesTombstoneOnSlot() {
        val free = apply(listOf(cat("k1"), cat("k2", "food"), budget("b2", "k2")))
        assertEquals("k1", free.rec("budgets", "b2").fields.strOrNull("categoryUuid"))
        assertFalse(free.rec("budgets", "b2").deleted)

        val taken = apply(listOf(cat("k1"), cat("k2", "food"), budget("old", "k1", deleted = true), budget("b2", "k2", limit = 777)))
        assertFalse(taken.rec("budgets", "old").deleted)
        assertEquals(777L, taken.rec("budgets", "old").fields.long("limitCents"))
        assertTrue(taken.rec("budgets", "b2").deleted)
        assertEquals("k2", taken.rec("budgets", "b2").fields.strOrNull("categoryUuid")) // stays out of the unique slot
    }

    @Test
    fun idempotent() {
        val m = apply(listOf(acc("a"), acc("b"), cat("k1"), cat("k2"), tx("t", 10, "b", "k2"), budget("b1", "k1"), budget("b2", "k2")))
        assertTrue(SyncDedupe.plan(m.values.toList(), "me", 200).isEmpty())
    }

    @Test
    fun twoDevicesConvergeInEitherOrder() {
        // Device P (phone, joined) and W (web) hold the same data; both dedupe, then exchange results.
        val base = listOf(acc("a"), acc("b"), cat("k1"), cat("k2"), tx("t", 10, "b", "k2"))
        val p = apply(base, "P", 100)
        val w = apply(base, "W", 150)
        // P's changes reach W and W's reach P through the normal merge; both end up equal in content.
        fun merged(x: Map<Pair<String, String>, SyncRecord>, y: Map<Pair<String, String>, SyncRecord>): Map<Pair<String, String>, SyncRecord> {
            val out = LinkedHashMap(x)
            for ((k, r) in y) out[k] = out[k]?.let { SyncMerge.winner(it, r) } ?: r
            return out
        }
        val pw = merged(p, w)
        val wp = merged(w, p)
        fun content(m: Map<Pair<String, String>, SyncRecord>) = m.mapValues { it.value.deleted to it.value.fields }
        assertEquals(content(pw), content(wp))
        assertTrue(SyncDedupe.plan(pw.values.toList(), "P", 300).isEmpty())
        assertTrue(SyncDedupe.plan(wp.values.toList(), "W", 300).isEmpty())
    }

    @Test
    fun deduperWritesThroughTheStoreAndKeepsForeignKeysValid() = runTest {
        val store = FakeStore()
        listOf(acc("a"), acc("b"), cat("k"), tx("t", 10, "b", "k")).forEach(store::put)
        assertEquals(2, RecordDeduper(store, "me", { 100 }).run()) // tombstone of b and the remapped transaction
        assertEquals(0, RecordDeduper(store, "me", { 200 }).run())
        assertEquals("a", store.rows.getValue("transactions" to "t").fields.strOrNull("accountUuid"))
    }

    @Test
    fun staleDeviceReviveOfLoserIsMergedAgain() = runTest {
        val store = FakeStore()
        listOf(acc("a"), acc("b"), category("k", 1), tx("t", 10, "b", "k")).forEach(store::put)
        RecordDeduper(store, "me", { 100 }).run()
        // a stale device still sends t on account b: the applier brings b back, the next merge retires it again
        RecordApplier(store, "me", { 120 }).apply(listOf(tx("t", 150, "b", "k", device = "old")))
        assertFalse(store.rows.getValue("accounts" to "b").deleted)
        RecordDeduper(store, "me", { 130 }).run()
        assertTrue(store.rows.getValue("accounts" to "b").deleted)
        assertEquals("a", store.rows.getValue("transactions" to "t").fields.strOrNull("accountUuid"))
    }

    @Test
    fun defaultCategoryUuidsAreFixedUniqueAndLanguageIndependent() {
        val uuids = DefaultCategoryCatalog.entries.map { it.uuid }
        assertEquals(uuids.size, uuids.toSet().size)
        assertEquals("de7a0c47-ca7e-4000-8000-000000000001", DefaultCategoryCatalog.entries.first().uuid)
        assertEquals("de7a0c47-ca7e-4000-8000-000000000104", DefaultCategoryCatalog.entries.last().uuid)
        assertTrue(uuids.all { Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(it) })
        assertNotNull(DefaultCategoryCatalog.entries.firstOrNull { it.en == "Groceries" && it.it == "Spesa" })
    }

    @Test
    fun seededDefaultsOnTwoInstallsAreNotDuplicatesAndDoNotBeatEdits() {
        val seeds = DefaultCategoryCatalog.entries.map { e ->
            category(e.uuid, DefaultCategoryCatalog.SEED_UPDATED_AT, "x", e.en)
        }
        assertTrue(SyncDedupe.plan(seeds, "me", 100).isEmpty())
        val edited = category(DefaultCategoryCatalog.entries[0].uuid, 50, "y", "Mine")
        assertEquals("Mine", SyncMerge.winner(seeds[0], edited).fields.strOrNull("name"))
        val deleted = edited.copy(deleted = true)
        assertTrue(SyncMerge.winner(seeds[0], deleted).deleted)
    }
}
