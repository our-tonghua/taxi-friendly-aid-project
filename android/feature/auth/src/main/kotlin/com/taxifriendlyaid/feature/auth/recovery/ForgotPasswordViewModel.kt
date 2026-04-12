package com.taxifriendlyaid.feature.auth.recovery

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.domain.validation.AccountRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ForgotPasswordUiState(
    val email: String = "",
    val emailError: FieldError? = null,
    val isSubmitting: Boolean = false,
    val error: AppError? = null,
    /** Set once a code has been requested: the screen moves on to entering it. */
    val codeSentTo: String? = null,
)

/**
 * Asks Supabase to email a password-reset code. Supabase answers the same way
 * whether or not the address has an account, so the next screen cannot be
 * used to find out which addresses are registered.
 */
@HiltViewModel
class ForgotPasswordViewModel @Inject constructor(
    private val auth: AuthRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val state =
        MutableStateFlow(ForgotPasswordUiState(email = savedStateHandle.get<String>(EMAIL_ARGUMENT).orEmpty()))
    val uiState: StateFlow<ForgotPasswordUiState> = state.asStateFlow()

    fun onEmailChange(value: String) = state.update { it.copy(email = value, emailError = null, error = null) }

    fun onSubmit() {
        val current = state.value
        if (current.isSubmitting) return
        val emailError = AccountRules.validateEmail(current.email)
        if (emailError != null) {
            state.update { it.copy(emailError = emailError) }
            return
        }

        val email = AccountRules.normalizeEmail(current.email)
        state.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            when (val result = auth.requestPasswordReset(email)) {
                is AppResult.Success -> state.update { it.copy(isSubmitting = false, codeSentTo = email) }
                is AppResult.Failure -> state.update { it.copy(isSubmitting = false, error = result.error) }
            }
        }
    }

    /** The screen calls this once it has moved on to the code step. */
    fun onCodeStepHandled() = state.update { it.copy(codeSentTo = null) }

    internal companion object {
        /** Property name of the forgot-password route, read back from saved state. */
        const val EMAIL_ARGUMENT = "email"
    }
}
