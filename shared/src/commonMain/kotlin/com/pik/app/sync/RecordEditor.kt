package com.pik.app.sync

import com.pik.app.domain.AmountInput
import com.pik.app.domain.Apr
import com.pik.app.domain.BudgetCalculator
import com.pik.app.domain.BudgetFact
import com.pik.app.domain.CategoryKind
import com.pik.app.domain.DebtEntryType
import com.pik.app.domain.DebtType
import com.pik.app.domain.RecurrenceCalculator
import com.pik.app.domain.RecurrenceSchedule
import com.pik.app.domain.RecurrenceUnit
import com.pik.app.domain.RecurringKind
import com.pik.app.domain.TransactionType
import com.pik.app.domain.YearMonth
import com.pik.app.domain.plusMonths
import com.pik.app.domain.toEpochDay
import com.pik.app.domain.withDayOfMonth
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject

/** What the user can edit on a transaction (expense, income or transfer). Amount in cents, always positive. */
data class TransactionInput(
    val type: TransactionType,
    val amountCents: Long,
    val date: LocalDate,
    val accountUuid: String,
    val toAccountUuid: String? = null,
    val categoryUuid: String? = null,
    val note: String = "",
)

/** Everything the user can edit on a debt (TAN is stored in aprBasisPoints). Mirrors the phone's DebtInput. */
data class DebtEdit(
    val name: String,
    val startingBalanceCents: Long,
    val originalAmountCents: Long? = null,
    val tanBasisPoints: Int,
    val taegBasisPoints: Int? = null,
    val type: DebtType = DebtType.OTHER,
    val minPaymentCents: Long = 0L,
    val dueDay: Int = 1,
    val totalInstallments: Int? = null,
    val installmentsPaidBefore: Int? = null,
)

/** Everything the user edits on a bill, subscription or recurring income. Mirrors the phone's RecurringInput. */
data class RuleEdit(
    val name: String,
    val kind: RecurringKind,
    val amountCents: Long,
    val accountUuid: String,
    val categoryUuid: String? = null,
    val note: String = "",
    val startDate: LocalDate,
    val intervalCount: Int = 1,
    val unit: RecurrenceUnit = RecurrenceUnit.MONTH,
    val dayOfMonth: Int? = null,
    val endDate: LocalDate? = null,
    val maxOccurrences: Int? = null,
    val remindDayBefore: Boolean = false,
)

enum class EditProblem {
    NOT_FOUND, INVALID, ADJUSTMENT_NOT_EDITABLE, DEBT_HAS_PAYMENTS, NEEDS_ACCOUNT, NEEDS_CATEGORY, NOT_PENDING,
}

/** The outcome of one edit: the records that changed (to be pushed), or why nothing happened. */
sealed interface EditResult {
    /** [changed] are already written to the store. [uuid] is the record the edit was about (new ones get theirs here). */
    data class Done(val changed: List<SyncRecord>, val uuid: String? = null) : EditResult
    data class Rejected(val problem: EditProblem) : EditResult
}

/**
 * The phone's writes on sync records: what each repository of the Android app does, expressed as records, so that
 * the web app produces the same records the phone would (same fields, same cascades, same tombstones). Every
 * change gets `updatedAt` = now (never lower than the record's previous value + 1, so an edit always beats what this
 * device has seen) and this device's id. New records get a new uuid. Deleting writes a tombstone.
 *
 * The edits run on a [RecordStore] and return the changed records; pushing them is the caller's job.
 */
class RecordEditor(
    private val store: RecordStore,
    private val deviceId: String,
    private val now: () -> Long,
    private val newUuid: () -> String,
) {
    // ---- the book: a lookup of every record of the store, kept up to date inside one edit ----

    private class Book(records: List<SyncRecord>) {
        private val rows = LinkedHashMap<Pair<String, String>, SyncRecord>()
        val changed = LinkedHashMap<Pair<String, String>, SyncRecord>()

        init {
            for (r in records) rows[r.table to r.uuid] = r
        }

        fun get(table: String, uuid: String?): SyncRecord? = uuid?.let { rows[table to it] }
        fun live(table: String, uuid: String?): SyncRecord? = get(table, uuid)?.takeIf { !it.deleted }
        fun liveRows(table: String): List<SyncRecord> = rows.values.filter { it.table == table && !it.deleted }
        fun allRows(table: String): List<SyncRecord> = rows.values.filter { it.table == table }

        fun put(record: SyncRecord) {
            rows[record.table to record.uuid] = record
            changed[record.table to record.uuid] = record
        }
    }

    private suspend fun edit(block: suspend (Book, Long) -> Unit): List<SyncRecord> {
        val book = Book(store.all())
        block(book, now())
        val records = book.changed.values.sortedBy { SyncSchema.orderOf(it.table) }
        if (records.isNotEmpty()) {
            store.inTransaction { for (r in records) store.write(r, null) }
        }
        return records
    }

    private fun stampAt(at: Long, previous: SyncRecord?): Long = maxOf(at, (previous?.updatedAt ?: 0L) + 1)

    private fun Book.save(table: String, uuid: String, previous: SyncRecord?, at: Long, deleted: Boolean, fields: JsonObject): SyncRecord {
        val record = SyncRecord(table, uuid, stampAt(at, previous), deviceId, deleted, fields)
        put(record)
        return record
    }

    private fun Book.tombstone(record: SyncRecord, at: Long) {
        if (record.deleted) return
        put(record.copy(deleted = true, updatedAt = stampAt(at, record), deviceId = deviceId))
    }

    private fun Book.patch(record: SyncRecord, at: Long, change: Map<String, Any?>): SyncRecord {
        val fields = record.fields.toMutableMap()
        for ((key, value) in change) fields[key] = jsonOf(value)
        val updated = record.copy(fields = JsonObject(fields), updatedAt = stampAt(at, record), deviceId = deviceId)
        put(updated)
        return updated
    }

    private fun jsonOf(value: Any?): kotlinx.serialization.json.JsonElement = when (value) {
        null -> kotlinx.serialization.json.JsonNull
        is String -> kotlinx.serialization.json.JsonPrimitive(value)
        is Boolean -> kotlinx.serialization.json.JsonPrimitive(value)
        is Int -> kotlinx.serialization.json.JsonPrimitive(value)
        is Long -> kotlinx.serialization.json.JsonPrimitive(value)
        else -> error("Unsupported field value")
    }

    // ---- transactions ----

    /**
     * Adds ([uuid] null) or edits an expense, income or transfer, like the phone's Add screen: the amount is above
     * zero, a transfer needs two different accounts, anything else needs a category (a debt payment needs none and
     * keeps the debt). Editing keeps the creation time, the debt and the recurring rule of the record.
     */
    suspend fun saveTransaction(uuid: String?, input: TransactionInput): EditResult {
        var problem: EditProblem? = null
        var savedUuid: String? = uuid
        val changed = edit { book, at ->
            val old = uuid?.let { book.live(SyncSchema.TRANSACTIONS, it) }
            if (uuid != null && old == null) { problem = EditProblem.NOT_FOUND; return@edit }
            if (old != null && old.fields.str("type") == TransactionType.ADJUSTMENT.name) {
                problem = EditProblem.ADJUSTMENT_NOT_EDITABLE
                return@edit
            }
            val isTransfer = input.type == TransactionType.TRANSFER
            if (input.type != TransactionType.EXPENSE && input.type != TransactionType.INCOME && !isTransfer) {
                problem = EditProblem.INVALID
                return@edit
            }
            if (input.amountCents !in 1..AmountInput.MAX_CENTS || book.live(SyncSchema.ACCOUNTS, input.accountUuid) == null) {
                problem = EditProblem.INVALID
                return@edit
            }
            val debtUuid = old?.fields?.strOrNull("debtUuid")
            val categoryUuid: String?
            val toUuid: String?
            if (isTransfer) {
                toUuid = input.toAccountUuid
                categoryUuid = null
                if (toUuid == null || toUuid == input.accountUuid || book.live(SyncSchema.ACCOUNTS, toUuid) == null) {
                    problem = EditProblem.INVALID
                    return@edit
                }
            } else {
                toUuid = null
                categoryUuid = if (debtUuid != null) null else input.categoryUuid
                if (debtUuid == null) {
                    val category = book.live(SyncSchema.CATEGORIES, categoryUuid)
                    val wanted = if (input.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                    if (category == null || category.fields.strOrNull("kind") != wanted.name) {
                        problem = EditProblem.NEEDS_CATEGORY
                        return@edit
                    }
                }
            }
            val id = old?.uuid ?: newUuid()
            savedUuid = id
            book.save(
                SyncSchema.TRANSACTIONS, id, old, at, false,
                syncFields {
                    put("type", input.type.name); put("amountCents", input.amountCents); put("date", input.date.toString())
                    put("accountUuid", input.accountUuid); put("toAccountUuid", toUuid); put("categoryUuid", categoryUuid)
                    put("note", input.note.trim().take(MAX_NOTE)); put("debtUuid", debtUuid)
                    put("recurringUuid", old?.fields?.strOrNull("recurringUuid"))
                    put("createdAt", old?.fields?.longOrNull("createdAt") ?: at)
                },
            )
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, savedUuid)
    }

    /** Soft delete of a transaction of any type (balance adjustments too). Deleting a deleted one does nothing. */
    suspend fun deleteTransaction(uuid: String): EditResult {
        var found = true
        val changed = edit { book, at ->
            val tx = book.get(SyncSchema.TRANSACTIONS, uuid)
            if (tx == null) found = false else book.tombstone(tx, at)
        }
        return if (!found) EditResult.Rejected(EditProblem.NOT_FOUND) else EditResult.Done(changed, uuid)
    }

    // ---- debts ----

    private fun validDebt(input: DebtEdit): Boolean {
        val total = input.totalInstallments
        val paid = input.installmentsPaidBefore
        return input.name.isNotBlank() && input.startingBalanceCents >= 0 &&
            (input.originalAmountCents ?: 0L) >= 0 && input.tanBasisPoints in 0..Apr.MAX_BASIS_POINTS &&
            (input.taegBasisPoints ?: 0) in 0..Apr.MAX_BASIS_POINTS && input.minPaymentCents >= 0 &&
            (total == null || total in 1..MAX_INSTALMENTS) && (paid == null || (paid >= 0 && total != null && paid <= total))
    }

    /** Adds ([uuid] null) or edits a debt. A type without instalments forgets the instalment numbers, like the phone. */
    suspend fun saveDebt(uuid: String?, input: DebtEdit): EditResult {
        if (!validDebt(input)) return EditResult.Rejected(EditProblem.INVALID)
        var problem: EditProblem? = null
        var savedUuid: String? = uuid
        val changed = edit { book, at ->
            val old = uuid?.let { book.live(SyncSchema.DEBTS, it) }
            if (uuid != null && old == null) { problem = EditProblem.NOT_FOUND; return@edit }
            val tracked = input.type.hasInstalments && input.totalInstallments != null
            val id = old?.uuid ?: newUuid()
            savedUuid = id
            val sortOrder = old?.fields?.intOrNull("sortOrder")
                ?: ((book.allRows(SyncSchema.DEBTS).maxOfOrNull { it.fields.intOrNull("sortOrder") ?: 0 } ?: 0) + 1)
            book.save(
                SyncSchema.DEBTS, id, old, at, false,
                syncFields {
                    put("name", input.name.trim().take(MAX_DEBT_NAME)); put("startingBalanceCents", input.startingBalanceCents)
                    put("originalAmountCents", input.originalAmountCents); put("aprBasisPoints", input.tanBasisPoints)
                    put("minPaymentCents", input.minPaymentCents); put("dueDay", input.dueDay.coerceIn(1, 28))
                    put("archived", old?.fields?.boolOrFalse("archived") ?: false); put("sortOrder", sortOrder)
                    put("createdAt", old?.fields?.longOrNull("createdAt") ?: at); put("taegBasisPoints", input.taegBasisPoints)
                    put("type", input.type.name); put("totalInstallments", if (tracked) input.totalInstallments else null)
                    put("installmentsPaidBefore", if (tracked) (input.installmentsPaidBefore ?: 0) else null)
                },
            )
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, savedUuid)
    }

    /**
     * Archives or unarchives a debt. Its recurring payment rule goes inactive with it; unarchived, the rule becomes
     * active again and the months that passed meanwhile count as done (they do not come back as overdue).
     */
    suspend fun setDebtArchived(uuid: String, archived: Boolean, today: LocalDate): EditResult {
        var found = true
        val changed = edit { book, at ->
            val debt = book.live(SyncSchema.DEBTS, uuid)
            if (debt == null) { found = false; return@edit }
            book.patch(debt, at, mapOf("archived" to archived))
            val rule = debtRule(book, uuid) ?: return@edit
            if (!archived) {
                val schedule = scheduleOf(rule.fields)
                val done = maxOf(rule.fields.int("occurrencesDone"), RecurrenceCalculator.countBefore(schedule, today.withDayOfMonth(1)))
                book.patch(
                    rule, at,
                    mapOf(
                        "occurrencesDone" to done,
                        "nextDueDate" to RecurrenceCalculator.nextDueDate(schedule, done).toString(),
                        "active" to !RecurrenceCalculator.isFinished(schedule, done),
                    ),
                )
            } else {
                book.patch(rule, at, mapOf("active" to false))
            }
        }
        return if (!found) EditResult.Rejected(EditProblem.NOT_FOUND) else EditResult.Done(changed, uuid)
    }

    /**
     * Soft deletes a debt only when no live transaction points to it (archive it instead): its entries and its
     * recurring payment rule go with it, which is what the phone's cascade does.
     */
    suspend fun deleteDebt(uuid: String): EditResult {
        var problem: EditProblem? = null
        val changed = edit { book, at ->
            val debt = book.live(SyncSchema.DEBTS, uuid)
            if (debt == null) { problem = EditProblem.NOT_FOUND; return@edit }
            if (book.liveRows(SyncSchema.TRANSACTIONS).any { it.fields.strOrNull("debtUuid") == uuid }) {
                problem = EditProblem.DEBT_HAS_PAYMENTS
                return@edit
            }
            for (entry in book.liveRows(SyncSchema.DEBT_ENTRIES)) if (entry.fields.strOrNull("debtUuid") == uuid) book.tombstone(entry, at)
            for (rule in book.liveRows(SyncSchema.RECURRING_RULES)) if (rule.fields.strOrNull("debtUuid") == uuid) book.tombstone(rule, at)
            book.tombstone(debt, at)
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, uuid)
    }

    /** "Add interest or fee" (a positive entry that raises the debt) and the other entry types, stored as given. */
    suspend fun addDebtEntry(debtUuid: String, type: DebtEntryType, amountCents: Long, date: LocalDate, note: String): EditResult {
        if (amountCents == 0L || (type != DebtEntryType.ADJUSTMENT && amountCents < 0)) return EditResult.Rejected(EditProblem.INVALID)
        var problem: EditProblem? = null
        var id: String? = null
        val changed = edit { book, at ->
            if (book.live(SyncSchema.DEBTS, debtUuid) == null) { problem = EditProblem.NOT_FOUND; return@edit }
            id = newUuid()
            book.save(
                SyncSchema.DEBT_ENTRIES, id!!, null, at, false,
                syncFields {
                    put("debtUuid", debtUuid); put("type", type.name); put("amountCents", amountCents)
                    put("date", date.toString()); put("note", note.trim().take(MAX_NOTE)); put("createdAt", at)
                },
            )
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, id)
    }

    suspend fun deleteDebtEntry(uuid: String): EditResult {
        var found = true
        val changed = edit { book, at ->
            val entry = book.get(SyncSchema.DEBT_ENTRIES, uuid)
            if (entry == null) found = false else book.tombstone(entry, at)
        }
        return if (!found) EditResult.Rejected(EditProblem.NOT_FOUND) else EditResult.Done(changed, uuid)
    }

    /** A debt payment is an EXPENSE transaction from the account with the debt set and no category. */
    suspend fun logDebtPayment(debtUuid: String, accountUuid: String, amountCents: Long, date: LocalDate, note: String): EditResult {
        if (amountCents !in 1..AmountInput.MAX_CENTS) return EditResult.Rejected(EditProblem.INVALID)
        var problem: EditProblem? = null
        var id: String? = null
        val changed = edit { book, at ->
            if (book.live(SyncSchema.DEBTS, debtUuid) == null) { problem = EditProblem.NOT_FOUND; return@edit }
            if (book.live(SyncSchema.ACCOUNTS, accountUuid) == null) { problem = EditProblem.NEEDS_ACCOUNT; return@edit }
            id = newUuid()
            book.save(
                SyncSchema.TRANSACTIONS, id!!, null, at, false,
                syncFields {
                    put("type", TransactionType.EXPENSE.name); put("amountCents", amountCents); put("date", date.toString())
                    put("accountUuid", accountUuid); put("toAccountUuid", null as String?); put("categoryUuid", null as String?)
                    put("note", note.trim().take(MAX_NOTE)); put("debtUuid", debtUuid); put("recurringUuid", null as String?)
                    put("createdAt", at)
                },
            )
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, id)
    }

    // ---- the recurring payment rule a debt owns ----

    private fun debtRule(book: Book, debtUuid: String): SyncRecord? =
        book.liveRows(SyncSchema.RECURRING_RULES).firstOrNull { it.fields.strOrNull("debtUuid") == debtUuid }

    /**
     * Makes the debt's payment rule match the debt (the "Remind me and track this payment" switch): with [enabled]
     * and a minimum payment above zero it creates the DEBT_PAYMENT rule or updates amount, day and name of the
     * existing one, otherwise it soft deletes the rule. A new rule starts on the due day of this month when that
     * is still ahead and the instalment was not paid yet, otherwise next month.
     */
    suspend fun syncDebtRule(debtUuid: String, enabled: Boolean, accountUuid: String, today: LocalDate): EditResult {
        var problem: EditProblem? = null
        val changed = edit { book, at ->
            val debt = book.live(SyncSchema.DEBTS, debtUuid)
            if (debt == null) { problem = EditProblem.NOT_FOUND; return@edit }
            val rule = debtRule(book, debtUuid)
            val minPayment = debt.fields.long("minPaymentCents")
            if (!enabled || minPayment <= 0L) {
                if (rule != null) book.tombstone(rule, at)
                return@edit
            }
            val dueDay = debt.fields.int("dueDay")
            if (rule == null) {
                if (book.live(SyncSchema.ACCOUNTS, accountUuid) == null) { problem = EditProblem.NEEDS_ACCOUNT; return@edit }
                val thisMonth = YearMonth.from(today).atDay(dueDay.coerceIn(1, 28))
                val firstOfMonth = today.withDayOfMonth(1).toEpochDay()
                val paidThisMonth = book.liveRows(SyncSchema.TRANSACTIONS).any { tx ->
                    tx.fields.strOrNull("debtUuid") == debtUuid && tx.fields.str("type") == TransactionType.EXPENSE.name &&
                        LocalDate.parse(tx.fields.str("date")).toEpochDay() >= firstOfMonth &&
                        tx.fields.long("amountCents") * 10 >= minPayment * 9
                }
                val start = if (thisMonth < today || paidThisMonth) thisMonth.plusMonths(1) else thisMonth
                val schedule = RecurrenceSchedule(start, 1, RecurrenceUnit.MONTH, dueDay)
                book.save(
                    SyncSchema.RECURRING_RULES, newUuid(), null, at, false,
                    syncFields {
                        put("name", debt.fields.str("name")); put("kind", RecurringKind.DEBT_PAYMENT.name)
                        put("transactionType", TransactionType.EXPENSE.name); put("amountCents", minPayment)
                        put("accountUuid", accountUuid); put("categoryUuid", null as String?); put("debtUuid", debtUuid)
                        put("note", ""); put("startDate", start.toString()); put("intervalCount", 1)
                        put("intervalUnit", RecurrenceUnit.MONTH.name); put("dayOfMonth", dueDay)
                        put("endDate", null as String?); put("maxOccurrences", null as Int?); put("occurrencesDone", 0)
                        put("nextDueDate", RecurrenceCalculator.nextDueDate(schedule, 0).toString())
                        put("remindDayBefore", false); put("active", !debt.fields.boolOrFalse("archived")); put("createdAt", at)
                    },
                )
            } else {
                val schedule = scheduleOf(rule.fields).copy(dayOfMonth = dueDay)
                book.patch(
                    rule, at,
                    mapOf(
                        "name" to debt.fields.str("name"), "amountCents" to minPayment, "dayOfMonth" to dueDay,
                        "nextDueDate" to RecurrenceCalculator.nextDueDate(schedule, rule.fields.int("occurrencesDone")).toString(),
                    ),
                )
            }
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, debtUuid)
    }

    // ---- budgets ----

    /**
     * Applies [limits] (category uuid, null = the overall budget, to a limit in cents; 0 = no budget) from the
     * period [periodKey] ("yyyy-MM") on. Earlier periods keep their limits and a value equal to the limit already in
     * force is not written. There is one row per category and period: an existing one (even a deleted one) is reused.
     */
    suspend fun saveBudgetLimitsFrom(periodKey: String, limits: Map<String?, Long>): EditResult {
        if (!Regex("""\d{4}-\d{2}""").matches(periodKey)) return EditResult.Rejected(EditProblem.INVALID)
        var problem: EditProblem? = null
        val changed = edit { book, at ->
            val ids = HashMap<String, Long>()
            fun idOf(uuid: String?): Long? = uuid?.let { ids.getOrPut(it) { ids.size + 1L } }
            val facts = book.liveRows(SyncSchema.BUDGETS).map {
                BudgetFact(idOf(it.fields.strOrNull("categoryUuid")), it.fields.long("limitCents"), it.fields.str("startPeriod"))
            }
            val inForce = BudgetCalculator.effectiveLimits(facts, periodKey)
            for ((categoryUuid, rawLimit) in limits) {
                if (categoryUuid != null && book.live(SyncSchema.CATEGORIES, categoryUuid) == null) { problem = EditProblem.NOT_FOUND; return@edit }
                val limit = rawLimit.coerceAtLeast(0L)
                if (limit == (inForce[idOf(categoryUuid)] ?: 0L)) continue
                val existing = book.allRows(SyncSchema.BUDGETS)
                    .filter { it.fields.strOrNull("categoryUuid") == categoryUuid && it.fields.str("startPeriod") == periodKey }
                    .let { rows -> rows.firstOrNull { !it.deleted } ?: rows.firstOrNull() }
                if (existing != null) {
                    book.save(
                        SyncSchema.BUDGETS, existing.uuid, existing, at, false,
                        syncFields {
                            put("categoryUuid", categoryUuid); put("limitCents", limit); put("startPeriod", periodKey)
                            put("createdAt", existing.fields.longOrNull("createdAt") ?: at)
                        },
                    )
                } else {
                    book.save(
                        SyncSchema.BUDGETS, newUuid(), null, at, false,
                        syncFields {
                            put("categoryUuid", categoryUuid); put("limitCents", limit); put("startPeriod", periodKey)
                            put("createdAt", at)
                        },
                    )
                }
            }
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed)
    }

    // ---- recurring rules ----

    private fun scheduleOf(f: JsonObject) = RecurrenceSchedule(
        startDate = LocalDate.parse(f.str("startDate")),
        intervalCount = f.int("intervalCount"),
        unit = RecurrenceUnit.valueOf(f.str("intervalUnit")),
        dayOfMonth = f.intOrNull("dayOfMonth"),
        endDate = f.strOrNull("endDate")?.let(LocalDate::parse),
        maxOccurrences = f.intOrNull("maxOccurrences"),
    )

    /**
     * Creates ([uuid] null) or updates a rule. History is never backfilled: when a rule is created, or its start
     * date, interval or unit change, the series restarts and the occurrences before the first day of the current
     * month count as done. Changing only the day, the end or the amount keeps the occurrences already done. A rule
     * that belongs to a debt only takes the account, the reminder and the note (the debt owns amount, day and name).
     */
    suspend fun saveRule(uuid: String?, input: RuleEdit, today: LocalDate): EditResult {
        var problem: EditProblem? = null
        var savedUuid: String? = uuid
        val changed = edit { book, at ->
            val existing = uuid?.let { book.live(SyncSchema.RECURRING_RULES, it) }
            if (uuid != null && existing == null) { problem = EditProblem.NOT_FOUND; return@edit }
            if (book.live(SyncSchema.ACCOUNTS, input.accountUuid) == null) { problem = EditProblem.NEEDS_ACCOUNT; return@edit }
            if (existing != null && existing.fields.strOrNull("debtUuid") != null) {
                book.patch(existing, at, mapOf("accountUuid" to input.accountUuid, "remindDayBefore" to input.remindDayBefore, "note" to input.note.trim().take(MAX_NOTE)))
                return@edit
            }
            val every = input.intervalCount
            val validEnd = input.endDate == null || input.endDate >= input.startDate
            if (input.name.isBlank() || input.amountCents !in 1..AmountInput.MAX_CENTS || every !in 1..MAX_INTERVAL ||
                (input.maxOccurrences != null && input.maxOccurrences !in 1..MAX_TIMES) || !validEnd ||
                input.kind == RecurringKind.DEBT_PAYMENT
            ) {
                problem = EditProblem.INVALID
                return@edit
            }
            val categoryUuid = input.categoryUuid?.takeIf { book.live(SyncSchema.CATEGORIES, it) != null }
            val isWeekly = input.unit == RecurrenceUnit.WEEK
            val day = if (isWeekly) null else (input.dayOfMonth ?: input.startDate.dayOfMonth).coerceIn(1, 31)
            val old = existing?.fields
            val sameSeries = old != null && LocalDate.parse(old.str("startDate")) == input.startDate &&
                old.int("intervalCount") == every && old.str("intervalUnit") == input.unit.name
            val schedule: RecurrenceSchedule
            val done: Int
            if (old != null && sameSeries) {
                schedule = RecurrenceSchedule(input.startDate, every, input.unit, day, input.endDate, input.maxOccurrences)
                done = old.int("occurrencesDone")
            } else {
                schedule = RecurrenceCalculator.normalized(
                    RecurrenceSchedule(input.startDate, every, input.unit, day, input.endDate, input.maxOccurrences),
                )
                done = RecurrenceCalculator.countBefore(schedule, today.withDayOfMonth(1))
            }
            val id = existing?.uuid ?: newUuid()
            savedUuid = id
            book.save(
                SyncSchema.RECURRING_RULES, id, existing, at, false,
                syncFields {
                    put("name", input.name.trim().take(MAX_DEBT_NAME)); put("kind", input.kind.name)
                    put("transactionType", (if (input.kind == RecurringKind.INCOME) TransactionType.INCOME else TransactionType.EXPENSE).name)
                    put("amountCents", input.amountCents); put("accountUuid", input.accountUuid)
                    put("categoryUuid", categoryUuid); put("debtUuid", null as String?)
                    put("note", input.note.trim().take(MAX_NOTE)); put("startDate", schedule.startDate.toString())
                    put("intervalCount", every); put("intervalUnit", input.unit.name); put("dayOfMonth", day)
                    put("endDate", input.endDate?.toString()); put("maxOccurrences", input.maxOccurrences)
                    put("occurrencesDone", done); put("nextDueDate", RecurrenceCalculator.nextDueDate(schedule, done).toString())
                    put("remindDayBefore", input.remindDayBefore)
                    put("active", !RecurrenceCalculator.isFinished(schedule, done))
                    put("createdAt", old?.longOrNull("createdAt") ?: at)
                },
            )
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, savedUuid)
    }

    /** Soft deletes the rule. The transactions it created stay as they are. */
    suspend fun deleteRule(uuid: String): EditResult {
        var found = true
        val changed = edit { book, at ->
            val rule = book.get(SyncSchema.RECURRING_RULES, uuid)
            if (rule == null) found = false else book.tombstone(rule, at)
        }
        return if (!found) EditResult.Rejected(EditProblem.NOT_FOUND) else EditResult.Done(changed, uuid)
    }

    private fun Book.advance(rule: SyncRecord, at: Long) {
        val schedule = scheduleOf(rule.fields)
        val done = rule.fields.int("occurrencesDone") + 1
        patch(
            rule, at,
            mapOf(
                "occurrencesDone" to done,
                "nextDueDate" to RecurrenceCalculator.nextDueDate(schedule, done).toString(),
                "active" to !RecurrenceCalculator.isFinished(schedule, done),
            ),
        )
    }

    /**
     * Confirms the next pending occurrence: creates the transaction (with the rule, and the debt for a debt
     * payment, which has no category) on [date] for [amountCents] from [accountUuid], then moves the rule on.
     */
    suspend fun confirmOccurrence(ruleUuid: String, amountCents: Long, accountUuid: String, date: LocalDate): EditResult {
        var problem: EditProblem? = null
        var id: String? = null
        val changed = edit { book, at ->
            val rule = book.live(SyncSchema.RECURRING_RULES, ruleUuid)
            if (rule == null) { problem = EditProblem.NOT_FOUND; return@edit }
            val f = rule.fields
            if (!f.boolOrFalse("active") || amountCents !in 1..AmountInput.MAX_CENTS ||
                RecurrenceCalculator.isFinished(scheduleOf(f), f.int("occurrencesDone"))
            ) {
                problem = EditProblem.NOT_PENDING
                return@edit
            }
            if (book.live(SyncSchema.ACCOUNTS, accountUuid) == null) { problem = EditProblem.NEEDS_ACCOUNT; return@edit }
            val debtUuid = f.strOrNull("debtUuid")
            val categoryUuid = if (debtUuid != null) null else f.strOrNull("categoryUuid")?.takeIf { book.live(SyncSchema.CATEGORIES, it) != null }
            val note = f.str("note").ifBlank { if (debtUuid == null) f.str("name") else "" }
            id = newUuid()
            book.save(
                SyncSchema.TRANSACTIONS, id!!, null, at, false,
                syncFields {
                    put("type", f.str("transactionType")); put("amountCents", amountCents); put("date", date.toString())
                    put("accountUuid", accountUuid); put("toAccountUuid", null as String?); put("categoryUuid", categoryUuid)
                    put("note", note); put("debtUuid", debtUuid); put("recurringUuid", rule.uuid); put("createdAt", at)
                },
            )
            book.advance(rule, at)
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, id)
    }

    /** Skips the next pending occurrence: the rule moves on and no transaction is created. */
    suspend fun skipOccurrence(ruleUuid: String): EditResult {
        var problem: EditProblem? = null
        val changed = edit { book, at ->
            val rule = book.live(SyncSchema.RECURRING_RULES, ruleUuid)
            if (rule == null) { problem = EditProblem.NOT_FOUND; return@edit }
            val f = rule.fields
            if (!f.boolOrFalse("active") || RecurrenceCalculator.isFinished(scheduleOf(f), f.int("occurrencesDone"))) {
                problem = EditProblem.NOT_PENDING
                return@edit
            }
            book.advance(rule, at)
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, ruleUuid)
    }

    // ---- the import inbox ----

    /**
     * What the "Add" button of an inbox item does: creates the transaction the suggestion describes (expense, income
     * or a transfer in the right direction), marks the item ADDED and links it, and learns the merchant's category.
     * Needs an account, and for an expense or income a category: otherwise nothing changes and the problem says what
     * is missing.
     */
    suspend fun confirmImportItem(uuid: String, accountUuid: String? = null, categoryUuid: String? = null): EditResult {
        var problem: EditProblem? = null
        var txUuid: String? = null
        val changed = edit { book, at ->
            val item = book.live(SyncSchema.IMPORT_ITEMS, uuid)
            if (item == null || item.fields.str("status") != PENDING) { problem = EditProblem.NOT_PENDING; return@edit }
            val f = item.fields
            val account = (accountUuid ?: f.strOrNull("accountUuid"))?.takeIf { book.live(SyncSchema.ACCOUNTS, it) != null }
            if (account == null) { problem = EditProblem.NEEDS_ACCOUNT; return@edit }
            val transfer = f.strOrNull("transferAccountUuid")?.takeIf { book.live(SyncSchema.ACCOUNTS, it) != null }
            val suggestion = f.str("suggestion")
            val amount = f.long("amountCents")
            val merchant = f.str("merchant").take(MAX_NOTE)
            val type: TransactionType
            val from: String
            var to: String? = null
            var category: String? = null
            when {
                suggestion == TRANSFER_OUT && transfer != null && transfer != account -> { type = TransactionType.TRANSFER; from = account; to = transfer }
                suggestion == TRANSFER_IN && transfer != null && transfer != account -> { type = TransactionType.TRANSFER; from = transfer; to = account }
                else -> {
                    category = (categoryUuid ?: f.strOrNull("suggestedCategoryUuid"))?.takeIf { book.live(SyncSchema.CATEGORIES, it) != null }
                    if (category == null) { problem = EditProblem.NEEDS_CATEGORY; return@edit }
                    type = if (f.str("direction") == "OUT") TransactionType.EXPENSE else TransactionType.INCOME
                    from = account
                }
            }
            txUuid = newUuid()
            book.save(
                SyncSchema.TRANSACTIONS, txUuid!!, null, at, false,
                syncFields {
                    put("type", type.name); put("amountCents", amount); put("date", f.str("date"))
                    put("accountUuid", from); put("toAccountUuid", to); put("categoryUuid", category)
                    put("note", merchant); put("debtUuid", null as String?); put("recurringUuid", null as String?)
                    put("createdAt", at)
                },
            )
            book.patch(item, at, mapOf("status" to ADDED, "transactionUuid" to txUuid, "accountUuid" to account))
            if (category != null) learnMerchant(book, f.str("merchant"), category, at)
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, txUuid)
    }

    /** Marks a handled-by-hand item as dismissed (an item that was added stays added). */
    suspend fun dismissImportItem(uuid: String): EditResult {
        var found = true
        val changed = edit { book, at ->
            val item = book.live(SyncSchema.IMPORT_ITEMS, uuid)
            if (item == null) { found = false; return@edit }
            if (item.fields.str("status") != ADDED) book.patch(item, at, mapOf("status" to DISMISSED))
        }
        return if (!found) EditResult.Rejected(EditProblem.NOT_FOUND) else EditResult.Done(changed, uuid)
    }

    /** Brings back an item that was marked "Already in Pik" (it is not checked for duplicates again). */
    suspend fun restoreImportItem(uuid: String): EditResult {
        var problem: EditProblem? = null
        val changed = edit { book, at ->
            val item = book.live(SyncSchema.IMPORT_ITEMS, uuid)
            if (item == null || item.fields.str("status") != DUPLICATE) { problem = EditProblem.NOT_PENDING; return@edit }
            book.patch(item, at, mapOf("status" to PENDING, "restored" to true))
        }
        return if (problem != null) EditResult.Rejected(problem!!) else EditResult.Done(changed, uuid)
    }

    /** Learns (or updates, or revives a deleted) rule for the merchant. An existing rule keeps its uuid. */
    private fun learnMerchant(book: Book, merchant: String, categoryUuid: String, at: Long) {
        val key = MerchantKeys.normalise(merchant)
        if (key.isEmpty()) return
        val existing = book.allRows(SyncSchema.MERCHANT_RULES).firstOrNull { it.fields.strOrNull("merchantKey") == key }
        book.save(
            SyncSchema.MERCHANT_RULES, existing?.uuid ?: newUuid(), existing, at, false,
            syncFields { put("merchantKey", key); put("categoryUuid", categoryUuid) },
        )
    }

    private fun JsonObject.boolOrFalse(key: String): Boolean = try {
        bool(key)
    } catch (e: SyncFormatException) {
        false
    }

    companion object {
        const val MAX_NOTE = 120
        const val MAX_DEBT_NAME = 40
        const val MAX_INSTALMENTS = 1200
        const val MAX_INTERVAL = 120
        const val MAX_TIMES = 1200
        private const val PENDING = "PENDING"
        private const val ADDED = "ADDED"
        private const val DISMISSED = "DISMISSED"
        private const val DUPLICATE = "DUPLICATE"
        private const val TRANSFER_OUT = "TRANSFER_OUT"
        private const val TRANSFER_IN = "TRANSFER_IN"
    }
}

/**
 * The phone's merchant key (domain.importing.MerchantKey): upper case, without a "PAYPAL *" prefix, digits and
 * punctuation, single spaces. Must give the same result as the phone's function, or the learned rules never match.
 */
object MerchantKeys {
    private val WALLET_PREFIX = Regex("""^(?:PAYPAL|PP)\s*\*\s*""")
    private val NOT_LETTERS = Regex("""[^\p{L}]+""")

    fun normalise(merchant: String): String {
        val upper = merchant.uppercase().trim()
        return NOT_LETTERS.replace(WALLET_PREFIX.replace(upper, ""), " ").trim()
    }
}
