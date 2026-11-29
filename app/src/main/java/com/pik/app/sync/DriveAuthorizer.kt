package com.pik.app.sync

import android.app.PendingIntent
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The outcome of asking Google for access to the app's hidden Drive folder. */
sealed interface DriveAuth {
    /** Access granted: [token] is an OAuth access token for the drive.appdata scope. */
    data class Granted(val token: String) : DriveAuth

    /** The user has to agree first (account chooser and consent). Start [intent] from an Activity. */
    data class NeedsUser(val intent: PendingIntent) : DriveAuth
}

/**
 * Google Identity Services authorization. There is no client id in the code: the OAuth client of type Android is
 * matched by package name and signing certificate. From a background worker a [DriveAuth.NeedsUser] result means
 * "needs sign-in" and nothing is shown.
 */
@Singleton
class DriveAuthorizer @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun authorize(): DriveAuth = suspendCancellableCoroutine { cont ->
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
            .build()
        Identity.getAuthorizationClient(context)
            .authorize(request)
            .addOnSuccessListener { result ->
                val pending = result.pendingIntent
                val token = result.accessToken
                when {
                    result.hasResolution() && pending != null -> cont.resume(DriveAuth.NeedsUser(pending))
                    token != null -> cont.resume(DriveAuth.Granted(token))
                    else -> cont.resumeWithException(SyncAuthException("No access token"))
                }
            }
            .addOnFailureListener { e ->
                // Not signed in, no Play services, network down...: the manager decides from the message.
                val offline = (e as? ApiException)?.statusCode == CommonStatusCodes.NETWORK_ERROR
                cont.resumeWithException(
                    if (offline) SyncNetworkException("Offline", e) else SyncAuthException(e.message ?: "Authorization failed"),
                )
            }
    }

    companion object {
        const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    }
}
