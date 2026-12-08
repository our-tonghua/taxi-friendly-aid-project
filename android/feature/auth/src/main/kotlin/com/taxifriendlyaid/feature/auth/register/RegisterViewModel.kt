package com.taxifriendlyaid.feature.auth.register

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.domain.validation.AccountRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.account.AccountType
import com.taxifriendlyaid.core.model.account.Registration
import com.taxifriendlyaid.core.model.account.RegistrationOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RegisterUiState(
    val accountType: AccountType = AccountType.PASSENGER,
    val fullName: String = "",
    val email: String = "",
    val password: String = "",
    val passwordConfirmation: String = "",
    val fullNameError: FieldError? = null,
    val emailError: FieldError? = null,
    val passwordError: FieldError? = null,
    val passwordConfirmationError: FieldError? = null,
    val isSubmitting: Boolean = false,
    val error: AppError? = null,
    /** Set once the account exists and Supabase has emailed a code: the screen moves on to it. */
    val verificationEmail: String? = null,
) {
    val hasFieldErrors: Boolean
        get() = listOf(fullNameError, emailError, passwordError, passwordConfirmationError).any { it != null }
}

/**
 * Creates an account as a passenger or a driver. The rules are the ones the
 * database and Supabase Auth enforce, checked here first so mistakes show
 * next to the field. A driver account can sign in at once but takes no rides
 * until its documents are approved.
 */
@HiltViewModel
class RegisterViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    private val state = MutableStateFlow(RegisterUiState())
    val uiState: StateFlow<RegisterUiState> = state.asStateFlow()

    fun onAccountTypeChange(value: AccountType) = state.update { it.copy(accountType = value, error = null) }

    fun onFullNameChange(value: String) = state.update { it.copy(fullName = value, fullNameError = null, error = null) }

    fun onEmailChange(value: String) = state.update { it.copy(email = value, emailError = null, error = null) }

    fun onPasswordChange(value: String) = state.update {
        // A changed password may now match, or no longer match, the confirmation.
        it.copy(password = value, passwordError = null, passwordConfirmationError = null, error = null)
    }

    fun onPasswordConfirmationChange(value: String) =
        state.update { it.copy(passwordConfirmation = value, passwordConfirmationError = null, error = null) }

    fun onSubmit() {
        val current = state.value
        if (current.isSubmitting) return
        val checked = current.copy(
            fullNameError = AccountRules.validateFullName(current.fullName),
            emailError = AccountRules.validateEmail(current.email),
            passwordError = AccountRules.validatePassword(current.password),
            passwordConfirmationError = AccountRules.validatePasswordConfirmation(
                current.password,
                current.passwordConfirmation,
            ),
        )
        if (checked.hasFieldErrors) {
            state.value = checked
            return
        }

        val registration = Registration(
            fullName = AccountRules.normalizeFullName(current.fullName),
            email = AccountRules.normalizeEmail(current.email),
            password = current.password,
            accountType = current.accountType,
        )
        state.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            when (val result = auth.register(registration)) {
                is AppResult.Success -> state.update {
                    // The passwords are not needed any more; going back means typing them again.
                    it.copy(
                        isSubmitting = false,
                        password = "",
                        passwordConfirmation = "",
                        verificationEmail = registration.email.takeIf {
                            result.value == RegistrationOutcome.VERIFICATION_REQUIRED
                        },
                    )
                }

                is AppResult.Failure -> state.update { it.copy(isSubmitting = false, error = result.error) }
            }
        }
    }

    /** The screen calls this once it has moved on to the code step. */
    fun onVerificationHandled() = state.update { it.copy(verificationEmail = null) }
}
