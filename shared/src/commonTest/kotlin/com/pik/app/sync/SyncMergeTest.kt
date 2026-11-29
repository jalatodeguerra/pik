package com.pik.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncMergeTest {
    @Test
    fun newerWins() {
        assertTrue(SyncMerge.incomingWins(2, "a", 1, "z"))
        assertFalse(SyncMerge.incomingWins(1, "z", 2, "a"))
    }

    @Test
    fun tieGoesToLargerDeviceId() {
        assertTrue(SyncMerge.incomingWins(5, "b", 5, "a"))
        assertFalse(SyncMerge.incomingWins(5, "a", 5, "b"))
    }

    @Test
    fun identicalStampIsNotAChange() {
        assertFalse(SyncMerge.incomingWins(5, "a", 5, "a"))
    }

    @Test
    fun winnerIsOrderIndependent() {
        val a = account("u", 5, "a", "from a")
        val b = account("u", 5, "b", "from b")
        assertEquals(b, SyncMerge.winner(a, b))
        assertEquals(b, SyncMerge.winner(b, a))
        val older = account("u", 4, "z", "old")
        assertEquals(a, SyncMerge.winner(older, a))
    }

    @Test
    fun orderPutsParentsBeforeChildren() {
        for ((table, refs) in SyncSchema.REFS) {
            for (ref in refs) assertTrue(SyncSchema.orderOf(ref.table) < SyncSchema.orderOf(table), "$table.${ref.field}")
        }
        assertEquals(SyncSchema.ORDER.toSet(), SyncSchema.REFS.keys)
    }
}
