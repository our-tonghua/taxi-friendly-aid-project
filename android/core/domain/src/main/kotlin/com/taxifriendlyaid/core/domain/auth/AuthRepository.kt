package com.taxifriendlyaid.core.domain.auth

import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.model.account.EmailVerificationOutcome
import com.taxifriendlyaid.core.model.account.Registration
import com.taxifriendlyaid.core.model.account.RegistrationOutcome
import com.taxifriendlyaid.core.model.account.SessionState
import kotlinx.coroutines.flow.Flow

/**
 * Accounts and sessions. Email verification and password recovery use the
 * one-time codes Supabase Auth emails, so they work whichever device the email
 * is opened on.
 */
interface AuthRepository {
    /** The current state first, then every change. */
    val sessionState: Flow<SessionState>

    suspend fun signIn(email: String, password: String): AppResult<Unit>

    /**
     * Signs in, or creates an account, with an ID token from Sign in with
     * Google. [rawNonce] is the value whose SHA-256 hash was given to Google;
     * Supabase checks that the token carries that hash, so a captured token
     * cannot be replayed. New accounts start as passengers.
     */
    suspend fun signInWithGoogle(idToken: String, rawNonce: String): AppResult<Unit>

    /**
     * Creates an account. The chosen account type is a request: the backend
     * accepts only passenger or driver, and a driver still needs verification.
     */
    suspend fun register(registration: Registration): AppResult<RegistrationOutcome>

    suspend fun verifyEmail(email: String, code: String): AppResult<EmailVerificationOutcome>

    suspend fun resendVerificationCode(email: String): AppResult<Unit>

    /** Emails a reset code. Succeeds whether or not an account exists, so it cannot reveal which emails are registered. */
    suspend fun requestPasswordReset(email: String): AppResult<Unit>

    /**
     * Signs in with a reset code. The session state is then
     * [SessionState.PasswordRecovery] until [updatePassword] succeeds.
     */
    suspend fun verifyPasswordResetCode(email: String, code: String): AppResult<Unit>

    suspend fun updatePassword(newPassword: String): AppResult<Unit>

    /** Always ends the session on this device, even when the backend cannot be reached. */
    suspend fun signOut()
}
