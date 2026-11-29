package com.pik.app.snapshot

import com.pik.app.domain.AccountType
import com.pik.app.domain.CategoryKind
import com.pik.app.domain.DebtEntryType
import com.pik.app.domain.DebtType
import com.pik.app.domain.RecurrenceSchedule
import com.pik.app.domain.RecurrenceUnit
import com.pik.app.domain.RecurringKind
import com.pik.app.domain.RecurringRuleFacts
import com.pik.app.domain.TransactionType
import com.pik.app.sync.SyncFormatException
import com.pik.app.sync.SyncRecord
import com.pik.app.sync.SyncSchema
import com.pik.app.sync.bool
import com.pik.app.sync.int
import com.pik.app.sync.intOrNull
import com.pik.app.sync.long
import com.pik.app.sync.longOrNull
import com.pik.app.sync.str
import com.pik.app.sync.strOrNull
import kotlinx.datetime.LocalDate

// The records of a sync as the domain calculators know them. Foreign keys are uuids in the records; the domain
// code works with Long ids, so every record gets a number here (stable for one snapshot, never stored anywhere).

data class SnapAccount(
    val id: Long,
    val uuid: String,
    val name: String,
    val type: AccountType,
    val startingBalanceCents: Long,
    val archived: Boolean,
    val sortOrder: Int,
)

data class SnapCategory(
    val id: Long,
    val uuid: String,
    val name: String,
    val kind: CategoryKind,
    val colorKey: String,
    val iconKey: String,
    val archived: Boolean,
    val sortOrder: Int,
)

data class SnapDebt(
    val id: Long,
    val uuid: String,
    val name: String,
    val startingBalanceCents: Long,
    val originalAmountCents: Long?,
    val aprBasisPoints: Int,
    val minPaymentCents: Long,
    val dueDay: Int,
    val archived: Boolean,
    val sortOrder: Int,
    val taegBasisPoints: Int?,
    val type: DebtType,
    val totalInstallments: Int?,
    val installmentsPaidBefore: Int?,
)

data class SnapDebtEntry(
    val id: Long,
    val uuid: String,
    val debtId: Long,
    val type: DebtEntryType,
    val amountCents: Long,
    val date: LocalDate,
    val note: String,
    val createdAt: Long,
)

data class SnapBudget(val categoryId: Long?, val limitCents: Long, val startPeriod: String)

/** An item of the import inbox: [status] is PENDING, ADDED, DISMISSED or DUPLICATE, [suggestion] EXPENSE, INCOME, TRANSFER_OUT or TRANSFER_IN. */
data class SnapImportItem(
    val uuid: String,
    val status: String,
    val suggestion: String,
    val direction: String,
    val amountCents: Long,
    val merchant: String,
    val date: LocalDate,
    val accountId: Long?,
    val transferAccountId: Long?,
    val suggestedCategoryId: Long?,
    val createdAt: Long,
)

data class SnapRule(
    val id: Long,
    val uuid: String,
    val name: String,
    val kind: RecurringKind,
    val amountCents: Long,
    val accountId: Long,
    val facts: RecurringRuleFacts,
)

data class SnapTransaction(
    val id: Long,
    val uuid: String,
    val type: TransactionType,
    val amountCents: Long,
    val date: LocalDate,
    val accountId: Long,
    val toAccountId: Long?,
    val categoryId: Long?,
    val note: String,
    val debtId: Long?,
    val createdAt: Long,
)

/** Everything that is alive (not deleted) after a sync, as lists in the order the app shows them. */
class PikSnapshot(
    val accounts: List<SnapAccount>,
    val categories: List<SnapCategory>,
    val debts: List<SnapDebt>,
    val debtEntries: List<SnapDebtEntry>,
    val budgets: List<SnapBudget>,
    val rules: List<SnapRule>,
    val transactions: List<SnapTransaction>,
    val importItems: List<SnapImportItem> = emptyList(),
) {
    val accountsById: Map<Long, SnapAccount> = accounts.associateBy { it.id }
    val categoriesById: Map<Long, SnapCategory> = categories.associateBy { it.id }
    val debtsById: Map<Long, SnapDebt> = debts.associateBy { it.id }

    companion object {
        val EMPTY = PikSnapshot(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())

        /**
         * Maps [records] (a store's contents, tombstones included) to the domain models. Deleted records are left
         * out, and so is a record that cannot be read or whose hard reference points to nothing alive.
         */
        fun from(records: List<SyncRecord>): PikSnapshot {
            val live = records.filter { !it.deleted }.groupBy { it.table }
            fun rows(table: String): List<SyncRecord> = live[table].orEmpty().sortedBy { it.uuid }

            var next = 1L
            val ids = HashMap<Pair<String, String>, Long>()
            fun idOf(table: String, uuid: String): Long = ids.getOrPut(table to uuid) { next++ }
            fun ref(table: String, uuid: String?): Long? = uuid?.let { ids[table to it] }

            fun <T> read(table: String, build: (SyncRecord, Long) -> T?): List<T> = rows(table).mapNotNull { r ->
                try {
                    build(r, idOf(table, r.uuid))
                } catch (e: SyncFormatException) {
                    null
                } catch (e: IllegalArgumentException) {
                    null
                }
            }

            val accounts = read(SyncSchema.ACCOUNTS) { r, id ->
                val f = r.fields
                SnapAccount(
                    id, r.uuid, f.str("name"), enumOf(f.str("type"), AccountType.BANK),
                    f.long("startingBalanceCents"), f.boolOr("archived"), f.intOrNull("sortOrder") ?: 0,
                )
            }.sortedWith(compareBy({ it.archived }, { it.sortOrder }, { it.id }))

            val categories = read(SyncSchema.CATEGORIES) { r, id ->
                val f = r.fields
                SnapCategory(
                    id, r.uuid, f.str("name"), enumOf(f.str("kind"), CategoryKind.EXPENSE),
                    f.strOrNull("colorKey").orEmpty(), f.strOrNull("iconKey").orEmpty(),
                    f.boolOr("archived"), f.intOrNull("sortOrder") ?: 0,
                )
            }.sortedWith(compareBy({ it.sortOrder }, { it.id }))

            val debts = read(SyncSchema.DEBTS) { r, id ->
                val f = r.fields
                SnapDebt(
                    id, r.uuid, f.str("name"), f.long("startingBalanceCents"), f.longOrNull("originalAmountCents"),
                    f.intOrNull("aprBasisPoints") ?: 0, f.longOrNull("minPaymentCents") ?: 0L, f.intOrNull("dueDay") ?: 1,
                    f.boolOr("archived"), f.intOrNull("sortOrder") ?: 0, f.intOrNull("taegBasisPoints"),
                    enumOf(f.strOrNull("type") ?: "OTHER", DebtType.OTHER), f.intOrNull("totalInstallments"),
                    f.intOrNull("installmentsPaidBefore"),
                )
            }.sortedWith(compareBy({ it.archived }, { it.sortOrder }, { it.id }))

            val entries = read(SyncSchema.DEBT_ENTRIES) { r, id ->
                val f = r.fields
                val debt = ref(SyncSchema.DEBTS, f.str("debtUuid")) ?: return@read null
                SnapDebtEntry(
                    id, r.uuid, debt, enumOf(f.str("type"), DebtEntryType.ADJUSTMENT), f.long("amountCents"),
                    LocalDate.parse(f.str("date")), f.strOrNull("note").orEmpty(), f.longOrNull("createdAt") ?: 0L,
                )
            }

            val budgets = read(SyncSchema.BUDGETS) { r, _ ->
                val f = r.fields
                val categoryUuid = f.strOrNull("categoryUuid")
                val category = ref(SyncSchema.CATEGORIES, categoryUuid)
                if (categoryUuid != null && category == null) return@read null
                SnapBudget(category, f.long("limitCents"), f.str("startPeriod"))
            }

            val rules = read(SyncSchema.RECURRING_RULES) { r, id ->
                val f = r.fields
                val account = ref(SyncSchema.ACCOUNTS, f.str("accountUuid")) ?: return@read null
                val kind = enumOf(f.str("kind"), RecurringKind.BILL)
                val schedule = RecurrenceSchedule(
                    startDate = LocalDate.parse(f.str("startDate")),
                    intervalCount = f.intOrNull("intervalCount") ?: 1,
                    unit = enumOf(f.str("intervalUnit"), RecurrenceUnit.MONTH),
                    dayOfMonth = f.intOrNull("dayOfMonth"),
                    endDate = f.strOrNull("endDate")?.let(LocalDate::parse),
                    maxOccurrences = f.intOrNull("maxOccurrences"),
                )
                val amount = f.long("amountCents")
                SnapRule(
                    id, r.uuid, f.str("name"), kind, amount, account,
                    RecurringRuleFacts(
                        id, kind, amount, schedule, f.intOrNull("occurrencesDone") ?: 0,
                        f.boolOr("active", true), f.boolOr("remindDayBefore"),
                    ),
                )
            }

            val transactions = read(SyncSchema.TRANSACTIONS) { r, id ->
                val f = r.fields
                val account = ref(SyncSchema.ACCOUNTS, f.str("accountUuid")) ?: return@read null
                val toUuid = f.strOrNull("toAccountUuid")
                val to = ref(SyncSchema.ACCOUNTS, toUuid)
                if (toUuid != null && to == null) return@read null
                SnapTransaction(
                    id, r.uuid, enumOf(f.str("type"), TransactionType.EXPENSE), f.long("amountCents"),
                    LocalDate.parse(f.str("date")), account, to, ref(SyncSchema.CATEGORIES, f.strOrNull("categoryUuid")),
                    f.strOrNull("note").orEmpty(), ref(SyncSchema.DEBTS, f.strOrNull("debtUuid")), f.longOrNull("createdAt") ?: 0L,
                )
            }

            val importItems = read(SyncSchema.IMPORT_ITEMS) { r, _ ->
                val f = r.fields
                SnapImportItem(
                    r.uuid, f.str("status"), f.str("suggestion"), f.str("direction"), f.long("amountCents"),
                    f.strOrNull("merchant").orEmpty(), LocalDate.parse(f.str("date")),
                    ref(SyncSchema.ACCOUNTS, f.strOrNull("accountUuid")), ref(SyncSchema.ACCOUNTS, f.strOrNull("transferAccountUuid")),
                    ref(SyncSchema.CATEGORIES, f.strOrNull("suggestedCategoryUuid")), f.longOrNull("createdAt") ?: 0L,
                )
            }.sortedWith(compareBy({ it.date }, { it.createdAt })).reversed()

            return PikSnapshot(accounts, categories, debts, entries, budgets, rules, transactions, importItems)
        }

        private inline fun <reified E : Enum<E>> enumOf(name: String, fallback: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: fallback

        private fun kotlinx.serialization.json.JsonObject.boolOr(key: String, default: Boolean = false): Boolean =
            try {
                bool(key)
            } catch (e: SyncFormatException) {
                default
            }
    }
}
