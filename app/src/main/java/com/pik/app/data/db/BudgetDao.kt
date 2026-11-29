package com.pik.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BudgetDao {

    @Query("SELECT * FROM budgets WHERE deleted = 0")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets WHERE deleted = 0")
    suspend fun getAll(): List<BudgetEntity>

    /** Every row including tombstones (backup and sync only). */
    @Query("SELECT * FROM budgets ORDER BY id ASC")
    suspend fun getAllWithDeleted(): List<BudgetEntity>

    /** `IS` compares NULL with NULL, so this also finds the overall budget row. */
    @Query("SELECT * FROM budgets WHERE categoryId IS :categoryId AND startPeriod = :startPeriod AND deleted = 0 LIMIT 1")
    suspend fun find(categoryId: Long?, startPeriod: String): BudgetEntity?

    @Insert
    suspend fun insert(budget: BudgetEntity): Long

    @Insert
    suspend fun insertAll(budgets: List<BudgetEntity>): List<Long>

    @Update
    suspend fun update(budget: BudgetEntity)

    /** The budgets of a category go with it (what ON DELETE CASCADE did). */
    @Query("UPDATE budgets SET deleted = 1, updatedAt = :at, deviceId = :deviceId WHERE categoryId = :categoryId AND deleted = 0")
    suspend fun softDeleteForCategory(categoryId: Long, at: Long, deviceId: String)

    /** Hard delete of everything: only for replacing the whole database from a backup. */
    @Query("DELETE FROM budgets")
    suspend fun deleteAll()
}
