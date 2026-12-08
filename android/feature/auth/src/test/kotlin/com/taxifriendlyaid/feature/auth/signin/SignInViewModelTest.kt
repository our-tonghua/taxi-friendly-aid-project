package com.taxifriendlyaid.feature.auth.signin

import androidx.lifecycle.SavedStateHandle
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.validation.FieldError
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

class SignInViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val auth = FakeAuthRepository()

    private fun viewModel(email: String? = null) =
        SignInViewModel(auth, SavedStateHandle(listOfNotNull(email?.let { "email" to it }).toMap()))

    @Test
    fun `the email passed by navigation pre-fills the form`() {
        assertEquals("pat@example.com", viewModel(email = "pat@example.com").uiState.value.email)
        assertEquals("", viewModel().uiState.value.email)
    }

    @Test
    fun `a just-confirmed address is acknowledged`() {
        val viewModel = SignInViewModel(
            auth,
            SavedStateHandle(
                mapOf(
                    "email" to "pat@example.com",
                    "emailVerified" to true,
                ),
            ),
        )
        assertTrue(viewModel.uiState.value.emailVerified)
        assertFalse(viewModel().uiState.value.emailVerified)
    }

    @Test
    fun `invalid input is reported per field and nothing is sent`() {
        val viewModel = viewModel()
        viewModel.onEmailChange("not-an-email")

        viewModel.onSubmit()

        assertEquals(FieldError.INVALID, viewModel.uiState.value.emailError)
        assertEquals(FieldError.REQUIRED, viewModel.uiState.value.passwordError)
        assertTrue(auth.signIns.isEmpty())
    }

    @Test
    fun `editing a field clears its error`() {
        val viewModel = viewModel()
        viewModel.onSubmit()
        viewModel.onEmailChange("p")
        assertNull(viewModel.uiState.value.emailError)
        assertEquals(FieldError.REQUIRED, viewModel.uiState.value.passwordError)
    }

    @Test
    fun `a valid submission signs in with a normalized email`() {
        val viewModel = viewModel()
        viewModel.onEmailChange("  Pat@Example.com ")
        viewModel.onPasswordChange("correct horse battery")

        viewModel.onSubmit()

        assertEquals(listOf("pat@example.com" to "correct horse battery"), auth.signIns)
        assertEquals(SessionState.SignedIn(TEST_USER_ID, "pat@example.com"), auth.session.value)
        assertFalse(viewModel.uiState.value.isSubmitting)
        assertEquals("", viewModel.uiState.value.password)
    }

    @Test
    fun `a second tap while signing in is ignored`() {
        auth.gate = CompletableDeferred()
        val viewModel = viewModel()
        viewModel.onEmailChange("pat@example.com")
        viewModel.onPasswordChange("correct horse battery")

        viewModel.onSubmit()
        assertTrue(viewModel.uiState.value.isSubmitting)
        viewModel.onSubmit()

        auth.gate!!.complete(Unit)
        assertEquals(1, auth.signIns.size)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `a rejected sign-in shows the error and keeps the password for correction`() {
        auth.signInResult = AppResult.Failure(AppError.Business("invalid_credentials"))
        val viewModel = viewModel()
        viewModel.onEmailChange("pat@example.com")
        viewModel.onPasswordChange("wrong password")

        viewModel.onSubmit()

        assertEquals(AppError.Business("invalid_credentials"), viewModel.uiState.value.error)
        assertEquals("wrong password", viewModel.uiState.value.password)
        assertNull(viewModel.uiState.value.unverifiedEmail)
        assertEquals(SessionState.SignedOut, auth.session.value)
    }

    @Test
    fun `an unverified email offers the verification step for that address`() {
        auth.signInResult = AppResult.Failure(AppError.Business("email_not_confirmed"))
        val viewModel = viewModel()
        viewModel.onEmailChange("Pat@Example.com")
        viewModel.onPasswordChange("correct horse battery")

        viewModel.onSubmit()

        assertEquals("pat@example.com", viewModel.uiState.value.unverifiedEmail)
    }
}
