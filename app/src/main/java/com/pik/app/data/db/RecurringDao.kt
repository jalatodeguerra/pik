package com.pik.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RecurringDao {

    @Query("SELECT * FROM recurring_rules WHERE deleted = 0 ORDER BY nextDueDate ASC, id ASC")
    fun observeAll(): Flow<List<RecurringRuleEntity>>

    @Query("SELECT * FROM recurring_rules WHERE deleted = 0 ORDER BY id ASC")
    suspend fun getAll(): List<RecurringRuleEntity>

    /** Every row including tombstones (backup and sync only). */
    @Query("SELECT * FROM recurring_rules ORDER BY id ASC")
    suspend fun getAllWithDeleted(): List<RecurringRuleEntity>

    @Query("SELECT * FROM recurring_rules WHERE active = 1 AND deleted = 0 ORDER BY id ASC")
    suspend fun getActive(): List<RecurringRuleEntity>

    @Query("SELECT * FROM recurring_rules WHERE id = :id AND deleted = 0")
    suspend fun getById(id: Long): RecurringRuleEntity?

    @Query("SELECT * FROM recurring_rules WHERE debtId = :debtId AND deleted = 0 ORDER BY id ASC LIMIT 1")
    suspend fun getByDebtId(debtId: Long): RecurringRuleEntity?

    @Query("SELECT COUNT(*) FROM recurring_rules WHERE debtId = :debtId AND deleted = 0")
    fun observeCountForDebt(debtId: Long): Flow<Int>

    @Insert
    suspend fun insert(rule: RecurringRuleEntity): Long

    @Insert
    suspend fun insertAll(rules: List<RecurringRuleEntity>): List<Long>

    @Update
    suspend fun update(rule: RecurringRuleEntity)

    /** Soft delete: the row stays as a tombstone so the deletion can be synced. */
    @Query("UPDATE recurring_rules SET deleted = 1, updatedAt = :at, deviceId = :deviceId WHERE id = :id")
    suspend fun softDelete(id: Long, at: Long, deviceId: String)

    /** The rule of a debt goes with it (what ON DELETE CASCADE did). */
    @Query("UPDATE recurring_rules SET deleted = 1, updatedAt = :at, deviceId = :deviceId WHERE debtId = :debtId AND deleted = 0")
    suspend fun softDeleteForDebt(debtId: Long, at: Long, deviceId: String)

    /** A deleted category is removed from the rules that used it (what ON DELETE SET NULL did). */
    @Query("UPDATE recurring_rules SET categoryId = NULL, updatedAt = :at, deviceId = :deviceId WHERE categoryId = :categoryId AND deleted = 0")
    suspend fun clearCategory(categoryId: Long, at: Long, deviceId: String)

    /** Hard delete of everything: only for replacing the whole database from a backup. */
    @Query("DELETE FROM recurring_rules")
    suspend fun deleteAll()
}
