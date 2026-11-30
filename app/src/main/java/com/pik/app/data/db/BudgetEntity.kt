package com.pik.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * A spending limit. [categoryId] null is the overall budget (total spending).
 * [startPeriod] is the calendar month "yyyy-MM" of the period start from which the limit applies;
 * the limit of a period is the row with the latest startPeriod <= the period's key.
 * limitCents == 0 means "no budget from this period on".
 *
 * SQLite treats NULLs as distinct in a UNIQUE index, so uniqueness of the overall budget per
 * startPeriod is enforced by BudgetRepository, not by the index.
 */
@Entity(
    tableName = "budgets",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["categoryId", "startPeriod"], unique = true),
        Index(value = ["uuid"], unique = true),
    ],
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val categoryId: Long?,
    val limitCents: Long,
    val startPeriod: String,
    val createdAt: Long,
    /** Permanent id of the record on every device (sync). Local keys and foreign keys stay the Long ids. */
    val uuid: String = UUID.randomUUID().toString(),
    /** Epoch millis of the last local change. Stamped by the repositories. */
    val updatedAt: Long = 0L,
    /** Id of the device that made the last change (see PikPreferences.deviceId). */
    val deviceId: String = "",
    /** Soft delete (tombstone): the row stays so that the deletion can be synced. */
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
)
