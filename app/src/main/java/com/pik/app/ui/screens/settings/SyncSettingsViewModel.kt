package com.pik.app.ui.screens.settings

import android.app.PendingIntent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pik.app.sync.DriveAuth
import com.pik.app.sync.EnableResult
import com.pik.app.sync.SyncAuthException
import com.pik.app.sync.SyncManager
import com.pik.app.sync.SyncNetworkException
import com.pik.app.sync.SyncPreferences
import com.pik.app.sync.SyncStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the dialog of the "Sync with Google Drive" section asks for. */
sealed interface SyncDialog {
    /** The passphrase: [createNew] asks twice (new data), otherwise once (data that is already on Drive). */
    data class Passphrase(val token: String, val createNew: Boolean, val error: PassphraseError? = null) : SyncDialog
    data object ConfirmTurnOff : SyncDialog
    data object ConfirmDelete : SyncDialog
}

enum class PassphraseError { TOO_SHORT, MISMATCH, WRONG, EXISTS_NOW }

enum class SyncMessage { SIGN_IN_FAILED, NETWORK, ERROR, DATA_DELETED, DELETE_FAILED, TURNED_ON }

data class SyncSettingsState(
    val enabled: Boolean = false,
    val status: SyncStatus = SyncStatus.IDLE,
    val lastSyncAt: Long? = null,
    val busy: Boolean = false,
    val dialog: SyncDialog? = null,
    /** Google needs the user's consent: the screen starts this and reports back with [SyncSettingsViewModel.onConsentResult]. */
    val consent: PendingIntent? = null,
    val message: SyncMessage? = null,
)

@HiltViewModel
class SyncSettingsViewModel @Inject constructor(
    private val manager: SyncManager,
    prefs: SyncPreferences,
) : ViewModel() {

    private enum class Purpose { TURN_ON, DELETE, RECONNECT }

    private data class Transient(
        val busy: Boolean = false,
        val dialog: SyncDialog? = null,
        val consent: PendingIntent? = null,
        val message: SyncMessage? = null,
    )

    private val transient = MutableStateFlow(Transient())
    private var purpose: Purpose? = null

    val state: StateFlow<SyncSettingsState> = combine(
        prefs.enabled, prefs.status, prefs.lastSyncAt, transient,
    ) { enabled, status, last, t ->
        SyncSettingsState(enabled, status, last, t.busy, t.dialog, t.consent, t.message)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncSettingsState())

    fun consumeMessage() = transient.update { it.copy(message = null) }

    // ---- turn on ----

    fun turnOn() = beginAuth(Purpose.TURN_ON)

    fun reconnect() = beginAuth(Purpose.RECONNECT)

    fun requestDelete() = transient.update { it.copy(dialog = SyncDialog.ConfirmDelete) }

    fun requestTurnOff() = transient.update { it.copy(dialog = SyncDialog.ConfirmTurnOff) }

    fun dismissDialog() = transient.update { it.copy(dialog = null) }

    fun syncNow() = manager.syncNowInBackground()

    fun confirmTurnOff() {
        transient.update { it.copy(dialog = null) }
        viewModelScope.launch { manager.disable() }
    }

    fun confirmDelete() {
        transient.update { it.copy(dialog = null) }
        beginAuth(Purpose.DELETE)
    }

    private fun beginAuth(why: Purpose) {
        purpose = why
        transient.update { it.copy(busy = true, dialog = null) }
        viewModelScope.launch {
            try {
                when (val auth = manager.authorize()) {
                    is DriveAuth.NeedsUser -> transient.update { it.copy(busy = false, consent = auth.intent) }
                    is DriveAuth.Granted -> continueWith(why, auth.token)
                }
            } catch (e: SyncNetworkException) {
                fail(SyncMessage.NETWORK)
            } catch (e: SyncAuthException) {
                fail(SyncMessage.SIGN_IN_FAILED)
            } catch (e: Exception) {
                fail(SyncMessage.ERROR)
            }
        }
    }

    /** The consent screen of Google closed. [granted] is false when the user backed out. */
    fun onConsentResult(granted: Boolean) {
        transient.update { it.copy(consent = null) }
        val why = purpose
        if (granted && why != null) beginAuth(why) else transient.update { it.copy(busy = false) }
    }

    private suspend fun continueWith(why: Purpose, token: String) {
        when (why) {
            Purpose.TURN_ON -> {
                val exists = try {
                    manager.remoteDataExists(token)
                } catch (e: SyncNetworkException) {
                    return fail(SyncMessage.NETWORK)
                } catch (e: SyncAuthException) {
                    return fail(SyncMessage.SIGN_IN_FAILED)
                } catch (e: Exception) {
                    return fail(SyncMessage.ERROR)
                }
                transient.update { it.copy(busy = false, dialog = SyncDialog.Passphrase(token, createNew = !exists)) }
            }
            Purpose.DELETE -> {
                val ok = manager.deleteRemoteData(token)
                transient.update {
                    it.copy(busy = false, message = if (ok) SyncMessage.DATA_DELETED else SyncMessage.DELETE_FAILED)
                }
            }
            Purpose.RECONNECT -> {
                transient.update { it.copy(busy = false) }
                manager.syncNowInBackground()
            }
        }
    }

    private fun fail(message: SyncMessage) = transient.update { it.copy(busy = false, message = message) }

    // ---- passphrase ----

    fun submitPassphrase(passphrase: String, confirmation: String) {
        val dialog = transient.value.dialog as? SyncDialog.Passphrase ?: return
        if (dialog.createNew) {
            if (passphrase.length < MIN_PASSPHRASE) return setError(dialog, PassphraseError.TOO_SHORT)
            if (passphrase != confirmation) return setError(dialog, PassphraseError.MISMATCH)
        } else if (passphrase.isEmpty()) {
            return
        }
        transient.update { it.copy(busy = true, dialog = dialog.copy(error = null)) }
        viewModelScope.launch {
            when (manager.enable(dialog.token, passphrase, dialog.createNew)) {
                EnableResult.OK -> transient.update { it.copy(busy = false, dialog = null, message = SyncMessage.TURNED_ON) }
                EnableResult.WRONG_PASSPHRASE -> transient.update {
                    it.copy(busy = false, dialog = dialog.copy(error = PassphraseError.WRONG))
                }
                EnableResult.DATA_EXISTS -> transient.update {
                    it.copy(busy = false, dialog = dialog.copy(createNew = false, error = PassphraseError.EXISTS_NOW))
                }
                EnableResult.DATA_MISSING -> transient.update {
                    it.copy(busy = false, dialog = dialog.copy(createNew = true, error = null))
                }
                EnableResult.NEEDS_SIGN_IN -> transient.update {
                    it.copy(busy = false, dialog = null, message = SyncMessage.SIGN_IN_FAILED)
                }
                EnableResult.NETWORK -> transient.update { it.copy(busy = false, dialog = null, message = SyncMessage.NETWORK) }
                EnableResult.ERROR -> transient.update { it.copy(busy = false, dialog = null, message = SyncMessage.ERROR) }
            }
        }
    }

    private fun setError(dialog: SyncDialog.Passphrase, error: PassphraseError) =
        transient.update { it.copy(dialog = dialog.copy(error = error)) }

    companion object {
        const val MIN_PASSPHRASE = 8
    }
}
