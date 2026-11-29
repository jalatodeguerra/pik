package com.pik.web

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pik.app.domain.Amortization
import com.pik.app.domain.Apr
import com.pik.app.domain.YearMonth
import com.pik.app.domain.DateFormats
import com.pik.app.domain.DebtEntryType
import com.pik.app.domain.DebtType
import com.pik.app.domain.Money
import com.pik.app.domain.now
import com.pik.app.snapshot.PikReports
import com.pik.app.snapshot.PikSnapshot
import com.pik.app.sync.DebtEdit
import com.pik.app.sync.EditResult
import com.pik.app.sync.RecordEditor
import com.pik.app.sync.SyncSchema
import com.pik.app.sync.strOrNull
import kotlinx.datetime.LocalDate

private fun DebtType.labelKey(): String = when (this) {
    DebtType.CAR_LOAN -> "debt_type_car_loan"
    DebtType.PERSONAL_LOAN -> "debt_type_personal_loan"
    DebtType.MORTGAGE -> "debt_type_mortgage"
    DebtType.CONSUMER_CREDIT -> "debt_type_consumer_credit"
    DebtType.STUDENT_LOAN -> "debt_type_student_loan"
    DebtType.FAMILY_FRIENDS -> "debt_type_family_friends"
    DebtType.OTHER -> "debt_type_other"
}

internal object DebtText {
    val add get() = w("Add debt", "Aggiungi debito")
    val edit get() = w("Edit debt", "Modifica debito")
    val name get() = w("Name", "Nome")
    val balance get() = w("What you owe now", "Quanto devi adesso")
    val original get() = w("Original amount (optional)", "Importo originale (facoltativo)")
    val tan get() = w("TAN, interest rate % per year", "TAN, tasso di interesse % annuo")
    val taeg get() = w("TAEG % (optional)", "TAEG % (facoltativo)")
    val minPayment get() = w("Monthly instalment / minimum payment", "Rata mensile / pagamento minimo")
    val dueDay get() = w("Due day of the month (1-28)", "Giorno di scadenza (1-28)")
    val total get() = w("Total number of instalments (optional)", "Numero totale di rate (facoltativo)")
    val paidBefore get() = w("Instalments paid before Pik", "Rate pagate prima di Pik")
    val track get() = w("Remind me and track this payment", "Ricordami e traccia questo pagamento")
    val logPayment get() = w("Log payment", "Registra pagamento")
    val addEntry get() = w("Add interest or fee", "Aggiungi interessi o commissioni")
    val interest get() = w("Interest", "Interessi")
    val fee get() = w("Fee", "Commissione")
    val archive get() = w("Archive", "Archivia")
    val unarchive get() = w("Unarchive", "Ripristina")
    val history get() = w("History", "Storico")
    val noHistory get() = w("Nothing logged yet.", "Ancora nulla di registrato.")
    val remaining get() = w("Still owed", "Ancora da pagare")
    val payment get() = w("Payment", "Pagamento")
    val invalid get() = w("Check the numbers in red.", "Controlla i numeri in rosso.")
    val firstRata get() = w("First rata month (optional)", "Primo mese di rata (facoltativo)")
    val firstRataYear get() = w("Year of the first rata", "Anno della prima rata")
    val firstRataHint get() = w(
        "Fills \"Instalments paid before Pik\" with the instalments already due.",
        "Compila \"Rate pagate prima di Pik\" con le rate già scadute.",
    )
    val calculated get() = w(
        "Calculated from the loan details — you can change it, e.g. to the residual debt on your bank statement",
        "Calcolato dai dati del prestito — puoi modificarlo, ad es. con il debito residuo dell'estratto conto",
    )
    val recalculate get() = w("Recalculate", "Ricalcola")
    val deleteDebt get() = w("Delete debt", "Elimina debito")
}

/** Add or edit a debt, like the phone's debt screen (including "remind me and track this payment"). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DebtForm(session: Session, snapshot: PikSnapshot, edit: EditActions, uuid: String?) {
    val existing = uuid?.let { id -> snapshot.debts.firstOrNull { it.uuid == id } }
    if (uuid != null && existing == null) {
        InfoDialogFrame(DebtText.edit, edit::close) { Text(EditText.problemNotFound, color = PikColors.Coral) }
        return
    }
    val hasRule = existing != null && snapshot.rules.any { rule ->
        session.record(SyncSchema.RECURRING_RULES, rule.uuid)?.fields?.strOrNull("debtUuid") == existing.uuid
    }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var balance by remember { mutableStateOf(existing?.let { Money.formatPlain(it.startingBalanceCents) }.orEmpty()) }
    var original by remember { mutableStateOf(existing?.originalAmountCents?.let { Money.formatPlain(it) }.orEmpty()) }
    var type by remember { mutableStateOf(existing?.type ?: DebtType.OTHER) }
    var tan by remember { mutableStateOf(existing?.let { Apr.formatPlain(it.aprBasisPoints) }.orEmpty()) }
    var taeg by remember { mutableStateOf(existing?.taegBasisPoints?.let { Apr.formatPlain(it) }.orEmpty()) }
    var total by remember { mutableStateOf(existing?.totalInstallments?.toString().orEmpty()) }
    var paidBefore by remember { mutableStateOf(existing?.installmentsPaidBefore?.toString().orEmpty()) }
    var minPayment by remember { mutableStateOf(existing?.let { Money.formatPlain(it.minPaymentCents) }.orEmpty()) }
    var dueDay by remember { mutableStateOf((existing?.dueDay ?: LocalDate.now().dayOfMonth.coerceIn(1, 28)).toString()) }
    var track by remember { mutableStateOf(if (existing == null) true else hasRule) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    // Not stored: only fills "paid before Pik". Hidden when payments are already logged for this debt.
    var firstMonth by remember { mutableStateOf<Int?>(null) }
    var firstYear by remember { mutableStateOf(LocalDate.now().year.toString()) }
    // Calculated values follow the loan details until typed over (or Recalculate). An existing debt keeps its numbers.
    var balanceAuto by remember { mutableStateOf(existing == null) }
    var minAuto by remember { mutableStateOf(existing == null) }
    val hasLoggedPayments = existing != null && snapshot.transactions.any { it.debtId == existing.id }

    val balanceC = Money.parse(balance)?.takeIf { it >= 0 }
    val originalC = if (original.isBlank()) null else Money.parse(original)?.takeIf { it >= 0 }
    val tanBp = Apr.parse(tan)
    val taegBp = if (taeg.isBlank()) null else Apr.parse(taeg)
    val minC = if (minPayment.isBlank()) 0L else Money.parse(minPayment)?.takeIf { it >= 0 }
    val totalN = if (total.isBlank()) null else total.toIntOrNull()?.takeIf { it in 1..RecordEditor.MAX_INSTALMENTS }
    val paidN = if (paidBefore.isBlank()) null else paidBefore.toIntOrNull()?.takeIf { it in 0..RecordEditor.MAX_INSTALMENTS }
    val day = dueDay.toIntOrNull()?.takeIf { it in 1..28 }
    val hasInstalments = type.hasInstalments
    val totalOk = !hasInstalments || total.isBlank() || totalN != null
    val paidOk = !hasInstalments || totalN == null || paidBefore.isBlank() || (paidN != null && paidN <= totalN)
    val valid = !saving && name.isNotBlank() && balanceC != null && (original.isBlank() || originalC != null) && tanBp != null &&
        (taeg.isBlank() || taegBp != null) && minC != null && day != null && totalOk && paidOk

    val suggestedBalance = Amortization.suggestedBalance(
        originalCents = originalC, tanBasisPoints = tanBp, total = if (hasInstalments) totalN else null,
        paidBefore = if (paidBefore.isBlank()) 0 else paidN,
    )
    val suggestedMin = Amortization.suggestedPayment(originalC, tanBp, if (hasInstalments) totalN else null)
    val firstYearN = firstYear.toIntOrNull()?.takeIf { it in 1950..2100 }
    LaunchedEffect(firstMonth, firstYearN, totalN, day) {
        val m = firstMonth
        if (m != null && firstYearN != null && totalN != null) {
            paidBefore = Amortization.installmentsPaidSince(YearMonth(firstYearN, m), LocalDate.now(), day ?: 1, totalN).toString()
        }
    }
    LaunchedEffect(suggestedBalance, balanceAuto) {
        if (balanceAuto && suggestedBalance != null) balance = Money.formatPlain(suggestedBalance)
    }
    LaunchedEffect(suggestedMin, minAuto) {
        if (minAuto && suggestedMin != null && suggestedMin > 0L) minPayment = Money.formatPlain(suggestedMin)
    }

    fun save() {
        val input = DebtEdit(
            name = name, startingBalanceCents = balanceC ?: return, originalAmountCents = originalC, tanBasisPoints = tanBp ?: return,
            taegBasisPoints = taegBp, type = type, minPaymentCents = minC ?: return, dueDay = day ?: return,
            totalInstallments = if (hasInstalments) totalN else null,
            installmentsPaidBefore = if (hasInstalments && totalN != null) (paidN ?: 0) else null,
        )
        val wantRule = track && input.minPaymentCents > 0L
        val account = session.lastAccountUuid?.takeIf { id -> snapshot.accounts.any { it.uuid == id && !it.archived } }
            ?: snapshot.accounts.firstOrNull { !it.archived }?.uuid
        saving = true
        problem = null
        session.edit(onResult = { result ->
            saving = false
            when (result) {
                is EditResult.Done -> edit.close()
                is EditResult.Rejected -> problem = EditText.problem(result.problem)
            }
        }) {
            val saved = saveDebt(uuid, input)
            val debtUuid = (saved as? EditResult.Done)?.uuid
            if (debtUuid == null || account == null) {
                saved
            } else {
                val rule = syncDebtRule(debtUuid, wantRule, account, LocalDate.now())
                if (saved is EditResult.Done && rule is EditResult.Done) EditResult.Done(saved.changed + rule.changed, debtUuid) else saved
            }
        }
    }

    val focus = rememberOpeningFocus()
    EditDialogFrame(
        title = if (uuid == null) DebtText.add else DebtText.edit,
        onDismiss = edit::close, canSave = valid, onSave = ::save, problem = problem,
    ) {
        OutlinedTextField(
            name, { name = it.take(RecordEditor.MAX_DEBT_NAME) }, Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text(DebtText.name) }, singleLine = true, shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
        )
        MoneyField(balance, { balance = it; balanceAuto = false }, DebtText.balance, allowZero = true)
        if (balanceAuto && suggestedBalance != null) {
            Text(DebtText.calculated, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
        } else if (suggestedBalance != null) {
            PikTextButton(DebtText.recalculate, { balanceAuto = true; balance = Money.formatPlain(suggestedBalance) })
        }
        MoneyField(original, { original = it }, DebtText.original, allowZero = true)
        FieldLabel(w("Type", "Tipo"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DebtType.entries.forEach { option -> PikFilterChip(tr(option.labelKey()), option == type, { type = option }) }
        }
        PercentField(tan, { tan = it }, DebtText.tan, tan.isNotBlank() && tanBp == null)
        PercentField(taeg, { taeg = it }, DebtText.taeg, taeg.isNotBlank() && taegBp == null)
        MoneyField(minPayment, { minPayment = it; minAuto = false }, DebtText.minPayment, allowZero = true)
        if (minAuto && suggestedMin != null && suggestedMin > 0L) {
            Text(DebtText.calculated, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
        } else if (suggestedMin != null && suggestedMin > 0L) {
            PikTextButton(DebtText.recalculate, { minAuto = true; minPayment = Money.formatPlain(suggestedMin) })
        }
        IntField(dueDay, { dueDay = it }, DebtText.dueDay, day == null)
        if (hasInstalments) {
            IntField(total, { total = it }, DebtText.total, !totalOk)
            if (totalN != null && !hasLoggedPayments) {
                FieldLabel(DebtText.firstRata)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (m in 1..12) {
                        PikFilterChip(
                            DateFormats.monthShort(YearMonth(2000, m)), firstMonth == m,
                            { firstMonth = if (firstMonth == m) null else m },
                        )
                    }
                }
                if (firstMonth != null) {
                    IntField(firstYear, { firstYear = it }, DebtText.firstRataYear, firstYearN == null)
                    Text(DebtText.firstRataHint, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
                }
            }
            if (totalN != null) IntField(paidBefore, { paidBefore = it }, DebtText.paidBefore, !paidOk)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = track, onCheckedChange = { track = it },
                colors = SwitchDefaults.colors(checkedTrackColor = PikColors.Lime, checkedThumbColor = PikColors.OnLime),
            )
            Text(DebtText.track, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextPrimary)
        }
        if (!valid && !saving) Text(DebtText.invalid, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
    }
}

@Composable
private fun PercentField(value: String, onValueChange: (String) -> Unit, label: String, error: Boolean) {
    OutlinedTextField(
        value = value, onValueChange = { onValueChange(it.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(6)) },
        modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = error,
        suffix = { Text("%") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
    )
}

@Composable
private fun IntField(value: String, onValueChange: (String) -> Unit, label: String, error: Boolean) {
    OutlinedTextField(
        value = value, onValueChange = { onValueChange(it.filter(Char::isDigit).take(4)) },
        modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = error,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
    )
}

/** "Log payment": an expense from an account that lowers the debt (no category). */
@Composable
fun PaymentForm(session: Session, snapshot: PikSnapshot, edit: EditActions, debtUuid: String) {
    val line = PikReports.debtLines(snapshot).firstOrNull { it.debt.uuid == debtUuid }
    if (line == null) {
        InfoDialogFrame(DebtText.logPayment, edit::close) { Text(EditText.problemNotFound, color = PikColors.Coral) }
        return
    }
    val accounts = snapshot.accounts.filter { !it.archived }
    var amount by remember { mutableStateOf(if (line.debt.minPaymentCents > 0) Money.formatPlain(line.debt.minPaymentCents) else "") }
    var account by remember {
        mutableStateOf(session.lastAccountUuid?.takeIf { id -> accounts.any { it.uuid == id } } ?: accounts.firstOrNull()?.uuid)
    }
    var date by remember { mutableStateOf<LocalDate?>(LocalDate.now()) }
    var note by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val cents = Money.parse(amount)?.takeIf { it > 0 }
    val canSave = !saving && cents != null && account != null && date != null
    fun save() {
        saving = true
        session.edit(onResult = { r ->
            saving = false
            when (r) {
                is EditResult.Done -> { session.lastAccountUuid = account; edit.close() }
                is EditResult.Rejected -> problem = EditText.problem(r.problem)
            }
        }) { logDebtPayment(debtUuid, account ?: "", cents ?: 0L, date ?: LocalDate.now(), note) }
    }
    val focus = rememberOpeningFocus()
    EditDialogFrame(tr("transaction_debt_payment_named", line.debt.name), edit::close, canSave, ::save, problem = problem) {
        MoneyField(amount, { amount = it }, EditText.amount, Modifier.focusRequester(focus))
        AccountChips(accounts, account, { account = it })
        DateEntry(date, { date = it })
        NoteField(note, { note = it })
    }
}

/** "Add interest or fee": what the lender charged; a positive entry that raises the debt. */
@Composable
fun DebtEntryForm(session: Session, snapshot: PikSnapshot, edit: EditActions, debtUuid: String) {
    val debt = snapshot.debts.firstOrNull { it.uuid == debtUuid }
    if (debt == null) {
        InfoDialogFrame(DebtText.addEntry, edit::close) { Text(EditText.problemNotFound, color = PikColors.Coral) }
        return
    }
    var typeIndex by remember { mutableStateOf(0) }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf<LocalDate?>(LocalDate.now()) }
    var note by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val cents = Money.parse(amount)?.takeIf { it > 0 }
    val canSave = !saving && cents != null && date != null
    fun save() {
        saving = true
        session.edit(onResult = { r ->
            saving = false
            when (r) {
                is EditResult.Done -> edit.close()
                is EditResult.Rejected -> problem = EditText.problem(r.problem)
            }
        }) {
            addDebtEntry(debtUuid, if (typeIndex == 0) DebtEntryType.INTEREST else DebtEntryType.FEE, cents ?: 0L, date ?: LocalDate.now(), note)
        }
    }
    val focus = rememberOpeningFocus()
    EditDialogFrame(DebtText.addEntry + " · " + debt.name, edit::close, canSave, ::save, problem = problem) {
        PikSegmented(listOf(DebtText.interest, DebtText.fee), typeIndex, { typeIndex = it }, Modifier.fillMaxWidth())
        MoneyField(amount, { amount = it }, EditText.amount, Modifier.focusRequester(focus))
        DateEntry(date, { date = it })
        NoteField(note, { note = it })
    }
}

/** A debt with its history; payments and entries can be deleted here, payments edited. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DebtDetail(session: Session, snapshot: PikSnapshot, edit: EditActions, uuid: String) {
    val line = PikReports.debtLines(snapshot).firstOrNull { it.debt.uuid == uuid }
    if (line == null) {
        InfoDialogFrame(DebtText.edit, edit::close) { Text(EditText.problemNotFound, color = PikColors.Coral) }
        return
    }
    val debt = line.debt
    var confirmDelete by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val payments = snapshot.transactions.filter { it.debtId == debt.id && it.type == com.pik.app.domain.TransactionType.EXPENSE }
    val entries = snapshot.debtEntries.filter { it.debtId == debt.id }
    data class Item(val date: LocalDate, val createdAt: Long, val title: String, val cents: Long, val onDelete: () -> Unit, val onEdit: (() -> Unit)?)
    val items = (payments.map { p ->
        Item(p.date, p.createdAt, DebtText.payment + (snapshot.accountsById[p.accountId]?.name?.let { " · $it" } ?: ""), -p.amountCents,
            { session.edit { deleteTransaction(p.uuid) } }, { edit.editTransaction(p.uuid) })
    } + entries.map { e ->
        val title = when (e.type) {
            DebtEntryType.INTEREST -> DebtText.interest
            DebtEntryType.FEE -> DebtText.fee
            DebtEntryType.ADJUSTMENT -> tr("transaction_adjustment")
        }
        Item(e.date, e.createdAt, title + (e.note.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), e.amountCents,
            { session.edit { deleteDebtEntry(e.uuid) } }, null)
    }).sortedWith(compareByDescending<Item> { it.date }.thenByDescending { it.createdAt })
    val archived = debt.archived

    InfoDialogFrame(
        title = debt.name,
        onDismiss = edit::close,
        buttons = {
            PikTextButton(DebtText.logPayment, { edit.open(EditDialog.Payment(uuid)) })
            PikTextButton(DebtText.addEntry, { edit.open(EditDialog.DebtEntry(uuid)) })
            PikTextButton(DebtText.edit, { edit.open(EditDialog.DebtForm(uuid)) })
            PikTextButton(if (archived) DebtText.unarchive else DebtText.archive, {
                session.edit { setDebtArchived(uuid, !archived, LocalDate.now()) }
            })
            if (confirmDelete) {
                PikPrimaryButton(EditText.confirmDelete, {
                    session.edit(onResult = { r ->
                        when (r) {
                            is EditResult.Done -> edit.close()
                            is EditResult.Rejected -> { problem = EditText.problem(r.problem); confirmDelete = false }
                        }
                    }) { deleteDebt(uuid) }
                })
            } else {
                PikTextButton(DebtText.deleteDebt, { confirmDelete = true })
            }
        },
    ) {
        Text(DebtText.remaining, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
        Text(Money.format(line.remainingCents), style = PikNumbers.Large, color = PikColors.Blue)
        if (problem != null) Text(problem!!, style = MaterialTheme.typography.bodyMedium, color = PikColors.Coral)
        Text(DebtText.history, style = MaterialTheme.typography.titleMedium, color = PikColors.TextPrimary)
        if (items.isEmpty()) Text(DebtText.noHistory, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
        items.forEach { item ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextPrimary, maxLines = 1)
                    Text(DateFormats.shortDate(item.date), style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
                }
                Text(Money.format(item.cents, showPlusSign = true), style = PikNumbers.Medium, color = if (item.cents < 0) PikColors.Income else PikColors.Expense, maxLines = 1)
                if (item.onEdit != null) PikTextButton(w("Edit", "Modifica"), item.onEdit)
                PikTextButton("✕", item.onDelete)
            }
        }
    }
}
