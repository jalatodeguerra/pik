package com.pik.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface MerchantRuleDao {

    @Query("SELECT * FROM merchant_rules WHERE deleted = 0")
    suspend fun getAll(): List<MerchantRuleEntity>

    /** Every row including tombstones (backup and sync only). */
    @Query("SELECT * FROM merchant_rules ORDER BY merchantKey ASC")
    suspend fun getAllWithDeleted(): List<MerchantRuleEntity>

    /** The rule of a merchant whether or not it was deleted (a deleted rule is revived, keeping its uuid). */
    @Query("SELECT * FROM merchant_rules WHERE merchantKey = :merchantKey")
    suspend fun getByKeyWithDeleted(merchantKey: String): MerchantRuleEntity?

    /** The rules of a category go with it (what ON DELETE CASCADE did). */
    @Query("UPDATE merchant_rules SET deleted = 1, updatedAt = :at, deviceId = :deviceId WHERE categoryId = :categoryId AND deleted = 0")
    suspend fun softDeleteForCategory(categoryId: Long, at: Long, deviceId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: MerchantRuleEntity)

    @Insert
    suspend fun insertAll(rules: List<MerchantRuleEntity>)

    /** Hard delete of everything: only for replacing the whole database from a backup. */
    @Query("DELETE FROM merchant_rules")
    suspend fun deleteAll()
}
