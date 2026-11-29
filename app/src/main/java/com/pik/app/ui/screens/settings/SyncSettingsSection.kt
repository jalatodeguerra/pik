package com.pik.app.ui.screens.settings

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pik.app.R
import com.pik.app.sync.SyncStatus
import com.pik.app.ui.components.PikCard
import com.pik.app.ui.components.PikConfirmDialog
import com.pik.app.ui.components.PikDialog
import com.pik.app.ui.components.PikPrimaryButton
import com.pik.app.ui.components.PikSecondaryButton
import com.pik.app.ui.components.SectionTitle
import com.pik.app.ui.components.pikTextFieldColors
import com.pik.app.ui.theme.PikColors

private fun SyncMessage.stringRes(): Int = when (this) {
    SyncMessage.SIGN_IN_FAILED -> R.string.sync_msg_sign_in_failed
    SyncMessage.NETWORK -> R.string.sync_msg_network
    SyncMessage.ERROR -> R.string.sync_msg_error
    SyncMessage.DATA_DELETED -> R.string.sync_msg_deleted
    SyncMessage.DELETE_FAILED -> R.string.sync_msg_delete_failed
    SyncMessage.TURNED_ON -> R.string.sync_msg_turned_on
}

private fun SyncStatus.stringRes(): Int = when (this) {
    SyncStatus.IDLE -> R.string.sync_status_idle
    SyncStatus.SYNCING -> R.string.sync_status_syncing
    SyncStatus.OK -> R.string.sync_status_ok
    SyncStatus.NEEDS_SIGN_IN -> R.string.sync_status_needs_sign_in
    SyncStatus.WRONG_KEY -> R.string.sync_status_wrong_key
    SyncStatus.NETWORK -> R.string.sync_status_network
    SyncStatus.DATA_MISSING -> R.string.sync_status_data_missing
    SyncStatus.NEEDS_UPDATE -> R.string.sync_status_needs_update
    SyncStatus.ERROR -> R.string.sync_status_error
}

/** The "Sync with Google Drive" part of Settings. It adds its card straight into the caller's column. */
@Composable
fun SyncSettingsSection(
    snackbarHostState: SnackbarHostState,
    viewModel: SyncSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Google's consent screen comes back as an ActivityResult; the view model then asks again for the token.
    val consentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        viewModel.onConsentResult(result.resultCode == android.app.Activity.RESULT_OK)
    }
    LaunchedEffect(state.consent) {
        state.consent?.let { consentLauncher.launch(IntentSenderRequest.Builder(it).build()) }
    }
    state.message?.let { message ->
        val text = stringResource(message.stringRes())
        LaunchedEffect(message) {
            snackbarHostState.showSnackbar(text)
            viewModel.consumeMessage()
        }
    }

    SectionTitle(stringResource(R.string.sync_title))
    PikCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!state.enabled) {
                Text(
                    text = stringResource(R.string.sync_explanation),
                    style = MaterialTheme.typography.bodySmall,
                    color = PikColors.TextSecondary,
                )
                PikPrimaryButton(
                    text = stringResource(R.string.sync_turn_on),
                    onClick = viewModel::turnOn,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.sync_last_synced),
                        style = MaterialTheme.typography.bodyLarge,
                        color = PikColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = state.lastSyncAt?.let {
                            DateUtils.formatDateTime(
                                context, it,
                                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
                            )
                        } ?: stringResource(R.string.sync_never),
                        style = MaterialTheme.typography.bodyMedium,
                        color = PikColors.TextSecondary,
                    )
                }
                val problem = state.status !in setOf(SyncStatus.OK, SyncStatus.IDLE, SyncStatus.SYNCING)
                Text(
                    text = stringResource(state.status.stringRes()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (problem) PikColors.Amber else PikColors.TextSecondary,
                )
                if (state.status == SyncStatus.NEEDS_SIGN_IN) {
                    PikPrimaryButton(
                        text = stringResource(R.string.sync_sign_in_again),
                        onClick = viewModel::reconnect,
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                PikSecondaryButton(
                    text = stringResource(R.string.sync_now),
                    onClick = viewModel::syncNow,
                    enabled = !state.busy && state.status != SyncStatus.SYNCING,
                    modifier = Modifier.fillMaxWidth(),
                )
                PikSecondaryButton(
                    text = stringResource(R.string.sync_turn_off),
                    onClick = viewModel::requestTurnOff,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.sync_encrypted_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = PikColors.TextSecondary,
                )
            }
            TextButton(
                onClick = viewModel::requestDelete,
                enabled = !state.busy,
                colors = ButtonDefaults.textButtonColors(contentColor = PikColors.Coral),
            ) {
                Text(stringResource(R.string.sync_delete_data))
            }
        }
    }

    when (val dialog = state.dialog) {
        is SyncDialog.Passphrase -> PassphraseDialog(
            dialog = dialog,
            busy = state.busy,
            onDismiss = viewModel::dismissDialog,
            onSubmit = viewModel::submitPassphrase,
        )
        SyncDialog.ConfirmTurnOff -> PikConfirmDialog(
            title = stringResource(R.string.sync_turn_off_title),
            message = stringResource(R.string.sync_turn_off_message),
            confirmLabel = stringResource(R.string.sync_turn_off),
            onConfirm = viewModel::confirmTurnOff,
            onDismiss = viewModel::dismissDialog,
        )
        SyncDialog.ConfirmDelete -> PikConfirmDialog(
            title = stringResource(R.string.sync_delete_title),
            message = stringResource(R.string.sync_delete_message),
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::dismissDialog,
            destructive = true,
        )
        null -> Unit
    }
}

@Composable
private fun PassphraseDialog(
    dialog: SyncDialog.Passphrase,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String, String) -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    PikDialog(
        title = stringResource(if (dialog.createNew) R.string.sync_create_title else R.string.sync_enter_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.sync_continue),
        confirmEnabled = !busy && passphrase.isNotEmpty(),
        onConfirm = { onSubmit(passphrase, confirmation) },
    ) {
        Text(
            text = stringResource(if (dialog.createNew) R.string.sync_create_message else R.string.sync_enter_message),
            style = MaterialTheme.typography.bodyMedium,
            color = PikColors.TextSecondary,
        )
        if (dialog.createNew) {
            Text(
                text = stringResource(R.string.sync_create_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = PikColors.Amber,
            )
        }
        OutlinedTextField(
            value = passphrase,
            onValueChange = { passphrase = it.take(MAX_PASSPHRASE_LENGTH) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.sync_passphrase)) },
            singleLine = true,
            enabled = !busy,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            shape = RoundedCornerShape(16.dp),
            colors = pikTextFieldColors(),
        )
        if (dialog.createNew) {
            OutlinedTextField(
                value = confirmation,
                onValueChange = { confirmation = it.take(MAX_PASSPHRASE_LENGTH) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.sync_passphrase_again)) },
                singleLine = true,
                enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                shape = RoundedCornerShape(16.dp),
                colors = pikTextFieldColors(),
            )
        }
        dialog.error?.let { error ->
            Text(
                text = stringResource(
                    when (error) {
                        PassphraseError.TOO_SHORT -> R.string.sync_error_too_short
                        PassphraseError.MISMATCH -> R.string.sync_error_mismatch
                        PassphraseError.WRONG -> R.string.sync_error_wrong
                        PassphraseError.EXISTS_NOW -> R.string.sync_error_exists_now
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = PikColors.Coral,
            )
        }
        if (busy) {
            Text(
                text = stringResource(R.string.sync_working),
                style = MaterialTheme.typography.bodySmall,
                color = PikColors.TextSecondary,
            )
        }
    }
}

private const val MAX_PASSPHRASE_LENGTH = 200
