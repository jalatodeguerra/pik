package com.pik.app.sync

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Several devices that sync through one in-memory folder. */
class SyncEngineTest {
    private val crypto = JvmSyncCrypto()
    private val storage = FakeStorage()
    private val cipher: SyncCipher
    private var time = 10_000L

    init {
        val (header, c) = runBlocking { SyncVault(crypto).create("pw", iterations = 100_000) }
        cipher = c
        storage.files[SyncNames.HEADER] = SyncJson.encodeHeader(header).encodeToByteArray()
        storage.versions[SyncNames.HEADER] = 1
        storage.clock = time
    }

    private inner class Device(val id: String, maxChangeFiles: Int = 50) {
        val store = FakeStore()
        val state = FakeState()
        val engine = SyncEngine(storage, store, state, cipher, id, { time }, maxChangeFiles)
        suspend fun sync() = engine.sync().also { time += 10; storage.clock = time }
        fun names(table: String) = store.rows.values.filter { it.table == table && !it.deleted }.mapNotNull { it.fields.strOrNull("name") }.sorted()
    }

    @Test
    fun aRecordTravelsFromOneDeviceToAnother() = runTest {
        val a = Device("A"); val b = Device("B")
        a.store.put(account("acc", 100, "A", "Wallet"))
        a.store.put(category("cat", 100, "A", "Food"))
        a.store.put(tx("t1", 101, "acc", "cat", "A"))
        val report = a.sync()
        assertEquals(3, report.pushedRecords)
        assertTrue(storage.files.keys.any { it == "chg_A_1.bin" })
        b.sync()
        assertEquals(setOf("accounts" to "acc", "categories" to "cat", "transactions" to "t1"), b.store.rows.keys)
        // nothing new: no file is written
        assertEquals(0, b.sync().pushedRecords)
        assertEquals(1, storage.files.keys.count { SyncNames.parseChange(it) != null })
    }

    @Test
    fun filesAreEncrypted() = runTest {
        val a = Device("A")
        a.store.put(account("acc", 100, "A", "SecretAccountName"))
        a.sync()
        val bytes = storage.files.getValue("chg_A_1.bin")
        assertFalse(bytes.decodeToString().contains("SecretAccountName"))
        assertEquals("PIK1", bytes.copyOf(4).decodeToString())
    }

    @Test
    fun editsAndDeletionsConvergeOnBothDevices() = runTest {
        val a = Device("A"); val b = Device("B")
        a.store.put(account("acc", 100, "A", "Wallet"))
        a.store.put(account("acc2", 100, "A", "Bank"))
        a.sync(); b.sync()
        b.store.edit("accounts", "acc", 200, "B", fields = syncFields { put("name", "Purse") })
        a.store.edit("accounts", "acc2", 210, "A", deleted = true)
        a.sync(); b.sync(); a.sync()
        assertEquals(listOf("Purse"), a.names("accounts"))
        assertEquals(listOf("Purse"), b.names("accounts"))
        assertEquals(a.store.rows, b.store.rows)
    }

    @Test
    fun concurrentEditsResolveByNewestThenDeviceId() = runTest {
        val a = Device("A"); val b = Device("B")
        a.store.put(account("acc", 100, "A", "start"))
        a.sync(); b.sync()
        a.store.edit("accounts", "acc", 300, "A", fields = syncFields { put("name", "from A") })
        b.store.edit("accounts", "acc", 300, "B", fields = syncFields { put("name", "from B") })
        a.sync(); b.sync(); a.sync()
        assertEquals(listOf("from B"), a.names("accounts"))
        assertEquals(listOf("from B"), b.names("accounts"))
    }

    @Test
    fun aNewDeviceStartsFromTheSnapshotAndAlsoPushesItsOwnData() = runTest {
        val a = Device("A", maxChangeFiles = 3)
        a.store.put(account("acc", 100, "A", "Wallet"))
        for (i in 1..4) {
            a.store.put(category("c$i", 100L + i, "A", "cat $i"))
            a.sync()
        }
        assertTrue(storage.files.containsKey(SyncNames.SNAPSHOT))
        val remaining = storage.files.keys.mapNotNull { SyncNames.parseChange(it) }
        assertTrue(remaining.size < 3, "covered change files are deleted: $remaining")
        val c = Device("C")
        c.store.put(account("own", 50, "C", "Own"))
        c.sync()
        assertEquals(listOf("Wallet", "Own").sorted(), c.names("accounts"))
        assertEquals(4, c.store.rows.keys.count { it.first == "categories" })
        a.sync()
        assertEquals(listOf("Own", "Wallet"), a.names("accounts"))
    }

    @Test
    fun aDeviceBehindACompactionCatchesUpFromTheSnapshot() = runTest {
        val a = Device("A", maxChangeFiles = 2); val b = Device("B")
        a.store.put(account("acc", 100, "A", "one"))
        a.sync(); b.sync()
        for (i in 1..4) {
            a.store.put(account("acc$i", 200L + i, "A", "n$i"))
            a.sync()
        }
        // B missed several change files that are now gone
        b.sync()
        assertEquals(a.names("accounts"), b.names("accounts"))
        assertEquals(5, b.names("accounts").size)
    }

    @Test
    fun snapshotIsAlsoWrittenWhenOld() = runTest {
        val a = Device("A")
        a.store.put(account("acc", 100, "A"))
        a.sync()
        assertFalse(storage.files.containsKey(SyncNames.SNAPSHOT))
        time += SyncEngine.DEFAULT_SNAPSHOT_INTERVAL_MILLIS + 1
        a.store.put(account("acc2", 100_000_000_000, "A"))
        a.sync()
        assertTrue(storage.files.containsKey(SyncNames.SNAPSHOT))
        assertTrue(storage.files.keys.none { SyncNames.parseChange(it) != null })
    }

    @Test
    fun aChildThatArrivesBeforeItsParentWaitsAndIsAppliedLater() = runTest {
        val b = Device("B")
        // device A pushed the transaction in a file; its account is in a file from device C that B has not seen yet
        storage.files.clear(); storage.versions.clear()
        val (header, c) = SyncVault(crypto).create("pw", iterations = 100_000)
        storage.files[SyncNames.HEADER] = SyncJson.encodeHeader(header).encodeToByteArray(); storage.versions[SyncNames.HEADER] = 1
        val engine = SyncEngine(storage, b.store, b.state, c, "B", { time })
        suspend fun put2(deviceId: String, seq: Long, vararg records: SyncRecord) {
            val n = SyncNames.change(deviceId, seq)
            storage.files[n] = c.seal(SyncJson.encodeBatch(ChangeBatch(deviceId, seq, 1, records.toList())).encodeToByteArray())
            storage.versions[n] = 1
            storage.clock = time
        }
        put2("A", 1, tx("t", 50, "acc", null, "A"))
        val first = engine.sync()
        assertEquals(1, first.pendingRecords)
        assertFalse(b.store.rows.containsKey("transactions" to "t"))
        put2("C", 1, account("acc", 40, "C"))
        val second = engine.sync()
        assertEquals(0, second.pendingRecords)
        assertTrue(b.store.rows.containsKey("transactions" to "t"))
        assertNotNull(b.store.rows["accounts" to "acc"])
    }

    @Test
    fun pendingRecordsPreventCompaction() = runTest {
        val a = Device("A", maxChangeFiles = 0)
        a.state.progress = SyncProgress(pending = listOf(tx("t", 5, "missing", null, "X")))
        a.store.put(account("acc", 100, "A"))
        assertFalse(a.sync().snapshotWritten)
    }

    @Test
    fun deletedParentComesBackWhenAnotherDeviceStillUsesIt() = runTest {
        val a = Device("A"); val b = Device("B")
        a.store.put(account("acc", 100, "A")); a.store.put(category("cat", 100, "A"))
        a.sync(); b.sync()
        a.store.edit("categories", "cat", 200, "A", deleted = true)
        b.store.put(tx("t", 150, "acc", "cat", "B"))
        a.sync()
        b.sync(); a.sync() // B restores the category, A hears about the transaction and the restored category
        b.sync(); a.sync()
        assertFalse(a.store.rows.getValue("categories" to "cat").deleted)
        assertFalse(b.store.rows.getValue("categories" to "cat").deleted)
        assertTrue(a.store.rows.containsKey("transactions" to "t"))
    }

    @Test
    fun wrongKeyAndMissingHeaderAndAuthErrorsSurface() = runTest {
        val a = Device("A")
        a.store.put(account("acc", 100, "A"))
        a.sync()
        val (_, other) = SyncVault(crypto).create("other", iterations = 100_000)
        val intruder = SyncEngine(storage, FakeStore(), FakeState(), other, "Z", { time })
        assertFailsWith<SyncCryptoException> { intruder.sync() }

        storage.failWith = SyncAuthException()
        assertFailsWith<SyncAuthException> { a.sync() }
        storage.failWith = null

        storage.files.remove(SyncNames.HEADER)
        assertFailsWith<SyncNotConfiguredException> { a.sync() }
    }

    @Test
    fun setupCreatesOpensAndDeletes() = runTest {
        val empty = FakeStorage()
        val setup = SyncSetup(empty, SyncVault(crypto))
        assertEquals(null, setup.readHeader())
        setup.create("my passphrase")
        val header = assertNotNull(setup.readHeader())
        assertNotNull(SyncVault(crypto).unlock(header, "my passphrase"))
        empty.files["chg_A_1.bin"] = ByteArray(3); empty.versions["chg_A_1.bin"] = 1
        setup.deleteAll()
        assertTrue(empty.files.isEmpty())
    }
}
