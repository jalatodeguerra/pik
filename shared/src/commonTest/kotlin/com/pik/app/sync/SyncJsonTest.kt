package com.pik.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncJsonTest {
    private val records = listOf(
        account("a-1", 10, "dev-1", "Caffè \"Roma\" €"),
        tx("t-1", 1_700_000_000_123, "a-1", null, "dev-1", deleted = true),
        rec(SyncSchema.DEBTS, "d-1", 3, "dev-2", fields = syncFields { put("name", "Loan"); put("originalAmountCents", null as Long?); put("aprBasisPoints", 1250); put("archived", false) }),
    )

    @Test
    fun batchRoundTrip() {
        val batch = ChangeBatch("dev-1", 7, 99, records)
        assertEquals(batch, SyncJson.decodeBatch(SyncJson.encodeBatch(batch)))
    }

    @Test
    fun snapshotRoundTrip() {
        val snap = Snapshot("dev-1", 99, mapOf("dev-1" to 7L, "dev-2" to 3L), records)
        assertEquals(snap, SyncJson.decodeSnapshot(SyncJson.encodeSnapshot(snap)))
    }

    @Test
    fun headerRoundTrip() {
        val h = SyncHeader(600_000, ByteArray(16) { it.toByte() }, ByteArray(50) { (it * 3).toByte() })
        assertEquals(h, SyncJson.decodeHeader(SyncJson.encodeHeader(h)))
    }

    @Test
    fun progressRoundTripAndFallback() {
        val p = SyncProgress(true, 55, 4, mapOf("x" to 2L), "v3", records)
        assertEquals(p, SyncJson.decodeProgress(SyncJson.encodeProgress(p)))
        assertEquals(SyncProgress(), SyncJson.decodeProgress("not json"))
        assertEquals(SyncProgress(), SyncJson.decodeProgress(null))
    }

    @Test
    fun nullFieldsKeepTheirKey() {
        val text = SyncJson.encodeBatch(ChangeBatch("d", 1, 1, listOf(tx("t", 1, "a", null))))
        assertTrue(text.contains("\"categoryUuid\":null"))
        val back = SyncJson.decodeBatch(text).records.single()
        assertNull(back.fields.strOrNull("categoryUuid"))
    }

    @Test
    fun newerFormatIsRejected() {
        val text = SyncJson.encodeBatch(ChangeBatch("d", 1, 1, emptyList())).replace("\"formatVersion\":1", "\"formatVersion\":2")
        val e = assertFailsWith<SyncFormatException> { SyncJson.decodeBatch(text) }
        assertTrue(e.unsupported)
    }

    @Test
    fun wrongKindAndGarbageAreRejected() {
        assertFailsWith<SyncFormatException> { SyncJson.decodeSnapshot(SyncJson.encodeBatch(ChangeBatch("d", 1, 1, emptyList()))) }
        assertFailsWith<SyncFormatException> { SyncJson.decodeBatch("{") }
        assertFailsWith<SyncFormatException> { SyncJson.decodeHeader("""{"formatVersion":1,"kdf":"PBKDF2-HMAC-SHA256","cipher":"AES-256-GCM","iterations":5,"salt":"AAAAAAAAAAAAAAAAAAAAAA==","keyCheck":"AA=="}""") }
    }

    @Test
    fun fileNames() {
        assertEquals("chg_dev-1_12.bin", SyncNames.change("dev-1", 12))
        assertEquals("dev-1" to 12L, SyncNames.parseChange("chg_dev-1_12.bin"))
        assertNull(SyncNames.parseChange("snapshot.bin"))
        assertNull(SyncNames.parseChange("chg_x_y.bin"))
    }
}
