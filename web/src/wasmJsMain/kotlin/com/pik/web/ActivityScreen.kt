package com.pik.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pik.app.domain.CategoryFilter
import com.pik.app.domain.DateFormats
import com.pik.app.domain.RelativeDay
import com.pik.app.domain.TypeFilter
import com.pik.app.domain.YearMonth
import com.pik.app.snapshot.ActivityFilters
import com.pik.app.snapshot.PikReports
import com.pik.app.snapshot.PikSnapshot
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActivityScreen(snapshot: PikSnapshot, today: LocalDate) {
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var query by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(TypeFilter.ALL) }
    var accountId by remember { mutableStateOf<Long?>(null) }
    var category by remember { mutableStateOf<CategoryFilter>(CategoryFilter.All) }
    val filters = ActivityFilters(query, type, accountId, category)
    val report = remember(snapshot, month, today, query, type, accountId, category) {
        PikReports.activity(snapshot, month, today, filters)
    }

    ScreenColumn {
        Text(tr("activity_title"), style = MaterialTheme.typography.headlineLarge, color = PikColors.TextPrimary)
        PeriodNav(
            title = DateFormats.monthYear(month),
            canGoNext = report.canGoNext,
            onPrevious = { month = month.minusMonths(1) },
            onNext = { if (report.canGoNext) month = month.plusMonths(1) },
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(100) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(tr("activity_search_hint")) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = pikTextFieldColors(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PikFilterChip(tr("filter_all"), type == TypeFilter.ALL, { type = TypeFilter.ALL })
            PikFilterChip(tr("filter_expenses"), type == TypeFilter.EXPENSE, { type = TypeFilter.EXPENSE })
            PikFilterChip(tr("filter_income"), type == TypeFilter.INCOME, { type = TypeFilter.INCOME })
            PikFilterChip(tr("filter_transfers"), type == TypeFilter.TRANSFER, { type = TypeFilter.TRANSFER })
        }
        if (snapshot.accounts.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PikFilterChip(tr("filter_all_accounts"), accountId == null, { accountId = null })
                snapshot.accounts.forEach { a -> PikFilterChip(a.name, accountId == a.id, { accountId = a.id }) }
            }
        }
        if (report.categories.isNotEmpty() || report.hasDebtPayments || report.hasUncategorised) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PikFilterChip(tr("filter_all_categories"), category == CategoryFilter.All, { category = CategoryFilter.All })
                report.categories.forEach { c ->
                    PikFilterChip(c.name, category == CategoryFilter.Category(c.id), { category = CategoryFilter.Category(c.id) })
                }
                if (report.hasUncategorised) {
                    PikFilterChip(tr("transaction_uncategorized"), category == CategoryFilter.Uncategorised, { category = CategoryFilter.Uncategorised })
                }
                if (report.hasDebtPayments) {
                    PikFilterChip(tr("filter_debt_payments"), category == CategoryFilter.DebtPayments, { category = CategoryFilter.DebtPayments })
                }
            }
        }
        if (report.groups.isEmpty()) {
            Text(
                tr(if (report.filtering) "activity_no_matches" else "activity_empty"),
                style = MaterialTheme.typography.bodyMedium,
                color = PikColors.TextSecondary,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        }
        report.groups.forEach { group ->
            val label = when (DateFormats.relativeDay(group.date, today)) {
                RelativeDay.TODAY -> w("Today", "Oggi")
                RelativeDay.YESTERDAY -> w("Yesterday", "Ieri")
                RelativeDay.OTHER -> DateFormats.dayHeader(group.date)
            }
            Text(label, style = MaterialTheme.typography.titleSmall, color = PikColors.TextSecondary, modifier = Modifier.padding(top = 4.dp))
            PikCard(Modifier.fillMaxWidth()) {
                group.rows.forEachIndexed { index, tx ->
                    if (index > 0) Divider()
                    TransactionListItem(tx, snapshot, showDate = false)
                }
            }
        }
    }
}
