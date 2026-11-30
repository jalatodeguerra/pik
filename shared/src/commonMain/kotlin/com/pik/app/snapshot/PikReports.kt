package com.pik.app.snapshot

import com.pik.app.domain.ActivityFilter
import com.pik.app.domain.BalanceCalculator
import com.pik.app.domain.BudgetCalculator
import com.pik.app.domain.BudgetFact
import com.pik.app.domain.BudgetOverview
import com.pik.app.domain.CategoryFilter
import com.pik.app.domain.DebtCalculator
import com.pik.app.domain.DebtFigures
import com.pik.app.domain.DebtPaymentsDue
import com.pik.app.domain.DebtProgress
import com.pik.app.domain.DueOccurrence
import com.pik.app.domain.InstallmentStatus
import com.pik.app.domain.Installments
import com.pik.app.domain.InsightTx
import com.pik.app.domain.InsightsCalculator
import com.pik.app.domain.InsightsSummary
import com.pik.app.domain.OrderComparison
import com.pik.app.domain.PayoffOrder
import com.pik.app.domain.PayoffResult
import com.pik.app.domain.PayoffSimulator
import com.pik.app.domain.Period
import com.pik.app.domain.RecurringPlanner
import com.pik.app.domain.SafeToSpend
import com.pik.app.domain.SafeToSpendCalculator
import com.pik.app.domain.SimDebt
import com.pik.app.domain.TransactionType
import com.pik.app.domain.TxFacts
import com.pik.app.domain.TypeFilter
import com.pik.app.domain.WhatIfResult
import com.pik.app.domain.YearMonth
import com.pik.app.domain.minusMonths
import com.pik.app.domain.toEpochDay
import com.pik.app.domain.ofEpochDay
import kotlinx.datetime.LocalDate

/**
 * The few settings of the phone app that change the numbers but are not synced (preferences stay on the device).
 * The web app lets the user enter them, so its figures can match the phone.
 */
data class PikSettings(
    val monthStartDay: Int = 1,
    val expectedIncomeCents: Long? = null,
    val extraPerMonthCents: Long = 0,
    val payoffOrder: PayoffOrder = PayoffOrder.HIGHEST_INTEREST,
)

data class AccountBalance(val account: SnapAccount, val balanceCents: Long)

data class HomeReport(
    val period: Period,
    val today: LocalDate,
    val totalCents: Long,
    val accounts: List<AccountBalance>,
    val monthInCents: Long,
    val monthOutCents: Long,
    val safeToSpend: SafeToSpend,
    val recent: List<SnapTransaction>,
    val hasTransactions: Boolean,
    val owedCents: Long,
    val debtCount: Int,
    val due: List<DueOccurrence>,
    val spendingLine: List<Long>,
)

data class DayGroup(val date: LocalDate, val rows: List<SnapTransaction>)

data class ActivityFilters(
    val query: String = "",
    val type: TypeFilter = TypeFilter.ALL,
    val accountId: Long? = null,
    val category: CategoryFilter = CategoryFilter.All,
)

data class ActivityReport(
    val month: YearMonth,
    val groups: List<DayGroup>,
    val canGoNext: Boolean,
    val filtering: Boolean,
    /** Categories found in the month's transactions (after no filter), for the category chips. */
    val categories: List<SnapCategory>,
    val hasDebtPayments: Boolean,
    val hasUncategorised: Boolean,
)

data class PlanReport(
    val period: Period,
    val isCurrent: Boolean,
    val incomeCents: Long,
    val spentCents: Long,
    /** Only for the current period. */
    val safeToSpend: SafeToSpend?,
    val budgets: BudgetOverview,
)

/** A debt with its calculated figures, like the phone's DebtItem. */
data class DebtLine(
    val debt: SnapDebt,
    val figures: DebtFigures,
    val rataCount: Int,
    val lastRataEpochDay: Long?,
) {
    val remainingCents: Long get() = DebtCalculator.remaining(figures)
    val progress: DebtProgress get() = DebtCalculator.progress(figures)

    fun installments(now: YearMonth): InstallmentStatus? {
        val paidThisMonth = lastRataEpochDay?.let { YearMonth.from(LocalDate.ofEpochDay(it)) == now } == true
        return Installments.status(debt.totalInstallments, debt.installmentsPaidBefore, rataCount, paidThisMonth, now)
    }
}

/** A debt in the list. [orderNumber] is its place in the payoff order (null once it is paid off). */
data class DebtRow(val line: DebtLine, val orderNumber: Int?)

data class DebtsReport(
    val rows: List<DebtRow>,
    val archived: List<DebtLine>,
    val overall: DebtProgress,
    val totalRemainingCents: Long,
    val plan: PayoffResult,
    val comparison: OrderComparison,
    val whatIfExtraCents: Long,
    val whatIf: WhatIfResult,
    val sliderMaxCents: Long,
) {
    val hasDebts: Boolean get() = rows.isNotEmpty() || archived.isNotEmpty()
    val hasOpenDebts: Boolean get() = rows.any { it.line.remainingCents > 0 }
}

data class InsightsReport(
    val summary: InsightsSummary,
    val canGoPrevious: Boolean,
    val canGoNext: Boolean,
)

/** The screens' numbers, calculated with the same domain code as the phone. Pure: no clock, no storage. */
object PikReports {
    const val RECENT_COUNT = 5
    const val SLIDER_STEP_CENTS = 500L
    const val SLIDER_BASE_MAX_CENTS = 50_000L

    private fun SnapTransaction.facts() = TxFacts(type, amountCents, accountId, toAccountId, categoryId, debtId)

    private fun SnapTransaction.insight() = InsightTx(date, type, amountCents, categoryId, debtId)

    /** Newest first. */
    private val newestFirst: Comparator<SnapTransaction> =
        compareByDescending<SnapTransaction> { it.date }.thenByDescending { it.createdAt }.thenByDescending { it.id }

    fun balances(s: PikSnapshot): Map<Long, Long> =
        s.accounts.associate { a ->
            a.id to BalanceCalculator.balance(
                a.id, a.startingBalanceCents,
                s.transactions.filter { it.accountId == a.id || it.toAccountId == a.id }.map { it.facts() },
            )
        }

    fun debtLines(s: PikSnapshot): List<DebtLine> {
        val entries = s.debtEntries.groupBy { it.debtId }
        val payments = s.transactions.filter { it.type == TransactionType.EXPENSE && it.debtId != null }.groupBy { it.debtId!! }
        return s.debts.map { debt ->
            val paid = payments[debt.id].orEmpty()
            val ratas = if (debt.minPaymentCents > 0) paid.filter { Installments.isRata(it.amountCents, debt.minPaymentCents) } else emptyList()
            DebtLine(
                debt = debt,
                figures = DebtFigures(
                    startingBalanceCents = debt.startingBalanceCents,
                    originalAmountCents = debt.originalAmountCents,
                    entriesSumCents = entries[debt.id].orEmpty().sumOf { it.amountCents },
                    paymentsSumCents = paid.sumOf { it.amountCents },
                ),
                rataCount = ratas.size,
                lastRataEpochDay = ratas.maxOfOrNull { it.date.toEpochDay() },
            )
        }
    }

    private fun inPeriod(s: PikSnapshot, period: Period): List<SnapTransaction> =
        s.transactions.filter { it.date in period }.sortedWith(newestFirst)

    private fun debtInputs(lines: List<DebtLine>): List<DebtPaymentsDue.Input> =
        lines.filter { !it.debt.archived }.map { DebtPaymentsDue.Input(it.debt.id, it.remainingCents, it.debt.minPaymentCents) }

    private fun safeToSpend(
        s: PikSnapshot, settings: PikSettings, today: LocalDate, period: Period, rows: List<SnapTransaction>, lines: List<DebtLine>,
    ): SafeToSpend {
        val facts = rows.map { it.facts() }
        val totals = BalanceCalculator.monthTotals(facts)
        val stillDue = RecurringPlanner.stillDue(s.rules.map { it.facts }, today, period.endInclusive)
        return SafeToSpendCalculator.compute(
            expectedIncomeCents = settings.expectedIncomeCents,
            incomeReceivedCents = totals.incomeCents,
            spentCents = totals.expenseCents,
            daysLeft = period.daysLeft(today),
            debtPaymentsDueCents = DebtPaymentsDue.compute(debtInputs(lines), facts, settings.extraPerMonthCents),
            billsStillDueCents = stillDue.billsCents,
            incomeStillDueCents = stillDue.incomeCents,
        )
    }

    fun home(s: PikSnapshot, settings: PikSettings, today: LocalDate): HomeReport {
        val period = Period.containing(today, settings.monthStartDay)
        val rows = inPeriod(s, period)
        val facts = rows.map { it.facts() }
        val totals = BalanceCalculator.monthTotals(facts)
        val balances = balances(s)
        val active = s.accounts.filter { !it.archived }.map { AccountBalance(it, balances[it.id] ?: it.startingBalanceCents) }
        val lines = debtLines(s)
        val open = debtInputs(lines)
        return HomeReport(
            period = period,
            today = today,
            totalCents = active.sumOf { it.balanceCents },
            accounts = active,
            monthInCents = totals.incomeCents,
            monthOutCents = totals.expenseCents,
            safeToSpend = safeToSpend(s, settings, today, period, rows, lines),
            recent = s.transactions.sortedWith(newestFirst).take(RECENT_COUNT),
            hasTransactions = s.transactions.isNotEmpty(),
            owedCents = open.sumOf { it.remainingCents },
            debtCount = open.count { it.remainingCents > 0 },
            due = RecurringPlanner.dueItems(s.rules.map { it.facts }, today),
            spendingLine = InsightsCalculator.cumulativeSpending(rows.map { it.insight() }, period, today),
        )
    }

    /** One calendar month of Activity (newest first), filtered. [today] only decides whether there is a later month. */
    fun activity(s: PikSnapshot, month: YearMonth, today: LocalDate, filters: ActivityFilters): ActivityReport {
        val inMonth = s.transactions.filter { YearMonth.from(it.date) == month }.sortedWith(newestFirst)
        val filtered = inMonth.filter { tx ->
            ActivityFilter.matchesType(filters.type, tx.type) &&
                ActivityFilter.matchesAccount(filters.accountId, tx.accountId, tx.toAccountId) &&
                ActivityFilter.matchesCategory(filters.category, tx.type, tx.categoryId, tx.debtId) &&
                ActivityFilter.matchesQuery(
                    filters.query, tx.note, tx.categoryId?.let { s.categoriesById[it]?.name },
                    s.accountsById[tx.accountId]?.name, tx.toAccountId?.let { s.accountsById[it]?.name },
                    tx.debtId?.let { s.debtsById[it]?.name },
                )
        }
        val categories = inMonth
            .filter { it.categoryId != null && it.type != TransactionType.TRANSFER && it.type != TransactionType.ADJUSTMENT }
            .distinctBy { it.categoryId }
            .mapNotNull { s.categoriesById[it.categoryId] }
            .sortedBy { it.name.lowercase() }
        return ActivityReport(
            month = month,
            groups = filtered.groupBy { it.date }.map { (date, list) -> DayGroup(date, list) },
            canGoNext = month < YearMonth.from(today),
            filtering = filters.query.isNotBlank() || filters.type != TypeFilter.ALL || filters.accountId != null ||
                filters.category != CategoryFilter.All,
            categories = categories,
            hasDebtPayments = inMonth.any { it.type == TransactionType.EXPENSE && it.debtId != null },
            hasUncategorised = inMonth.any { it.type == TransactionType.EXPENSE && it.categoryId == null && it.debtId == null },
        )
    }

    /** [stepsBack] 0 is the current period, 1 the one before, and so on. */
    fun plan(s: PikSnapshot, settings: PikSettings, today: LocalDate, stepsBack: Int): PlanReport {
        var period = Period.containing(today, settings.monthStartDay)
        repeat(stepsBack.coerceAtLeast(0)) { period = period.previous() }
        val isCurrent = stepsBack <= 0
        val rows = inPeriod(s, period)
        val facts = rows.map { it.facts() }
        val totals = BalanceCalculator.monthTotals(facts)
        val limits = BudgetCalculator.effectiveLimits(
            s.budgets.map { BudgetFact(it.categoryId, it.limitCents, it.startPeriod) }, period.key,
        )
        return PlanReport(
            period = period,
            isCurrent = isCurrent,
            incomeCents = totals.incomeCents,
            spentCents = totals.expenseCents,
            safeToSpend = if (isCurrent) safeToSpend(s, settings, today, period, rows, debtLines(s)) else null,
            budgets = BudgetCalculator.overview(limits, BudgetCalculator.spendByCategory(facts)),
        )
    }

    /** [whatIfExtraCents] is the slider; null follows the saved extra of [settings]. */
    fun debts(s: PikSnapshot, settings: PikSettings, today: LocalDate, whatIfExtraCents: Long? = null): DebtsReport {
        val all = debtLines(s)
        val active = all.filter { !it.debt.archived }
        val archived = all.filter { it.debt.archived }
        val open = active.filter { it.remainingCents > 0 }
        val paidOff = active.filter { it.remainingCents == 0L }
        val sim = open.map {
            SimDebt(it.debt.id, it.remainingCents, it.debt.aprBasisPoints, it.debt.minPaymentCents, it.debt.taegBasisPoints)
        }
        val startMonth = YearMonth.from(today)
        val order = settings.payoffOrder
        val byId = open.associateBy { it.debt.id }
        val rows = PayoffSimulator.targetOrder(sim, order).mapIndexedNotNull { index, id ->
            byId[id]?.let { DebtRow(it, index + 1) }
        } + paidOff.map { DebtRow(it, null) }
        val saved = settings.extraPerMonthCents
        val extra = (whatIfExtraCents ?: saved).coerceAtLeast(0L)
        val step = SLIDER_STEP_CENTS
        val sliderMax = maxOf(SLIDER_BASE_MAX_CENTS, (maxOf(saved, extra) + step - 1) / step * step)
        return DebtsReport(
            rows = rows,
            archived = archived,
            overall = DebtCalculator.overall(active.map { it.progress }),
            totalRemainingCents = open.sumOf { it.remainingCents },
            plan = PayoffSimulator.simulate(sim, saved, order, startMonth),
            comparison = PayoffSimulator.compareOrders(sim, saved, startMonth),
            whatIfExtraCents = extra,
            whatIf = PayoffSimulator.whatIf(sim, extra, order, startMonth),
            sliderMaxCents = sliderMax,
        )
    }

    fun insights(s: PikSnapshot, settings: PikSettings, today: LocalDate, stepsBack: Int): InsightsReport {
        val startDay = settings.monthStartDay
        val facts = s.transactions.map { it.insight() }
        val current = Period.containing(today, startDay)
        var selected = Period(current.start.minusMonths(stepsBack.coerceAtLeast(0).toLong()), startDay)
        val first = facts.minOfOrNull { it.date }?.let { Period.containing(it, startDay) }
        if (first != null && selected.start < first.start) selected = first
        val summary = InsightsCalculator.compute(facts, startDay, today, selected)
        return InsightsReport(
            summary = summary,
            canGoPrevious = summary.firstPeriod?.let { selected.start > it.start } == true,
            canGoNext = selected.start < current.start,
        )
    }
}
