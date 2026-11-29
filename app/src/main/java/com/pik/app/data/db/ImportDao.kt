package com.pik.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.pik.app.domain.importing.ImportStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface ImportDao {

    /** Waiting for the user, newest first. */
    @Query("SELECT * FROM import_items WHERE status = 'PENDING' AND deleted = 0 ORDER BY date DESC, id DESC")
    fun observePending(): Flow<List<ImportItemEntity>>

    /** Probably already in Pik, newest first. */
    @Query("SELECT * FROM import_items WHERE status = 'DUPLICATE' AND deleted = 0 ORDER BY date DESC, id DESC")
    fun observeDuplicates(): Flow<List<ImportItemEntity>>

    @Query("SELECT COUNT(*) FROM import_items WHERE status = 'PENDING' AND deleted = 0")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT * FROM import_items WHERE id = :id AND deleted = 0")
    suspend fun getById(id: Long): ImportItemEntity?

    @Query("SELECT * FROM import_items WHERE status = :status AND deleted = 0 ORDER BY id ASC")
    suspend fun getByStatus(status: ImportStatus): List<ImportItemEntity>

    /** Everything the user has not dismissed (used to find duplicates). */
    @Query("SELECT * FROM import_items WHERE status != 'DISMISSED' AND deleted = 0")
    suspend fun getNotDismissed(): List<ImportItemEntity>

    /** Ids of the transactions that an inbox item created. */
    @Query("SELECT transactionId FROM import_items WHERE transactionId IS NOT NULL AND deleted = 0")
    suspend fun getLinkedTransactionIds(): List<Long>

    /** Returns -1 when an item with the same sourceKey exists (also when it was soft deleted). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: ImportItemEntity): Long

    @Update
    suspend fun update(item: ImportItemEntity)

    /**
     * Soft delete of the added and dismissed items created before the cutoff (epoch millis). The tombstone
     * keeps its sourceKey, so a payment that was handled is not offered again.
     */
    @Query(
        """
        UPDATE import_items SET deleted = 1, updatedAt = :at, deviceId = :deviceId
        WHERE status IN ('ADDED', 'DISMISSED') AND createdAt < :cutoffMillis AND deleted = 0
        """,
    )
    suspend fun softDeleteHandledBefore(cutoffMillis: Long, at: Long, deviceId: String)

    /** A deleted account is removed from the items that used it (what ON DELETE SET NULL did). */
    @Query("UPDATE import_items SET accountId = NULL, updatedAt = :at, deviceId = :deviceId WHERE accountId = :accountId")
    suspend fun clearAccount(accountId: Long, at: Long, deviceId: String)

    /** Hard delete of everything: only for replacing the whole database from a backup. */
    @Query("DELETE FROM import_items")
    suspend fun deleteAll()
}
