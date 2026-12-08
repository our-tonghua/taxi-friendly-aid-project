package com.taxifriendlyaid.feature.auth.recovery

import androidx.lifecycle.SavedStateHandle
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.common.result.map
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.feature.auth.code.CodeEntryViewModel
import com.taxifriendlyaid.feature.auth.code.CodeOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * Checks a password-reset code. An accepted code signs the person in for the
 * sole purpose of choosing a new password: the session becomes
 * `PasswordRecovery` and the app shows the set-new-password screen.
 */
@HiltViewModel
class ResetCodeViewModel @Inject constructor(private val auth: AuthRepository, savedStateHandle: SavedStateHandle) :
    CodeEntryViewModel(
        email = savedStateHandle.get<String>(EMAIL_ARGUMENT).orEmpty(),
        // The previous screen sends the code just before opening this one.
        codeJustSent = true,
    ) {
    override suspend fun submitCode(email: String, code: String): AppResult<CodeOutcome> =
        auth.verifyPasswordResetCode(email, code).map { CodeOutcome.COMPLETED }

    override suspend fun sendNewCode(email: String): AppResult<Unit> = auth.requestPasswordReset(email)

    internal companion object {
        /** Property name of the reset-code route, read back from saved state. */
        const val EMAIL_ARGUMENT = "email"
    }
}
