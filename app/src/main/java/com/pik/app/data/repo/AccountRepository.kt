package com.pik.app.data.repo

import androidx.room.withTransaction
import com.pik.app.data.db.AccountDao
import com.pik.app.data.db.AccountEntity
import com.pik.app.data.db.ImportDao
import com.pik.app.data.db.PikDatabase
import com.pik.app.domain.AccountType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccountRepository @Inject constructor(
    private val db: PikDatabase,
    private val dao: AccountDao,
    private val importDao: ImportDao,
    private val stamp: SyncStamp,
) {
    /** Non-archived accounts only (pickers, Home). */
    fun observeAccounts(): Flow<List<AccountEntity>> = dao.observeActive()

    /** Every account including archived ones (settings, Activity filter). */
    fun observeAllAccounts(): Flow<List<AccountEntity>> = dao.observeAll()

    /** Map of accountId to calculated balance in cents. */
    fun observeBalances(): Flow<Map<Long, Long>> =
        dao.observeBalances().map { list -> list.associate { it.accountId to it.balanceCents } }

    /** Map of accountId to the number of transactions that use it. */
    fun observeTransactionCounts(): Flow<Map<Long, Int>> =
        dao.observeUsage().map { list -> list.associate { it.accountId to it.transactionCount } }

    suspend fun getAccounts(): List<AccountEntity> = dao.getAll()

    /** Inserts all accounts in one transaction. Returns the new ids in order. */
    suspend fun createAccounts(accounts: List<AccountEntity>): List<Long> {
        val s = stamp.now()
        return dao.insertAll(accounts.map { it.copy(updatedAt = s.at, deviceId = s.deviceId) })
    }

    suspend fun addAccount(name: String, type: AccountType, startingBalanceCents: Long): Long {
        val s = stamp.now()
        return dao.insert(
            AccountEntity(
                name = name.trim(),
                type = type,
                startingBalanceCents = startingBalanceCents,
                sortOrder = dao.maxSortOrder() + 1,
                createdAt = s.at,
                updatedAt = s.at,
                deviceId = s.deviceId,
            ),
        )
    }

    suspend fun updateAccount(id: Long, name: String, type: AccountType, startingBalanceCents: Long) {
        val existing = dao.getById(id) ?: return
        val s = stamp.now()
        dao.update(
            existing.copy(
                name = name.trim(), type = type, startingBalanceCents = startingBalanceCents,
                updatedAt = s.at, deviceId = s.deviceId,
            ),
        )
    }

    /** Refuses to archive the last active account (the Add screen needs at least one). */
    suspend fun setArchived(id: Long, archived: Boolean): Boolean {
        val existing = dao.getById(id) ?: return false
        if (archived && !existing.archived && dao.getAll().count { !it.archived } <= 1) return false
        val s = stamp.now()
        dao.update(existing.copy(archived = archived, updatedAt = s.at, deviceId = s.deviceId))
        return true
    }

    /**
     * Soft deletes only an account that has no transactions and no recurring rule. Returns false when it is in
     * use. Inbox items that pointed to the account lose it (what the foreign key's SET NULL used to do).
     */
    suspend fun deleteIfUnused(id: Long): Boolean = db.withTransaction {
        if (dao.transactionCount(id) > 0 || dao.recurringRuleCount(id) > 0) {
            false
        } else {
            val s = stamp.now()
            importDao.clearAccount(id, s.at, s.deviceId)
            dao.softDelete(id, s.at, s.deviceId)
            true
        }
    }

    /** Current calculated balance of one account. */
    suspend fun balanceOf(id: Long): Long =
        dao.balanceOf(id)?.balanceCents ?: dao.getById(id)?.startingBalanceCents ?: 0L
}
