package com.pik.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pik.app.domain.DebtEntryType
import kotlinx.datetime.LocalDate
import java.util.UUID

/**
 * Interest, a fee or an adjustment on a debt. Interest is stored as entries (what the lender
 * really charged), never recomputed from the rate over history.
 * [amountCents] is signed: positive raises the debt, negative lowers it.
 * [date] is a calendar day (stored as epoch day).
 */
@Entity(
    tableName = "debt_entries",
    foreignKeys = [
        ForeignKey(
            entity = DebtEntity::class,
            parentColumns = ["id"],
            childColumns = ["debtId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("debtId"), Index(value = ["uuid"], unique = true)],
)
data class DebtEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val debtId: Long,
    val type: DebtEntryType,
    val amountCents: Long,
    val date: LocalDate,
    val note: String = "",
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
