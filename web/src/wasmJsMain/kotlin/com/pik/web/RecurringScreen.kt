package com.pik.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pik.app.domain.CategoryKind
import com.pik.app.domain.DateFormats
import com.pik.app.domain.Money
import com.pik.app.domain.RecurrenceUnit
import com.pik.app.domain.RecurringKind
import com.pik.app.domain.RecurringPlanner
import com.pik.app.domain.now
import com.pik.app.snapshot.PikSnapshot
import com.pik.app.snapshot.SnapRule
import com.pik.app.sync.EditResult
import com.pik.app.sync.RecordEditor
import com.pik.app.sync.RuleEdit
import com.pik.app.sync.SyncSchema
import com.pik.app.sync.bool
import com.pik.app.sync.intOrNull
import com.pik.app.sync.long
import com.pik.app.sync.str
import com.pik.app.sync.strOrNull
import kotlinx.datetime.LocalDate

internal object RuleText {
    val add get() = w("Add recurring", "Aggiungi ricorrente")
    val edit get() = w("Edit recurring", "Modifica ricorrente")
    val name get() = w("Name", "Nome")
    val kind get() = w("Kind", "Tipo")
    val start get() = w("Starts on", "Inizia il")
    val every get() = w("Every", "Ogni")
    val week get() = w("Week", "Settimana")
    val month get() = w("Month", "Mese")
    val year get() = w("Year", "Anno")
    val dayOfMonth get() = w("Day of the month (optional)", "Giorno del mese (facoltativo)")
    val ends get() = w("Ends", "Termina")
    val never get() = w("Never", "Mai")
    val onDate get() = w("On a date", "In una data")
    val afterTimes get() = w("After a number of times", "Dopo un numero di volte")
    val times get() = w("Number of times", "Numero di volte")
    val remind get() = w("Remind me the day before", "Ricordamelo il giorno prima")
    val ownedByDebt get() = w("This payment belongs to a debt: amount and day follow the debt.", "Questo pagamento appartiene a un debito: importo e giorno seguono il debito.")
    val due get() = w("Due", "Da fare")
    val nothingDue get() = w("Nothing is due.", "Niente da fare.")
    val confirm get() = w("Confirm", "Conferma")
    val skip get() = w("Skip", "Salta")
    val rules get() = w("All recurring", "Tutti i ricorrenti")
    val empty get() = w("No recurring bills, subscriptions or income yet.", "Ancora nessuna spesa o entrata ricorrente.")
    val finished get() = w("Finished", "Terminato")
    val nextOn get() = w("Next", "Prossimo")
    val deleteRule get() = w("Delete", "Elimina")
    fun everyText(n: Int, unit: RecurrenceUnit) = when (unit) {
        RecurrenceUnit.WEEK -> if (n == 1) w("every week", "ogni settimana") else w("every $n weeks", "ogni $n settimane")
        RecurrenceUnit.MONTH -> if (n == 1) w("every month", "ogni mese") else w("every $n months", "ogni $n mesi")
        RecurrenceUnit.YEAR -> if (n == 1) w("every year", "ogni anno") else w("every $n years", "ogni $n anni")
    }
}

private fun RecurringKind.label(): String = tr(
    when (this) {
        RecurringKind.BILL -> "recurring_kind_bill"
        RecurringKind.SUBSCRIPTION -> "recurring_kind_subscription"
        RecurringKind.INCOME -> "recurring_kind_income"
        RecurringKind.DEBT_PAYMENT -> "recurring_kind_debt_payment"
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecurringScreen(session: Session, snapshot: PikSnapshot, today: LocalDate) {
    val edit = LocalEdit.current
    val due = remember(snapshot, today) { RecurringPlanner.dueItems(snapshot.rules.map { it.facts }, today) }
    val ruleById = remember(snapshot) { snapshot.rules.associateBy { it.id } }
    ScreenColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("recurring_title"), style = MaterialTheme.typography.headlineLarge, color = PikColors.TextPrimary)
            PikPrimaryButton(RuleText.add, { edit?.open(EditDialog.RuleForm(null)) })
        }
        SectionTitle(RuleText.due)
        if (due.isEmpty()) Text(RuleText.nothingDue, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
        else PikCard(Modifier.fillMaxWidth()) {
            due.forEachIndexed { index, item ->
                val rule = ruleById[item.ruleId] ?: return@forEachIndexed
                if (index > 0) Divider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(rule.name, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            (if (item.isOverdue) tr("home_due_overdue") + " · " else "") + DateFormats.shortDate(item.date),
                            style = MaterialTheme.typography.bodySmall, color = if (item.isOverdue) PikColors.Coral else PikColors.TextSecondary,
                        )
                    }
                    Text(Money.format(item.amountCents), style = PikNumbers.Medium, color = PikColors.TextPrimary, maxLines = 1)
                    if (item.isNext) {
                        PikTextButton(RuleText.confirm, { edit?.open(EditDialog.ConfirmDue(rule.uuid, item.date.toString())) })
                        PikTextButton(RuleText.skip, { session.edit { skipOccurrence(rule.uuid) } })
                    }
                }
            }
        }
        SectionTitle(RuleText.rules)
        if (snapshot.rules.isEmpty()) Text(RuleText.empty, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
        else PikCard(Modifier.fillMaxWidth()) {
            snapshot.rules.sortedBy { session.record(SyncSchema.RECURRING_RULES, it.uuid)?.fields?.strOrNull("nextDueDate") }.forEachIndexed { index, rule ->
                if (index > 0) Divider()
                RuleRow(session, rule) { edit?.open(EditDialog.RuleForm(rule.uuid)) }
            }
        }
    }
}

@Composable
private fun RuleRow(session: Session, rule: SnapRule, onClick: () -> Unit) {
    val f = session.record(SyncSchema.RECURRING_RULES, rule.uuid)?.fields
    val next = f?.strOrNull("nextDueDate")?.let { LocalDate.parse(it) }
    val unit = f?.strOrNull("intervalUnit")?.let { runCatching { RecurrenceUnit.valueOf(it) }.getOrNull() } ?: RecurrenceUnit.MONTH
    val sub = listOfNotNull(
        rule.kind.label(), RuleText.everyText(f?.intOrNull("intervalCount") ?: 1, unit),
        if (rule.facts.active && next != null) RuleText.nextOn + " " + DateFormats.shortDate(next) else RuleText.finished,
    ).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().clickableHand(onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconCircle(initialOf(rule.name), if (rule.kind == RecurringKind.INCOME) PikColors.Lime else PikColors.Amber)
        Column(Modifier.weight(1f)) {
            Text(rule.name, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            Money.format(if (rule.kind == RecurringKind.INCOME) rule.amountCents else -rule.amountCents),
            style = PikNumbers.Medium, color = if (rule.kind == RecurringKind.INCOME) PikColors.Income else PikColors.Expense, maxLines = 1,
        )
    }
}

private enum class EndMode { NEVER, ON_DATE, AFTER_TIMES }

/** Add or edit a bill, subscription or recurring income (a debt's own rule only takes account, reminder, note). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RuleForm(session: Session, snapshot: PikSnapshot, edit: EditActions, uuid: String?) {
    val record = uuid?.let { session.record(SyncSchema.RECURRING_RULES, it) }
    if (uuid != null && (record == null || record.deleted)) {
        InfoDialogFrame(RuleText.edit, edit::close) { Text(EditText.problemNotFound, color = PikColors.Coral) }
        return
    }
    val f = record?.fields
    val ownedByDebt = f?.strOrNull("debtUuid") != null
    val accounts = snapshot.accounts.filter { !it.archived || it.uuid == f?.strOrNull("accountUuid") }
    var name by remember { mutableStateOf(f?.strOrNull("name").orEmpty()) }
    var kind by remember { mutableStateOf(f?.strOrNull("kind")?.let { runCatching { RecurringKind.valueOf(it) }.getOrNull() } ?: RecurringKind.BILL) }
    var amount by remember { mutableStateOf(f?.long("amountCents")?.let { Money.formatPlain(it) }.orEmpty()) }
    var account by remember {
        mutableStateOf(f?.strOrNull("accountUuid") ?: session.lastAccountUuid?.takeIf { id -> accounts.any { it.uuid == id } } ?: accounts.firstOrNull()?.uuid)
    }
    var category by remember { mutableStateOf(f?.strOrNull("categoryUuid")) }
    var note by remember { mutableStateOf(f?.strOrNull("note").orEmpty()) }
    var start by remember { mutableStateOf<LocalDate?>(f?.strOrNull("startDate")?.let { LocalDate.parse(it) } ?: LocalDate.now()) }
    var every by remember { mutableStateOf((f?.intOrNull("intervalCount") ?: 1).toString()) }
    var unit by remember { mutableStateOf(f?.strOrNull("intervalUnit")?.let { runCatching { RecurrenceUnit.valueOf(it) }.getOrNull() } ?: RecurrenceUnit.MONTH) }
    var dayText by remember { mutableStateOf(f?.intOrNull("dayOfMonth")?.toString().orEmpty()) }
    var endMode by remember {
        mutableStateOf(if (f?.strOrNull("endDate") != null) EndMode.ON_DATE else if (f?.intOrNull("maxOccurrences") != null) EndMode.AFTER_TIMES else EndMode.NEVER)
    }
    var endDate by remember { mutableStateOf<LocalDate?>(f?.strOrNull("endDate")?.let { LocalDate.parse(it) } ?: LocalDate.now()) }
    var times by remember { mutableStateOf(f?.intOrNull("maxOccurrences")?.toString().orEmpty()) }
    var remind by remember { mutableStateOf(f?.let { runCatching { it.bool("remindDayBefore") }.getOrDefault(false) } ?: false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val cents = Money.parse(amount)?.takeIf { it > 0 }
    val everyN = every.toIntOrNull()?.takeIf { it in 1..RecordEditor.MAX_INTERVAL }
    val timesN = times.toIntOrNull()?.takeIf { it in 1..RecordEditor.MAX_TIMES }
    val dayN = if (dayText.isBlank()) null else dayText.toIntOrNull()?.takeIf { it in 1..31 }
    val endOk = when (endMode) {
        EndMode.NEVER -> true
        EndMode.ON_DATE -> endDate != null && start != null && endDate!! >= start!!
        EndMode.AFTER_TIMES -> timesN != null
    }
    val valid = !saving && account != null && if (ownedByDebt) true else
        name.isNotBlank() && cents != null && everyN != null && start != null && endOk && (dayText.isBlank() || dayN != null)
    val categoryKind = if (kind == RecurringKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
    val categories = snapshot.categories.filter { it.kind == categoryKind && (!it.archived || it.uuid == category) }

    fun save() {
        val input = RuleEdit(
            name = name, kind = kind, amountCents = cents ?: f?.long("amountCents") ?: 0L, accountUuid = account ?: return,
            categoryUuid = category?.takeIf { id -> categories.any { it.uuid == id } }, note = note,
            startDate = start ?: LocalDate.now(), intervalCount = everyN ?: 1, unit = unit,
            dayOfMonth = if (unit == RecurrenceUnit.WEEK) null else dayN,
            endDate = if (endMode == EndMode.ON_DATE) endDate else null,
            maxOccurrences = if (endMode == EndMode.AFTER_TIMES) timesN else null, remindDayBefore = remind,
        )
        saving = true
        problem = null
        session.edit(onResult = { r ->
            saving = false
            when (r) {
                is EditResult.Done -> { session.lastAccountUuid = input.accountUuid; edit.close() }
                is EditResult.Rejected -> problem = EditText.problem(r.problem)
            }
        }) { saveRule(uuid, input, LocalDate.now()) }
    }

    var confirmDelete by remember { mutableStateOf(false) }
    val focus = rememberOpeningFocus()
    EditDialogFrame(
        title = if (uuid == null) RuleText.add else RuleText.edit,
        onDismiss = edit::close, canSave = valid, onSave = ::save, problem = problem,
        extraButtons = {
            if (uuid != null && !ownedByDebt) {
                if (confirmDelete) PikPrimaryButton(EditText.confirmDelete, { session.edit(onResult = { if (it is EditResult.Done) edit.close() }) { deleteRule(uuid) } })
                else PikTextButton(RuleText.deleteRule, { confirmDelete = true })
            }
        },
    ) {
        if (ownedByDebt) {
            Text(f?.strOrNull("name").orEmpty(), style = MaterialTheme.typography.titleMedium, color = PikColors.TextPrimary)
            Text(RuleText.ownedByDebt, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
        } else {
            OutlinedTextField(
                name, { name = it.take(RecordEditor.MAX_DEBT_NAME) }, Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(RuleText.name) }, singleLine = true, shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
            )
            FieldLabel(RuleText.kind)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(RecurringKind.BILL, RecurringKind.SUBSCRIPTION, RecurringKind.INCOME).forEach { k ->
                    PikFilterChip(k.label(), k == kind, { kind = k; category = null })
                }
            }
            MoneyField(amount, { amount = it }, EditText.amount)
        }
        AccountChips(accounts, account, { account = it })
        if (!ownedByDebt) {
            CategoryChips(categories, category, { category = it }, allowNone = true)
            DateEntry(start, { start = it })
            OutlinedTextField(
                every, { every = it.filter(Char::isDigit).take(3) }, Modifier.fillMaxWidth(),
                label = { Text(RuleText.every) }, singleLine = true, isError = everyN == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PikFilterChip(RuleText.week, unit == RecurrenceUnit.WEEK, { unit = RecurrenceUnit.WEEK })
                PikFilterChip(RuleText.month, unit == RecurrenceUnit.MONTH, { unit = RecurrenceUnit.MONTH })
                PikFilterChip(RuleText.year, unit == RecurrenceUnit.YEAR, { unit = RecurrenceUnit.YEAR })
            }
            if (unit != RecurrenceUnit.WEEK) {
                OutlinedTextField(
                    dayText, { dayText = it.filter(Char::isDigit).take(2) }, Modifier.fillMaxWidth(),
                    label = { Text(RuleText.dayOfMonth) }, singleLine = true, isError = dayText.isNotBlank() && dayN == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
                )
            }
            FieldLabel(RuleText.ends)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PikFilterChip(RuleText.never, endMode == EndMode.NEVER, { endMode = EndMode.NEVER })
                PikFilterChip(RuleText.onDate, endMode == EndMode.ON_DATE, { endMode = EndMode.ON_DATE })
                PikFilterChip(RuleText.afterTimes, endMode == EndMode.AFTER_TIMES, { endMode = EndMode.AFTER_TIMES })
            }
            if (endMode == EndMode.ON_DATE) DateEntry(endDate, { endDate = it })
            if (endMode == EndMode.AFTER_TIMES) {
                OutlinedTextField(
                    times, { times = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(),
                    label = { Text(RuleText.times) }, singleLine = true, isError = timesN == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
                )
            }
        }
        NoteField(note, { note = it })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(remind, { remind = it }, colors = SwitchDefaults.colors(checkedTrackColor = PikColors.Lime, checkedThumbColor = PikColors.OnLime))
            Text(RuleText.remind, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextPrimary)
        }
    }
}

/** Confirm the next occurrence of a rule: the amount and account can be changed, the date is the occurrence's. */
@Composable
fun ConfirmDueForm(session: Session, snapshot: PikSnapshot, edit: EditActions, ruleUuid: String, dateIso: String) {
    val rule = snapshot.rules.firstOrNull { it.uuid == ruleUuid }
    val f = session.record(SyncSchema.RECURRING_RULES, ruleUuid)?.fields
    if (rule == null || f == null) {
        InfoDialogFrame(RuleText.confirm, edit::close) { Text(EditText.problemNotFound, color = PikColors.Coral) }
        return
    }
    val accounts = snapshot.accounts.filter { !it.archived || it.uuid == f.str("accountUuid") }
    var amount by remember { mutableStateOf(Money.formatPlain(rule.amountCents)) }
    var account by remember { mutableStateOf<String?>(f.str("accountUuid")) }
    var date by remember { mutableStateOf<LocalDate?>(LocalDate.parse(dateIso)) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val cents = Money.parse(amount)?.takeIf { it > 0 }
    val canSave = !saving && cents != null && account != null && date != null
    fun save() {
        saving = true
        session.edit(onResult = { r ->
            saving = false
            when (r) {
                is EditResult.Done -> edit.close()
                is EditResult.Rejected -> problem = EditText.problem(r.problem)
            }
        }) { confirmOccurrence(ruleUuid, cents ?: 0L, account ?: "", date ?: LocalDate.now()) }
    }
    val focus = rememberOpeningFocus()
    EditDialogFrame(rule.name, edit::close, canSave, ::save, RuleText.confirm, problem = problem) {
        MoneyField(amount, { amount = it }, EditText.amount, Modifier.focusRequester(focus))
        AccountChips(accounts, account, { account = it })
        DateEntry(date, { date = it })
    }
}
