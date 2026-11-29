package com.pik.app.sync

import com.pik.app.domain.TransactionType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The web app's way of working (reads everything, edits in memory, pushes one change file) against a phone. */
class WebEditingTest {
    private val crypto = JvmSyncCrypto()
    private val storage = FakeStorage()
    private val cipher: SyncCipher
    private var time = 10_000L
    private var uuidCounter = 0

    init {
        val (header, c) = runBlocking { SyncVault(crypto).create("pw", iterations = 100_000) }
        cipher = c
        storage.files[SyncNames.HEADER] = SyncJson.encodeHeader(header).encodeToByteArray()
        storage.versions[SyncNames.HEADER] = 1
        storage.clock = time
    }

    private fun tick() { time += 10; storage.clock = time }

    private class Phone(val engine: SyncEngine, val store: FakeStore)

    private fun phone(maxChangeFiles: Int = 50): Phone {
        val store = FakeStore()
        return Phone(SyncEngine(storage, store, FakeState(), cipher, "phone", { time }, maxChangeFiles), store)
    }

    private inner class Web(val id: String = "web-1") {
        val store = FakeStore()
        val state = FakeState()
        val dirty = mutableListOf<SyncRecord>()
        val editor = RecordEditor(store, id, { time }, { "$id-${++uuidCounter}" })
        suspend fun open() {
            SyncEngine(storage, store, state, cipher, id, { time }, readOwnChanges = true).pull()
        }
        suspend fun push() {
            val known = state.load().lastApplied[id] ?: 0L
            val seq = ChangePusher(storage, cipher, id, { time }).push(dirty, known)
            state.save(state.load().copy(lastApplied = state.load().lastApplied + (id to seq)))
            dirty.clear()
            tick()
        }
        suspend fun save(input: TransactionInput, uuid: String? = null) {
            dirty += (editor.saveTransaction(uuid, input) as EditResult.Done).changed
        }
    }

    private suspend fun seedPhone(phone: Phone) {
        phone.store.put(rec(SyncSchema.ACCOUNTS, "acc", 100, "phone", fields = syncFields { put("name", "Cash"); put("type", "CASH"); put("startingBalanceCents", 0L); put("archived", false); put("sortOrder", 1); put("createdAt", 1L) }))
        phone.store.put(rec(SyncSchema.CATEGORIES, "food", 100, "phone", fields = syncFields { put("name", "Food"); put("kind", "EXPENSE"); put("colorKey", "c"); put("iconKey", "i"); put("archived", false); put("sortOrder", 1) }))
        phone.engine.sync(); tick()
    }

    private fun input(amount: Long) = TransactionInput(TransactionType.EXPENSE, amount, LocalDate(2026, 3, 1), "acc", null, "food", "web")

    @Test
    fun pushedFileIsEncryptedGzippedAndHoldsTheRecords() = runTest {
        val phone = phone(); seedPhone(phone)
        val web = Web(); web.open()
        web.save(input(1234)); web.push()
        val bytes = storage.files.getValue("chg_web-1_1.bin")
        assertEquals("PIK1", bytes.copyOf(4).decodeToString())
        val plain = cipher.open(bytes).decodeToString()
        val batch = SyncJson.decodeBatch(plain)
        assertEquals("web-1", batch.deviceId); assertEquals(1L, batch.seq)
        val r = batch.records.single()
        assertEquals(SyncSchema.TRANSACTIONS, r.table); assertEquals("web-1", r.deviceId); assertEquals(1234L, r.fields.long("amountCents"))
        // only change files are ever created by the web: the header is untouched and there is no snapshot
        assertEquals(setOf(SyncNames.HEADER, "chg_phone_1.bin", "chg_web-1_1.bin"), storage.files.keys)
    }

    @Test
    fun phoneAppliesWebEditsAndDeletes() = runTest {
        val phone = phone(); seedPhone(phone)
        val web = Web(); web.open()
        web.save(input(500)); web.push()
        phone.engine.sync(); tick()
        val tx = phone.store.rows.values.single { it.table == SyncSchema.TRANSACTIONS }
        assertEquals(500L, tx.fields.long("amountCents"))
        web.save(input(700), tx.uuid); web.push()
        phone.engine.sync(); tick()
        assertEquals(700L, phone.store.rows.getValue(SyncSchema.TRANSACTIONS to tx.uuid).fields.long("amountCents"))
        web.dirty += (web.editor.deleteTransaction(tx.uuid) as EditResult.Done).changed; web.push()
        phone.engine.sync()
        assertTrue(phone.store.rows.getValue(SyncSchema.TRANSACTIONS to tx.uuid).deleted)
        assertEquals(listOf("chg_web-1_1.bin", "chg_web-1_2.bin", "chg_web-1_3.bin"), storage.files.keys.filter { it.startsWith("chg_web") })
    }

    @Test
    fun aNewWebSessionSeesItsOwnEarlierEditsAndContinuesTheSeq() = runTest {
        val phone = phone(); seedPhone(phone)
        val first = Web(); first.open()
        first.save(input(111)); first.push()
        val second = Web(); second.open() // a reload: memory is empty
        assertEquals(1, second.store.rows.values.count { it.table == SyncSchema.TRANSACTIONS })
        second.save(input(222)); second.push()
        assertNotNull(storage.files["chg_web-1_2.bin"])
    }

    @Test
    fun seqNeverGoesBackWhenThePhoneCompactedAndDeletedTheWebFiles() = runTest {
        val phone = phone(maxChangeFiles = 1); seedPhone(phone)
        val web = Web(); web.open()
        web.save(input(111)); web.push()
        web.save(input(222)); web.push()
        phone.engine.sync(); tick() // reads both web files, compacts (more than 1 change file), deletes them
        assertTrue(storage.files.keys.none { it.startsWith("chg_web") })
        assertNotNull(storage.files[SyncNames.SNAPSHOT])
        val reload = Web(); reload.open()
        assertEquals(2, reload.store.rows.values.count { it.table == SyncSchema.TRANSACTIONS })
        reload.save(input(333)); reload.push()
        assertEquals(listOf("chg_web-1_3.bin"), storage.files.keys.filter { it.startsWith("chg_web") })
        phone.engine.sync()
        assertEquals(3, phone.store.rows.values.count { it.table == SyncSchema.TRANSACTIONS })
    }

    @Test
    fun aNewWebDeviceIdStartsAtSeqOneAndThePhoneStillApplies() = runTest {
        val phone = phone(maxChangeFiles = 1); seedPhone(phone)
        val old = Web("web-old"); old.open()
        old.save(input(1)); old.push(); old.save(input(2)); old.push()
        phone.engine.sync(); tick()
        val fresh = Web("web-new"); fresh.open()
        fresh.save(input(3)); fresh.push()
        assertNotNull(storage.files["chg_web-new_1.bin"])
        phone.engine.sync()
        assertEquals(3, phone.store.rows.values.count { it.table == SyncSchema.TRANSACTIONS })
    }

    @Test
    fun pullBeforePushKeepsAPhoneEditThatHappenedMeanwhile() = runTest {
        val phone = phone(); seedPhone(phone)
        val web = Web(); web.open()
        web.save(input(100)); web.push()
        phone.engine.sync(); tick()
        val tx = phone.store.rows.values.single { it.table == SyncSchema.TRANSACTIONS }
        // the phone edits the same record later, the web has not pulled yet
        phone.store.edit(SyncSchema.TRANSACTIONS, tx.uuid, time + 500, "phone", fields = syncFields {
            put("type", "EXPENSE"); put("amountCents", 999L); put("date", "2026-03-01"); put("accountUuid", "acc"); put("toAccountUuid", null as String?)
            put("categoryUuid", "food"); put("note", "phone"); put("debtUuid", null as String?); put("recurringUuid", null as String?); put("createdAt", 1L)
        })
        phone.engine.sync(); tick()
        web.open() // pull before editing: the newer phone version wins in the web's memory
        assertEquals(999L, web.store.rows.getValue(SyncSchema.TRANSACTIONS to tx.uuid).fields.long("amountCents"))
    }
}
