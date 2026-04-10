package com.taxifriendlyaid.feature.auth.register

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.account.AccountType
import com.taxifriendlyaid.core.model.account.Registration
import com.taxifriendlyaid.core.model.account.RegistrationOutcome
import com.taxifriendlyaid.core.model.account.SessionState
import com.taxifriendlyaid.core.testing.FakeAuthRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.TEST_USER_ID
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RegisterViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val auth = FakeAuthRepository()
    private val viewModel = RegisterViewModel(auth)

    private fun fillValidForm(accountType: AccountType = AccountType.PASSENGER) {
        viewModel.onAccountTypeChange(accountType)
        viewModel.onFullNameChange("  Pat   Driver ")
        viewModel.onEmailChange(" Pat@Example.com ")
        viewModel.onPasswordChange("correct horse battery")
        viewModel.onPasswordConfirmationChange("correct horse battery")
    }

    @Test
    fun `new accounts default to passenger`() {
        assertEquals(AccountType.PASSENGER, viewModel.uiState.value.accountType)
        viewModel.onAccountTypeChange(AccountType.DRIVER)
        assertEquals(AccountType.DRIVER, viewModel.uiState.value.accountType)
    }

    @Test
    fun `an empty form reports every field and sends nothing`() {
        viewModel.onSubmit()

        val state = viewModel.uiState.value
        assertEquals(FieldError.REQUIRED, state.fullNameError)
        assertEquals(FieldError.REQUIRED, state.emailError)
        assertEquals(FieldError.REQUIRED, state.passwordError)
        assertEquals(FieldError.REQUIRED, state.passwordConfirmationError)
        assertTrue(auth.registrations.isEmpty())
    }

    @Test
    fun `a short password and a mismatched confirmation are caught locally`() {
        fillValidForm()
        viewModel.onPasswordChange("short")
        viewModel.onPasswordConfirmationChange("shorter")

        viewModel.onSubmit()

        assertEquals(FieldError.TOO_SHORT, viewModel.uiState.value.passwordError)
        assertEquals(FieldError.MISMATCH, viewModel.uiState.value.passwordConfirmationError)
        assertNull(viewModel.uiState.value.emailError)
        assertTrue(auth.registrations.isEmpty())
    }

    @Test
    fun `changing the password clears a mismatch on the confirmation`() {
        fillValidForm()
        viewModel.onPasswordConfirmationChange("something else")
        viewModel.onSubmit()
        assertEquals(FieldError.MISMATCH, viewModel.uiState.value.passwordConfirmationError)

        viewModel.onPasswordChange("something else")

        assertNull(viewModel.uiState.value.passwordConfirmationError)
    }

    @Test
    fun `a valid driver registration is normalized and moves on to the code step`() {
        fillValidForm(AccountType.DRIVER)

        viewModel.onSubmit()

        assertEquals(
            listOf(Registration("Pat Driver", "pat@example.com", "correct horse battery", AccountType.DRIVER)),
            auth.registrations,
        )
        val state = viewModel.uiState.value
        assertEquals("pat@example.com", state.verificationEmail)
        assertFalse(state.isSubmitting)
        assertEquals("", state.password)
        assertEquals("", state.passwordConfirmation)

        viewModel.onVerificationHandled()
        assertNull(viewModel.uiState.value.verificationEmail)
    }

    @Test
    fun `a project without email confirmation signs the new account in directly`() {
        auth.registerResult = AppResult.Success(RegistrationOutcome.SIGNED_IN)
        fillValidForm()

        viewModel.onSubmit()

        assertNull(viewModel.uiState.value.verificationEmail)
        assertEquals(SessionState.SignedIn(TEST_USER_ID, "pat@example.com"), auth.session.value)
    }

    @Test
    fun `a rejected registration shows the reason and keeps the form`() {
        auth.registerResult = AppResult.Failure(AppError.Business("weak_password"))
        fillValidForm()

        viewModel.onSubmit()

        val state = viewModel.uiState.value
        assertEquals(AppError.Business("weak_password"), state.error)
        assertEquals("correct horse battery", state.password)
        assertNull(state.verificationEmail)
        assertFalse(state.isSubmitting)
    }

    @Test
    fun `a second tap while the account is being created is ignored`() {
        auth.gate = CompletableDeferred()
        fillValidForm()

        viewModel.onSubmit()
        assertTrue(viewModel.uiState.value.isSubmitting)
        viewModel.onSubmit()
        auth.gate!!.complete(Unit)

        assertEquals(1, auth.registrations.size)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }
}
