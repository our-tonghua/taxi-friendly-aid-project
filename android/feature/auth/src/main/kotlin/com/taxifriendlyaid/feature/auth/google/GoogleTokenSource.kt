package com.taxifriendlyaid.feature.auth.google

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException

sealed interface GoogleTokenResult {
    data class Token(val idToken: String) : GoogleTokenResult

    /** The person closed the account picker. Not an error. */
    data object Cancelled : GoogleTokenResult

    /** No Google account on the device. */
    data object NoAccount : GoogleTokenResult

    data object Failed : GoogleTokenResult
}

/** Asks Google for an ID token. An interface, so the ViewModel can be tested without Play services. */
fun interface GoogleTokenSource {
    suspend fun requestIdToken(hashedNonce: String): GoogleTokenResult
}

/**
 * The "Sign in with Google" button flow of Credential Manager. [activityContext]
 * must be an Activity, because the account picker is shown on top of it.
 */
internal class CredentialManagerGoogleTokenSource(
    private val activityContext: Context,
    private val webClientId: String,
) : GoogleTokenSource {
    override suspend fun requestIdToken(hashedNonce: String): GoogleTokenResult {
        val option = GetSignInWithGoogleOption.Builder(serverClientId = webClientId)
            .setNonce(hashedNonce)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        return try {
            val credential = CredentialManager.create(
                activityContext,
            ).getCredential(activityContext, request).credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                GoogleTokenResult.Token(GoogleIdTokenCredential.createFrom(credential.data).idToken)
            } else {
                GoogleTokenResult.Failed
            }
        } catch (_: GetCredentialCancellationException) {
            GoogleTokenResult.Cancelled
        } catch (_: NoCredentialException) {
            GoogleTokenResult.NoAccount
        } catch (_: GetCredentialException) {
            GoogleTokenResult.Failed
        } catch (_: GoogleIdTokenParsingException) {
            GoogleTokenResult.Failed
        }
    }
}
