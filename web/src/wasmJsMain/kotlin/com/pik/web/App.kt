package com.pik.web

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pik.app.domain.DateFormats
import com.pik.app.domain.Money
import com.pik.app.domain.PayoffOrder
import com.pik.app.domain.now
import com.pik.app.snapshot.PikSettings
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

enum class Screen(val titleKey: String, val glyph: String) {
    HOME("tab_home", "H"),
    ACTIVITY("tab_activity", "A"),
    PLAN("tab_plan", "P"),
    DEBTS("tab_debts", "D"),
    INSIGHTS("insights_title", "I"),
    RECURRING("recurring_title", "R"),
    INBOX("", "↓"),
}

internal fun Screen.title(): String = if (this == Screen.INBOX) InboxText.title else tr(titleKey)

/** Scrolling page of cards, centred and at most 760 dp wide: roomy on a PC, a single column on a phone. */
@Composable
fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
fun App() {
    PikTheme {
        val scope = rememberCoroutineScope()
        val session = remember { Session(scope) }
        Box(Modifier.fillMaxSize().background(PikColors.Background)) {
            when (session.phase) {
                Phase.SIGNED_OUT, Phase.SIGNING_IN -> SignInScreen(session)
                Phase.NEEDS_PASSPHRASE, Phase.UNLOCKING -> PassphraseScreen(session)
                Phase.LOADING -> Centered { Busy(WebText.loading) }
                Phase.READY -> MainShell(session)
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
private fun Busy(text: String) {
    CircularProgressIndicator(color = PikColors.Lime, trackColor = PikColors.Outline)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary, textAlign = TextAlign.Center)
}

@Composable
private fun ErrorText(message: String?) {
    if (message != null) {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = PikColors.Coral, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SignInScreen(session: Session) {
    Centered {
        Text(tr("app_name"), style = MaterialTheme.typography.displayMedium, color = PikColors.Lime)
        PikCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(WebText.signInTitle, style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary, textAlign = TextAlign.Center)
                Text(WebText.signInBody, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary, textAlign = TextAlign.Center)
                ErrorText(session.error)
                if (session.phase == Phase.SIGNING_IN) {
                    Busy("")
                } else {
                    PikPrimaryButton(WebText.signInButton, onClick = { session.signIn() }, modifier = Modifier.fillMaxWidth())
                }
                Text(WebText.privacyNote, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun PassphraseScreen(session: Session) {
    var passphrase by remember { mutableStateOf("") }
    val unlocking = session.phase == Phase.UNLOCKING
    Centered {
        Text(tr("app_name"), style = MaterialTheme.typography.displayMedium, color = PikColors.Lime)
        PikCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(WebText.passphraseTitle, style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary, textAlign = TextAlign.Center)
                Text(WebText.passphraseBody, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary, textAlign = TextAlign.Center)
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(WebText.passphraseLabel) },
                    singleLine = true,
                    enabled = !unlocking,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(16.dp),
                    colors = pikTextFieldColors(),
                )
                ErrorText(session.error)
                if (unlocking) {
                    Busy(WebText.deriving)
                } else {
                    PikPrimaryButton(
                        WebText.unlock,
                        onClick = {
                            val value = passphrase
                            passphrase = ""
                            session.unlock(value)
                        },
                        enabled = passphrase.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PikTextButton(WebText.signOut, onClick = { passphrase = ""; session.signOut() })
                }
            }
        }
    }
}

@Composable
private fun MainShell(session: Session) {
    var screen by remember { mutableStateOf(Screen.HOME) }
    var showSettings by remember { mutableStateOf(false) }
    // The calendar day, read again whenever the data is refreshed.
    val today: LocalDate = remember(session.lastSyncedMillis) { LocalDate.now() }
    val edit = remember(session) { EditActions(session) }
    if (showSettings) {
        SettingsDialog(session.settings, onDismiss = { showSettings = false }, onSave = { session.updateSettings(it); showSettings = false })
    }
    // "N" opens a new transaction (the page records the key when no text field has the focus).
    LaunchedEffect(Unit) {
        jsInstallShortcuts()
        while (true) {
            if (jsTakeShortcut() == "new" && edit.dialog == null && !showSettings) edit.newTransaction()
            kotlinx.coroutines.delay(120)
        }
    }
    CompositionLocalProvider(LocalEdit provides edit) {
        EditHost(session, edit)
        MainLayout(session, screen, { screen = it }, { showSettings = true }, today)
    }
}

@Composable
private fun MainLayout(session: Session, screen: Screen, onScreen: (Screen) -> Unit, onSettings: () -> Unit, today: LocalDate) {
    val edit = LocalEdit.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 760.dp
        val content: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize()) {
                session.error?.let {
                    Box(Modifier.fillMaxWidth().background(PikColors.SurfaceRaised).padding(12.dp)) {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = PikColors.Coral)
                    }
                }
                SaveBanner(session)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (screen) {
                        Screen.HOME -> HomeScreen(session.snapshot, session.settings, today) { onScreen(it) }
                        Screen.ACTIVITY -> ActivityScreen(session.snapshot, today)
                        Screen.PLAN -> PlanScreen(session.snapshot, session.settings, today)
                        Screen.DEBTS -> DebtsScreen(session.snapshot, session.settings, today)
                        Screen.INSIGHTS -> InsightsScreen(session.snapshot, session.settings, today)
                        Screen.RECURRING -> RecurringScreen(session, session.snapshot, today)
                        Screen.INBOX -> InboxScreen(session, session.snapshot)
                    }
                }
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Sidebar(session, screen, onScreen, onSettings)
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                TopBar(session, screen, onScreen, onSettings)
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            }
        }
    }
}

@Composable
private fun SyncInfo(session: Session, onSettings: () -> Unit) {
    val millis = session.lastSyncedMillis
    val text = millis?.let { formatTime(it) } ?: tr("sync_never")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${WebText.lastSynced}: $text", style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
        PikSecondaryButton(
            if (session.refreshing) WebText.refreshing else WebText.refresh,
            onClick = { session.refresh() },
            enabled = !session.refreshing,
            modifier = Modifier.fillMaxWidth(),
        )
        PikSecondaryButton(WebText.settings, onClick = onSettings, modifier = Modifier.fillMaxWidth())
        PikSecondaryButton(WebText.signOut, onClick = { session.signOut() }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun Sidebar(session: Session, current: Screen, onSelect: (Screen) -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.width(240.dp).fillMaxHeight().background(PikColors.Surface).padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("app_name"), style = MaterialTheme.typography.headlineLarge, color = PikColors.Lime, modifier = Modifier.padding(start = 12.dp, bottom = 2.dp))
            Text(WebText.webVersion, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary, modifier = Modifier.padding(start = 12.dp, bottom = 8.dp))
            LocalEdit.current?.let { e ->
                PikPrimaryButton(EditText.newShortcut, { e.newTransaction() }, Modifier.fillMaxWidth().padding(bottom = 12.dp))
            }
            val pending = session.snapshot.importItems.count { it.status == "PENDING" }
            Screen.entries.forEach { item ->
                val selected = item == current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) PikColors.SurfaceRaised else Color.Transparent)
                        .clickableHand { onSelect(item) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconCircle(item.glyph, if (selected) PikColors.Lime else PikColors.TextSecondary, size = 32)
                    Text(
                        item.title() + if (item == Screen.INBOX && pending > 0) " ($pending)" else "",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) PikColors.TextPrimary else PikColors.TextSecondary,
                    )
                }
            }
        }
        SyncInfo(session, onSettings)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TopBar(session: Session, current: Screen, onSelect: (Screen) -> Unit, onSettings: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(PikColors.Surface).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("app_name"), style = MaterialTheme.typography.titleLarge, color = PikColors.Lime)
            PikTextButton(if (menu) tr("action_close") else "\u2261", onClick = { menu = !menu })
        }
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Screen.entries.forEach { item ->
                PikFilterChip(item.title(), item == current, { onSelect(item) })
            }
            LocalEdit.current?.let { e -> PikFilterChip("+", false, { e.newTransaction() }) }
        }
        if (menu) {
            Box(Modifier.padding(top = 8.dp)) { SyncInfo(session, onSettings) }
        }
    }
}

private fun formatTime(millis: Long): String {
    val dt = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault())
    return DateFormats.shortDate(dt.date) + " " + dt.hour.toString().padStart(2, '0') + ":" + dt.minute.toString().padStart(2, '0')
}

@Composable
private fun SettingsDialog(settings: PikSettings, onDismiss: () -> Unit, onSave: (PikSettings) -> Unit) {
    var startDay by remember { mutableStateOf(settings.monthStartDay.toString()) }
    var income by remember { mutableStateOf(settings.expectedIncomeCents?.let { Money.formatPlain(it) } ?: "") }
    var extra by remember { mutableStateOf(if (settings.extraPerMonthCents > 0) Money.formatPlain(settings.extraPerMonthCents) else "") }
    var order by remember { mutableStateOf(settings.payoffOrder) }
    val incomeCents = if (income.isBlank()) null else Money.parse(income)
    val extraCents = if (extra.isBlank()) 0L else Money.parse(extra)
    val dayValue = startDay.toIntOrNull()
    val valid = (income.isBlank() || incomeCents != null) && extraCents != null && dayValue != null && dayValue in 1..28
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        PikCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(WebText.settings, style = MaterialTheme.typography.titleLarge, color = PikColors.TextPrimary)
                Text(WebText.settingsBody, style = MaterialTheme.typography.bodySmall, color = PikColors.TextSecondary)
                OutlinedTextField(
                    value = startDay, onValueChange = { startDay = it.filter(Char::isDigit).take(2) },
                    label = { Text(tr("settings_month_starts")) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
                    isError = dayValue == null || dayValue !in 1..28,
                )
                OutlinedTextField(
                    value = income, onValueChange = { income = it.take(20) },
                    label = { Text(tr("settings_expected_income_field")) }, singleLine = true,
                    supportingText = { Text(tr("settings_expected_income_clear_hint")) },
                    suffix = { Text(Money.CURRENCY_SYMBOL) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
                    isError = income.isNotBlank() && incomeCents == null,
                )
                OutlinedTextField(
                    value = extra, onValueChange = { extra = it.take(20) },
                    label = { Text(WebText.extraPerMonth) }, singleLine = true,
                    suffix = { Text(Money.CURRENCY_SYMBOL) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = pikTextFieldColors(),
                    isError = extraCents == null,
                )
                Text(WebText.payoffOrder, style = MaterialTheme.typography.bodyMedium, color = PikColors.TextSecondary)
                PikSegmented(
                    listOf(tr("debts_order_highest_interest"), tr("debts_order_smallest_balance")),
                    if (order == PayoffOrder.HIGHEST_INTEREST) 0 else 1,
                    { order = if (it == 0) PayoffOrder.HIGHEST_INTEREST else PayoffOrder.SMALLEST_BALANCE },
                    Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PikTextButton(tr("action_cancel"), onDismiss)
                    PikPrimaryButton(
                        tr("action_save"),
                        onClick = {
                            onSave(PikSettings(dayValue ?: 1, incomeCents, extraCents ?: 0L, order))
                        },
                        enabled = valid,
                    )
                }
            }
        }
    }
}
