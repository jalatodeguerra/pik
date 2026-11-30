package com.pik.app.sync

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecordApplierTest {
    private val store = FakeStore()
    private val applier = RecordApplier(store, "me", { 1000L })

    @Test
    fun parentsAreAppliedBeforeChildrenWhateverTheInputOrder() = runTest {
        val result = applier.apply(listOf(tx("t", 5, "a", "c"), category("c", 5), account("a", 5)))
        assertEquals(3, result.applied)
        assertTrue(result.pending.isEmpty())
        assertEquals(1, store.transactions)
    }

    @Test
    fun newerIncomingOverwritesOlderLocal() = runTest {
        store.put(account("a", 5, "me", "old"))
        applier.apply(listOf(account("a", 6, "other", "new")))
        assertEquals("new", store.rows.getValue("accounts" to "a").fields.strOrNull("name"))
        assertEquals("other", store.rows.getValue("accounts" to "a").deviceId)
    }

    @Test
    fun olderIncomingIsIgnored() = runTest {
        store.put(account("a", 6, "me", "mine"))
        val result = applier.apply(listOf(account("a", 5, "other", "theirs")))
        assertEquals(0, result.applied)
        assertEquals("mine", store.rows.getValue("accounts" to "a").fields.strOrNull("name"))
    }

    @Test
    fun tieBreaksOnDeviceIdAndSameRecordIsNotRewritten() = runTest {
        store.put(account("a", 5, "b", "b-name"))
        assertEquals(0, applier.apply(listOf(account("a", 5, "a", "a-name"))).applied)
        assertEquals(1, applier.apply(listOf(account("a", 5, "c", "c-name"))).applied)
        assertEquals(0, applier.apply(listOf(account("a", 5, "c", "c-name"))).applied)
    }

    @Test
    fun deletionWinsWhenNewerAndLosesWhenOlder() = runTest {
        store.put(account("a", 5, "me"))
        applier.apply(listOf(account("a", 6, "other", deleted = true)))
        assertTrue(store.rows.getValue("accounts" to "a").deleted)
        applier.apply(listOf(account("a", 4, "other", deleted = false)))
        assertTrue(store.rows.getValue("accounts" to "a").deleted)
    }

    @Test
    fun duplicatesInOneBatchKeepTheWinner() = runTest {
        applier.apply(listOf(account("a", 5, "x", "five"), account("a", 9, "x", "nine"), account("a", 7, "x", "seven")))
        assertEquals("nine", store.rows.getValue("accounts" to "a").fields.strOrNull("name"))
    }

    @Test
    fun unknownParentKeepsTheRecordPendingUntilItArrives() = runTest {
        val child = tx("t", 5, "a", null)
        val first = applier.apply(listOf(child))
        assertEquals(listOf(child), first.pending)
        assertFalse(store.rows.containsKey("transactions" to "t"))
        val second = applier.apply(first.pending + account("a", 4))
        assertTrue(second.pending.isEmpty())
        assertTrue(store.rows.containsKey("transactions" to "t"))
    }

    @Test
    fun deletedParentIsRestoredForALiveChild() = runTest {
        store.put(category("c", 3, "me", deleted = true))
        store.put(account("a", 3, "me"))
        applier.apply(listOf(tx("t", 5, "a", "c", "other")))
        assertEquals(listOf("categories" to "c"), store.undeleted)
        val c = store.rows.getValue("categories" to "c")
        assertFalse(c.deleted)
        assertEquals("me", c.deviceId)
        assertEquals(1000L, c.updatedAt)
    }

    @Test
    fun aTombstoneDoesNotRestoreItsParent() = runTest {
        store.put(category("c", 3, "me", deleted = true))
        store.put(account("a", 3, "me"))
        applier.apply(listOf(tx("t", 5, "a", "c", "other", deleted = true)))
        assertTrue(store.undeleted.isEmpty())
        assertTrue(store.rows.getValue("categories" to "c").deleted)
    }

    @Test
    fun losingRecordDoesNotRestoreAnything() = runTest {
        store.put(category("c", 3, "me", deleted = true))
        store.put(account("a", 3, "me"))
        store.put(tx("t", 9, "a", null, "me"))
        applier.apply(listOf(tx("t", 5, "a", "c", "other")))
        assertTrue(store.undeleted.isEmpty())
    }

    @Test
    fun unknownSoftReferenceIsDropped() = runTest {
        store.put(account("a", 1, "me"))
        val result = applier.apply(listOf(tx("t", 5, "a", null, recurring = "nope")))
        assertEquals(1, result.applied)
        assertEquals(null, store.rows.getValue("transactions" to "t").fields.strOrNull("recurringUuid"))
    }

    @Test
    fun merchantRuleWithSameKeyMergesAndAdoptsTheWinnersUuid() = runTest {
        store.put(category("c", 1, "me"))
        fun rule(uuid: String, at: Long, device: String) = rec(
            SyncSchema.MERCHANT_RULES, uuid, at, device, fields = syncFields { put("merchantKey", "lidl"); put("categoryUuid", "c") },
        )
        store.put(rule("local-uuid", 5, "me"))
        // older incoming loses
        applier.apply(listOf(rule("remote-uuid", 4, "other")))
        assertTrue(store.rows.containsKey("merchant_rules" to "local-uuid"))
        assertFalse(store.rows.containsKey("merchant_rules" to "remote-uuid"))
        // newer incoming wins and replaces the local row, taking over its uuid
        applier.apply(listOf(rule("remote-uuid", 8, "other")))
        assertFalse(store.rows.containsKey("merchant_rules" to "local-uuid"))
        assertEquals(8L, store.rows.getValue("merchant_rules" to "remote-uuid").updatedAt)
        assertEquals(1, store.rows.values.count { it.table == "merchant_rules" })
    }

    @Test
    fun unknownTablesAreIgnored() = runTest {
        val result = applier.apply(listOf(rec("future_table", "x", 1)))
        assertEquals(0, result.applied)
        assertTrue(result.pending.isEmpty())
    }
}
