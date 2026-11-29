package com.pik.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pik.app.domain.CategoryKind
import com.pik.app.domain.DateFormats
import com.pik.app.domain.Money
import com.pik.app.snapshot.PikSnapshot
import com.pik.app.snapshot.SnapImportItem
import com.pik.app.sync.EditResult

internal object InboxText {
    val title get() = w("Inbox", "Inbox")
    val empty get() = w("Nothing waits in the inbox. Payments the phone finds in notifications and files show up here.", "Niente in attesa. I pagamenti che il telefono trova nelle notifiche e nei file compaiono qui.")
    val add get() = w("Add", "Aggiungi")
    val dismiss get() = w("Dismiss", "Ignora")
    val restore get() = w("Not a duplicate", "Non è un duplicato")
    val duplicates get() = w("Already in Pik", "Già in Pik")
    val transferOut get() = w("Transfer out", "Giroconto in uscita")
    val transferIn get() = w("Transfer in", "Giroconto in entrata")
    val noAccount get() = w("Choose an account", "Scegli un conto")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InboxScreen(session: Session, snapshot: PikSnapshot) {
    val edit = LocalEdit.current
    val pending = snapshot.importItems.filter { it.status == "PENDING" }
    val duplicates = snapshot.importItems.filter { it.status == "DUPLICATE" }
    ScreenColumn {
        Text(InboxText.title, style = MaterialTheme.typography.headlineLarge, color = PikColors.TextPrimary)
        if (pending.isEmpty() && duplicates.isEmpty()) {
            Text(InboxText.empty, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
        }
        if (pending.isNotEmpty()) PikCard(Modifier.fillMaxWidth()) {
            pending.forEachIndexed { index, item ->
                if (index > 0) Divider()
                ItemRow(snapshot, item) {
                    PikTextButton(InboxText.add, {
                        val ready = item.accountId != null && (item.isTransfer && item.transferAccountId != null || item.suggestedCategoryId != null)
                        if (ready) session.edit { confirmImportItem(item.uuid) } else edit?.open(EditDialog.ConfirmImport(item.uuid))
                    })
                    PikTextButton(InboxText.dismiss, { session.edit { dismissImportItem(item.uuid) } })
                }
            }
        }
        if (duplicates.isNotEmpty()) {
            SectionTitle(InboxText.duplicates)
            PikCard(Modifier.fillMaxWidth()) {
                duplicates.forEachIndexed { index, item ->
                    if (index > 0) Divider()
                    ItemRow(snapshot, item) {
                        PikTextButton(InboxText.restore, { session.edit { restoreImportItem(item.uuid) } })
                        PikTextButton(InboxText.dismiss, { session.edit { dismissImportItem(item.uuid) } })
                    }
                }
            }
        }
    }
}

private val SnapImportItem.isTransfer: Boolean get() = suggestion == "TRANSFER_OUT" || suggestion == "TRANSFER_IN"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemRow(snapshot: PikSnapshot, item: SnapImportItem, buttons: @Composable () -> Unit) {
    val account = item.accountId?.let { snapshot.accountsById[it]?.name }
    val category = item.suggestedCategoryId?.let { snapshot.categoriesById[it]?.name }
    val kind = when (item.suggestion) {
        "TRANSFER_OUT" -> InboxText.transferOut
        "TRANSFER_IN" -> InboxText.transferIn
        else -> category
    }
    val out = item.direction == "OUT"
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(item.merchant.ifBlank { "?" }, style = MaterialTheme.typography.bodyLarge, color = PikColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(DateFormats.shortDate(item.date), account, kind).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                Money.format(if (out) -item.amountCents else item.amountCents, showPlusSign = !out),
                style = PikNumbers.Medium, color = if (out) PikColors.Expense else PikColors.Income, maxLines = 1,
            )
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { buttons() }
    }
}

/** An inbox item that lacks an account or a category: pick them, then add. */
@Composable
fun ConfirmImportForm(session: Session, snapshot: PikSnapshot, edit: EditActions, uuid: String) {
    val item = snapshot.importItems.firstOrNull { it.uuid == uuid && it.status == "PENDING" }
    if (item == null) {
        InfoDialogFrame(InboxText.title, edit::close) { Text(EditText.problemNotFound, color = PikColors.Coral) }
        return
    }
    val accounts = snapshot.accounts.filter { !it.archived }
    var account by remember { mutableStateOf(item.accountId?.let { snapshot.accountsById[it]?.uuid } ?: session.lastAccountUuid?.takeIf { id -> accounts.any { it.uuid == id } }) }
    var category by remember { mutableStateOf(item.suggestedCategoryId?.let { snapshot.categoriesById[it]?.uuid }) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val needsCategory = !item.isTransfer || item.transferAccountId == null
    val kind = if (item.direction == "OUT") CategoryKind.EXPENSE else CategoryKind.INCOME
    val categories = snapshot.categories.filter { it.kind == kind && (!it.archived || it.uuid == category) }
    val canSave = !saving && account != null && (!needsCategory || category != null)
    fun save() {
        saving = true
        session.edit(onResult = { r ->
            saving = false
            when (r) {
                is EditResult.Done -> edit.close()
                is EditResult.Rejected -> problem = EditText.problem(r.problem)
            }
        }) { confirmImportItem(uuid, account, category) }
    }
    EditDialogFrame(item.merchant.ifBlank { InboxText.title }, edit::close, canSave, ::save, InboxText.add, problem = problem) {
        Text(
            Money.format(if (item.direction == "OUT") -item.amountCents else item.amountCents, showPlusSign = item.direction != "OUT") + " · " + DateFormats.shortDate(item.date),
            style = PikNumbers.Large, color = PikColors.TextPrimary,
        )
        AccountChips(accounts, account, { account = it })
        if (needsCategory) CategoryChips(categories, category, { category = it })
    }
}
