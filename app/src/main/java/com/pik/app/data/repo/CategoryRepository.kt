package com.pik.app.data.repo

import androidx.room.withTransaction
import com.pik.app.data.db.BudgetDao
import com.pik.app.data.db.CategoryDao
import com.pik.app.data.db.CategoryEntity
import com.pik.app.data.db.CategoryWithUsage
import com.pik.app.data.db.MerchantRuleDao
import com.pik.app.data.db.PikDatabase
import com.pik.app.data.db.RecurringDao
import com.pik.app.domain.CategoryKind
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CategoryRepository @Inject constructor(
    private val db: PikDatabase,
    private val dao: CategoryDao,
    private val budgetDao: BudgetDao,
    private val merchantRuleDao: MerchantRuleDao,
    private val recurringDao: RecurringDao,
    private val stamp: SyncStamp,
) {
    /** Non-archived categories of a kind, most used first. */
    fun observeByUsage(kind: CategoryKind): Flow<List<CategoryEntity>> = dao.observeByUsage(kind)

    /** All categories of a kind (archived last) with their usage count. */
    fun observeWithUsage(kind: CategoryKind): Flow<List<CategoryWithUsage>> = dao.observeWithUsage(kind)

    /** Every category of both kinds, archived included (names and icons for budgets). */
    fun observeAll(): Flow<List<CategoryEntity>> = dao.observeAll()

    /**
     * Idempotent: only seeds when the table has no row at all (deleted ones count: a user who deleted every category
     * does not get them back). The seeds carry fixed uuids and the minimal updatedAt, so any edit or deletion made
     * on any device wins over them when synced.
     */
    suspend fun ensureDefaultCategories() {
        if (dao.countIncludingDeleted() == 0) {
            val s = stamp.now()
            dao.insertAll(DefaultCategories.forLocale().map { it.copy(deviceId = s.deviceId) })
        }
    }

    suspend fun addCategory(name: String, kind: CategoryKind, iconKey: String, colorKey: String): Long {
        val s = stamp.now()
        return dao.insert(
            CategoryEntity(
                name = name.trim(),
                kind = kind,
                colorKey = colorKey,
                iconKey = iconKey,
                sortOrder = dao.maxSortOrder(kind) + 1,
                updatedAt = s.at,
                deviceId = s.deviceId,
            ),
        )
    }

    suspend fun updateCategory(id: Long, name: String, iconKey: String, colorKey: String) {
        val existing = dao.getById(id) ?: return
        val s = stamp.now()
        dao.update(
            existing.copy(name = name.trim(), iconKey = iconKey, colorKey = colorKey, updatedAt = s.at, deviceId = s.deviceId),
        )
    }

    /** Refuses to archive the last active category of a kind. */
    suspend fun setArchived(id: Long, archived: Boolean): Boolean {
        val existing = dao.getById(id) ?: return false
        if (archived && !existing.archived && dao.activeCount(existing.kind) <= 1) return false
        val s = stamp.now()
        dao.update(existing.copy(archived = archived, updatedAt = s.at, deviceId = s.deviceId))
        return true
    }

    /**
     * Soft deletes only a category no transaction uses. Returns false when it is in use. What the foreign keys
     * did on a real delete is done by hand: the budgets and merchant rules of the category are soft deleted
     * with it, and the recurring rules that used it lose the category.
     */
    suspend fun deleteIfUnused(id: Long): Boolean = db.withTransaction {
        if (dao.usageCount(id) > 0) {
            false
        } else {
            val s = stamp.now()
            budgetDao.softDeleteForCategory(id, s.at, s.deviceId)
            merchantRuleDao.softDeleteForCategory(id, s.at, s.deviceId)
            recurringDao.clearCategory(id, s.at, s.deviceId)
            dao.softDelete(id, s.at, s.deviceId)
            true
        }
    }
}
