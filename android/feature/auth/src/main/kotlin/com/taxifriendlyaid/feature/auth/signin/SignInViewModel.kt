package com.taxifriendlyaid.feature.auth.signin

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

data class SignInUiState(
    val email: String = "",
    val password: String = "",
    val emailError: FieldError? = null,
    val passwordError: FieldError? = null,
    val isSubmitting: Boolean = false,
    val error: AppError? = null,
    /** Set when the password was right but the email is not verified yet: the screen offers the code step. */
    val unverifiedEmail: String? = null,
    /** The address was confirmed just before this screen opened. */
    val emailVerified: Boolean = false,
)

/**
 * Signs in with email and password. On success nothing navigates from here:
 * the app reacts to the new session and leaves the sign-in flow.
 */
@HiltViewModel
class SignInViewModel @Inject constructor(private val auth: AuthRepository, savedStateHandle: SavedStateHandle) :
    ViewModel() {
    private val state = MutableStateFlow(
        SignInUiState(
            email = savedStateHandle.get<String>(EMAIL_ARGUMENT).orEmpty(),
            emailVerified = savedStateHandle.get<Boolean>(EMAIL_VERIFIED_ARGUMENT) ?: false,
        ),
    )
    val uiState: StateFlow<SignInUiState> = state.asStateFlow()

    fun onEmailChange(value: String) = state.update { it.copy(email = value, emailError = null, error = null) }

    fun onPasswordChange(value: String) = state.update { it.copy(password = value, passwordError = null, error = null) }

    fun onSubmit() {
        val current = state.value
        if (current.isSubmitting) return
        // Only presence is checked for the password: sign-in must not lock out
        // anyone whose password predates a stricter rule.
        val emailError = AccountRules.validateEmail(current.email)
        val passwordError = if (current.password.isEmpty()) FieldError.REQUIRED else null
        if (emailError != null || passwordError != null) {
            state.update { it.copy(emailError = emailError, passwordError = passwordError) }
            return
        }

        val email = AccountRules.normalizeEmail(current.email)
        state.update { it.copy(isSubmitting = true, error = null, unverifiedEmail = null) }
        viewModelScope.launch {
            when (val result = auth.signIn(email, current.password)) {
                is AppResult.Success -> state.update { it.copy(isSubmitting = false, password = "") }

                is AppResult.Failure -> state.update {
                    it.copy(
                        isSubmitting = false,
                        error = result.error,
                        unverifiedEmail = email.takeIf {
                            (result.error as? AppError.Business)?.code ==
                                EMAIL_NOT_CONFIRMED
                        },
                    )
                }
            }
        }
    }

    internal companion object {
        /** Property names of the sign-in route, read back from saved state. */
        const val EMAIL_ARGUMENT = "email"
        const val EMAIL_VERIFIED_ARGUMENT = "emailVerified"
        const val EMAIL_NOT_CONFIRMED = "email_not_confirmed"
    }
}
