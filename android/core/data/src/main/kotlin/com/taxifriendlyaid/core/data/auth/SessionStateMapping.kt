package com.taxifriendlyaid.core.data.auth

import com.taxifriendlyaid.core.model.account.SessionState
import io.github.jan.supabase.auth.status.SessionStatus

/**
 * Turns the Supabase client's session status into the app's [SessionState].
 *
 * Two rules keep the screen from jumping around:
 *  - while signed in, a temporary refresh failure (no network) keeps the user
 *    signed in; the client retries and the session either recovers or ends;
 *  - a session created from a password-reset code is reported as
 *    [SessionState.PasswordRecovery] until the new password is saved.
 */
internal fun nextSessionState(
    previous: SessionState,
    status: SessionStatus,
    recoveryInProgress: Boolean,
): SessionState = when (status) {
    is SessionStatus.Authenticated -> {
        val user = status.session.user
        when {
            // The client fills in the user shortly after importing a bare token.
            user == null -> previous

            recoveryInProgress -> SessionState.PasswordRecovery(user.id, user.email)

            else -> SessionState.SignedIn(user.id, user.email)
        }
    }

    is SessionStatus.NotAuthenticated -> SessionState.SignedOut

    is SessionStatus.Initializing -> if (previous.hasUser) previous else SessionState.Loading

    is SessionStatus.RefreshFailure -> if (previous.hasUser) previous else SessionState.SignedOut
}

private val SessionState.hasUser: Boolean
    get() = this is SessionState.SignedIn || this is SessionState.PasswordRecovery
