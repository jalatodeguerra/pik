package com.pik.app.data.repo

import androidx.room.withTransaction
import com.pik.app.backup.BackupAccount
import com.pik.app.backup.BackupBudget
import com.pik.app.backup.BackupCategory
import com.pik.app.backup.BackupDebt
import com.pik.app.backup.BackupDebtEntry
import com.pik.app.backup.BackupImportApp
import com.pik.app.backup.BackupMerchantRule
import com.pik.app.backup.BackupSettings
import com.pik.app.backup.BackupFile
import com.pik.app.backup.BackupJson
import com.pik.app.backup.BackupRecurringRule
import com.pik.app.backup.BackupTransaction
import com.pik.app.data.db.AccountDao
import com.pik.app.data.db.AccountEntity
import com.pik.app.data.db.BudgetDao
import com.pik.app.data.db.BudgetEntity
import com.pik.app.data.db.CategoryDao
import com.pik.app.data.db.CategoryEntity
import com.pik.app.data.db.DebtDao
import com.pik.app.data.db.DebtEntity
import com.pik.app.data.db.DebtEntryEntity
import com.pik.app.data.db.ImportDao
import com.pik.app.data.db.MerchantRuleDao
import com.pik.app.data.db.MerchantRuleEntity
import com.pik.app.data.db.PikDatabase
import com.pik.app.data.db.RecurringDao
import com.pik.app.data.db.RecurringRuleEntity
import com.pik.app.data.db.TransactionDao
import com.pik.app.data.db.TransactionEntity
import com.pik.app.data.prefs.PikPreferences
import com.pik.app.domain.importing.ImportAppConfig
import kotlinx.coroutines.flow.first
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads the whole database into a [BackupFile] and replaces it from one. The file holds the tombstones (soft
 * deleted rows) too, so a restore brings back exactly what was backed up.
 */
@Singleton
class BackupRepository @Inject constructor(
    private val db: PikDatabase,
    private val accountDao: AccountDao,
    private val categoryDao: CategoryDao,
    private val transactionDao: TransactionDao,
    private val budgetDao: BudgetDao,
    private val debtDao: DebtDao,
    private val recurringDao: RecurringDao,
    private val importDao: ImportDao,
    private val merchantRuleDao: MerchantRuleDao,
    private val prefs: PikPreferences,
    private val legacyDeviceIdClaimer: LegacyDeviceIdClaimer,
) {
    /** Consistent snapshot of every row, serialized as the backup JSON text. */
    suspend fun export(appVersion: String): String {
        val settings = BackupSettings(
            monthStartDay = prefs.monthStartDay.first(),
            expectedIncomeCents = prefs.expectedIncomeCents.first(),
            extraPerMonthCents = prefs.extraPerMonthCents.first(),
            payoffOrder = prefs.payoffOrder.first(),
        )
        val importApps = prefs.importApps.first().map { BackupImportApp(it.packageName, it.source, it.accountId) }
        val file = db.withTransaction {
            BackupFile(
                formatVersion = BackupJson.FORMAT_VERSION,
                appVersion = appVersion,
                exportedAt = Instant.now().toString(),
                accounts = accountDao.getAllWithDeleted().map { it.toBackup() },
                categories = categoryDao.getAllWithDeleted().map { it.toBackup() },
                transactions = transactionDao.getAllWithDeleted().map { it.toBackup() },
                budgets = budgetDao.getAllWithDeleted().map { it.toBackup() },
                debts = debtDao.getAllWithDeleted().map { it.toBackup() },
                debtEntries = debtDao.getAllEntriesWithDeleted().map { it.toBackup() },
                recurringRules = recurringDao.getAllWithDeleted().map { it.toBackup() },
                merchantRules = merchantRuleDao.getAllWithDeleted().map { it.toBackup() },
                importApps = importApps,
                settings = settings,
            )
        }
        return BackupJson.serialize(file)
    }

    /**
     * Deletes everything (a real delete: this replaces the database, it is not a user deletion) and inserts the
     * backup rows, tombstones included, with their original ids, all in one Room
     * transaction: if anything fails, nothing changes. The file must already be validated.
     * The settings of the file (when it has them) are written to DataStore afterwards.
     */
    suspend fun replaceAll(file: BackupFile) {
        BackupJson.validate(file)
        db.withTransaction {
            // Inbox items are not backed up and point to accounts and transactions that are about to go.
            importDao.deleteAll()
            merchantRuleDao.deleteAll()
            // Rules first: they point to accounts (RESTRICT), categories and debts.
            recurringDao.deleteAll()
            transactionDao.deleteAll()
            budgetDao.deleteAll()
            categoryDao.deleteAll()
            accountDao.deleteAll()
            debtDao.deleteAllEntries()
            debtDao.deleteAll()
            accountDao.insertAll(file.accounts.map { it.toEntity() })
            categoryDao.insertAll(file.categories.map { it.toEntity() })
            debtDao.insertAll(file.debts.map { it.toEntity() })
            debtDao.insertEntries(file.debtEntries.map { it.toEntity() })
            transactionDao.insertAll(file.transactions.map { it.toEntity() })
            budgetDao.insertAll(file.budgets.map { it.toEntity() })
            recurringDao.insertAll(file.recurringRules.map { it.toEntity() })
            merchantRuleDao.insertAll(file.merchantRules.map { it.toEntity() })
        }
        // Rows from an old backup file carry the placeholder device id: they now belong to this device.
        legacyDeviceIdClaimer.claim()
        // Account ids are replaced by the restore, so the old app settings are always replaced (older files: none).
        prefs.restoreImportApps(file.importApps.map { ImportAppConfig(it.packageName, it.source, it.accountId) })
        file.settings?.let {
            prefs.restorePlanSettings(it.monthStartDay, it.expectedIncomeCents, it.extraPerMonthCents, it.payoffOrder)
        }
    }
}

private fun AccountEntity.toBackup() = BackupAccount(
    id, name, type, startingBalanceCents, archived, sortOrder, createdAt, uuid, updatedAt, deviceId, deleted,
)

private fun CategoryEntity.toBackup() = BackupCategory(
    id, name, kind, colorKey, iconKey, archived, sortOrder, uuid, updatedAt, deviceId, deleted,
)

private fun TransactionEntity.toBackup() = BackupTransaction(
    id, type, amountCents, date, accountId, toAccountId, categoryId, note, debtId, recurringId,
    createdAt, updatedAt, uuid, deviceId, deleted,
)

private fun MerchantRuleEntity.toBackup() =
    BackupMerchantRule(merchantKey, categoryId, updatedAt, uuid, deviceId, deleted)

private fun BackupMerchantRule.toEntity() =
    MerchantRuleEntity(merchantKey, categoryId, updatedAt, uuid = uuid, deviceId = deviceId, deleted = deleted)

private fun BudgetEntity.toBackup() = BackupBudget(
    id, categoryId, limitCents, startPeriod, createdAt, uuid, updatedAt, deviceId, deleted,
)

private fun DebtEntity.toBackup() = BackupDebt(
    id = id, name = name, startingBalanceCents = startingBalanceCents, originalAmountCents = originalAmountCents,
    aprBasisPoints = aprBasisPoints, minPaymentCents = minPaymentCents, dueDay = dueDay, archived = archived,
    sortOrder = sortOrder, createdAt = createdAt, taegBasisPoints = taegBasisPoints, type = type,
    totalInstallments = totalInstallments, installmentsPaidBefore = installmentsPaidBefore,
    uuid = uuid, updatedAt = updatedAt, deviceId = deviceId, deleted = deleted,
)

private fun DebtEntryEntity.toBackup() = BackupDebtEntry(
    id, debtId, type, amountCents, date, note, createdAt, uuid, updatedAt, deviceId, deleted,
)

private fun BackupDebt.toEntity() = DebtEntity(
    id = id, name = name, startingBalanceCents = startingBalanceCents, originalAmountCents = originalAmountCents,
    aprBasisPoints = aprBasisPoints, minPaymentCents = minPaymentCents, dueDay = dueDay, archived = archived,
    sortOrder = sortOrder, createdAt = createdAt, taegBasisPoints = taegBasisPoints, type = type,
    totalInstallments = totalInstallments, installmentsPaidBefore = installmentsPaidBefore,
    uuid = uuid, updatedAt = updatedAt, deviceId = deviceId, deleted = deleted,
)

private fun RecurringRuleEntity.toBackup() = BackupRecurringRule(
    id = id, name = name, kind = kind, transactionType = transactionType, amountCents = amountCents,
    accountId = accountId, categoryId = categoryId, debtId = debtId, note = note, startDate = startDate,
    intervalCount = intervalCount, intervalUnit = intervalUnit, dayOfMonth = dayOfMonth, endDate = endDate,
    maxOccurrences = maxOccurrences, occurrencesDone = occurrencesDone, nextDueDate = nextDueDate,
    remindDayBefore = remindDayBefore, active = active, createdAt = createdAt,
    uuid = uuid, updatedAt = updatedAt, deviceId = deviceId, deleted = deleted,
)

private fun BackupRecurringRule.toEntity() = RecurringRuleEntity(
    id = id, name = name, kind = kind, transactionType = transactionType, amountCents = amountCents,
    accountId = accountId, categoryId = categoryId, debtId = debtId, note = note, startDate = startDate,
    intervalCount = intervalCount, intervalUnit = intervalUnit, dayOfMonth = dayOfMonth, endDate = endDate,
    maxOccurrences = maxOccurrences, occurrencesDone = occurrencesDone, nextDueDate = nextDueDate,
    remindDayBefore = remindDayBefore, active = active, createdAt = createdAt,
    uuid = uuid, updatedAt = updatedAt, deviceId = deviceId, deleted = deleted,
)

private fun BackupDebtEntry.toEntity() = DebtEntryEntity(
    id = id, debtId = debtId, type = type, amountCents = amountCents, date = date, note = note,
    createdAt = createdAt, uuid = uuid, updatedAt = updatedAt, deviceId = deviceId, deleted = deleted,
)

private fun BackupBudget.toEntity() = BudgetEntity(
    id = id, categoryId = categoryId, limitCents = limitCents, startPeriod = startPeriod, createdAt = createdAt,
    uuid = uuid, updatedAt = updatedAt, deviceId = deviceId, deleted = deleted,
)

private fun BackupAccount.toEntity() = AccountEntity(
    id = id, name = name, type = type, startingBalanceCents = startingBalanceCents, archived = archived,
    sortOrder = sortOrder, createdAt = createdAt, uuid = uuid, updatedAt = updatedAt, deviceId = deviceId,
    deleted = deleted,
)

private fun BackupCategory.toEntity() = CategoryEntity(
    id = id, name = name, kind = kind, colorKey = colorKey, iconKey = iconKey, archived = archived,
    sortOrder = sortOrder, uuid = uuid, updatedAt = updatedAt, deviceId = deviceId, deleted = deleted,
)

private fun BackupTransaction.toEntity() = TransactionEntity(
    id = id,
    type = type,
    amountCents = amountCents,
    date = date,
    accountId = accountId,
    toAccountId = toAccountId,
    categoryId = categoryId,
    note = note,
    debtId = debtId,
    recurringId = recurringId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    uuid = uuid,
    deviceId = deviceId,
    deleted = deleted,
)
