package com.pik.web

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pik.app.domain.DateFormats
import com.pik.app.domain.InsightsSummary
import com.pik.app.domain.Money
import com.pik.app.domain.SliceKind
import com.pik.app.domain.SpendingSlice
import com.pik.app.domain.YearMonth
import com.pik.app.snapshot.PikReports
import com.pik.app.snapshot.PikSettings
import com.pik.app.snapshot.PikSnapshot
import kotlinx.datetime.LocalDate

@Composable
fun InsightsScreen(snapshot: PikSnapshot, settings: PikSettings, today: LocalDate) {
    var back by remember { mutableStateOf(0) }
    val report = remember(snapshot, settings, today, back) { PikReports.insights(snapshot, settings, today, back) }
    val summary = report.summary
    ScreenColumn {
        Text(tr("insights_title"), style = MaterialTheme.typography.headlineLarge, color = PikColors.TextPrimary)
        if (!summary.hasData) {
            PikCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("insights_empty_title"), style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary, textAlign = TextAlign.Center)
                    Text(tr("insights_empty_message"), style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary, textAlign = TextAlign.Center)
                }
            }
            return@ScreenColumn
        }
        BarsCard(summary)
        WhereItWentCard(summary, snapshot, report.canGoPrevious, report.canGoNext, { back += 1 }, { if (back > 0) back -= 1 })
        StatTiles(summary, snapshot)
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(text, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, modifier = Modifier.padding(start = 6.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BarsCard(summary: InsightsSummary) {
    val bars = summary.bars
    var picked by remember { mutableStateOf(-1) }
    val selected = if (picked in bars.indices) picked else bars.lastIndex
    val labels = bars.map { DateFormats.monthShort(YearMonth.from(it.period.start)) }
    PikCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle(tr("insights_bars_title"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LegendDot(PikColors.Lime, tr("insights_legend_income"))
                LegendDot(PikColors.Coral, tr("insights_legend_spending"))
                LegendDot(PikColors.Blue, tr("insights_legend_debt"))
            }
            val bar = bars[selected]
            Text(
                if (bar.debtCents > 0L) {
                    tr("insights_bar_detail_debt", bar.period.label(), Money.format(bar.incomeCents), Money.format(bar.spendingCents), Money.format(bar.debtCents))
                } else {
                    tr("insights_bar_detail", bar.period.label(), Money.format(bar.incomeCents), Money.format(bar.spendingCents))
                },
                style = MaterialTheme.typography.bodyMedium,
                color = PikColors.TextPrimary,
            )
            IncomeSpendingBars(
                bars = bars,
                labels = labels,
                selectedIndex = selected,
                onSelect = { picked = it },
                contentDescription = tr("insights_bars_title"),
            )
            Text(tr("insights_bars_hint"), style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
        }
    }
}

private fun sliceName(slice: SpendingSlice, snapshot: PikSnapshot): String = when (slice.kind) {
    SliceKind.CATEGORY -> slice.categoryId?.let { snapshot.categoriesById[it]?.name } ?: tr("transaction_uncategorized")
    SliceKind.UNCATEGORISED -> tr("transaction_uncategorized")
    SliceKind.OTHER -> tr("insights_other")
    SliceKind.DEBT -> tr("insights_debt_payments")
}

private fun sliceColor(slice: SpendingSlice, snapshot: PikSnapshot): Color = when (slice.kind) {
    SliceKind.CATEGORY -> CategoryStyle.color(slice.categoryId?.let { snapshot.categoriesById[it]?.colorKey })
    SliceKind.UNCATEGORISED -> PikColors.Amber
    SliceKind.OTHER -> PikColors.TextSecondary
    SliceKind.DEBT -> PikColors.Blue
}

@Composable
private fun WhereItWentCard(
    summary: InsightsSummary,
    snapshot: PikSnapshot,
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val slices = summary.slices
    PikCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle(tr("insights_where_title"), Modifier.padding(horizontal = 16.dp))
            Box(Modifier.padding(horizontal = 4.dp)) {
                PeriodNav(summary.selected.label(), null, canGoPrevious, canGoNext, onPrevious, onNext)
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                DonutChart(
                    slices = slices.map { DonutSlice(it.cents, sliceColor(it, snapshot)) },
                    onSliceClick = {},
                    contentDescription = tr("insights_where_title"),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 40.dp)) {
                        Text(tr("insights_spent"), style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
                        Text(Money.format(summary.spentCents), style = PikNumbers.Medium, color = PikColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (slices.isEmpty()) {
                Text(
                    tr("insights_no_spending"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = PikColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            } else {
                Column {
                    slices.forEach { slice ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(sliceColor(slice, snapshot)))
                            Text(sliceName(slice, snapshot), style = MaterialTheme.typography.bodyLarge, color = PikColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(Money.format(slice.cents), style = PikNumbers.Medium, color = PikColors.TextPrimary, maxLines = 1)
                            Text("${slice.percent}%", style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 40.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTiles(summary: InsightsSummary, snapshot: PikSnapshot) {
    val change = summary.changePercent
    val average = summary.previousAverageCents
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(
                tr("insights_stat_spent"), Money.format(summary.spentCents), PikColors.Coral,
                if (change != null && average != null) tr("insights_stat_vs_average", signedPercent(change), Money.format(average)) else tr("insights_stat_no_average"),
                Modifier.weight(1f).fillMaxHeight(),
                detailColor = when {
                    change == null -> PikColors.TextSecondary
                    change > 0 -> PikColors.Coral
                    change < 0 -> PikColors.Lime
                    else -> PikColors.TextSecondary
                },
            )
            StatTile(
                tr("insights_stat_kept"), Money.format(summary.keptCents, showPlusSign = true),
                if (summary.keptCents >= 0L) PikColors.Lime else PikColors.Coral,
                tr("insights_stat_kept_detail"), Modifier.weight(1f).fillMaxHeight(),
            )
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(tr("insights_stat_debt"), Money.format(summary.debtPaidCents), PikColors.Blue, tr("insights_stat_debt_detail"), Modifier.weight(1f).fillMaxHeight())
            val biggest = summary.biggest
            StatTile(
                tr("insights_stat_biggest"),
                biggest?.let { Money.format(it.amountCents) } ?: "–",
                PikColors.Coral,
                biggest?.let {
                    val category = it.categoryId?.let { id -> snapshot.categoriesById[id]?.name } ?: tr("transaction_uncategorized")
                    "$category · ${DateFormats.shortDate(it.date)}"
                } ?: tr("insights_stat_biggest_none"),
                Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

private fun signedPercent(percent: Int): String = if (percent > 0) "+$percent%" else "$percent%"

@Composable
private fun StatTile(label: String, value: String, valueColor: Color, detail: String, modifier: Modifier, detailColor: Color = PikColors.TextSecondary) {
    PikCard(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, maxLines = 2)
            Text(value, style = PikNumbers.Medium, color = valueColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = detailColor, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
