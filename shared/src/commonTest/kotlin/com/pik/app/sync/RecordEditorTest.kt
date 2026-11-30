package com.pik.app.sync

import com.pik.app.domain.DebtEntryType
import com.pik.app.domain.DebtType
import com.pik.app.domain.RecurrenceUnit
import com.pik.app.domain.RecurringKind
import com.pik.app.domain.TransactionType
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordEditorTest {
    private val store = FakeStore()
    private var clock = 5_000L
    private var counter = 0
    private val editor = RecordEditor(store, "web", { clock }, { "new-${++counter}" })
    private val today = LocalDate(2026, 3, 15)

    private fun seed() {
        store.put(rec(SyncSchema.ACCOUNTS, "acc", 100, "phone", fields = syncFields { put("name", "Cash"); put("type", "CASH"); put("startingBalanceCents", 0L); put("archived", false); put("sortOrder", 1); put("createdAt", 1L) }))
        store.put(rec(SyncSchema.ACCOUNTS, "bank", 100, "phone", fields = syncFields { put("name", "Bank"); put("type", "BANK"); put("startingBalanceCents", 0L); put("archived", false); put("sortOrder", 2); put("createdAt", 1L) }))
        store.put(rec(SyncSchema.CATEGORIES, "food", 100, "phone", fields = syncFields { put("name", "Food"); put("kind", "EXPENSE"); put("colorKey", "c"); put("iconKey", "i"); put("archived", false); put("sortOrder", 1) }))
        store.put(rec(SyncSchema.CATEGORIES, "pay", 100, "phone", fields = syncFields { put("name", "Salary"); put("kind", "INCOME"); put("colorKey", "c"); put("iconKey", "i"); put("archived", false); put("sortOrder", 2) }))
    }

    private fun expense(amount: Long = 1250, category: String? = "food", note: String = " lunch ") =
        TransactionInput(TransactionType.EXPENSE, amount, today, "acc", null, category, note)

    private fun done(r: EditResult) = (r as EditResult.Done)

    @Test
    fun newExpenseHasEveryFieldAndTheWebStamp() = runTest {
        seed()
        val r = done(editor.saveTransaction(null, expense()))
        val rec = r.changed.single()
        assertEquals("new-1", rec.uuid); assertEquals("new-1", r.uuid)
        assertEquals("web", rec.deviceId); assertEquals(5_000L, rec.updatedAt); assertFalse(rec.deleted)
        val f = rec.fields
        assertEquals("EXPENSE", f.str("type")); assertEquals(1250L, f.long("amountCents")); assertEquals("2026-03-15", f.str("date"))
        assertEquals("acc", f.str("accountUuid")); assertNull(f.strOrNull("toAccountUuid")); assertEquals("food", f.str("categoryUuid"))
        assertEquals("lunch", f.str("note")); assertNull(f.strOrNull("debtUuid")); assertNull(f.strOrNull("recurringUuid"))
        assertEquals(5_000L, f.long("createdAt"))
        // every key is present, nulls included
        assertEquals(setOf("type", "amountCents", "date", "accountUuid", "toAccountUuid", "categoryUuid", "note", "debtUuid", "recurringUuid", "createdAt"), f.keys)
        assertEquals(rec, store.rows[SyncSchema.TRANSACTIONS to "new-1"])
    }

    @Test
    fun editKeepsUuidAndCreatedAtAndAlwaysBeatsTheOldVersion() = runTest {
        seed()
        done(editor.saveTransaction(null, expense()))
        clock = 4_000L // the web clock is behind the stored record
        val r = done(editor.saveTransaction("new-1", expense(amount = 999)))
        val rec = r.changed.single()
        assertEquals("new-1", rec.uuid); assertEquals(5_001L, rec.updatedAt); assertEquals(5_000L, rec.fields.long("createdAt"))
        assertEquals(999L, rec.fields.long("amountCents"))
    }

    @Test
    fun transferUsesTwoAccountsAndNoCategory() = runTest {
        seed()
        val ok = done(editor.saveTransaction(null, TransactionInput(TransactionType.TRANSFER, 5000, today, "acc", "bank", "food", "x"))).changed.single()
        assertEquals("bank", ok.fields.str("toAccountUuid")); assertNull(ok.fields.strOrNull("categoryUuid"))
        assertEquals(EditResult.Rejected(EditProblem.INVALID), editor.saveTransaction(null, TransactionInput(TransactionType.TRANSFER, 5000, today, "acc", "acc")))
        assertEquals(EditResult.Rejected(EditProblem.INVALID), editor.saveTransaction(null, TransactionInput(TransactionType.TRANSFER, 5000, today, "acc", null)))
    }

    @Test
    fun validationMirrorsThePhone() = runTest {
        seed()
        assertEquals(EditResult.Rejected(EditProblem.INVALID), editor.saveTransaction(null, expense(amount = 0)))
        assertEquals(EditResult.Rejected(EditProblem.NEEDS_CATEGORY), editor.saveTransaction(null, expense(category = null)))
        // an income category for an expense is not offered by the phone either
        assertEquals(EditResult.Rejected(EditProblem.NEEDS_CATEGORY), editor.saveTransaction(null, expense(category = "pay")))
        assertEquals(EditResult.Rejected(EditProblem.INVALID), editor.saveTransaction(null, expense().copy(accountUuid = "nope")))
        assertEquals(EditResult.Rejected(EditProblem.NOT_FOUND), editor.saveTransaction("ghost", expense()))
        assertTrue(store.rows.keys.none { it.first == SyncSchema.TRANSACTIONS })
        done(editor.saveTransaction(null, TransactionInput(TransactionType.INCOME, 200000, today, "bank", null, "pay", "")))
    }

    @Test
    fun adjustmentsCannotBeEditedButCanBeDeleted() = runTest {
        seed()
        store.put(rec(SyncSchema.TRANSACTIONS, "adj", 300, "phone", fields = syncFields {
            put("type", "ADJUSTMENT"); put("amountCents", -500L); put("date", "2026-03-01"); put("accountUuid", "acc"); put("toAccountUuid", null as String?)
            put("categoryUuid", null as String?); put("note", "Balance check"); put("debtUuid", null as String?); put("recurringUuid", null as String?); put("createdAt", 300L)
        }))
        assertEquals(EditResult.Rejected(EditProblem.ADJUSTMENT_NOT_EDITABLE), editor.saveTransaction("adj", expense()))
        val t = done(editor.deleteTransaction("adj")).changed.single()
        assertTrue(t.deleted); assertEquals("web", t.deviceId); assertEquals("Balance check", t.fields.str("note"))
        assertTrue(done(editor.deleteTransaction("adj")).changed.isEmpty()) // already deleted
        assertEquals(EditResult.Rejected(EditProblem.NOT_FOUND), editor.deleteTransaction("ghost"))
    }

    private fun debt() = DebtEdit("Car", 100000, 120000, 550, 650, DebtType.CAR_LOAN, 20000, 10, 48, 12)

    @Test
    fun debtLifecycleWithPaymentsEntriesAndRule() = runTest {
        seed()
        val d = done(editor.saveDebt(null, debt())).changed.single()
        assertEquals("Car", d.fields.str("name")); assertEquals(1, d.fields.int("sortOrder")); assertEquals(550, d.fields.int("aprBasisPoints"))
        assertEquals(48, d.fields.int("totalInstallments"))
        val debtUuid = d.uuid
        // a type without instalments forgets them
        val other = done(editor.saveDebt(debtUuid, debt().copy(type = DebtType.OTHER))).changed.single()
        assertNull(other.fields.intOrNull("totalInstallments")); assertNull(other.fields.intOrNull("installmentsPaidBefore"))
        assertEquals(1, other.fields.int("sortOrder")); assertEquals(d.fields.long("createdAt"), other.fields.long("createdAt"))
        assertEquals(EditResult.Rejected(EditProblem.INVALID), editor.saveDebt(null, debt().copy(name = "  ")))
        assertEquals(EditResult.Rejected(EditProblem.INVALID), editor.saveDebt(null, debt().copy(tanBasisPoints = 10_001)))

        val entry = done(editor.addDebtEntry(debtUuid, DebtEntryType.FEE, 500, today, " late ")).changed.single()
        assertEquals(SyncSchema.DEBT_ENTRIES, entry.table); assertEquals(debtUuid, entry.fields.str("debtUuid")); assertEquals("late", entry.fields.str("note"))
        assertEquals(EditResult.Rejected(EditProblem.INVALID), editor.addDebtEntry(debtUuid, DebtEntryType.FEE, -5, today, ""))

        val pay = done(editor.logDebtPayment(debtUuid, "acc", 20000, today, "rata")).changed.single()
        assertEquals("EXPENSE", pay.fields.str("type")); assertEquals(debtUuid, pay.fields.str("debtUuid")); assertNull(pay.fields.strOrNull("categoryUuid"))

        // editing a debt payment keeps the debt and never takes a category
        val edited = done(editor.saveTransaction(pay.uuid, expense(amount = 21000, category = "food"))).changed.single()
        assertEquals(debtUuid, edited.fields.str("debtUuid")); assertNull(edited.fields.strOrNull("categoryUuid"))

        // a debt with payments cannot be deleted
        assertEquals(EditResult.Rejected(EditProblem.DEBT_HAS_PAYMENTS), editor.deleteDebt(debtUuid))
        done(editor.deleteTransaction(pay.uuid))
        val ruleDone = done(editor.syncDebtRule(debtUuid, true, "acc", today)).changed.single()
        assertEquals("DEBT_PAYMENT", ruleDone.fields.str("kind")); assertEquals(20000L, ruleDone.fields.long("amountCents"))
        assertEquals("2026-04-10", ruleDone.fields.str("startDate")) // the 10th of March is behind us
        // delete cascades: entries and the rule go with the debt
        val cascade = done(editor.deleteDebt(debtUuid)).changed
        assertEquals(setOf(SyncSchema.DEBTS, SyncSchema.DEBT_ENTRIES, SyncSchema.RECURRING_RULES), cascade.map { it.table }.toSet())
        assertTrue(cascade.all { it.deleted && it.deviceId == "web" })
    }

    @Test
    fun archivingADebtDeactivatesItsRuleAndUnarchivingCatchesUp() = runTest {
        seed()
        val debtUuid = done(editor.saveDebt(null, debt())).uuid!!
        val rule = done(editor.syncDebtRule(debtUuid, true, "acc", today)).changed.single()
        done(editor.setDebtArchived(debtUuid, true, today))
        assertFalse(store.rows.getValue(SyncSchema.RECURRING_RULES to rule.uuid).fields.bool("active"))
        done(editor.setDebtArchived(debtUuid, false, LocalDate(2026, 7, 2)))
        val back = store.rows.getValue(SyncSchema.RECURRING_RULES to rule.uuid).fields
        assertTrue(back.bool("active")); assertEquals(3, back.int("occurrencesDone")); assertEquals("2026-07-10", back.str("nextDueDate"))
        // switch off the reminder: the rule is deleted
        assertTrue(done(editor.syncDebtRule(debtUuid, false, "acc", today)).changed.single().deleted)
    }

    @Test
    fun budgetsInsertUpdateAndSkipUnchanged() = runTest {
        seed()
        val first = done(editor.saveBudgetLimitsFrom("2026-03", mapOf(null to 100000L, "food" to 30000L, "pay" to 0L))).changed
        assertEquals(2, first.size) // the 0 limit with nothing in force is not written
        val overall = first.first { it.fields.strOrNull("categoryUuid") == null }
        assertEquals(100000L, overall.fields.long("limitCents")); assertEquals("2026-03", overall.fields.str("startPeriod"))
        // same limits again: nothing to write
        assertTrue(done(editor.saveBudgetLimitsFrom("2026-04", mapOf(null to 100000L, "food" to 30000L))).changed.isEmpty())
        // a new limit from a later period is a new row, earlier rows are untouched
        val later = done(editor.saveBudgetLimitsFrom("2026-05", mapOf("food" to 0L))).changed.single()
        assertEquals(0L, later.fields.long("limitCents")); assertEquals("2026-05", later.fields.str("startPeriod"))
        // the same period again updates the row (same uuid), no duplicate
        val again = done(editor.saveBudgetLimitsFrom("2026-03", mapOf(null to 90000L))).changed.single()
        assertEquals(overall.uuid, again.uuid); assertEquals(90000L, again.fields.long("limitCents"))
        assertEquals(EditResult.Rejected(EditProblem.NOT_FOUND), editor.saveBudgetLimitsFrom("2026-03", mapOf("ghost" to 5L)))
    }

    private fun rule(name: String = "Rent", start: LocalDate = LocalDate(2026, 1, 5)) =
        RuleEdit(name, RecurringKind.BILL, 50000, "acc", "food", " note ", start, 1, RecurrenceUnit.MONTH, null, null, null, true)

    @Test
    fun ruleDoesNotBackfillHistoryAndConfirmCreatesTheTransaction() = runTest {
        seed()
        val r = done(editor.saveRule(null, rule(), today)).changed.single()
        // 1 Jan to 1 Mar passed before the first of this month: 2 months (5 Jan, 5 Feb); 5 Mar is the next one
        assertEquals(2, r.fields.int("occurrencesDone")); assertEquals("2026-03-05", r.fields.str("nextDueDate")); assertTrue(r.fields.bool("active"))
        assertEquals("EXPENSE", r.fields.str("transactionType")); assertEquals("note", r.fields.str("note")); assertEquals(5, r.fields.int("dayOfMonth"))
        val confirm = done(editor.confirmOccurrence(r.uuid, 50500, "bank", LocalDate(2026, 3, 5))).changed
        val tx = confirm.first { it.table == SyncSchema.TRANSACTIONS }
        assertEquals(r.uuid, tx.fields.str("recurringUuid")); assertEquals("food", tx.fields.str("categoryUuid")); assertEquals("note", tx.fields.str("note"))
        assertEquals(50500L, tx.fields.long("amountCents")); assertEquals("bank", tx.fields.str("accountUuid"))
        val advanced = confirm.first { it.table == SyncSchema.RECURRING_RULES }
        assertEquals(3, advanced.fields.int("occurrencesDone")); assertEquals("2026-04-05", advanced.fields.str("nextDueDate"))
        val skipped = done(editor.skipOccurrence(r.uuid)).changed.single()
        assertEquals(4, skipped.fields.int("occurrencesDone")); assertTrue(done(editor.deleteRule(r.uuid)).changed.single().deleted)
        assertEquals(EditResult.Rejected(EditProblem.NOT_FOUND), editor.skipOccurrence(r.uuid))
    }

    @Test
    fun editingOnlyTheAmountOfARuleKeepsTheSeries() = runTest {
        seed()
        val r = done(editor.saveRule(null, rule(), today)).changed.single()
        done(editor.confirmOccurrence(r.uuid, 50000, "acc", today))
        val edited = done(editor.saveRule(r.uuid, rule().copy(amountCents = 55000), today)).changed.single()
        assertEquals(3, edited.fields.int("occurrencesDone")); assertEquals(55000L, edited.fields.long("amountCents"))
        // a new start date restarts the series
        val restarted = done(editor.saveRule(r.uuid, rule(start = LocalDate(2026, 2, 5)), today)).changed.single()
        assertEquals(1, restarted.fields.int("occurrencesDone"))
        assertEquals(EditResult.Rejected(EditProblem.INVALID), editor.saveRule(null, rule(name = " "), today))
        assertEquals(EditResult.Rejected(EditProblem.INVALID), editor.saveRule(null, rule().copy(endDate = LocalDate(2025, 1, 1)), today))
    }

    @Test
    fun finishedRuleBecomesInactive() = runTest {
        seed()
        val r = done(editor.saveRule(null, rule().copy(maxOccurrences = 2), today)).changed.single()
        assertFalse(r.fields.bool("active"))
        assertEquals(EditResult.Rejected(EditProblem.NOT_PENDING), editor.confirmOccurrence(r.uuid, 100, "acc", today))
    }

    private fun importItem(uuid: String = "imp", suggestion: String = "EXPENSE", direction: String = "OUT", status: String = "PENDING", transfer: String? = null, category: String? = "food") =
        rec(SyncSchema.IMPORT_ITEMS, uuid, 200, "phone", fields = syncFields {
            put("source", "RELAX"); put("sourceKey", "k$uuid"); put("accountUuid", "acc"); put("direction", direction); put("amountCents", 799L)
            put("merchant", "PAYPAL *Netflix 123"); put("date", "2026-03-10"); put("rawText", "raw"); put("status", status); put("suggestion", suggestion)
            put("transferAccountUuid", transfer); put("suggestedCategoryUuid", category); put("transactionUuid", null as String?)
            put("restored", false); put("createdAt", 200L)
        })

    @Test
    fun confirmingAnInboxItemCreatesTheTransactionAndLearnsTheMerchant() = runTest {
        seed()
        store.put(importItem())
        val changed = done(editor.confirmImportItem("imp")).changed
        val tx = changed.first { it.table == SyncSchema.TRANSACTIONS }
        assertEquals("EXPENSE", tx.fields.str("type")); assertEquals(799L, tx.fields.long("amountCents")); assertEquals("food", tx.fields.str("categoryUuid"))
        assertEquals("PAYPAL *Netflix 123", tx.fields.str("note")); assertEquals("2026-03-10", tx.fields.str("date"))
        val item = changed.first { it.table == SyncSchema.IMPORT_ITEMS }
        assertEquals("ADDED", item.fields.str("status")); assertEquals(tx.uuid, item.fields.str("transactionUuid")); assertEquals("web", item.deviceId)
        assertEquals("k" + "imp", item.fields.str("sourceKey")) // untouched fields stay
        val learned = changed.first { it.table == SyncSchema.MERCHANT_RULES }
        assertEquals("NETFLIX", learned.fields.str("merchantKey")); assertEquals("food", learned.fields.str("categoryUuid"))
        // not pending any more
        assertEquals(EditResult.Rejected(EditProblem.NOT_PENDING), editor.confirmImportItem("imp"))
        // an existing rule keeps its uuid
        store.put(importItem("imp2"))
        val second = done(editor.confirmImportItem("imp2", categoryUuid = "pay"))
        assertEquals(learned.uuid, second.changed.first { it.table == SyncSchema.MERCHANT_RULES }.uuid)
    }

    @Test
    fun inboxNeedsAccountAndCategoryAndDirectsTransfers() = runTest {
        seed()
        store.put(importItem("noCat", category = null))
        assertEquals(EditResult.Rejected(EditProblem.NEEDS_CATEGORY), editor.confirmImportItem("noCat"))
        assertEquals("pay", done(editor.confirmImportItem("noCat", categoryUuid = "pay")).changed.first { it.table == SyncSchema.TRANSACTIONS }.fields.str("categoryUuid"))
        store.put(importItem("out", suggestion = "TRANSFER_OUT", transfer = "bank"))
        val out = done(editor.confirmImportItem("out")).changed.first { it.table == SyncSchema.TRANSACTIONS }.fields
        assertEquals("TRANSFER", out.str("type")); assertEquals("acc", out.str("accountUuid")); assertEquals("bank", out.str("toAccountUuid")); assertNull(out.strOrNull("categoryUuid"))
        store.put(importItem("in", suggestion = "TRANSFER_IN", direction = "IN", transfer = "bank"))
        val inn = done(editor.confirmImportItem("in")).changed.first { it.table == SyncSchema.TRANSACTIONS }.fields
        assertEquals("bank", inn.str("accountUuid")); assertEquals("acc", inn.str("toAccountUuid"))
        store.put(importItem("income", direction = "IN", suggestion = "INCOME", category = "pay"))
        assertEquals("INCOME", done(editor.confirmImportItem("income")).changed.first { it.table == SyncSchema.TRANSACTIONS }.fields.str("type"))
    }

    @Test
    fun dismissAndRestore() = runTest {
        seed()
        store.put(importItem("a")); store.put(importItem("dup", status = "DUPLICATE"))
        assertEquals("DISMISSED", done(editor.dismissImportItem("a")).changed.single().fields.str("status"))
        val restored = done(editor.restoreImportItem("dup")).changed.single().fields
        assertEquals("PENDING", restored.str("status")); assertTrue(restored.bool("restored"))
        assertEquals(EditResult.Rejected(EditProblem.NOT_PENDING), editor.restoreImportItem("a"))
        done(editor.confirmImportItem("dup"))
        // an added item stays added
        assertTrue(done(editor.dismissImportItem("dup")).changed.isEmpty())
    }

    @Test
    fun merchantKeyMatchesThePhone() {
        assertEquals("AMAZON EU", MerchantKeys.normalise("PAYPAL *AMAZON EU 123"))
        assertEquals("AMAZON EU", MerchantKeys.normalise("Amazon EU"))
        assertEquals("CAFFÈ ROMA", MerchantKeys.normalise("pp * caffè roma 22/3"))
        assertEquals("", MerchantKeys.normalise("123 456"))
    }

    @Test
    fun editsAreAtomicPerCallAndNeverTouchOtherRecords() = runTest {
        seed()
        val before = store.rows.toMap()
        done(editor.saveTransaction(null, expense()))
        assertEquals(before.keys + (SyncSchema.TRANSACTIONS to "new-1"), store.rows.keys)
        for ((k, v) in before) assertEquals(v, store.rows[k])
        assertNotEquals(0, store.transactions)
    }
}
