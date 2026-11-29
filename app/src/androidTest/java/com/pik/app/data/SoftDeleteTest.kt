package com.pik.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pik.app.data.db.AccountEntity
import com.pik.app.data.db.BudgetEntity
import com.pik.app.data.db.CategoryEntity
import com.pik.app.data.db.ImportItemEntity
import com.pik.app.data.db.MerchantRuleEntity
import com.pik.app.data.db.PikDatabase
import com.pik.app.data.db.TransactionEntity
import com.pik.app.data.repo.AccountRepository
import com.pik.app.data.repo.CategoryRepository
import com.pik.app.data.repo.DebtInput
import com.pik.app.data.repo.DebtRepository
import com.pik.app.data.repo.RecurringInput
import com.pik.app.data.repo.RecurringRepository
import com.pik.app.data.repo.SyncStamp
import com.pik.app.data.repo.TransactionRepository
import com.pik.app.domain.AccountType
import com.pik.app.domain.CategoryKind
import com.pik.app.domain.DebtEntryType
import com.pik.app.domain.DebtType
import com.pik.app.domain.RecurrenceUnit
import com.pik.app.domain.RecurringKind
import com.pik.app.domain.TransactionType
import com.pik.app.domain.importing.ImportDirection
import com.pik.app.domain.importing.ImportSource
import com.pik.app.domain.importing.ImportStatus
import com.pik.app.domain.importing.ImportSuggestion
import com.pik.app.domain.of
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every user deletion is a soft delete: the row stays with deleted = 1 and a new updatedAt / deviceId, it
 * disappears from every read the app uses, and what the foreign keys used to cascade is done by the repository.
 */
@RunWith(AndroidJUnit4::class)
class SoftDeleteTest {
    private lateinit var db: PikDatabase
    private var clock = 1_000L
    private val stamp = SyncStamp({ "test-device" }, { clock })
    private lateinit var accounts: AccountRepository
    private lateinit var categories: CategoryRepository
    private lateinit var transactions: TransactionRepository
    private lateinit var debts: DebtRepository
    private lateinit var recurring: RecurringRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PikDatabase::class.java).build()
        accounts = AccountRepository(db, db.accountDao(), db.importDao(), stamp)
        categories = CategoryRepository(
            db, db.categoryDao(), db.budgetDao(), db.merchantRuleDao(), db.recurringDao(), stamp,
        )
        transactions = TransactionRepository(db.transactionDao(), db.accountDao(), stamp)
        debts = DebtRepository(db, db.debtDao(), db.transactionDao(), db.recurringDao(), stamp)
        recurring = RecurringRepository(db, db.recurringDao(), db.transactionDao(), db.debtDao(), stamp)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private val day = LocalDate.of(2026, 11, 3)

    private suspend fun account(name: String = "Bank"): Long = accounts.addAccount(name, AccountType.BANK, 100_000)

    private suspend fun category(name: String = "Food"): Long =
        categories.addCategory(name, CategoryKind.EXPENSE, "cart", "mint")

    private fun expense(account: Long, category: Long?, cents: Long = 1_000) = TransactionEntity(
        type = TransactionType.EXPENSE, amountCents = cents, date = day, accountId = account,
        categoryId = category, createdAt = 0, updatedAt = 0,
    )

    private fun debtInput(minPayment: Long = 5_000) = DebtInput(
        name = "Loan", startingBalanceCents = 100_000, originalAmountCents = null, tanBasisPoints = 500,
        taegBasisPoints = null, type = DebtType.OTHER, minPaymentCents = minPayment, dueDay = 10,
        totalInstallments = null, installmentsPaidBefore = null,
    )

    @Test
    fun newRowsGetUuidDeviceAndTime() = runBlocking {
        clock = 5_000
        val a = account()
        val row = db.accountDao().getById(a)!!
        assertTrue(row.uuid.length == 36)
        assertEquals("test-device", row.deviceId)
        assertEquals(5_000L, row.updatedAt)
        assertFalse(row.deleted)
        assertNotEquals(row.uuid, db.accountDao().getById(account("Other"))!!.uuid)
    }

    @Test
    fun editingKeepsUuidAndStampsUpdatedAt() = runBlocking {
        val a = account()
        val c = category()
        clock = 2_000
        val id = transactions.save(expense(a, c))
        val first = db.transactionDao().getById(id)!!
        clock = 3_000
        // the editor builds a fresh entity: the uuid must still be the stored one
        transactions.save(first.copy(uuid = "changed-by-mistake", amountCents = 2_000))
        val edited = db.transactionDao().getById(id)!!
        assertEquals(first.uuid, edited.uuid)
        assertEquals(2_000L, edited.amountCents)
        assertEquals(3_000L, edited.updatedAt)
        assertEquals("test-device", edited.deviceId)
    }

    @Test
    fun deletedTransactionLeavesEveryReadButStaysAsTombstone() = runBlocking {
        val a = account()
        val c = category()
        val keep = transactions.save(expense(a, c, 1_000))
        val gone = transactions.save(expense(a, c, 4_000))
        assertEquals(95_000L, accounts.balanceOf(a))
        clock = 9_000
        transactions.delete(gone)

        assertEquals(99_000L, accounts.balanceOf(a))
        assertEquals(listOf(keep), transactions.observeRecent(50).first().map { it.id })
        assertEquals(listOf(keep), transactions.getAllRows().map { it.id })
        assertEquals(1, transactions.observeCount().first())
        assertEquals(1, transactions.observeInsightFacts().first().size)
        assertNull(transactions.get(gone))
        assertEquals(1, accounts.observeTransactionCounts().first()[a])
        assertEquals(1, db.categoryDao().usageCount(c))

        val tombstone = db.transactionDao().getAllWithDeleted().single { it.id == gone }
        assertTrue(tombstone.deleted)
        assertEquals(9_000L, tombstone.updatedAt)
        assertEquals("test-device", tombstone.deviceId)
    }

    @Test
    fun accountInUseCannotBeDeletedButUnusedOneIsSoftDeleted() = runBlocking {
        val used = account("Used")
        val unused = account("Unused")
        val c = category()
        val tx = transactions.save(expense(used, c))
        assertFalse(accounts.deleteIfUnused(used))
        assertTrue(accounts.deleteIfUnused(unused))
        assertEquals(listOf(used), accounts.getAccounts().map { it.id })
        assertEquals(listOf(used), accounts.observeAllAccounts().first().map { it.id })
        assertTrue(db.accountDao().getAllWithDeleted().single { it.id == unused }.deleted)
        // once the only transaction is deleted the account is free again
        transactions.delete(tx)
        assertTrue(accounts.deleteIfUnused(used))
        assertTrue(accounts.getAccounts().isEmpty())
    }

    @Test
    fun deletingAnAccountClearsItFromInboxItems() = runBlocking {
        account()
        val spare = account("Spare")
        val itemId = db.importDao().insert(
            ImportItemEntity(
                source = ImportSource.NEXI, sourceKey = "k1", accountId = spare, direction = ImportDirection.OUT,
                amountCents = 100, merchant = "X", date = day, rawText = "", status = ImportStatus.PENDING,
                suggestion = ImportSuggestion.EXPENSE, createdAt = 1, updatedAt = 1, deviceId = "d",
            ),
        )
        assertTrue(accounts.deleteIfUnused(spare))
        assertNull(db.importDao().getById(itemId)!!.accountId)
    }

    @Test
    fun deletingACategoryTakesItsBudgetsAndRulesAndClearsRecurringRules() = runBlocking {
        val a = account()
        val used = category("Used")
        val doomed = category("Doomed")
        transactions.save(expense(a, used))
        assertFalse(categories.deleteIfUnused(used))

        db.budgetDao().insert(BudgetEntity(categoryId = doomed, limitCents = 5_000, startPeriod = "2026-11", createdAt = 1))
        db.budgetDao().insert(BudgetEntity(categoryId = used, limitCents = 7_000, startPeriod = "2026-11", createdAt = 1))
        db.merchantRuleDao().insertAll(
            listOf(MerchantRuleEntity("DOOMED", doomed, 1), MerchantRuleEntity("USED", used, 1)),
        )
        val ruleId = recurring.save(
            null,
            RecurringInput(
                name = "Gym", kind = RecurringKind.SUBSCRIPTION, amountCents = 3_000, accountId = a, categoryId = doomed,
                note = "", startDate = day, intervalCount = 1, unit = RecurrenceUnit.MONTH, dayOfMonth = 3,
                endDate = null, maxOccurrences = null, remindDayBefore = false,
            ),
            today = day,
        )

        clock = 7_000
        assertTrue(categories.deleteIfUnused(doomed))

        assertEquals(listOf(used), db.categoryDao().getAll().map { it.id })
        assertEquals(listOf(used), db.budgetDao().getAll().map { it.categoryId })
        assertEquals(listOf("USED"), db.merchantRuleDao().getAll().map { it.merchantKey })
        assertEquals(2, db.merchantRuleDao().getAllWithDeleted().size)
        assertEquals(2, db.budgetDao().getAllWithDeleted().size)
        val rule = recurring.get(ruleId)!!
        assertNull(rule.categoryId)
        assertEquals(7_000L, rule.updatedAt)
    }

    @Test
    fun deletingADebtTakesEntriesAndRuleButNotWhenItHasPayments() = runBlocking {
        val a = account()
        val debtId = debts.add(debtInput())
        debts.addEntry(debtId, DebtEntryType.FEE, 500, day, "fee")
        val entryId = db.debtDao().getAllEntriesWithDeleted().single().id
        recurring.syncDebtRule(debtId, enabled = true, accountId = a, today = day)
        assertTrue(recurring.observeHasDebtRule(debtId).first())

        debts.logPayment(debtId, a, 5_000, day, "")
        assertFalse(debts.deleteIfNoPayments(debtId))
        assertEquals(1, db.debtDao().getAll().size)

        // deleting the payment makes the debt deletable
        transactions.delete(db.transactionDao().getAll().single().id)
        assertEquals(0, debts.paymentCount(debtId))
        clock = 8_000
        assertTrue(debts.deleteIfNoPayments(debtId))

        assertTrue(db.debtDao().getAll().isEmpty())
        assertTrue(db.debtDao().getAllWithDeleted().single().deleted)
        assertTrue(db.debtDao().getAllEntriesWithDeleted().single { it.id == entryId }.deleted)
        assertNull(recurring.getByDebt(debtId))
        assertTrue(recurring.observeRules().first().isEmpty())
        assertEquals(1, db.recurringDao().getAllWithDeleted().size)
        assertTrue(db.recurringDao().getAllWithDeleted().single().deleted)
        assertTrue(debts.observeDebts().first().isEmpty())
    }

    @Test
    fun deletedDebtEntryLeavesTheBalance() = runBlocking {
        val debtId = debts.add(debtInput())
        debts.addEntry(debtId, DebtEntryType.FEE, 500, day, "")
        assertEquals(100_500L, debts.observeDebt(debtId).first()!!.remainingCents)
        debts.deleteEntry(db.debtDao().getAllEntriesWithDeleted().single().id)
        assertEquals(100_000L, debts.observeDebt(debtId).first()!!.remainingCents)
        assertTrue(db.debtDao().getAllEntriesWithDeleted().single().deleted)
    }

    @Test
    fun deletedRecurringRuleLeavesTheReminders() = runBlocking {
        val a = account()
        val c = category()
        val id = recurring.save(
            null,
            RecurringInput(
                name = "Netflix", kind = RecurringKind.SUBSCRIPTION, amountCents = 1_500, accountId = a, categoryId = c,
                note = "", startDate = day, intervalCount = 1, unit = RecurrenceUnit.MONTH, dayOfMonth = 3,
                endDate = null, maxOccurrences = null, remindDayBefore = true,
            ),
            today = day,
        )
        assertEquals(1, recurring.getActiveRules().size)
        recurring.delete(id)
        assertTrue(recurring.getActiveRules().isEmpty())
        assertNull(recurring.get(id))
        assertTrue(db.recurringDao().getAllWithDeleted().single().deleted)
    }

    @Test
    fun deletedAccountIsNotInBalances() = runBlocking {
        val a = account("A")
        val b = account("B")
        assertEquals(setOf(a, b), accounts.observeBalances().first().keys)
        accounts.deleteIfUnused(b)
        assertEquals(setOf(a), accounts.observeBalances().first().keys)
        assertEquals(0L, accounts.balanceOf(b))
    }

    @Test
    fun softDeletedAccountEntityKeepsItsData() = runBlocking {
        val a = account("Keep my name")
        accounts.deleteIfUnused(a)
        val row: AccountEntity = db.accountDao().getAllWithDeleted().single()
        assertEquals("Keep my name", row.name)
        assertTrue(row.deleted)
    }

    @Test
    fun deletedCategoryIsNotListed() = runBlocking {
        val c = category()
        categories.deleteIfUnused(c)
        assertTrue(categories.observeByUsage(CategoryKind.EXPENSE).first().isEmpty())
        assertTrue(categories.observeAll().first().isEmpty())
        assertTrue(categories.observeWithUsage(CategoryKind.EXPENSE).first().isEmpty())
        assertEquals(1, db.categoryDao().getAllWithDeleted().size)
        val unused: CategoryEntity? = db.categoryDao().getById(c)
        assertNull(unused)
    }
}
