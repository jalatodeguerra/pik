package com.pik.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pik.app.domain.BudgetProgress
import com.pik.app.domain.BudgetStatus
import com.pik.app.domain.DateFormats
import com.pik.app.domain.Money
import com.pik.app.domain.SafeToSpend
import com.pik.app.snapshot.PikReports
import com.pik.app.snapshot.PikSettings
import com.pik.app.snapshot.PikSnapshot
import kotlinx.datetime.LocalDate

private fun BudgetStatus.color(): Color = when (this) {
    BudgetStatus.OK -> PikColors.Lime
    BudgetStatus.WARNING -> PikColors.Amber
    BudgetStatus.OVER -> PikColors.Coral
}

@Composable
fun PlanScreen(snapshot: PikSnapshot, settings: PikSettings, today: LocalDate) {
    var back by remember { mutableStateOf(0) }
    val report = remember(snapshot, settings, today, back) { PikReports.plan(snapshot, settings, today, back) }
    val edit = LocalEdit.current
    ScreenColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("plan_title"), style = MaterialTheme.typography.headlineLarge, color = PikColors.TextPrimary)
            if (edit != null) PikSecondaryButton(w("Set budgets", "Imposta i budget"), { edit.open(EditDialog.Budgets) })
        }
        PeriodNav(
            title = report.period.label(),
            subtitle = tr("plan_period_range", DateFormats.shortDate(report.period.start), DateFormats.shortDate(report.period.endInclusive)),
            canGoNext = !report.isCurrent,
            onPrevious = { back += 1 },
            onNext = { if (back > 0) back -= 1 },
        )
        val safe = report.safeToSpend
        if (safe != null) SafeToSpendCard(safe) else TotalsCard(report.incomeCents, report.spentCents)

        report.budgets.overall?.let { overall ->
            val color = overall.status.color()
            PikCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(tr("plan_overall_budget"), style = MaterialTheme.typography.titleMedium, color = PikColors.TextPrimary)
                        Text(leftOrOver(overall), style = PikNumbers.Medium, color = color, maxLines = 1)
                    }
                    PikProgressBar(overall.fraction, color, Modifier.padding(top = 12.dp))
                    Text(
                        tr("plan_spent_of_limit", Money.format(overall.spentCents), Money.format(overall.limitCents)),
                        style = MaterialTheme.typography.bodySmall,
                        color = PikColors.TextSecondary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }

        if (report.budgets.hasAnyBudget) {
            if (report.budgets.lines.isNotEmpty()) {
                SectionTitle(tr("plan_budgets"))
                PikCard(Modifier.fillMaxWidth()) {
                    report.budgets.lines.forEachIndexed { index, line ->
                        val category = snapshot.categoriesById[line.categoryId] ?: return@forEachIndexed
                        if (index > 0) Divider()
                        val color = line.progress.status.color()
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                IconCircle(initialOf(category.name), CategoryStyle.color(category.colorKey))
                                Column(Modifier.weight(1f)) {
                                    Text(category.name, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        tr("plan_spent_of_limit", Money.format(line.progress.spentCents), Money.format(line.progress.limitCents)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PikColors.TextSecondary,
                                        maxLines = 1,
                                    )
                                }
                                Text(leftOrOver(line.progress), style = PikNumbers.Medium, color = color, maxLines = 1)
                            }
                            PikProgressBar(line.progress.fraction, color, Modifier.padding(top = 10.dp))
                        }
                    }
                }
            }
        } else {
            PikCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("plan_empty_title"), style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary, textAlign = TextAlign.Center)
                    Text(
                        tr(if (report.isCurrent) "plan_empty_message" else "plan_empty_past"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = PikColors.TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        if (report.budgets.notBudgeted.isNotEmpty()) {
            SectionTitle(tr("plan_not_budgeted"))
            PikCard(Modifier.fillMaxWidth()) {
                report.budgets.notBudgeted.forEachIndexed { index, item ->
                    if (index > 0) Divider()
                    val category = item.categoryId?.let { snapshot.categoriesById[it] }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (item.isDebtPayment) IconCircle("D", PikColors.Blue, size = 36)
                        else IconCircle(initialOf(category?.name ?: "?"), CategoryStyle.color(category?.colorKey), size = 36)
                        Text(
                            when {
                                item.isDebtPayment -> tr("plan_debt_payments")
                                else -> category?.name ?: tr("transaction_uncategorized")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = PikColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(Money.format(item.spentCents), style = PikNumbers.Medium, color = PikColors.TextSecondary, maxLines = 1)
                    }
                }
            }
        }
    }
}

private fun leftOrOver(progress: BudgetProgress): String =
    if (progress.leftCents >= 0) tr("plan_left", Money.format(progress.leftCents)) else tr("plan_over", Money.format(-progress.leftCents))

@Composable
private fun SafeToSpendCard(safe: SafeToSpend) {
    val accent = if (safe.isOverSpent) PikColors.Coral else PikColors.Lime
    PikCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text(tr(if (safe.isOverSpent) "safe_over_spent" else "safe_to_spend"), style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
            Text(Money.format(safe.safeCents), style = PikNumbers.Hero, color = accent, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
            val detail = when {
                safe.plannedIncomeCents <= 0L && safe.spentCents <= 0L -> tr("safe_no_income_hint")
                safe.isOverSpent -> tr("safe_over_spent_by", Money.format(-safe.safeCents))
                safe.daysLeft <= 1 -> tr("safe_per_day_last", Money.format(safe.perDayCents))
                else -> tr("safe_per_day", Money.format(safe.perDayCents), safe.daysLeft)
            }
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextPrimary, modifier = Modifier.padding(top = 4.dp))
            if (safe.debtPaymentsDueCents > 0L) {
                Text(tr("safe_debts_set_aside", Money.format(safe.debtPaymentsDueCents)), style = MaterialTheme.typography.bodySmall, color = PikColors.Blue, modifier = Modifier.padding(top = 4.dp))
            }
            if (safe.billsStillDueCents > 0L) {
                Text(tr("safe_bills_set_aside", Money.format(safe.billsStillDueCents)), style = MaterialTheme.typography.bodySmall, color = PikColors.Amber, modifier = Modifier.padding(top = 4.dp))
            }
            if (safe.incomeStillDueCents > 0L) {
                Text(tr("safe_income_expected", Money.format(safe.incomeStillDueCents)), style = MaterialTheme.typography.bodySmall, color = PikColors.Amber, modifier = Modifier.padding(top = 4.dp))
            }
            if (safe.plannedIncomeCents > 0L) {
                PikProgressBar(
                    (safe.spentCents.toDouble() / safe.plannedIncomeCents).toFloat(),
                    if (safe.spentCents > safe.plannedIncomeCents) PikColors.Coral else PikColors.Lime,
                    Modifier.padding(top = 16.dp),
                )
                Text(
                    tr("safe_spent_of_planned", Money.format(safe.spentCents), Money.format(safe.plannedIncomeCents)),
                    style = MaterialTheme.typography.bodySmall,
                    color = PikColors.TextSecondary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun TotalsCard(income: Long, spent: Long) {
    PikCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TotalRow(tr("plan_total_income"), Money.format(income), PikColors.Income)
            TotalRow(tr("plan_total_spent"), Money.format(spent), PikColors.Expense)
            Divider()
            val left = income - spent
            TotalRow(tr("plan_total_left"), Money.format(left), if (left < 0) PikColors.Coral else PikColors.TextPrimary)
        }
    }
}

@Composable
private fun TotalRow(label: String, amount: String, color: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextSecondary)
        Text(amount, style = PikNumbers.Large, color = color, maxLines = 1)
    }
}
