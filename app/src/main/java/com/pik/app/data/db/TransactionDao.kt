package com.pik.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.pik.app.domain.TransactionType
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/** A transaction joined with the names/styles needed to show it in a list. */
data class TransactionRow(
    val id: Long,
    val type: TransactionType,
    val amountCents: Long,
    val date: LocalDate,
    val accountId: Long,
    val toAccountId: Long?,
    val categoryId: Long?,
    val note: String,
    /** Set when this expense pays a debt. */
    val debtId: Long?,
    val debtName: String?,
    val createdAt: Long,
    val accountName: String,
    val toAccountName: String?,
    val categoryName: String?,
    val categoryIconKey: String?,
    val categoryColorKey: String?,
)

/** The few columns the Insights screen needs, for every transaction. */
data class InsightRow(
    val date: LocalDate,
    val type: TransactionType,
    val amountCents: Long,
    val categoryId: Long?,
    val debtId: Long?,
)

private const val ROW_SELECT = """
    SELECT t.id AS id, t.type AS type, t.amountCents AS amountCents, t.date AS date,
           t.accountId AS accountId, t.toAccountId AS toAccountId, t.categoryId AS categoryId,
           t.note AS note, t.debtId AS debtId, d.name AS debtName, t.createdAt AS createdAt,
           a.name AS accountName, ta.name AS toAccountName,
           c.name AS categoryName, c.iconKey AS categoryIconKey, c.colorKey AS categoryColorKey
    FROM transactions t
    INNER JOIN accounts a ON a.id = t.accountId
    LEFT JOIN accounts ta ON ta.id = t.toAccountId
    LEFT JOIN categories c ON c.id = t.categoryId
    LEFT JOIN debts d ON d.id = t.debtId
"""

@Dao
interface TransactionDao {

    /** Transactions whose calendar day is between the two epoch days (inclusive), newest first. */
    @Query(ROW_SELECT + " WHERE t.deleted = 0 AND t.date BETWEEN :fromEpochDay AND :toEpochDay ORDER BY t.date DESC, t.id DESC")
    fun observeBetween(fromEpochDay: Long, toEpochDay: Long): Flow<List<TransactionRow>>

    /** Payments to one debt (EXPENSE transactions with this debtId), newest first. */
    @Query(ROW_SELECT + " WHERE t.deleted = 0 AND t.debtId = :debtId AND t.type = 'EXPENSE' ORDER BY t.date DESC, t.id DESC")
    fun observeForDebt(debtId: Long): Flow<List<TransactionRow>>

    @Query(ROW_SELECT + " WHERE t.deleted = 0 ORDER BY t.date DESC, t.id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TransactionRow>>

    /** Every transaction with its names, oldest first (CSV export). */
    @Query(ROW_SELECT + " WHERE t.deleted = 0 ORDER BY t.date ASC, t.id ASC")
    suspend fun getAllRows(): List<TransactionRow>

    @Query("SELECT date, type, amountCents, categoryId, debtId FROM transactions WHERE deleted = 0")
    fun observeInsightRows(): Flow<List<InsightRow>>

    @Query("SELECT COUNT(*) FROM transactions WHERE deleted = 0")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM transactions WHERE id = :id AND deleted = 0")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE deleted = 0")
    suspend fun getAll(): List<TransactionEntity>

    /** Every row including tombstones (backup and sync only). */
    @Query("SELECT * FROM transactions ORDER BY id ASC")
    suspend fun getAllWithDeleted(): List<TransactionEntity>

    /** Transactions whose calendar day is between the two epoch days (inclusive), for the import duplicate check. */
    @Query("SELECT * FROM transactions WHERE deleted = 0 AND date BETWEEN :fromEpochDay AND :toEpochDay")
    suspend fun getBetween(fromEpochDay: Long, toEpochDay: Long): List<TransactionEntity>

    @Insert
    suspend fun insert(transaction: TransactionEntity): Long

    @Insert
    suspend fun insertAll(transactions: List<TransactionEntity>): List<Long>

    /** Hard delete of everything: only for replacing the whole database from a backup. */
    @Query("DELETE FROM transactions")
    suspend fun deleteAll()

    @Update
    suspend fun update(transaction: TransactionEntity)

    /** Soft delete: the row stays as a tombstone so the deletion can be synced. */
    @Query("UPDATE transactions SET deleted = 1, updatedAt = :at, deviceId = :deviceId WHERE id = :id")
    suspend fun softDelete(id: Long, at: Long, deviceId: String)
}
