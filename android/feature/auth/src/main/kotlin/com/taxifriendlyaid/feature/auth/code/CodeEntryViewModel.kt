package com.taxifriendlyaid.feature.auth.code

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.validation.AccountRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What happened after a code was accepted. */
enum class CodeOutcome {
    /** The account now has a session; the app moves on by itself. */
    COMPLETED,

    /** The code was accepted but no session came back, so the person signs in next. */
    SIGN_IN_REQUIRED,
}

data class CodeEntryUiState(
    val email: String,
    val code: String = "",
    val codeError: FieldError? = null,
    val isSubmitting: Boolean = false,
    val isResending: Boolean = false,
    /** Seconds until another code may be requested; 0 when it may be requested now. */
    val resendCooldownSeconds: Int = 0,
    val codeResent: Boolean = false,
    val error: AppError? = null,
    val signInRequired: Boolean = false,
)

/**
 * A code emailed by Supabase Auth: entering it, and asking for a new one.
 * Subclasses say what the code is for. A new code may be requested once a
 * minute, which matches the default email rate limit of a hosted project.
 */
abstract class CodeEntryViewModel(email: String, codeJustSent: Boolean) : ViewModel() {
    private val state = MutableStateFlow(CodeEntryUiState(email = email))
    val uiState: StateFlow<CodeEntryUiState> = state.asStateFlow()

    private var cooldown: Job? = null

    init {
        if (codeJustSent) startCooldown()
    }

    protected abstract suspend fun submitCode(email: String, code: String): AppResult<CodeOutcome>

    protected abstract suspend fun sendNewCode(email: String): AppResult<Unit>

    /** Keeps ASCII digits only, so a pasted "123 456" becomes "123456". */
    fun onCodeChange(value: String) {
        val digits = value.filter { it in '0'..'9' }.take(MAX_CODE_LENGTH)
        state.update { it.copy(code = digits, codeError = null, error = null) }
    }

    fun onSubmit() {
        val current = state.value
        if (current.isSubmitting) return
        val codeError = AccountRules.validateOtp(current.code)
        if (codeError != null) {
            state.update { it.copy(codeError = codeError) }
            return
        }

        state.update { it.copy(isSubmitting = true, error = null, codeResent = false) }
        viewModelScope.launch {
            when (val result = submitCode(current.email, AccountRules.normalizeOtp(current.code))) {
                is AppResult.Success -> state.update {
                    it.copy(isSubmitting = false, signInRequired = result.value == CodeOutcome.SIGN_IN_REQUIRED)
                }

                is AppResult.Failure -> state.update { it.copy(isSubmitting = false, error = result.error) }
            }
        }
    }

    fun onResend() {
        val current = state.value
        if (current.isResending || current.resendCooldownSeconds > 0) return

        state.update { it.copy(isResending = true, error = null, codeResent = false) }
        viewModelScope.launch {
            when (val result = sendNewCode(current.email)) {
                is AppResult.Success -> {
                    state.update { it.copy(isResending = false, codeResent = true) }
                    startCooldown()
                }

                is AppResult.Failure -> {
                    state.update { it.copy(isResending = false, error = result.error) }
                    if ((result.error as? AppError.Business)?.code in rateLimitCodes) startCooldown()
                }
            }
        }
    }

    /** The screen calls this once it has moved on to sign-in. */
    fun onSignInHandled() = state.update { it.copy(signInRequired = false) }

    private fun startCooldown() {
        cooldown?.cancel()
        cooldown = viewModelScope.launch {
            for (remaining in RESEND_COOLDOWN_SECONDS downTo 1) {
                state.update { it.copy(resendCooldownSeconds = remaining) }
                delay(1_000)
            }
            state.update { it.copy(resendCooldownSeconds = 0) }
        }
    }

    companion object {
        const val RESEND_COOLDOWN_SECONDS = 60

        /** Supabase Auth allows codes of up to 10 digits (`otp_length`). */
        const val MAX_CODE_LENGTH = 10

        private val rateLimitCodes = setOf("over_email_send_rate_limit", "over_request_rate_limit", "rate_limited")
    }
}
