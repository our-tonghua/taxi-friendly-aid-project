package com.taxifriendlyaid.feature.auth.recovery

import androidx.lifecycle.SavedStateHandle
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.model.account.SessionState
import com.taxifriendlyaid.core.testing.FakeAuthRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.TEST_EMAIL
import com.taxifriendlyaid.core.testing.TEST_USER_ID
import com.taxifriendlyaid.feature.auth.code.CodeEntryViewModel.Companion.RESEND_COOLDOWN_SECONDS
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ResetCodeViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val auth = FakeAuthRepository()
    private val viewModel by lazy { ResetCodeViewModel(auth, SavedStateHandle(mapOf("email" to TEST_EMAIL))) }

    @Test
    fun `the code was just sent, so a new one has to wait`() {
        assertEquals(RESEND_COOLDOWN_SECONDS, viewModel.uiState.value.resendCooldownSeconds)
        viewModel.onResend()
        assertTrue(auth.passwordResetRequests.isEmpty())
    }

    @Test
    fun `after the countdown a new code is requested the same way as the first`() {
        val scheduler = mainDispatcherRule.testDispatcher.scheduler
        viewModel.uiState.value
        scheduler.advanceTimeBy(RESEND_COOLDOWN_SECONDS * 1_000L)
        scheduler.runCurrent()

        viewModel.onResend()

        assertEquals(listOf(TEST_EMAIL), auth.passwordResetRequests)
        assertTrue(viewModel.uiState.value.codeResent)
    }

    @Test
    fun `an accepted code starts password recovery`() {
        viewModel.onCodeChange("654321")

        viewModel.onSubmit()

        assertEquals(listOf(TEST_EMAIL to "654321"), auth.passwordResetCodes)
        assertEquals(SessionState.PasswordRecovery(TEST_USER_ID, TEST_EMAIL), auth.session.value)
        assertFalse(viewModel.uiState.value.signInRequired)
    }

    @Test
    fun `a rejected code leaves the person signed out`() {
        auth.passwordResetCodeResult = AppResult.Failure(AppError.Business("otp_expired"))
        viewModel.onCodeChange("654321")

        viewModel.onSubmit()

        assertEquals(AppError.Business("otp_expired"), viewModel.uiState.value.error)
        assertEquals(SessionState.SignedOut, auth.session.value)
    }
}
