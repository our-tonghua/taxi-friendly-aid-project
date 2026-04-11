package com.taxifriendlyaid.feature.auth.verify

import androidx.lifecycle.SavedStateHandle
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.account.EmailVerificationOutcome
import com.taxifriendlyaid.core.model.account.SessionState
import com.taxifriendlyaid.core.testing.FakeAuthRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.TEST_EMAIL
import com.taxifriendlyaid.core.testing.TEST_USER_ID
import com.taxifriendlyaid.feature.auth.code.CodeEntryViewModel.Companion.RESEND_COOLDOWN_SECONDS
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VerifyEmailViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val auth = FakeAuthRepository()
    private val scheduler get() = mainDispatcherRule.testDispatcher.scheduler

    private fun viewModel(codeJustSent: Boolean = false) = VerifyEmailViewModel(
        auth,
        SavedStateHandle(mapOf("email" to TEST_EMAIL, "codeJustSent" to codeJustSent)),
    )

    private fun advanceSeconds(seconds: Int) {
        scheduler.advanceTimeBy(seconds * 1_000L)
        scheduler.runCurrent()
    }

    @Test
    fun `a code sent just before the screen opened starts the resend countdown`() {
        val viewModel = viewModel(codeJustSent = true)
        assertEquals(TEST_EMAIL, viewModel.uiState.value.email)
        assertEquals(RESEND_COOLDOWN_SECONDS, viewModel.uiState.value.resendCooldownSeconds)

        advanceSeconds(1)
        assertEquals(RESEND_COOLDOWN_SECONDS - 1, viewModel.uiState.value.resendCooldownSeconds)

        advanceSeconds(RESEND_COOLDOWN_SECONDS)
        assertEquals(0, viewModel.uiState.value.resendCooldownSeconds)
    }

    @Test
    fun `resending is ignored during the countdown`() {
        val viewModel = viewModel(codeJustSent = true)
        viewModel.onResend()
        assertTrue(auth.resends.isEmpty())
    }

    @Test
    fun `without a fresh code a new one can be requested at once and then the countdown restarts`() {
        val viewModel = viewModel(codeJustSent = false)
        assertEquals(0, viewModel.uiState.value.resendCooldownSeconds)

        viewModel.onResend()

        assertEquals(listOf(TEST_EMAIL), auth.resends)
        assertTrue(viewModel.uiState.value.codeResent)
        assertFalse(viewModel.uiState.value.isResending)
        assertEquals(RESEND_COOLDOWN_SECONDS, viewModel.uiState.value.resendCooldownSeconds)
    }

    @Test
    fun `a rate-limited resend shows the error and waits before allowing another`() {
        auth.resendResult = AppResult.Failure(AppError.Business("over_email_send_rate_limit"))
        val viewModel = viewModel()

        viewModel.onResend()

        assertEquals(AppError.Business("over_email_send_rate_limit"), viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.codeResent)
        assertEquals(RESEND_COOLDOWN_SECONDS, viewModel.uiState.value.resendCooldownSeconds)
    }

    @Test
    fun `other resend failures leave resending available`() {
        auth.resendResult = AppResult.Failure(AppError.Network)
        val viewModel = viewModel()

        viewModel.onResend()

        assertEquals(AppError.Network, viewModel.uiState.value.error)
        assertEquals(0, viewModel.uiState.value.resendCooldownSeconds)
    }

    @Test
    fun `only ASCII digits are kept and the code is capped at ten`() {
        val viewModel = viewModel()
        viewModel.onCodeChange("12 34-56ab7890123")
        assertEquals("1234567890", viewModel.uiState.value.code)
    }

    @Test
    fun `missing and short codes are rejected without a request`() {
        val viewModel = viewModel()
        viewModel.onSubmit()
        assertEquals(FieldError.REQUIRED, viewModel.uiState.value.codeError)

        viewModel.onCodeChange("12345")
        assertNull(viewModel.uiState.value.codeError)
        viewModel.onSubmit()
        assertEquals(FieldError.INVALID, viewModel.uiState.value.codeError)
        assertTrue(auth.emailVerifications.isEmpty())
    }

    @Test
    fun `a valid code confirms the address and signs in`() {
        val viewModel = viewModel()
        viewModel.onCodeChange("123 456")

        viewModel.onSubmit()

        assertEquals(listOf(TEST_EMAIL to "123456"), auth.emailVerifications)
        assertEquals(SessionState.SignedIn(TEST_USER_ID, TEST_EMAIL), auth.session.value)
        assertFalse(viewModel.uiState.value.isSubmitting)
        assertFalse(viewModel.uiState.value.signInRequired)
    }

    @Test
    fun `a confirmed address without a session moves on to sign-in once`() {
        auth.verifyEmailResult = AppResult.Success(EmailVerificationOutcome.SIGN_IN_REQUIRED)
        val viewModel = viewModel()
        viewModel.onCodeChange("123456")

        viewModel.onSubmit()
        assertTrue(viewModel.uiState.value.signInRequired)

        viewModel.onSignInHandled()
        assertFalse(viewModel.uiState.value.signInRequired)
    }

    @Test
    fun `a rejected code shows why and stays in the field`() {
        auth.verifyEmailResult = AppResult.Failure(AppError.Business("otp_expired"))
        val viewModel = viewModel()
        viewModel.onCodeChange("123456")

        viewModel.onSubmit()

        assertEquals(AppError.Business("otp_expired"), viewModel.uiState.value.error)
        assertEquals("123456", viewModel.uiState.value.code)
        assertEquals(SessionState.SignedOut, auth.session.value)

        viewModel.onCodeChange("123457")
        assertNull(viewModel.uiState.value.error)
    }
}
