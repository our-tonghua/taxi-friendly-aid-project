package com.taxifriendlyaid.core.data.auth

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.data.supabaseCall
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.model.account.EmailVerificationOutcome
import com.taxifriendlyaid.core.model.account.Registration
import com.taxifriendlyaid.core.model.account.RegistrationOutcome
import com.taxifriendlyaid.core.model.account.SessionState
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.OtpVerifyResult
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.IDToken
import io.github.jan.supabase.auth.status.SessionStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.scan
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Singleton
internal class SupabaseAuthRepository @Inject constructor(private val client: SupabaseClient) : AuthRepository {
    private val auth: Auth get() = client.auth

    /** Set while a password-reset code is being used, until the new password is saved. */
    private val recoveryInProgress = MutableStateFlow(false)

    override val sessionState: Flow<SessionState> =
        combine(auth.sessionStatus, recoveryInProgress) { status, recovery -> status to recovery }
            .scan<Pair<SessionStatus, Boolean>, SessionState>(SessionState.Loading) { previous, (status, recovery) ->
                nextSessionState(previous, status, recovery)
            }
            .distinctUntilChanged()

    override suspend fun signIn(email: String, password: String): AppResult<Unit> = supabaseCall {
        auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
    }

    override suspend fun signInWithGoogle(idToken: String, rawNonce: String): AppResult<Unit> = supabaseCall {
        auth.signInWith(IDToken) {
            this.idToken = idToken
            provider = Google
            nonce = rawNonce
        }
    }

    override suspend fun register(registration: Registration): AppResult<RegistrationOutcome> = supabaseCall {
        auth.signUpWith(Email) {
            email = registration.email
            password = registration.password
            // Read by the sign-up trigger in the database, which honours only
            // "passenger" or "driver" and never grants a staff role.
            data = buildJsonObject {
                put("full_name", registration.fullName)
                put("requested_role", registration.accountType.storageKey)
            }
        }
        if (auth.currentSessionOrNull() == null) {
            RegistrationOutcome.VERIFICATION_REQUIRED
        } else {
            RegistrationOutcome.SIGNED_IN
        }
    }

    override suspend fun verifyEmail(email: String, code: String): AppResult<EmailVerificationOutcome> = supabaseCall {
        // Type "email" verifies sign-up confirmation codes.
        when (auth.verifyEmailOtp(type = OtpType.Email.EMAIL, email = email, token = code)) {
            is OtpVerifyResult.Authenticated -> EmailVerificationOutcome.SIGNED_IN
            is OtpVerifyResult.VerifiedNoSession -> EmailVerificationOutcome.SIGN_IN_REQUIRED
        }
    }

    override suspend fun resendVerificationCode(email: String): AppResult<Unit> =
        supabaseCall { auth.resendEmail(type = OtpType.Email.SIGNUP, email = email) }

    override suspend fun requestPasswordReset(email: String): AppResult<Unit> =
        supabaseCall { auth.resetPasswordForEmail(email = email) }

    override suspend fun verifyPasswordResetCode(email: String, code: String): AppResult<Unit> {
        // Set first, so the session that verification creates is reported as a
        // recovery from its very first emission.
        recoveryInProgress.value = true
        val result = supabaseCall {
            when (auth.verifyEmailOtp(type = OtpType.Email.RECOVERY, email = email, token = code)) {
                is OtpVerifyResult.Authenticated -> Unit

                is OtpVerifyResult.VerifiedNoSession -> throw IllegalStateException(
                    "Recovery code verified without a session",
                )
            }
        }
        if (result is AppResult.Failure) recoveryInProgress.value = false
        return result
    }

    override suspend fun updatePassword(newPassword: String): AppResult<Unit> {
        if (auth.currentSessionOrNull() == null) return AppResult.Failure(AppError.Unauthorized)
        return supabaseCall {
            auth.updateUser { password = newPassword }
            recoveryInProgress.value = false
        }
    }

    override suspend fun signOut() {
        try {
            auth.signOut()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (unreachable: Exception) {
            // The server could not be told. End the session here anyway: the
            // tokens it issued expire on their own.
            auth.clearSession()
        } finally {
            recoveryInProgress.value = false
        }
    }
}
