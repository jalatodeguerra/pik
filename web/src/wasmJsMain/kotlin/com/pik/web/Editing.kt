package com.pik.web

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pik.app.domain.AmountInput
import com.pik.app.domain.Money
import com.pik.app.domain.minusDays
import com.pik.app.domain.now
import com.pik.app.domain.plusDays
import com.pik.app.snapshot.SnapAccount
import com.pik.app.snapshot.SnapCategory
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.datetime.LocalDate

/** Which edit form is open. Only one at a time. */
sealed interface EditDialog {
    /** [uuid] null adds a transaction. [debtUuid] preselects "pay this debt" for a new payment. */
    data class Transaction(val uuid: String?, val type: com.pik.app.domain.TransactionType? = null) : EditDialog
    data class DebtForm(val uuid: String?) : EditDialog
    data class DebtDetail(val uuid: String) : EditDialog
    data class Payment(val debtUuid: String) : EditDialog
    data class DebtEntry(val debtUuid: String) : EditDialog
    data object Budgets : EditDialog
    data class RuleForm(val uuid: String?) : EditDialog
    data class ConfirmDue(val ruleUuid: String, val dateIso: String) : EditDialog
    data class ConfirmImport(val itemUuid: String) : EditDialog
}

/** What the screens can ask for: open a form. The forms close themselves when saved. */
class EditActions(val session: Session) {
    var dialog by mutableStateOf<EditDialog?>(null)
        private set

    fun open(dialog: EditDialog) {
        this.dialog = dialog
    }

    fun close() {
        dialog = null
    }

    fun newTransaction() = open(EditDialog.Transaction(null))
    fun editTransaction(uuid: String) = open(EditDialog.Transaction(uuid))
}

val LocalEdit = staticCompositionLocalOf<EditActions?> { null }

/** Texts of the editing forms (the phone's own strings are not part of the web build). */
internal object EditText {
    val newTransaction get() = w("New transaction", "Nuovo movimento")
    val editTransaction get() = w("Edit transaction", "Modifica movimento")
    val amount get() = w("Amount", "Importo")
    val date get() = w("Date", "Data")
    val dateHint get() = w("dd/mm/yyyy", "gg/mm/aaaa")
    val today get() = w("Today", "Oggi")
    val yesterday get() = w("Yesterday", "Ieri")
    val account get() = w("Account", "Conto")
    val fromAccount get() = w("From", "Da")
    val toAccount get() = w("To", "A")
    val category get() = w("Category", "Categoria")
    val note get() = w("Note", "Nota")
    val save get() = tr("action_save")
    val cancel get() = tr("action_cancel")
    val delete get() = w("Delete", "Elimina")
    val confirmDelete get() = w("Press again to delete", "Premi ancora per eliminare")
    val saveAndAnother get() = w("Save and add another", "Salva e aggiungi un altro")
    val keypad get() = w("Keypad", "Tastierino")
    val hintKeys get() = w("Enter saves, Esc cancels", "Invio salva, Esc annulla")
    val newShortcut get() = w("New transaction (N)", "Nuovo movimento (N)")
    val adjustmentInfo get() = w(
        "A balance adjustment can only be deleted here. Edit it on the phone.",
        "Un aggiustamento del saldo si può solo eliminare qui. Modificalo dal telefono.",
    )
    val debtPaymentInfo get() = w("This is a debt payment.", "Questo è un pagamento di un debito.")
    val problemInvalid get() = w("Please check the amount, accounts and category.", "Controlla importo, conti e categoria.")
    val problemNotFound get() = w("This item was changed or deleted on another device.", "Questo elemento è stato modificato o eliminato su un altro dispositivo.")
    val problemHasPayments get() = w("A debt with payments cannot be deleted. Archive it instead.", "Un debito con pagamenti non si può eliminare. Archivialo.")
    val problemNeedsCategory get() = w("Choose a category.", "Scegli una categoria.")
    val problemNeedsAccount get() = w("Choose an account.", "Scegli un conto.")
    val problemNotPending get() = w("Already handled.", "Già gestito.")
    val noAccounts get() = w("No accounts yet. Add one in the Pik app on your phone.", "Nessun conto. Aggiungine uno nell'app Pik sul telefono.")
    val saving get() = w("Saving…", "Salvataggio…")
    val saved get() = w("Saved to Drive", "Salvato su Drive")
    val failed get() = w("Not saved:", "Non salvato:")
    val retry get() = w("Retry", "Riprova")
    val signInAgain get() = w("Sign in again", "Accedi di nuovo")
    fun unsavedCount(n: Int) = w("$n change(s) not on Drive yet", "$n modifica/modifiche non ancora su Drive")

    fun problem(p: com.pik.app.sync.EditProblem): String = when (p) {
        com.pik.app.sync.EditProblem.NOT_FOUND -> problemNotFound
        com.pik.app.sync.EditProblem.DEBT_HAS_PAYMENTS -> problemHasPayments
        com.pik.app.sync.EditProblem.NEEDS_CATEGORY -> problemNeedsCategory
        com.pik.app.sync.EditProblem.NEEDS_ACCOUNT -> problemNeedsAccount
        com.pik.app.sync.EditProblem.NOT_PENDING -> problemNotPending
        com.pik.app.sync.EditProblem.ADJUSTMENT_NOT_EDITABLE -> adjustmentInfo
        com.pik.app.sync.EditProblem.INVALID -> problemInvalid
    }
}

/**
 * The frame of every form: a card in a dialog with a title, a scrolling body and the buttons. Enter saves (when
 * [canSave]) and Esc cancels, so a form can be driven from the keyboard alone.
 */
@Composable
fun EditDialogFrame(
    title: String,
    onDismiss: () -> Unit,
    canSave: Boolean,
    onSave: () -> Unit,
    saveLabel: String = EditText.save,
    extraButtons: @Composable () -> Unit = {},
    problem: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PikCard(
            Modifier
                .padding(16.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Escape -> { onDismiss(); true }
                        Key.Enter, Key.NumPadEnter -> if (canSave) { onSave(); true } else false
                        else -> false
                    }
                },
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary)
                Column(
                    Modifier.weight(1f, fill = false).heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
                if (problem != null) Text(problem, style = MaterialTheme.typography.bodyMedium, color = PikColors.Coral)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    Box(Modifier.weight(1f)) { extraButtons() }
                    PikTextButton(EditText.cancel, onDismiss)
                    PikPrimaryButton(saveLabel, onClick = onSave, enabled = canSave)
                }
            }
        }
    }
}

/** A dialog without a save button (details, confirmations): Esc closes it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InfoDialogFrame(
    title: String,
    onDismiss: () -> Unit,
    buttons: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PikCard(
            Modifier
                .padding(16.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) { onDismiss(); true } else false
                },
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary)
                Column(
                    Modifier.weight(1f, fill = false).heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    buttons()
                    PikTextButton(tr("action_close"), onDismiss)
                }
            }
        }
    }
}

@Composable
fun FieldLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = PikColors.TextSecondary)
}

/** A money field in the Italian style ("1.234,56"): the text is parsed with the phone's [Money.parse]. */
@Composable
fun MoneyField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    allowZero: Boolean = false,
    optional: Boolean = false,
) {
    val parsed = Money.parse(value)
    val bad = value.isNotBlank() && (parsed == null || parsed < 0 || (!allowZero && parsed == 0L))
    // An existing amount opens selected, so typing replaces it.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(0, value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    OutlinedTextField(
        value = field,
        onValueChange = { v ->
            val clean = v.text.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(14)
            field = if (clean == v.text) v else TextFieldValue(clean, TextRange(clean.length))
            onValueChange(clean)
        },
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        suffix = { Text(Money.CURRENCY_SYMBOL) },
        isError = bad,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        shape = RoundedCornerShape(16.dp),
        colors = pikTextFieldColors(),
    )
}

@Composable
fun NoteField(value: String, onValueChange: (String) -> Unit, label: String = EditText.note, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.take(com.pik.app.sync.RecordEditor.MAX_NOTE)) },
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        colors = pikTextFieldColors(),
    )
}

/**
 * The phone's amount input for the keyboard: type the amount the Italian way ("1.234,56" or "12,5"; a lone dot
 * followed by one or two digits is a decimal point, as [Money.parse] reads it). The formatted amount is shown below
 * the field. The keypad below does the same with the mouse (digits, comma, backspace).
 */
@Composable
fun AmountEntry(
    text: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    showKeypad: Boolean,
) {
    val cents = Money.parse(text)
    val bad = text.isNotBlank() && (cents == null || cents <= 0 || cents > AmountInput.MAX_CENTS)
    // An existing amount opens selected, so typing replaces it. The keypad changes [text] from outside.
    var value by remember { mutableStateOf(TextFieldValue(text, TextRange(0, text.length))) }
    LaunchedEffect(text) { if (value.text != text) value = TextFieldValue(text, TextRange(text.length)) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { v ->
                val clean = v.text.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(14)
                value = if (clean == v.text) v else TextFieldValue(clean, TextRange(clean.length))
                onChange(clean)
            },
            modifier = Modifier.fillMaxWidth().let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
            label = { Text(EditText.amount) },
            placeholder = { Text("0,00") },
            singleLine = true,
            suffix = { Text(Money.CURRENCY_SYMBOL) },
            isError = bad,
            supportingText = { if (cents != null && !bad) Text(Money.format(cents)) },
            textStyle = MaterialTheme.typography.headlineMedium,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            shape = RoundedCornerShape(16.dp),
            colors = pikTextFieldColors(),
        )
        if (showKeypad) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("123", "456", "789").forEach { keys ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        keys.forEach { c -> KeypadKey(c.toString(), Modifier.weight(1f)) { onChange((text + c).take(14)) } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KeypadKey(",", Modifier.weight(1f)) { if (',' !in text) onChange(if (text.isEmpty()) "0," else "$text,") }
                    KeypadKey("0", Modifier.weight(1f)) { onChange((text + "0").take(14)) }
                    KeypadKey("⌫", Modifier.weight(1f)) { onChange(text.dropLast(1)) }
                }
            }
        }
    }
}

@Composable
private fun KeypadKey(label: String, modifier: Modifier, onClick: () -> Unit) {
    PikSecondaryButton(label, onClick, modifier.height(44.dp))
}

/** The cents of an amount text, or null when it is not a valid amount above zero (up to 9.999.999,99). */
internal fun amountCents(text: String): Long? = Money.parse(text)?.takeIf { it in 1..AmountInput.MAX_CENTS }

/** "dd/mm/yyyy" (also "yyyy-mm-dd"), with Today / Yesterday / minus and plus one day. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DateEntry(date: LocalDate?, onChange: (LocalDate?) -> Unit, modifier: Modifier = Modifier) {
    var text by remember { mutableStateOf(date?.let { formatDay(it) } ?: "") }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it.take(10)
                onChange(parseDay(text))
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(EditText.date) },
            placeholder = { Text(EditText.dateHint) },
            singleLine = true,
            isError = text.isNotBlank() && parseDay(text) == null,
            shape = RoundedCornerShape(16.dp),
            colors = pikTextFieldColors(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val today = LocalDate.now()
            fun set(d: LocalDate) { text = formatDay(d); onChange(d) }
            PikFilterChip(EditText.today, date == today, { set(today) })
            PikFilterChip(EditText.yesterday, date == today.minusDays(1), { set(today.minusDays(1)) })
            PikFilterChip("−1", false, { set((date ?: today).minusDays(1)) })
            PikFilterChip("+1", false, { set((date ?: today).plusDays(1)) })
        }
    }
}

internal fun formatDay(d: LocalDate): String =
    d.dayOfMonth.toString().padStart(2, '0') + "/" + d.monthNumber.toString().padStart(2, '0') + "/" + d.year.toString().padStart(4, '0')

internal fun parseDay(text: String): LocalDate? {
    val t = text.trim()
    val iso = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""").matchEntire(t)
    val it = Regex("""(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{4})""").matchEntire(t)
    val (y, m, d) = when {
        iso != null -> Triple(iso.groupValues[1], iso.groupValues[2], iso.groupValues[3])
        it != null -> Triple(it.groupValues[3], it.groupValues[2], it.groupValues[1])
        else -> return null
    }
    return try {
        LocalDate(y.toInt(), m.toInt(), d.toInt())
    } catch (e: IllegalArgumentException) {
        null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountChips(accounts: List<SnapAccount>, selected: String?, onSelect: (String) -> Unit, label: String = EditText.account) {
    FieldLabel(label)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        accounts.forEach { a -> PikFilterChip(a.name, a.uuid == selected, { onSelect(a.uuid) }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryChips(categories: List<SnapCategory>, selected: String?, onSelect: (String?) -> Unit, allowNone: Boolean = false) {
    FieldLabel(EditText.category)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (allowNone) PikFilterChip(w("None", "Nessuna"), selected == null, { onSelect(null) })
        categories.forEach { c -> PikFilterChip(c.name, c.uuid == selected, { onSelect(c.uuid) }) }
    }
}

/** Focuses a field when the form opens, so the keyboard works at once. */
@Composable
fun rememberOpeningFocus(): FocusRequester {
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    return requester
}

/** Shows the form that [EditActions.dialog] names. */
@Composable
fun EditHost(session: Session, edit: EditActions) {
    val snapshot = session.snapshot
    when (val d = edit.dialog) {
        null -> Unit
        is EditDialog.Transaction -> TransactionForm(session, snapshot, edit, d.uuid, d.type)
        is EditDialog.DebtForm -> DebtForm(session, snapshot, edit, d.uuid)
        is EditDialog.DebtDetail -> DebtDetail(session, snapshot, edit, d.uuid)
        is EditDialog.Payment -> PaymentForm(session, snapshot, edit, d.debtUuid)
        is EditDialog.DebtEntry -> DebtEntryForm(session, snapshot, edit, d.debtUuid)
        is EditDialog.Budgets -> BudgetForm(session, snapshot, session.settings, edit)
        is EditDialog.RuleForm -> RuleForm(session, snapshot, edit, d.uuid)
        is EditDialog.ConfirmDue -> ConfirmDueForm(session, snapshot, edit, d.ruleUuid, d.dateIso)
        is EditDialog.ConfirmImport -> ConfirmImportForm(session, snapshot, edit, d.itemUuid)
    }
}

/** "saving… / saved / failed, retry" and the count of edits that are not on Drive yet. Hidden when all is quiet. */
@Composable
fun SaveBanner(session: Session) {
    val state = session.saveState
    if (state == SaveState.IDLE) return
    val failed = state == SaveState.FAILED
    Row(
        Modifier.fillMaxWidth().background(PikColors.SurfaceRaised).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val text = when (state) {
            SaveState.SAVING -> EditText.saving
            SaveState.SAVED -> EditText.saved
            SaveState.FAILED -> EditText.failed + " " + session.saveProblem.orEmpty() + " " + EditText.unsavedCount(session.unsaved)
            SaveState.IDLE -> ""
        }
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = if (failed) PikColors.Coral else PikColors.TextSecondary)
        if (failed) {
            if (session.needsReconnect) PikTextButton(EditText.signInAgain, { session.reconnect() })
            PikTextButton(EditText.retry, { session.requestPush() })
        }
    }
}
