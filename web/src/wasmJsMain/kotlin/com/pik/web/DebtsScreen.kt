package com.pik.web

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pik.app.domain.Apr
import com.pik.app.domain.DateFormats
import com.pik.app.domain.InstallmentStatus
import com.pik.app.domain.Money
import com.pik.app.domain.PayoffOrder
import com.pik.app.domain.PayoffResult
import com.pik.app.domain.DebtType
import com.pik.app.snapshot.DebtLine
import com.pik.app.snapshot.DebtRow
import com.pik.app.snapshot.DebtsReport
import com.pik.app.snapshot.PikReports
import com.pik.app.snapshot.PikSettings
import com.pik.app.snapshot.PikSnapshot
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

private fun DebtType.labelKey(): String = when (this) {
    DebtType.CAR_LOAN -> "debt_type_car_loan"
    DebtType.PERSONAL_LOAN -> "debt_type_personal_loan"
    DebtType.MORTGAGE -> "debt_type_mortgage"
    DebtType.CONSUMER_CREDIT -> "debt_type_consumer_credit"
    DebtType.STUDENT_LOAN -> "debt_type_student_loan"
    DebtType.FAMILY_FRIENDS -> "debt_type_family_friends"
    DebtType.OTHER -> "debt_type_other"
}

private fun ratesText(line: DebtLine): String {
    val tan = Apr.format(line.debt.aprBasisPoints)
    val taeg = line.debt.taegBasisPoints
    return if (taeg != null) tr("debt_rates_tan_taeg", tan, Apr.format(taeg)) else tr("debt_rates_tan", tan)
}

private fun installmentsText(status: InstallmentStatus): String {
    val end = status.endMonth ?: return tr("debt_installments_done", status.paid, status.total)
    val left = tr(if (status.left == 1) "debt_installments_left_one" else "debt_installments_left_other", status.left)
    return tr("debt_installments_status", status.paid, status.total, left, DateFormats.monthYearInline(end))
}

@Composable
fun DebtsScreen(snapshot: PikSnapshot, settings: PikSettings, today: LocalDate) {
    // The slider is a what-if only: it never changes the saved extra payment.
    var whatIf by remember { mutableStateOf<Long?>(null) }
    val report = remember(snapshot, settings, today, whatIf) { PikReports.debts(snapshot, settings, today, whatIf) }
    val edit = LocalEdit.current
    ScreenColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("debts_title"), style = MaterialTheme.typography.headlineLarge, color = PikColors.TextPrimary)
            if (edit != null) PikPrimaryButton(DebtText.add, { edit.open(EditDialog.DebtForm(null)) })
        }
        if (!report.hasDebts) {
            PikCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("debts_empty_title"), style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary, textAlign = TextAlign.Center)
                }
            }
            return@ScreenColumn
        }
        SummaryCard(report, settings)
        if (report.hasOpenDebts) {
            OrderCard(report, settings)
            WhatIfCard(report, settings, whatIf, onChange = { whatIf = it }, onReset = { whatIf = null })
        }
        SectionTitle(tr("debts_your_debts"))
        PikCard(Modifier.fillMaxWidth()) {
            report.rows.forEachIndexed { index, row ->
                if (index > 0) Divider()
                DebtRowItem(row, today, onClick = edit?.let { e -> { e.open(EditDialog.DebtDetail(row.line.debt.uuid)) } })
            }
        }
        if (report.archived.isNotEmpty()) {
            SectionTitle(tr("debts_archived"))
            PikCard(Modifier.fillMaxWidth()) {
                report.archived.forEachIndexed { index, line ->
                    if (index > 0) Divider()
                    Row(
                        Modifier.fillMaxWidth().then(if (edit != null) Modifier.clickableHand { edit.open(EditDialog.DebtDetail(line.debt.uuid)) } else Modifier)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconCircle(initialOf(line.debt.name), PikColors.TextSecondary)
                        Text(line.debt.name, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(Money.format(line.remainingCents), style = PikNumbers.Medium, color = PikColors.TextSecondary, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(report: DebtsReport, settings: PikSettings) {
    val plan = report.plan
    PikCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                ProgressRing(report.overall.fraction)
                Column(Modifier.weight(1f)) {
                    Text(tr("debts_total_remaining"), style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
                    Text(Money.format(report.totalRemainingCents), style = PikNumbers.Hero, color = PikColors.Blue, maxLines = 1)
                    Text(tr("debts_paid_off_percent", (report.overall.fraction * 100).toInt()), style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
                }
            }
            when {
                plan.isDebtFreeNow -> Text(tr("debts_debt_free_now"), style = MaterialTheme.typography.titleMedium, color = PikColors.Lime)
                plan.neverPaysOff -> Text(tr("debts_never_pays_off"), style = MaterialTheme.typography.bodyMedium, color = PikColors.Coral)
                else -> {
                    Text(
                        tr("debts_debt_free_by", plan.debtFreeMonth?.let { DateFormats.monthYearInline(it) }.orEmpty()),
                        style = MaterialTheme.typography.titleMedium,
                        color = PikColors.TextPrimary,
                    )
                    Text(tr("debts_interest_to_pay", Money.format(plan.totalInterestCents)), style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
                }
            }
            if (!plan.isDebtFreeNow) {
                Text(tr("debts_plan_assumption", Money.format(settings.extraPerMonthCents)), style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun ProgressRing(fraction: Float, ringSize: Dp = 104.dp, strokeWidth: Dp = 12.dp) {
    Box(Modifier.size(ringSize), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(ringSize)) {
            val stroke = strokeWidth.toPx()
            val inset = stroke / 2f
            val arc = Size(size.width - stroke, size.height - stroke)
            drawArc(PikColors.Outline, -90f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
            if (fraction > 0f) {
                drawArc(PikColors.Blue, -90f, 360f * fraction.coerceIn(0f, 1f), false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Text("${(fraction * 100).toInt()}%", style = PikNumbers.Medium, color = PikColors.TextPrimary)
    }
}

@Composable
private fun OrderCard(report: DebtsReport, settings: PikSettings) {
    PikCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(tr("debts_order_title"))
            Text(
                tr("debts_order_hint"),
                style = MaterialTheme.typography.bodySmall,
                color = PikColors.TextSecondary,
            )
            OrderResultRow(tr("debts_order_highest_interest"), report.comparison.highestInterest, settings.payoffOrder == PayoffOrder.HIGHEST_INTEREST)
            OrderResultRow(tr("debts_order_smallest_balance"), report.comparison.smallestBalance, settings.payoffOrder == PayoffOrder.SMALLEST_BALANCE)
        }
    }
}

@Composable
private fun OrderResultRow(label: String, result: PayoffResult, selected: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (selected) PikColors.Lime else PikColors.Outline))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = if (selected) PikColors.TextPrimary else PikColors.TextSecondary)
            val text = when {
                result.neverPaysOff -> tr("debts_order_never")
                result.isDebtFreeNow -> tr("debts_debt_free_now")
                else -> tr(
                    "debts_order_result",
                    result.debtFreeMonth?.let { DateFormats.monthYearInline(it) }.orEmpty(),
                    Money.format(result.totalInterestCents),
                )
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
        }
    }
}

@Composable
private fun WhatIfCard(report: DebtsReport, settings: PikSettings, current: Long?, onChange: (Long) -> Unit, onReset: () -> Unit) {
    val whatIf = report.whatIf
    PikCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(tr("debts_whatif_title"))
            Text(tr("debts_whatif_extra", Money.format(report.whatIfExtraCents)), style = PikNumbers.Medium, color = PikColors.Blue)
            val maxEuros = report.sliderMaxCents / 100f
            Slider(
                value = (report.whatIfExtraCents / 100f).coerceIn(0f, maxEuros),
                onValueChange = { euros -> onChange((euros / 5f).roundToInt() * PikReports.SLIDER_STEP_CENTS) },
                valueRange = 0f..maxEuros,
                steps = (report.sliderMaxCents / PikReports.SLIDER_STEP_CENTS).toInt() - 1,
                colors = SliderDefaults.colors(
                    thumbColor = PikColors.Lime,
                    activeTrackColor = PikColors.Lime,
                    inactiveTrackColor = PikColors.Outline,
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent,
                ),
            )
            Text(tr("debts_whatif_saved", Money.format(settings.extraPerMonthCents)), style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
            val result = whatIf.result
            when {
                result.isDebtFreeNow -> Unit
                result.neverPaysOff -> Text(tr("debts_whatif_never"), style = MaterialTheme.typography.bodyMedium, color = PikColors.Coral)
                else -> {
                    Text(
                        tr("debts_debt_free_by", result.debtFreeMonth?.let { DateFormats.monthYearInline(it) }.orEmpty()),
                        style = MaterialTheme.typography.titleMedium,
                        color = PikColors.TextPrimary,
                    )
                    val sooner = whatIf.monthsSooner
                    val saved = whatIf.interestSavedCents
                    when {
                        whatIf.makesItPossible -> Text(tr("debts_whatif_possible"), style = MaterialTheme.typography.bodyMedium, color = PikColors.Lime)
                        sooner != null && saved != null && (sooner > 0 || saved > 0) -> Text(
                            tr("debts_whatif_sooner", durationText(sooner), Money.format(saved)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = PikColors.Lime,
                        )
                        else -> Text(tr("debts_whatif_no_extra"), style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
                    }
                }
            }
            if (current != null) PikSecondaryButton(WebText.reset, onReset)
        }
    }
}

@Composable
private fun DebtRowItem(row: DebtRow, today: LocalDate, onClick: (() -> Unit)?) {
    val line = row.line
    val debt = line.debt
    val paidOff = line.progress.paidOff || line.remainingCents == 0L
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickableHand(onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(PikColors.SurfaceRaised), contentAlignment = Alignment.Center) {
                Text(row.orderNumber?.toString() ?: "✓", style = MaterialTheme.typography.labelLarge, color = if (row.orderNumber != null) PikColors.TextPrimary else PikColors.Lime)
            }
            Column(Modifier.weight(1f)) {
                Text(debt.name, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    tr(
                        if (debt.type.hasInstalments) "debts_row_details_rata" else "debts_row_details",
                        ratesText(line), Money.format(debt.minPaymentCents), debt.dueDay,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = PikColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Money.format(line.remainingCents), style = PikNumbers.Medium, color = PikColors.Blue, maxLines = 1)
                if (paidOff) Text(tr("debts_paid_off"), style = MaterialTheme.typography.bodySmall, color = PikColors.Lime)
            }
        }
        PikProgressBar(line.progress.fraction, PikColors.Blue, Modifier.padding(top = 10.dp))
        val installments = line.installments(com.pik.app.domain.YearMonth.from(today))
        if (installments != null && debt.type.hasInstalments) {
            Text(installmentsText(installments), style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            PikProgressBar(installments.fraction, PikColors.Lime, Modifier.padding(top = 4.dp))
        }
    }
}
