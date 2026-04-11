package com.taxifriendlyaid.feature.auth.verify

import androidx.lifecycle.SavedStateHandle
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.common.result.map
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.model.account.EmailVerificationOutcome
import com.taxifriendlyaid.feature.auth.code.CodeEntryViewModel
import com.taxifriendlyaid.feature.auth.code.CodeOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Confirms a new account's email address with the code Supabase sent at sign-up. */
@HiltViewModel
class VerifyEmailViewModel @Inject constructor(private val auth: AuthRepository, savedStateHandle: SavedStateHandle) :
    CodeEntryViewModel(
        email = savedStateHandle.get<String>(EMAIL_ARGUMENT).orEmpty(),
        codeJustSent = savedStateHandle.get<Boolean>(CODE_JUST_SENT_ARGUMENT) ?: false,
    ) {
    override suspend fun submitCode(email: String, code: String): AppResult<CodeOutcome> =
        auth.verifyEmail(email, code).map { outcome ->
            when (outcome) {
                EmailVerificationOutcome.SIGNED_IN -> CodeOutcome.COMPLETED
                EmailVerificationOutcome.SIGN_IN_REQUIRED -> CodeOutcome.SIGN_IN_REQUIRED
            }
        }

    override suspend fun sendNewCode(email: String): AppResult<Unit> = auth.resendVerificationCode(email)

    internal companion object {
        /** Property names of the verification route, read back from saved state. */
        const val EMAIL_ARGUMENT = "email"
        const val CODE_JUST_SENT_ARGUMENT = "codeJustSent"
    }
}
