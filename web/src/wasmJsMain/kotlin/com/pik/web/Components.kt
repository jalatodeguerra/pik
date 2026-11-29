package com.pik.web

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pik.app.domain.DateFormats
import com.pik.app.domain.Money
import com.pik.app.domain.TransactionType
import com.pik.app.snapshot.PikSnapshot
import com.pik.app.snapshot.SnapTransaction

// The phone's components (ui/components/Components.kt), for the browser. Icons are letters in a tinted circle
// because the phone's icon font is not part of the web build.

val CardShape = RoundedCornerShape(20.dp)

@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.clickableHand(onClick: () -> Unit): Modifier = this.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick)

@Composable
fun PikCard(
    modifier: Modifier = Modifier,
    color: Color = PikColors.Surface,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = if (onClick != null) modifier.clip(CardShape).clickableHand(onClick) else modifier,
        shape = CardShape,
        color = color,
        contentColor = PikColors.TextPrimary,
    ) { Column(content = content) }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text = text, style = MaterialTheme.typography.titleMedium, color = PikColors.TextPrimary, modifier = modifier)
}

@Composable
fun pikPrimaryButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = PikColors.Lime,
    contentColor = PikColors.OnLime,
    disabledContainerColor = PikColors.SurfaceRaised,
    disabledContentColor = PikColors.TextSecondary,
)

@Composable
fun pikSecondaryButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = PikColors.SurfaceRaised,
    contentColor = PikColors.TextPrimary,
    disabledContainerColor = PikColors.Surface,
    disabledContentColor = PikColors.TextSecondary,
)

@Composable
fun PikPrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        colors = pikPrimaryButtonColors(),
    ) { Text(text = text, style = MaterialTheme.typography.titleMedium) }
}

@Composable
fun PikSecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        colors = pikSecondaryButtonColors(),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) { Text(text = text, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
}

@Composable
fun PikTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier, colors = ButtonDefaults.textButtonColors(contentColor = PikColors.Lime)) {
        Text(text)
    }
}

@Composable
fun pikTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = PikColors.TextPrimary,
    unfocusedTextColor = PikColors.TextPrimary,
    disabledTextColor = PikColors.TextSecondary,
    focusedContainerColor = PikColors.Surface,
    unfocusedContainerColor = PikColors.Surface,
    disabledContainerColor = PikColors.Surface,
    cursorColor = PikColors.Lime,
    focusedBorderColor = PikColors.Lime,
    unfocusedBorderColor = PikColors.Outline,
    focusedLabelColor = PikColors.Lime,
    unfocusedLabelColor = PikColors.TextSecondary,
    focusedPlaceholderColor = PikColors.TextSecondary,
    unfocusedPlaceholderColor = PikColors.TextSecondary,
    focusedSuffixColor = PikColors.TextSecondary,
    unfocusedSuffixColor = PikColors.TextSecondary,
)

@Composable
fun PikSegmented(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        options.forEachIndexed { index, label ->
            SegmentedButton(
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = PikColors.Lime,
                    activeContentColor = PikColors.OnLime,
                    activeBorderColor = PikColors.Lime,
                    inactiveContainerColor = PikColors.Surface,
                    inactiveContentColor = PikColors.TextPrimary,
                    inactiveBorderColor = PikColors.Outline,
                ),
                icon = {},
            ) { Text(text = label, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@Composable
fun PikFilterChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        label = { Text(text = label, style = MaterialTheme.typography.labelLarge, maxLines = 1) },
        shape = RoundedCornerShape(12.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = PikColors.Surface,
            labelColor = PikColors.TextPrimary,
            selectedContainerColor = PikColors.Lime,
            selectedLabelColor = PikColors.OnLime,
        ),
        border = null,
    )
}

/** A tinted circle with a [glyph] (a letter or a symbol) where the phone shows an icon. */
@Composable
fun IconCircle(glyph: String, tint: Color, modifier: Modifier = Modifier, size: Int = 44) {
    Box(
        modifier = modifier.size(size.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            color = tint,
            // Inter, not Outfit: it has the arrow and plus-minus signs that some of the circles show
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

fun initialOf(name: String?): String = name?.trim()?.firstOrNull()?.uppercase() ?: "?"

/** Thin rounded progress bar: [fraction] 0..1 filled with [color] over an outline-colored track. */
@Composable
fun PikProgressBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(PikColors.Outline)) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(color),
        )
    }
}

@Composable
fun Divider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(PikColors.Outline))
}

/** Previous / title / next, like the phone's month and period headers. */
@Composable
fun PeriodNav(
    title: String,
    subtitle: String? = null,
    canGoPrevious: Boolean = true,
    canGoNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        ArrowButton("‹", canGoPrevious, tr("previous_period"), onPrevious)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary, textAlign = TextAlign.Center)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, textAlign = TextAlign.Center)
            }
        }
        ArrowButton("›", canGoNext, tr("next_period"), onNext)
    }
}

@Composable
private fun ArrowButton(glyph: String, enabled: Boolean, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .then(if (enabled) Modifier.clickableHand(onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            style = MaterialTheme.typography.headlineMedium,
            color = if (enabled) PikColors.TextPrimary else PikColors.Outline,
        )
    }
}

/** One transaction line, like the phone's TransactionListItem. */
@Composable
fun TransactionListItem(tx: SnapTransaction, snapshot: PikSnapshot, showDate: Boolean) {
    val account = snapshot.accountsById[tx.accountId]
    val toAccount = tx.toAccountId?.let { snapshot.accountsById[it] }
    val category = tx.categoryId?.let { snapshot.categoriesById[it] }
    val debt = tx.debtId?.let { snapshot.debtsById[it] }
    val isDebtPayment = tx.type == TransactionType.EXPENSE && tx.debtId != null
    val title = when {
        isDebtPayment -> debt?.name?.let { tr("transaction_debt_payment_named", it) } ?: tr("transaction_debt_payment")
        tx.type == TransactionType.TRANSFER -> tr("transaction_transfer")
        tx.type == TransactionType.ADJUSTMENT -> tr("transaction_adjustment")
        else -> category?.name ?: tr("transaction_uncategorized")
    }
    val accountText = if (tx.type == TransactionType.TRANSFER) {
        tr("transfer_route", account?.name.orEmpty(), toAccount?.name.orEmpty())
    } else {
        account?.name.orEmpty()
    }
    val subtitle = listOfNotNull(
        tx.note.takeIf { it.isNotBlank() },
        accountText,
        if (showDate) DateFormats.shortDate(tx.date) else null,
    ).joinToString(" · ")
    val (amountText, amountColor) = when (tx.type) {
        TransactionType.EXPENSE -> Money.format(-tx.amountCents) to PikColors.Expense
        TransactionType.INCOME -> Money.format(tx.amountCents, showPlusSign = true) to PikColors.Income
        TransactionType.TRANSFER -> Money.format(tx.amountCents) to PikColors.TextSecondary
        TransactionType.ADJUSTMENT -> Money.format(tx.amountCents, showPlusSign = true) to
            (if (tx.amountCents < 0) PikColors.Expense else PikColors.Income)
    }
    val edit = LocalEdit.current
    Row(
        modifier = Modifier.fillMaxWidth().then(if (edit != null) Modifier.clickableHand { edit.editTransaction(tx.uuid) } else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            isDebtPayment -> IconCircle("D", PikColors.Blue)
            tx.type == TransactionType.TRANSFER -> IconCircle("⇄", PikColors.TextSecondary)
            tx.type == TransactionType.ADJUSTMENT -> IconCircle("±", PikColors.TextSecondary)
            else -> IconCircle(initialOf(category?.name), CategoryStyle.color(category?.colorKey))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(amountText, style = PikNumbers.Medium, color = amountColor, maxLines = 1)
    }
}

/** "1 month", "14 months" or "1 y 3 m" from 24 months on. */
fun durationText(months: Int): String = when {
    months >= 24 -> tr("duration_year_months", months / 12, months % 12)
    months == 1 -> tr("duration_month", months)
    else -> tr("duration_months", months)
}
