package com.pik.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.pik.app.domain.BudgetCalculator
import com.pik.app.domain.BudgetFact
import com.pik.app.domain.CategoryKind
import com.pik.app.domain.Money
import com.pik.app.domain.Period
import com.pik.app.domain.now
import com.pik.app.snapshot.PikSettings
import com.pik.app.snapshot.PikSnapshot
import com.pik.app.sync.EditResult
import kotlinx.datetime.LocalDate

/**
 * The phone's budget editor: a limit for the whole period and one per expense category, applied from the current
 * period on (earlier periods keep theirs). A blank field or 0 means no budget.
 */
@Composable
fun BudgetForm(session: Session, snapshot: PikSnapshot, settings: PikSettings, edit: EditActions) {
    val period = remember { Period.containing(LocalDate.now(), settings.monthStartDay) }
    val limits = remember(snapshot) {
        BudgetCalculator.effectiveLimits(snapshot.budgets.map { BudgetFact(it.categoryId, it.limitCents, it.startPeriod) }, period.key)
    }
    val categories = snapshot.categories.filter { it.kind == CategoryKind.EXPENSE && !it.archived }
    var overall by remember { mutableStateOf(limits[null]?.let { Money.formatPlain(it) }.orEmpty()) }
    val perCategory = remember { mutableStateMapOf<String, String>().also { m -> categories.forEach { c -> m[c.uuid] = limits[c.id]?.let { Money.formatPlain(it) }.orEmpty() } } }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun cents(text: String): Long? = if (text.isBlank()) 0L else Money.parse(text)?.takeIf { it >= 0 }
    val valid = !saving && cents(overall) != null && perCategory.values.all { cents(it) != null }

    fun save() {
        val map = HashMap<String?, Long>()
        map[null] = cents(overall) ?: return
        for ((uuid, text) in perCategory) map[uuid] = cents(text) ?: return
        saving = true
        session.edit(onResult = { r ->
            saving = false
            when (r) {
                is EditResult.Done -> edit.close()
                is EditResult.Rejected -> problem = EditText.problem(r.problem)
            }
        }) { saveBudgetLimitsFrom(period.key, map) }
    }
    val focus = rememberOpeningFocus()
    EditDialogFrame(w("Set budgets", "Imposta i budget"), edit::close, valid, ::save, problem = problem) {
        Text(
            w("Limits apply from ${period.label()} on. Leave a field empty for no budget.", "I limiti valgono da ${period.label()} in poi. Lascia vuoto per nessun budget."),
            style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary,
        )
        MoneyField(overall, { overall = it }, tr("plan_overall_budget"), Modifier.focusRequester(focus), allowZero = true)
        categories.forEach { c ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MoneyField(perCategory[c.uuid].orEmpty(), { perCategory[c.uuid] = it }, c.name, allowZero = true)
            }
        }
    }
}
