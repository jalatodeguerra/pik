package com.pik.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteQuery

/**
 * What the sync engine needs: reads of whole rows (soft deleted ones included) and writes that keep updatedAt and
 * deviceId exactly as they are (the repositories' writes stamp them, these must not). Reads are raw queries so that one
 * method serves "by uuid", "changed since" and "everything" for each table. Inserts and updates never use REPLACE,
 * because that would delete the row first and cascade to its children.
 */
@Dao
interface SyncDao {
    @RawQuery suspend fun accounts(query: SupportSQLiteQuery): List<AccountEntity>
    @RawQuery suspend fun categories(query: SupportSQLiteQuery): List<CategoryEntity>
    @RawQuery suspend fun debts(query: SupportSQLiteQuery): List<DebtEntity>
    @RawQuery suspend fun debtEntries(query: SupportSQLiteQuery): List<DebtEntryEntity>
    @RawQuery suspend fun budgets(query: SupportSQLiteQuery): List<BudgetEntity>
    @RawQuery suspend fun recurringRules(query: SupportSQLiteQuery): List<RecurringRuleEntity>
    @RawQuery suspend fun transactions(query: SupportSQLiteQuery): List<TransactionEntity>
    @RawQuery suspend fun importItems(query: SupportSQLiteQuery): List<ImportItemEntity>
    @RawQuery suspend fun merchantRules(query: SupportSQLiteQuery): List<MerchantRuleEntity>

    @Insert suspend fun insertAccount(e: AccountEntity): Long
    @Insert suspend fun insertCategory(e: CategoryEntity): Long
    @Insert suspend fun insertDebt(e: DebtEntity): Long
    @Insert suspend fun insertDebtEntry(e: DebtEntryEntity): Long
    @Insert suspend fun insertBudget(e: BudgetEntity): Long
    @Insert suspend fun insertRecurringRule(e: RecurringRuleEntity): Long
    @Insert suspend fun insertTransaction(e: TransactionEntity): Long
    @Insert suspend fun insertImportItem(e: ImportItemEntity): Long

    @Update suspend fun updateAccount(e: AccountEntity)
    @Update suspend fun updateCategory(e: CategoryEntity)
    @Update suspend fun updateDebt(e: DebtEntity)
    @Update suspend fun updateDebtEntry(e: DebtEntryEntity)
    @Update suspend fun updateBudget(e: BudgetEntity)
    @Update suspend fun updateRecurringRule(e: RecurringRuleEntity)
    @Update suspend fun updateTransaction(e: TransactionEntity)
    @Update suspend fun updateImportItem(e: ImportItemEntity)

    /**
     * Merchant rules have the merchantKey as primary key, so one write covers insert and update; replacing a row
     * is safe here because nothing points to merchant_rules.
     */
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertMerchantRule(e: MerchantRuleEntity)

    // Parents that a live record needs are brought back (the table is fixed, so these are separate queries).
    @Query("UPDATE accounts SET deleted = 0, updatedAt = :at, deviceId = :deviceId WHERE uuid = :uuid")
    suspend fun undeleteAccount(uuid: String, at: Long, deviceId: String)

    @Query("UPDATE categories SET deleted = 0, updatedAt = :at, deviceId = :deviceId WHERE uuid = :uuid")
    suspend fun undeleteCategory(uuid: String, at: Long, deviceId: String)

    @Query("UPDATE debts SET deleted = 0, updatedAt = :at, deviceId = :deviceId WHERE uuid = :uuid")
    suspend fun undeleteDebt(uuid: String, at: Long, deviceId: String)
}
