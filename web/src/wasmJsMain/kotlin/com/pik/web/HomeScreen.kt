package com.pik.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pik.app.domain.AccountType
import com.pik.app.domain.DateFormats
import com.pik.app.domain.DueOccurrence
import com.pik.app.domain.Money
import com.pik.app.domain.RecurringKind
import com.pik.app.domain.SafeToSpend
import com.pik.app.domain.YearMonth
import com.pik.app.snapshot.PikReports
import com.pik.app.snapshot.PikSettings
import com.pik.app.snapshot.PikSnapshot
import kotlinx.datetime.LocalDate

@Composable
fun HomeScreen(snapshot: PikSnapshot, settings: PikSettings, today: LocalDate, onNavigate: (Screen) -> Unit) {
    val report = remember(snapshot, settings, today) { PikReports.home(snapshot, settings, today) }
    val periodLabel = report.period.label()
    val headerLabel = if (report.period.startDay == 1) DateFormats.monthYear(YearMonth.from(report.period.start)) else periodLabel
    ScreenColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("app_name"), style = MaterialTheme.typography.headlineLarge, color = PikColors.Lime)
            Text(headerLabel, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextSecondary)
        }
        PikCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                Text(tr("home_you_have"), style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
                Text(Money.format(report.totalCents), style = PikNumbers.Hero, color = PikColors.TextPrimary, modifier = Modifier.padding(top = 4.dp))
                Text(tr("home_cash_and_bank"), style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, modifier = Modifier.padding(top = 4.dp))
            }
        }
        PikCard(Modifier.fillMaxWidth(), onClick = { onNavigate(Screen.DEBTS) }) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(tr("home_you_owe"), style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
                    Text(
                        if (report.debtCount > 0) tr("home_you_owe_hint") else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = PikColors.TextSecondary,
                    )
                }
                Text(Money.format(report.owedCents), style = PikNumbers.Large, color = PikColors.Blue, maxLines = 1, modifier = Modifier.padding(start = 12.dp))
            }
        }
        SafeToSpendSummary(report.safeToSpend, onClick = { onNavigate(Screen.PLAN) })
        if (report.due.isNotEmpty()) DueCard(report.due, snapshot, report.today)
        SpendingCard(report.monthOutCents, report.spendingLine, onClick = { onNavigate(Screen.INSIGHTS) })
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FlowCard(tr("home_money_in", periodLabel), Money.format(report.monthInCents), PikColors.Income, Modifier.weight(1f))
            FlowCard(tr("home_money_out", periodLabel), Money.format(report.monthOutCents), PikColors.Expense, Modifier.weight(1f))
        }
        SectionTitle(tr("home_accounts"))
        PikCard(Modifier.fillMaxWidth()) {
            report.accounts.forEachIndexed { index, item ->
                if (index > 0) Divider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconCircle(initialOf(item.account.name), PikColors.Lime)
                    Column(Modifier.weight(1f)) {
                        Text(item.account.name, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextPrimary, maxLines = 1)
                        Text(
                            tr(if (item.account.type == AccountType.CASH) "account_type_cash" else "account_type_bank"),
                            style = MaterialTheme.typography.bodySmall,
                            color = PikColors.TextSecondary,
                        )
                    }
                    Text(Money.format(item.balanceCents), style = PikNumbers.Medium, color = PikColors.TextPrimary, maxLines = 1)
                }
            }
        }
        if (report.hasTransactions) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                SectionTitle(tr("home_recent"))
                PikTextButton(tr("home_see_all"), onClick = { onNavigate(Screen.ACTIVITY) })
            }
            PikCard(Modifier.fillMaxWidth()) {
                report.recent.forEachIndexed { index, tx ->
                    if (index > 0) Divider()
                    TransactionListItem(tx, snapshot, showDate = true)
                }
            }
        } else {
            PikCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("home_empty_title"), style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
internal fun SafeToSpendSummary(safe: SafeToSpend, onClick: () -> Unit) {
    val accent = if (safe.isOverSpent) PikColors.Coral else PikColors.Lime
    PikCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(tr("safe_to_spend"), style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
                val detail = when {
                    safe.plannedIncomeCents <= 0L && safe.spentCents <= 0L -> tr("safe_no_income_hint")
                    safe.isOverSpent -> tr("home_safe_to_spend_over", Money.format(-safe.safeCents))
                    safe.daysLeft <= 1 -> tr("safe_per_day_last", Money.format(safe.perDayCents))
                    else -> tr("safe_per_day", Money.format(safe.perDayCents), safe.daysLeft)
                }
                Text(detail, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
            }
            Text(Money.format(safe.safeCents), style = PikNumbers.Large, color = accent, maxLines = 1, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun DueCard(items: List<DueOccurrence>, snapshot: PikSnapshot, today: LocalDate) {
    val hasOverdue = items.any { it.isOverdue }
    val shown = items.take(3)
    PikCard(Modifier.fillMaxWidth()) {
        Text(
            tr(if (hasOverdue) "home_due_overdue" else "home_due_soon"),
            style = MaterialTheme.typography.titleMedium,
            color = if (hasOverdue) PikColors.Coral else PikColors.Amber,
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
        )
        shown.forEachIndexed { index, item ->
            if (index > 0) Divider()
            val rule = snapshot.rules.firstOrNull { it.id == item.ruleId }
            val kindKey = when (item.kind) {
                RecurringKind.BILL -> "recurring_kind_bill"
                RecurringKind.SUBSCRIPTION -> "recurring_kind_subscription"
                RecurringKind.INCOME -> "recurring_kind_income"
                RecurringKind.DEBT_PAYMENT -> "recurring_kind_debt_payment"
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconCircle(initialOf(rule?.name), PikColors.Amber)
                Column(Modifier.weight(1f)) {
                    Text(rule?.name.orEmpty(), style = MaterialTheme.typography.bodyLarge, color = PikColors.TextPrimary, maxLines = 1)
                    Text(
                        tr(kindKey) + " · " + DateFormats.shortDate(item.date),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.isOverdue) PikColors.Coral else PikColors.TextSecondary,
                    )
                }
                Text(
                    Money.format(if (item.kind.isOutgoing) -item.amountCents else item.amountCents),
                    style = PikNumbers.Medium,
                    color = if (item.kind.isOutgoing) PikColors.Expense else PikColors.Income,
                )
            }
        }
        if (items.size > shown.size) {
            Text(
                tr("home_due_more", items.size - shown.size),
                style = MaterialTheme.typography.bodySmall,
                color = PikColors.TextSecondary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun SpendingCard(outCents: Long, line: List<Long>, onClick: () -> Unit) {
    val hasSpending = outCents > 0L && line.size >= 2
    PikCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(tr("home_spending"), style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
                    Text(
                        tr(if (hasSpending) "home_spending_hint" else "home_spending_hint_empty"),
                        style = MaterialTheme.typography.bodySmall,
                        color = PikColors.TextSecondary,
                    )
                }
                Text(Money.format(outCents), style = PikNumbers.Large, color = PikColors.Coral, maxLines = 1, modifier = Modifier.padding(start = 12.dp))
            }
            if (hasSpending) Sparkline(values = line, color = PikColors.Coral, contentDescription = tr("home_spending"))
        }
    }
}

@Composable
private fun FlowCard(label: String, amount: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    PikCard(modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
            Text(amount, style = PikNumbers.Large, color = color, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
