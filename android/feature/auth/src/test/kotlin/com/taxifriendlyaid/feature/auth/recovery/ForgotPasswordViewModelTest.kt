package com.taxifriendlyaid.feature.auth.recovery

import androidx.lifecycle.SavedStateHandle
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.testing.FakeAuthRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ForgotPasswordViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val auth = FakeAuthRepository()

    private fun viewModel(email: String = "") = ForgotPasswordViewModel(auth, SavedStateHandle(mapOf("email" to email)))

    @Test
    fun `the email typed on the sign-in screen is carried over`() {
        assertEquals("pat@example.com", viewModel(email = "pat@example.com").uiState.value.email)
    }

    @Test
    fun `an invalid email is caught before anything is sent`() {
        val viewModel = viewModel(email = "pat@")
        viewModel.onSubmit()
        assertEquals(FieldError.INVALID, viewModel.uiState.value.emailError)
        assertTrue(auth.passwordResetRequests.isEmpty())

        viewModel.onEmailChange("pat@example.com")
        assertNull(viewModel.uiState.value.emailError)
    }

    @Test
    fun `a request sends a code to the normalized address and moves on`() {
        val viewModel = viewModel(email = " Pat@Example.com ")

        viewModel.onSubmit()

        assertEquals(listOf("pat@example.com"), auth.passwordResetRequests)
        assertEquals("pat@example.com", viewModel.uiState.value.codeSentTo)
        assertFalse(viewModel.uiState.value.isSubmitting)

        viewModel.onCodeStepHandled()
        assertNull(viewModel.uiState.value.codeSentTo)
    }

    @Test
    fun `a failed request stays on the screen with the reason`() {
        auth.passwordResetRequestResult = AppResult.Failure(AppError.Business("over_email_send_rate_limit"))
        val viewModel = viewModel(email = "pat@example.com")

        viewModel.onSubmit()

        assertEquals(AppError.Business("over_email_send_rate_limit"), viewModel.uiState.value.error)
        assertNull(viewModel.uiState.value.codeSentTo)
    }
}
