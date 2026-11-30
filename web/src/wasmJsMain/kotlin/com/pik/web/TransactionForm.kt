package com.pik.web

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import com.pik.app.domain.CategoryKind
import com.pik.app.domain.Money
import com.pik.app.domain.TransactionType
import com.pik.app.domain.now
import com.pik.app.snapshot.PikSnapshot
import com.pik.app.sync.EditResult
import com.pik.app.sync.SyncSchema
import com.pik.app.sync.TransactionInput
import com.pik.app.sync.long
import com.pik.app.sync.str
import com.pik.app.sync.strOrNull
import kotlinx.datetime.LocalDate

/** Add or edit an expense, income or transfer: the phone's Add screen with the keyboard. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun TransactionForm(session: Session, snapshot: PikSnapshot, edit: EditActions, uuid: String?, startType: TransactionType?) {
    val record = remember(uuid) { uuid?.let { session.record(SyncSchema.TRANSACTIONS, it) } }
    val fields = record?.fields
    val oldType = fields?.str("type")?.let { runCatching { TransactionType.valueOf(it) }.getOrNull() }
    val debtUuid = fields?.strOrNull("debtUuid")
    val debt = debtUuid?.let { id -> snapshot.debts.firstOrNull { it.uuid == id } }
    val usedAccounts = setOfNotNull(fields?.strOrNull("accountUuid"), fields?.strOrNull("toAccountUuid"))
    val accounts = snapshot.accounts.filter { !it.archived || it.uuid in usedAccounts }

    if (uuid != null && (record == null || record.deleted)) {
        InfoDialogFrame(EditText.editTransaction, edit::close) { Text(EditText.problemNotFound, color = PikColors.Coral) }
        return
    }
    if (oldType == TransactionType.ADJUSTMENT) {
        AdjustmentDialog(session, edit, uuid!!, fields!!.long("amountCents"))
        return
    }

    var type by remember { mutableStateOf(oldType ?: startType ?: TransactionType.EXPENSE) }
    var amount by remember { mutableStateOf(oldType?.let { Money.formatPlain(fields!!.long("amountCents")) } ?: "") }
    var date by remember { mutableStateOf<LocalDate?>(fields?.strOrNull("date")?.let { LocalDate.parse(it) } ?: LocalDate.now()) }
    var account by remember {
        mutableStateOf(
            fields?.strOrNull("accountUuid")
                ?: session.lastAccountUuid?.takeIf { id -> accounts.any { it.uuid == id } }
                ?: accounts.firstOrNull()?.uuid,
        )
    }
    var toAccount by remember { mutableStateOf(fields?.strOrNull("toAccountUuid")) }
    var category by remember { mutableStateOf(fields?.strOrNull("categoryUuid")) }
    var note by remember { mutableStateOf(fields?.strOrNull("note").orEmpty()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val wide = LocalWindowInfo.current.containerSize.width > 900
    var keypad by remember { mutableStateOf(!wide) }

    val isTransfer = type == TransactionType.TRANSFER
    val kind = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
    val categories = snapshot.categories.filter { it.kind == kind && (!it.archived || it.uuid == category) }
    val toAccountValue = if (isTransfer) {
        toAccount?.takeIf { it != account } ?: accounts.firstOrNull { it.uuid != account }?.uuid
    } else null
    val canSave = !saving && amountCents(amount) != null && date != null && account != null &&
        if (isTransfer) toAccountValue != null && toAccountValue != account else (debtUuid != null || category != null)

    fun save(another: Boolean) {
        val input = TransactionInput(
            type, amountCents(amount) ?: return, date ?: return, account ?: return, toAccountValue,
            if (isTransfer || debtUuid != null) null else category, note,
        )
        saving = true
        problem = null
        session.edit(onResult = { result ->
            saving = false
            when (result) {
                is EditResult.Done -> {
                    session.lastAccountUuid = input.accountUuid
                    if (another && uuid == null) {
                        amount = ""; note = ""; category = null
                    } else {
                        edit.close()
                    }
                }
                is EditResult.Rejected -> problem = EditText.problem(result.problem)
            }
        }) { saveTransaction(uuid, input) }
    }

    val focus = rememberOpeningFocus()
    EditDialogFrame(
        title = if (uuid == null) EditText.newTransaction else EditText.editTransaction,
        onDismiss = edit::close,
        canSave = canSave,
        onSave = { save(false) },
        problem = problem,
        extraButtons = {
            if (uuid != null) {
                if (confirmDelete) {
                    PikPrimaryButton(EditText.confirmDelete, onClick = {
                        session.edit(onResult = { if (it is EditResult.Done) edit.close() }) { deleteTransaction(uuid) }
                    })
                } else {
                    PikTextButton(EditText.delete, onClick = { confirmDelete = true })
                }
            } else {
                PikTextButton(EditText.saveAndAnother, onClick = { if (canSave) save(true) })
            }
        },
    ) {
        if (debtUuid != null) {
            Text(
                tr("transaction_debt_payment_named", debt?.name.orEmpty()),
                style = MaterialTheme.typography.bodyMedium, color = PikColors.Blue,
            )
        } else {
            PikSegmented(
                listOf(tr("type_expense"), tr("type_income"), tr("type_transfer")),
                when (type) { TransactionType.EXPENSE -> 0; TransactionType.INCOME -> 1; else -> 2 },
                {
                    val next = listOf(TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.TRANSFER)[it]
                    if (next != type) { type = next; category = null }
                },
                Modifier.fillMaxWidth(),
            )
        }
        AmountEntry(amount, { amount = it }, focusRequester = focus, showKeypad = keypad)
        if (wide) PikTextButton(EditText.keypad, onClick = { keypad = !keypad })
        DateEntry(date, { date = it })
        if (accounts.isEmpty()) {
            Text(EditText.noAccounts, color = PikColors.Coral, style = MaterialTheme.typography.bodyMedium)
        } else {
            AccountChips(accounts, account, { account = it }, if (isTransfer) EditText.fromAccount else EditText.account)
            if (isTransfer) AccountChips(accounts.filter { it.uuid != account }, toAccountValue, { toAccount = it }, EditText.toAccount)
        }
        if (!isTransfer && debtUuid == null) CategoryChips(categories, category, { category = it })
        NoteField(note, { note = it })
        Text(EditText.hintKeys, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
    }
}

@Composable
private fun AdjustmentDialog(session: Session, edit: EditActions, uuid: String, cents: Long) {
    var confirm by remember { mutableStateOf(false) }
    InfoDialogFrame(
        tr("transaction_adjustment"), edit::close,
        buttons = {
            if (confirm) {
                PikPrimaryButton(EditText.confirmDelete, onClick = {
                    session.edit(onResult = { if (it is EditResult.Done) edit.close() }) { deleteTransaction(uuid) }
                })
            } else {
                PikTextButton(EditText.delete, onClick = { confirm = true })
            }
        },
    ) {
        Text(Money.format(cents, showPlusSign = true), style = PikNumbers.Large, color = PikColors.TextPrimary)
        Text(EditText.adjustmentInfo, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
    }
}
