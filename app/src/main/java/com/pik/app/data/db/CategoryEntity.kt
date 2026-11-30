package com.pik.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pik.app.domain.CategoryKind
import java.util.UUID

@Entity(tableName = "categories", indices = [Index(value = ["uuid"], unique = true)])
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: CategoryKind,
    /** One of the palette keys in ui.theme.CategoryStyle. */
    val colorKey: String,
    /** Maps to a Material icon in ui.theme.CategoryStyle. */
    val iconKey: String,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
    /** Permanent id of the record on every device (sync). Local keys and foreign keys stay the Long ids. */
    val uuid: String = UUID.randomUUID().toString(),
    /** Epoch millis of the last local change. Stamped by the repositories. */
    val updatedAt: Long = 0L,
    /** Id of the device that made the last change (see PikPreferences.deviceId). */
    val deviceId: String = "",
    /** Soft delete (tombstone): the row stays so that the deletion can be synced. */
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
)
