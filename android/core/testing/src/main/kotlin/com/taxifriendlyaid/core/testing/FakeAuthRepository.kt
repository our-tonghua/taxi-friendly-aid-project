package com.taxifriendlyaid.core.testing

import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.model.account.EmailVerificationOutcome
import com.taxifriendlyaid.core.model.account.Registration
import com.taxifriendlyaid.core.model.account.RegistrationOutcome
import com.taxifriendlyaid.core.model.account.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * An [AuthRepository] that records every call and answers with configurable
 * results. Successful sign-ins and verifications move [session] the way the
 * real repository would.
 */
class FakeAuthRepository(initial: SessionState = SessionState.SignedOut) : AuthRepository {
    val session = MutableStateFlow(initial)
    override val sessionState: StateFlow<SessionState> = session

    /** While set, every call waits for it, so tests can observe a request in flight. */
    var gate: CompletableDeferred<Unit>? = null

    var signInResult: AppResult<Unit> = AppResult.Success(Unit)
    val signIns = mutableListOf<Pair<String, String>>()

    var registerResult: AppResult<RegistrationOutcome> = AppResult.Success(RegistrationOutcome.VERIFICATION_REQUIRED)
    val registrations = mutableListOf<Registration>()

    var verifyEmailResult: AppResult<EmailVerificationOutcome> = AppResult.Success(EmailVerificationOutcome.SIGNED_IN)
    val emailVerifications = mutableListOf<Pair<String, String>>()

    var googleSignInResult: AppResult<Unit> = AppResult.Success(Unit)
    val googleSignIns = mutableListOf<Pair<String, String>>()

    var resendResult: AppResult<Unit> = AppResult.Success(Unit)
    val resends = mutableListOf<String>()

    var passwordResetRequestResult: AppResult<Unit> = AppResult.Success(Unit)
    val passwordResetRequests = mutableListOf<String>()

    var passwordResetCodeResult: AppResult<Unit> = AppResult.Success(Unit)
    val passwordResetCodes = mutableListOf<Pair<String, String>>()

    var updatePasswordResult: AppResult<Unit> = AppResult.Success(Unit)
    val newPasswords = mutableListOf<String>()

    var signOuts = 0
        private set

    override suspend fun signIn(email: String, password: String): AppResult<Unit> {
        signIns += email to password
        gate?.await()
        if (signInResult is AppResult.Success) session.value = SessionState.SignedIn(TEST_USER_ID, email)
        return signInResult
    }

    override suspend fun signInWithGoogle(idToken: String, rawNonce: String): AppResult<Unit> {
        googleSignIns += idToken to rawNonce
        gate?.await()
        if (googleSignInResult is AppResult.Success) session.value = SessionState.SignedIn(TEST_USER_ID, TEST_EMAIL)
        return googleSignInResult
    }

    override suspend fun register(registration: Registration): AppResult<RegistrationOutcome> {
        registrations += registration
        gate?.await()
        val result = registerResult
        if (result is AppResult.Success && result.value == RegistrationOutcome.SIGNED_IN) {
            session.value = SessionState.SignedIn(TEST_USER_ID, registration.email)
        }
        return result
    }

    override suspend fun verifyEmail(email: String, code: String): AppResult<EmailVerificationOutcome> {
        emailVerifications += email to code
        gate?.await()
        val result = verifyEmailResult
        if (result is AppResult.Success && result.value == EmailVerificationOutcome.SIGNED_IN) {
            session.value = SessionState.SignedIn(TEST_USER_ID, email)
        }
        return result
    }

    override suspend fun resendVerificationCode(email: String): AppResult<Unit> {
        resends += email
        gate?.await()
        return resendResult
    }

    override suspend fun requestPasswordReset(email: String): AppResult<Unit> {
        passwordResetRequests += email
        gate?.await()
        return passwordResetRequestResult
    }

    override suspend fun verifyPasswordResetCode(email: String, code: String): AppResult<Unit> {
        passwordResetCodes += email to code
        gate?.await()
        if (passwordResetCodeResult is AppResult.Success) {
            session.value =
                SessionState.PasswordRecovery(TEST_USER_ID, email)
        }
        return passwordResetCodeResult
    }

    override suspend fun updatePassword(newPassword: String): AppResult<Unit> {
        newPasswords += newPassword
        gate?.await()
        val current = session.value
        if (updatePasswordResult is AppResult.Success && current is SessionState.PasswordRecovery) {
            session.value = SessionState.SignedIn(current.userId, current.email)
        }
        return updatePasswordResult
    }

    override suspend fun signOut() {
        signOuts++
        session.value = SessionState.SignedOut
    }
}
