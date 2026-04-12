package com.taxifriendlyaid.feature.auth.recovery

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

data class SetNewPasswordUiState(
    val password: String = "",
    val passwordConfirmation: String = "",
    val passwordError: FieldError? = null,
    val passwordConfirmationError: FieldError? = null,
    val isSubmitting: Boolean = false,
    val isCancelling: Boolean = false,
    val error: AppError? = null,
) {
    val isBusy: Boolean get() = isSubmitting || isCancelling
}

/**
 * The last step of a password reset. Saving the password turns the recovery
 * session into a normal one; cancelling signs out, so a reset abandoned
 * halfway never leaves the app signed in.
 */
@HiltViewModel
class SetNewPasswordViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    private val state = MutableStateFlow(SetNewPasswordUiState())
    val uiState: StateFlow<SetNewPasswordUiState> = state.asStateFlow()

    fun onPasswordChange(value: String) = state.update {
        it.copy(password = value, passwordError = null, passwordConfirmationError = null, error = null)
    }

    fun onPasswordConfirmationChange(value: String) =
        state.update { it.copy(passwordConfirmation = value, passwordConfirmationError = null, error = null) }

    fun onSubmit() {
        val current = state.value
        if (current.isBusy) return
        val passwordError = AccountRules.validatePassword(current.password)
        val confirmationError = AccountRules.validatePasswordConfirmation(
            current.password,
            current.passwordConfirmation,
        )
        if (passwordError != null || confirmationError != null) {
            state.update { it.copy(passwordError = passwordError, passwordConfirmationError = confirmationError) }
            return
        }

        state.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            when (val result = auth.updatePassword(current.password)) {
                is AppResult.Success -> state.update {
                    it.copy(isSubmitting = false, password = "", passwordConfirmation = "")
                }

                is AppResult.Failure -> state.update { it.copy(isSubmitting = false, error = result.error) }
            }
        }
    }

    fun onCancel() {
        if (state.value.isBusy) return
        state.update { it.copy(isCancelling = true) }
        viewModelScope.launch {
            // Never fails: the repository clears the local session even if the server cannot be reached.
            auth.signOut()
            state.update { it.copy(isCancelling = false) }
        }
    }
}
