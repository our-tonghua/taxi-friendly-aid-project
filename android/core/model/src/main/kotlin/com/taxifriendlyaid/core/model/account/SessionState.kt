package com.taxifriendlyaid.core.model.account

/** Whether someone is signed in on this device, as far as the app knows. */
sealed interface SessionState {
    /** A stored session is still being read or refreshed. */
    data object Loading : SessionState

    data object SignedOut : SessionState

    data class SignedIn(val userId: String, val email: String?) : SessionState

    /**
     * Signed in through a password-reset code. The app asks for a new password
     * before showing anything else.
     */
    data class PasswordRecovery(val userId: String, val email: String?) : SessionState
}
