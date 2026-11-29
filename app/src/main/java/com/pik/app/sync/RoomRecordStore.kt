package com.pik.app.sync

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import com.pik.app.data.db.AccountEntity
import com.pik.app.data.db.BudgetEntity
import com.pik.app.data.db.CategoryEntity
import com.pik.app.data.db.DebtEntity
import com.pik.app.data.db.DebtEntryEntity
import com.pik.app.data.db.ImportItemEntity
import com.pik.app.data.db.MerchantRuleEntity
import com.pik.app.data.db.PikDatabase
import com.pik.app.data.db.RecurringRuleEntity
import com.pik.app.data.db.SyncDao
import com.pik.app.data.db.TransactionEntity
import com.pik.app.domain.AccountType
import com.pik.app.domain.CategoryKind
import com.pik.app.domain.DebtEntryType
import com.pik.app.domain.DebtType
import com.pik.app.domain.RecurrenceUnit
import com.pik.app.domain.RecurringKind
import com.pik.app.domain.TransactionType
import com.pik.app.domain.importing.ImportDirection
import com.pik.app.domain.importing.ImportSource
import com.pik.app.domain.importing.ImportStatus
import com.pik.app.domain.importing.ImportSuggestion
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The Room database as a [RecordStore]: turns rows into [SyncRecord]s (foreign keys become uuids) and writes
 * incoming records back (uuids become local ids). Writes keep updatedAt and deviceId as received.
 */
@Singleton
class RoomRecordStore @Inject constructor(
    private val db: PikDatabase,
    private val dao: SyncDao,
) : RecordStore {

    override suspend fun inTransaction(block: suspend () -> Unit) {
        db.withTransaction { block() }
    }

    // ---- reading metadata ----

    private fun checked(name: String): String {
        require(SyncSchema.orderOf(name) >= 0) { "Unknown sync table $name" }
        return name
    }

    override suspend fun meta(table: String, uuid: String): RecordMeta? =
        queryMeta("SELECT uuid, updatedAt, deviceId, deleted FROM `${checked(table)}` WHERE uuid = ?", uuid)

    private fun queryMeta(sql: String, vararg args: Any?): RecordMeta? =
        db.query(SimpleSQLiteQuery(sql, arrayOf(*args))).use { c ->
            if (c.moveToFirst()) RecordMeta(c.getString(0), c.getLong(1), c.getString(2), c.getInt(3) != 0) else null
        }

    private fun localId(table: String, uuid: String): Long? =
        db.query(SimpleSQLiteQuery("SELECT id FROM `${checked(table)}` WHERE uuid = ?", arrayOf<Any?>(uuid))).use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        }

    private fun requireId(table: String, uuid: String): Long =
        localId(table, uuid) ?: error("Unresolved reference $table/$uuid")

    private fun optionalId(f: JsonObject, key: String, table: String): Long? = f.strOrNull(key)?.let { requireId(table, it) }

    override suspend fun naturalConflict(record: SyncRecord): RecordMeta? {
        val f = record.fields
        val cols = "uuid, updatedAt, deviceId, deleted"
        return when (record.table) {
            SyncSchema.MERCHANT_RULES ->
                queryMeta("SELECT $cols FROM merchant_rules WHERE merchantKey = ? AND uuid != ?", f.str("merchantKey"), record.uuid)
            SyncSchema.IMPORT_ITEMS ->
                queryMeta("SELECT $cols FROM import_items WHERE sourceKey = ? AND uuid != ?", f.str("sourceKey"), record.uuid)
            SyncSchema.BUDGETS -> {
                val categoryUuid = f.strOrNull("categoryUuid")
                val categoryId = categoryUuid?.let { localId(SyncSchema.CATEGORIES, it) ?: return null }
                queryMeta(
                    "SELECT $cols FROM budgets WHERE categoryId IS ? AND startPeriod = ? AND uuid != ?",
                    categoryId, f.str("startPeriod"), record.uuid,
                )
            }
            else -> null
        }
    }

    override suspend fun undelete(table: String, uuid: String, updatedAt: Long, deviceId: String) {
        when (table) {
            SyncSchema.ACCOUNTS -> dao.undeleteAccount(uuid, updatedAt, deviceId)
            SyncSchema.CATEGORIES -> dao.undeleteCategory(uuid, updatedAt, deviceId)
            SyncSchema.DEBTS -> dao.undeleteDebt(uuid, updatedAt, deviceId)
            else -> error("Nothing to restore in $table")
        }
    }

    // ---- writing ----

    override suspend fun write(record: SyncRecord, replaceUuid: String?) {
        val f = record.fields
        val existingUuid = replaceUuid ?: record.uuid
        fun q(table: String) = SimpleSQLiteQuery("SELECT * FROM $table WHERE uuid = ?", arrayOf<Any?>(existingUuid))
        when (record.table) {
            SyncSchema.ACCOUNTS -> {
                val old = dao.accounts(q("accounts")).firstOrNull()
                val e = AccountEntity(
                    id = old?.id ?: 0,
                    name = f.str("name"),
                    type = AccountType.valueOf(f.str("type")),
                    startingBalanceCents = f.long("startingBalanceCents"),
                    archived = f.bool("archived"),
                    sortOrder = f.int("sortOrder"),
                    createdAt = f.long("createdAt"),
                    uuid = record.uuid, updatedAt = record.updatedAt, deviceId = record.deviceId, deleted = record.deleted,
                )
                if (old == null) dao.insertAccount(e) else dao.updateAccount(e)
            }
            SyncSchema.CATEGORIES -> {
                val old = dao.categories(q("categories")).firstOrNull()
                val e = CategoryEntity(
                    id = old?.id ?: 0,
                    name = f.str("name"),
                    kind = CategoryKind.valueOf(f.str("kind")),
                    colorKey = f.str("colorKey"),
                    iconKey = f.str("iconKey"),
                    archived = f.bool("archived"),
                    sortOrder = f.int("sortOrder"),
                    uuid = record.uuid, updatedAt = record.updatedAt, deviceId = record.deviceId, deleted = record.deleted,
                )
                if (old == null) dao.insertCategory(e) else dao.updateCategory(e)
            }
            SyncSchema.DEBTS -> {
                val old = dao.debts(q("debts")).firstOrNull()
                val e = DebtEntity(
                    id = old?.id ?: 0,
                    name = f.str("name"),
                    startingBalanceCents = f.long("startingBalanceCents"),
                    originalAmountCents = f.longOrNull("originalAmountCents"),
                    aprBasisPoints = f.int("aprBasisPoints"),
                    minPaymentCents = f.long("minPaymentCents"),
                    dueDay = f.int("dueDay"),
                    archived = f.bool("archived"),
                    sortOrder = f.int("sortOrder"),
                    createdAt = f.long("createdAt"),
                    taegBasisPoints = f.intOrNull("taegBasisPoints"),
                    type = DebtType.valueOf(f.str("type")),
                    totalInstallments = f.intOrNull("totalInstallments"),
                    installmentsPaidBefore = f.intOrNull("installmentsPaidBefore"),
                    uuid = record.uuid, updatedAt = record.updatedAt, deviceId = record.deviceId, deleted = record.deleted,
                )
                if (old == null) dao.insertDebt(e) else dao.updateDebt(e)
            }
            SyncSchema.DEBT_ENTRIES -> {
                val old = dao.debtEntries(q("debt_entries")).firstOrNull()
                val e = DebtEntryEntity(
                    id = old?.id ?: 0,
                    debtId = requireId(SyncSchema.DEBTS, f.str("debtUuid")),
                    type = DebtEntryType.valueOf(f.str("type")),
                    amountCents = f.long("amountCents"),
                    date = LocalDate.parse(f.str("date")),
                    note = f.str("note"),
                    createdAt = f.long("createdAt"),
                    uuid = record.uuid, updatedAt = record.updatedAt, deviceId = record.deviceId, deleted = record.deleted,
                )
                if (old == null) dao.insertDebtEntry(e) else dao.updateDebtEntry(e)
            }
            SyncSchema.BUDGETS -> {
                val old = dao.budgets(q("budgets")).firstOrNull()
                val e = BudgetEntity(
                    id = old?.id ?: 0,
                    categoryId = optionalId(f, "categoryUuid", SyncSchema.CATEGORIES),
                    limitCents = f.long("limitCents"),
                    startPeriod = f.str("startPeriod"),
                    createdAt = f.long("createdAt"),
                    uuid = record.uuid, updatedAt = record.updatedAt, deviceId = record.deviceId, deleted = record.deleted,
                )
                if (old == null) dao.insertBudget(e) else dao.updateBudget(e)
            }
            SyncSchema.RECURRING_RULES -> {
                val old = dao.recurringRules(q("recurring_rules")).firstOrNull()
                val e = RecurringRuleEntity(
                    id = old?.id ?: 0,
                    name = f.str("name"),
                    kind = RecurringKind.valueOf(f.str("kind")),
                    transactionType = TransactionType.valueOf(f.str("transactionType")),
                    amountCents = f.long("amountCents"),
                    accountId = requireId(SyncSchema.ACCOUNTS, f.str("accountUuid")),
                    categoryId = optionalId(f, "categoryUuid", SyncSchema.CATEGORIES),
                    debtId = optionalId(f, "debtUuid", SyncSchema.DEBTS),
                    note = f.str("note"),
                    startDate = LocalDate.parse(f.str("startDate")),
                    intervalCount = f.int("intervalCount"),
                    intervalUnit = RecurrenceUnit.valueOf(f.str("intervalUnit")),
                    dayOfMonth = f.intOrNull("dayOfMonth"),
                    endDate = f.strOrNull("endDate")?.let(LocalDate::parse),
                    maxOccurrences = f.intOrNull("maxOccurrences"),
                    occurrencesDone = f.int("occurrencesDone"),
                    nextDueDate = LocalDate.parse(f.str("nextDueDate")),
                    remindDayBefore = f.bool("remindDayBefore"),
                    active = f.bool("active"),
                    createdAt = f.long("createdAt"),
                    uuid = record.uuid, updatedAt = record.updatedAt, deviceId = record.deviceId, deleted = record.deleted,
                )
                if (old == null) dao.insertRecurringRule(e) else dao.updateRecurringRule(e)
            }
            SyncSchema.TRANSACTIONS -> {
                val old = dao.transactions(q("transactions")).firstOrNull()
                val e = TransactionEntity(
                    id = old?.id ?: 0,
                    type = TransactionType.valueOf(f.str("type")),
                    amountCents = f.long("amountCents"),
                    date = LocalDate.parse(f.str("date")),
                    accountId = requireId(SyncSchema.ACCOUNTS, f.str("accountUuid")),
                    toAccountId = optionalId(f, "toAccountUuid", SyncSchema.ACCOUNTS),
                    categoryId = optionalId(f, "categoryUuid", SyncSchema.CATEGORIES),
                    note = f.str("note"),
                    debtId = optionalId(f, "debtUuid", SyncSchema.DEBTS),
                    recurringId = optionalId(f, "recurringUuid", SyncSchema.RECURRING_RULES),
                    createdAt = f.long("createdAt"),
                    updatedAt = record.updatedAt,
                    uuid = record.uuid, deviceId = record.deviceId, deleted = record.deleted,
                )
                if (old == null) dao.insertTransaction(e) else dao.updateTransaction(e)
            }
            SyncSchema.IMPORT_ITEMS -> {
                val old = dao.importItems(q("import_items")).firstOrNull()
                val e = ImportItemEntity(
                    id = old?.id ?: 0,
                    source = ImportSource.valueOf(f.str("source")),
                    sourceKey = f.str("sourceKey"),
                    accountId = optionalId(f, "accountUuid", SyncSchema.ACCOUNTS),
                    direction = ImportDirection.valueOf(f.str("direction")),
                    amountCents = f.long("amountCents"),
                    merchant = f.str("merchant"),
                    date = LocalDate.parse(f.str("date")),
                    rawText = f.str("rawText"),
                    status = ImportStatus.valueOf(f.str("status")),
                    suggestion = ImportSuggestion.valueOf(f.str("suggestion")),
                    transferAccountId = optionalId(f, "transferAccountUuid", SyncSchema.ACCOUNTS),
                    suggestedCategoryId = optionalId(f, "suggestedCategoryUuid", SyncSchema.CATEGORIES),
                    transactionId = optionalId(f, "transactionUuid", SyncSchema.TRANSACTIONS),
                    restored = f.bool("restored"),
                    createdAt = f.long("createdAt"),
                    uuid = record.uuid, updatedAt = record.updatedAt, deviceId = record.deviceId, deleted = record.deleted,
                )
                if (old == null) dao.insertImportItem(e) else dao.updateImportItem(e)
            }
            SyncSchema.MERCHANT_RULES -> dao.upsertMerchantRule(
                MerchantRuleEntity(
                    merchantKey = f.str("merchantKey"),
                    categoryId = requireId(SyncSchema.CATEGORIES, f.str("categoryUuid")),
                    updatedAt = record.updatedAt,
                    uuid = record.uuid, deviceId = record.deviceId, deleted = record.deleted,
                ),
            )
            else -> error("Unknown sync table ${record.table}")
        }
    }

    // ---- reading records ----

    override suspend fun changedSince(deviceId: String, updatedAfter: Long): List<SyncRecord> =
        collect(" WHERE deviceId = ? AND updatedAt > ?", arrayOf<Any?>(deviceId, updatedAfter))

    override suspend fun all(): List<SyncRecord> = collect("", emptyArray<Any?>())

    private fun idToUuid(table: String): Map<Long, String> =
        db.query(SimpleSQLiteQuery("SELECT id, uuid FROM `${checked(table)}`")).use { c ->
            val map = HashMap<Long, String>()
            while (c.moveToNext()) map[c.getLong(0)] = c.getString(1)
            map
        }

    private suspend fun collect(where: String, args: Array<Any?>): List<SyncRecord> {
        fun q(table: String) = SimpleSQLiteQuery("SELECT * FROM $table$where", args)
        val accountUuids = idToUuid(SyncSchema.ACCOUNTS)
        val categoryUuids = idToUuid(SyncSchema.CATEGORIES)
        val debtUuids = idToUuid(SyncSchema.DEBTS)
        val ruleUuids = idToUuid(SyncSchema.RECURRING_RULES)
        val transactionUuids = idToUuid(SyncSchema.TRANSACTIONS)
        fun ref(map: Map<Long, String>, id: Long?): String? = id?.let { map[it] }

        val out = ArrayList<SyncRecord>()
        for (e in dao.accounts(q("accounts"))) {
            out += SyncRecord(SyncSchema.ACCOUNTS, e.uuid, e.updatedAt, e.deviceId, e.deleted, syncFields {
                put("name", e.name); put("type", e.type.name); put("startingBalanceCents", e.startingBalanceCents)
                put("archived", e.archived); put("sortOrder", e.sortOrder); put("createdAt", e.createdAt)
            })
        }
        for (e in dao.categories(q("categories"))) {
            out += SyncRecord(SyncSchema.CATEGORIES, e.uuid, e.updatedAt, e.deviceId, e.deleted, syncFields {
                put("name", e.name); put("kind", e.kind.name); put("colorKey", e.colorKey); put("iconKey", e.iconKey)
                put("archived", e.archived); put("sortOrder", e.sortOrder)
            })
        }
        for (e in dao.debts(q("debts"))) {
            out += SyncRecord(SyncSchema.DEBTS, e.uuid, e.updatedAt, e.deviceId, e.deleted, syncFields {
                put("name", e.name); put("startingBalanceCents", e.startingBalanceCents)
                put("originalAmountCents", e.originalAmountCents); put("aprBasisPoints", e.aprBasisPoints)
                put("minPaymentCents", e.minPaymentCents); put("dueDay", e.dueDay); put("archived", e.archived)
                put("sortOrder", e.sortOrder); put("createdAt", e.createdAt); put("taegBasisPoints", e.taegBasisPoints)
                put("type", e.type.name); put("totalInstallments", e.totalInstallments)
                put("installmentsPaidBefore", e.installmentsPaidBefore)
            })
        }
        for (e in dao.debtEntries(q("debt_entries"))) {
            val debt = debtUuids[e.debtId] ?: continue
            out += SyncRecord(SyncSchema.DEBT_ENTRIES, e.uuid, e.updatedAt, e.deviceId, e.deleted, syncFields {
                put("debtUuid", debt); put("type", e.type.name); put("amountCents", e.amountCents)
                put("date", e.date.toString()); put("note", e.note); put("createdAt", e.createdAt)
            })
        }
        for (e in dao.budgets(q("budgets"))) {
            out += SyncRecord(SyncSchema.BUDGETS, e.uuid, e.updatedAt, e.deviceId, e.deleted, syncFields {
                put("categoryUuid", ref(categoryUuids, e.categoryId)); put("limitCents", e.limitCents)
                put("startPeriod", e.startPeriod); put("createdAt", e.createdAt)
            })
        }
        for (e in dao.recurringRules(q("recurring_rules"))) {
            val account = accountUuids[e.accountId] ?: continue
            out += SyncRecord(SyncSchema.RECURRING_RULES, e.uuid, e.updatedAt, e.deviceId, e.deleted, syncFields {
                put("name", e.name); put("kind", e.kind.name); put("transactionType", e.transactionType.name)
                put("amountCents", e.amountCents); put("accountUuid", account)
                put("categoryUuid", ref(categoryUuids, e.categoryId)); put("debtUuid", ref(debtUuids, e.debtId))
                put("note", e.note); put("startDate", e.startDate.toString()); put("intervalCount", e.intervalCount)
                put("intervalUnit", e.intervalUnit.name); put("dayOfMonth", e.dayOfMonth)
                put("endDate", e.endDate?.toString()); put("maxOccurrences", e.maxOccurrences)
                put("occurrencesDone", e.occurrencesDone); put("nextDueDate", e.nextDueDate.toString())
                put("remindDayBefore", e.remindDayBefore); put("active", e.active); put("createdAt", e.createdAt)
            })
        }
        for (e in dao.transactions(q("transactions"))) {
            val account = accountUuids[e.accountId] ?: continue
            out += SyncRecord(SyncSchema.TRANSACTIONS, e.uuid, e.updatedAt, e.deviceId, e.deleted, syncFields {
                put("type", e.type.name); put("amountCents", e.amountCents); put("date", e.date.toString())
                put("accountUuid", account); put("toAccountUuid", ref(accountUuids, e.toAccountId))
                put("categoryUuid", ref(categoryUuids, e.categoryId)); put("note", e.note)
                put("debtUuid", ref(debtUuids, e.debtId)); put("recurringUuid", ref(ruleUuids, e.recurringId))
                put("createdAt", e.createdAt)
            })
        }
        for (e in dao.importItems(q("import_items"))) {
            out += SyncRecord(SyncSchema.IMPORT_ITEMS, e.uuid, e.updatedAt, e.deviceId, e.deleted, syncFields {
                put("source", e.source.name); put("sourceKey", e.sourceKey)
                put("accountUuid", ref(accountUuids, e.accountId)); put("direction", e.direction.name)
                put("amountCents", e.amountCents); put("merchant", e.merchant); put("date", e.date.toString())
                put("rawText", e.rawText); put("status", e.status.name); put("suggestion", e.suggestion.name)
                put("transferAccountUuid", ref(accountUuids, e.transferAccountId))
                put("suggestedCategoryUuid", ref(categoryUuids, e.suggestedCategoryId))
                put("transactionUuid", ref(transactionUuids, e.transactionId))
                put("restored", e.restored); put("createdAt", e.createdAt)
            })
        }
        for (e in dao.merchantRules(q("merchant_rules"))) {
            val category = categoryUuids[e.categoryId] ?: continue
            out += SyncRecord(SyncSchema.MERCHANT_RULES, e.uuid, e.updatedAt, e.deviceId, e.deleted, syncFields {
                put("merchantKey", e.merchantKey); put("categoryUuid", category)
            })
        }
        return out
    }
}
