package com.pik.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class AccountBalance(
    val accountId: Long,
    val balanceCents: Long,
)

data class AccountUsage(
    val accountId: Long,
    val transactionCount: Int,
)

/**
 * Balance per account, calculated from the transactions:
 * starting + income - expense - transfers out + transfers in + adjustments.
 * Mirrors domain.BalanceCalculator. Deleted (soft) accounts and transactions are left out.
 */
private const val BALANCE_SELECT = """
    SELECT a.id AS accountId,
           a.startingBalanceCents + COALESCE((
               SELECT SUM(CASE
                   WHEN t.accountId = a.id AND t.type = 'INCOME' THEN t.amountCents
                   WHEN t.accountId = a.id AND t.type = 'EXPENSE' THEN -t.amountCents
                   WHEN t.accountId = a.id AND t.type = 'TRANSFER' THEN -t.amountCents
                   WHEN t.accountId = a.id AND t.type = 'ADJUSTMENT' THEN t.amountCents
                   WHEN t.toAccountId = a.id AND t.type = 'TRANSFER' THEN t.amountCents
                   ELSE 0
               END)
               FROM transactions t
               WHERE (t.accountId = a.id OR t.toAccountId = a.id) AND t.deleted = 0
           ), 0) AS balanceCents
    FROM accounts a
    WHERE a.deleted = 0
"""

@Dao
interface AccountDao {

    @Query("SELECT * FROM accounts WHERE archived = 0 AND deleted = 0 ORDER BY sortOrder ASC, id ASC")
    fun observeActive(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE deleted = 0 ORDER BY sortOrder ASC, id ASC")
    suspend fun getAll(): List<AccountEntity>

    /** Every row including tombstones (backup and sync only). */
    @Query("SELECT * FROM accounts ORDER BY id ASC")
    suspend fun getAllWithDeleted(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id AND deleted = 0")
    suspend fun getById(id: Long): AccountEntity?

    @Query("SELECT COUNT(*) FROM accounts WHERE deleted = 0")
    suspend fun count(): Int

    @Insert
    suspend fun insert(account: AccountEntity): Long

    @Insert
    suspend fun insertAll(accounts: List<AccountEntity>): List<Long>

    @Update
    suspend fun update(account: AccountEntity)

    @Query("SELECT * FROM accounts WHERE deleted = 0 ORDER BY archived ASC, sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM accounts WHERE deleted = 0")
    suspend fun maxSortOrder(): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE (accountId = :id OR toAccountId = :id) AND deleted = 0")
    suspend fun transactionCount(id: Long): Int

    /** Recurring rules that use the account (an account in use is not deleted). */
    @Query("SELECT COUNT(*) FROM recurring_rules WHERE accountId = :id AND deleted = 0")
    suspend fun recurringRuleCount(id: Long): Int

    /** Soft delete: the row stays as a tombstone so the deletion can be synced. */
    @Query("UPDATE accounts SET deleted = 1, updatedAt = :at, deviceId = :deviceId WHERE id = :id")
    suspend fun softDelete(id: Long, at: Long, deviceId: String)

    /** Hard delete of everything: only for replacing the whole database from a backup. */
    @Query("DELETE FROM accounts")
    suspend fun deleteAll()

    /** Number of transactions that use each account (as source or destination). */
    @Query(
        """
        SELECT a.id AS accountId,
               (SELECT COUNT(*) FROM transactions t
                WHERE (t.accountId = a.id OR t.toAccountId = a.id) AND t.deleted = 0) AS transactionCount
        FROM accounts a
        WHERE a.deleted = 0
        """,
    )
    fun observeUsage(): Flow<List<AccountUsage>>

    @Query(BALANCE_SELECT)
    fun observeBalances(): Flow<List<AccountBalance>>

    @Query(BALANCE_SELECT + " AND a.id = :id")
    suspend fun balanceOf(id: Long): AccountBalance?
}
