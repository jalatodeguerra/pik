package com.pik.web

import com.pik.app.domain.DateLanguage
import com.pik.app.domain.defaultDateLanguage

/** The browser language decides: Italian when it starts with "it", English otherwise. */
internal val language: DateLanguage = defaultDateLanguage()
internal val isItalian: Boolean get() = language == DateLanguage.IT

/** A text from the Android app's strings (generated into [AppStrings]); "%1$s" and "%2$d" take [args] in order. */
internal fun tr(key: String, vararg args: Any?): String {
    val table = if (isItalian) AppStrings.it else AppStrings.en
    val raw = table[key] ?: AppStrings.en[key] ?: key
    if (args.isEmpty() && !raw.contains("%%")) return raw
    return PLACEHOLDER.replace(raw) { m ->
        if (m.value == "%%") "%" else args.getOrNull(m.groupValues[1].toInt() - 1).toString()
    }
}

private val PLACEHOLDER = Regex("""%(\d+)\$[sd]|%%""")

/** A text that only the web app has. */
internal fun w(en: String, it: String): String = if (isItalian) it else en

/** Texts of the web app itself (sign in, passphrase, refresh, settings). */
internal object WebText {
    val signInTitle get() = w("Your money, on the big screen", "I tuoi soldi, sul grande schermo")
    val signInBody get() = w(
        "This is the web version of Pik. It reads the data your phone syncs to Google Drive, lets you add and change it here, and saves your changes back to Drive for the phone to pick up. Only Pik's own hidden sync folder is used.",
        "Questa è la versione web di Pik. Legge i dati che il telefono sincronizza su Google Drive, ti permette di aggiungerli e modificarli qui e salva le modifiche su Drive perché il telefono le recuperi. Viene usata solo la cartella di sincronizzazione nascosta di Pik.",
    )
    val signInButton get() = w("Sign in with Google", "Accedi con Google")
    val signInFailed get() = w("Could not sign in to Google.", "Impossibile accedere a Google.")
    val signInBlocked get() = w(
        "The Google sign-in window was blocked or closed. Allow pop-ups for this page and try again.",
        "La finestra di accesso di Google è stata bloccata o chiusa. Consenti i pop-up per questa pagina e riprova.",
    )
    val gsiMissing get() = w(
        "Google sign-in could not load. Check your connection or ad blocker and reload the page.",
        "Impossibile caricare l'accesso Google. Controlla la connessione o il blocco annunci e ricarica la pagina.",
    )
    val noSyncData get() = w(
        "No Pik sync data found in this Google account. Turn on sync in the Pik app on your phone first.",
        "Nessun dato di sincronizzazione di Pik in questo account Google. Attiva prima la sincronizzazione nell'app Pik sul telefono.",
    )
    val passphraseTitle get() = w("Enter your passphrase", "Inserisci la passphrase")
    val passphraseBody get() = w(
        "Enter the passphrase you chose for sync in the Pik app. It is asked every time and is never stored.",
        "Inserisci la passphrase scelta per la sincronizzazione nell'app Pik. Viene chiesta ogni volta e non viene mai salvata.",
    )
    val passphraseLabel get() = "Passphrase"
    val unlock get() = w("Unlock", "Sblocca")
    val deriving get() = w("Checking the passphrase… this takes a few seconds.", "Verifica della passphrase… ci vogliono alcuni secondi.")
    val loading get() = w("Reading your data from Drive…", "Lettura dei dati da Drive…")
    val wrongPassphrase get() = w("Wrong passphrase.", "Passphrase errata.")
    val damaged get() = w(
        "A synced file could not be decrypted. The passphrase is wrong or the file is damaged.",
        "Impossibile decifrare un file sincronizzato. La passphrase è errata o il file è danneggiato.",
    )
    val newerFormat get() = w(
        "The data comes from a newer version of Pik than this page understands.",
        "I dati arrivano da una versione di Pik più recente di quella che questa pagina conosce.",
    )
    val network get() = w("No connection to Google Drive. Try again.", "Nessuna connessione a Google Drive. Riprova.")
    val sessionExpired get() = w("Your Google session expired. Sign in again.", "La sessione Google è scaduta. Accedi di nuovo.")
    val reset get() = w("Reset", "Ripristina")
    val refresh get() = w("Refresh", "Aggiorna")
    val refreshing get() = w("Refreshing…", "Aggiornamento…")
    val signOut get() = w("Sign out", "Esci")
    val lastSynced get() = tr("sync_last_synced")
    val webVersion get() = w("Web version", "Versione web")
    val signOutUnsaved get() = w(
        "Some changes are not saved to Drive yet and would be lost. Sign out anyway?",
        "Alcune modifiche non sono ancora salvate su Drive e andrebbero perse. Uscire comunque?",
    )
    val readOnly get() = w("Read-only view", "Visualizzazione in sola lettura")
    val settings get() = w("Settings", "Impostazioni")
    val settingsBody get() = w(
        "Pik does not sync these settings from the phone, so enter the same values here to see the same numbers. They are kept only in this browser.",
        "Pik non sincronizza queste impostazioni dal telefono: inserisci qui gli stessi valori per vedere gli stessi numeri. Restano solo in questo browser.",
    )
    val extraPerMonth get() = w("Extra debt payment per month", "Pagamento extra dei debiti al mese")
    val payoffOrder get() = tr("debts_order_title")
    val allCategories get() = tr("filter_all_categories")
    val monthTotals get() = w("Month", "Mese")
    val noTransactions get() = tr("home_empty_title")
    val transactionsCount get() = w("transactions", "movimenti")
    val privacyNote get() = w(
        "Your data is decrypted in this browser tab only and is gone when you close it.",
        "I tuoi dati vengono decifrati solo in questa scheda del browser e spariscono quando la chiudi.",
    )
}
