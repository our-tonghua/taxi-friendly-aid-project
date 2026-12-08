package com.taxifriendlyaid.feature.auth.recovery

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.account.SessionState
import com.taxifriendlyaid.core.testing.FakeAuthRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.TEST_EMAIL
import com.taxifriendlyaid.core.testing.TEST_USER_ID
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SetNewPasswordViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val auth = FakeAuthRepository(initial = SessionState.PasswordRecovery(TEST_USER_ID, TEST_EMAIL))
    private val viewModel = SetNewPasswordViewModel(auth)

    @Test
    fun `the new password must meet the rules and be confirmed`() {
        viewModel.onPasswordChange("short")
        viewModel.onPasswordConfirmationChange("other")

        viewModel.onSubmit()

        assertEquals(FieldError.TOO_SHORT, viewModel.uiState.value.passwordError)
        assertEquals(FieldError.MISMATCH, viewModel.uiState.value.passwordConfirmationError)
        assertTrue(auth.newPasswords.isEmpty())
    }

    @Test
    fun `saving the password ends recovery with a normal session`() {
        viewModel.onPasswordChange("a brand new password")
        viewModel.onPasswordConfirmationChange("a brand new password")

        viewModel.onSubmit()

        assertEquals(listOf("a brand new password"), auth.newPasswords)
        assertEquals(SessionState.SignedIn(TEST_USER_ID, TEST_EMAIL), auth.session.value)
        assertEquals("", viewModel.uiState.value.password)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `a rejected password keeps the recovery session and the form`() {
        auth.updatePasswordResult = AppResult.Failure(AppError.Business("same_password"))
        viewModel.onPasswordChange("my old password")
        viewModel.onPasswordConfirmationChange("my old password")

        viewModel.onSubmit()

        assertEquals(AppError.Business("same_password"), viewModel.uiState.value.error)
        assertEquals("my old password", viewModel.uiState.value.password)
        assertEquals(SessionState.PasswordRecovery(TEST_USER_ID, TEST_EMAIL), auth.session.value)
    }

    @Test
    fun `cancelling signs out`() {
        viewModel.onCancel()

        assertEquals(1, auth.signOuts)
        assertEquals(SessionState.SignedOut, auth.session.value)
        assertFalse(viewModel.uiState.value.isCancelling)
    }

    @Test
    fun `cancelling is ignored while the password is being saved`() {
        auth.gate = CompletableDeferred()
        viewModel.onPasswordChange("a brand new password")
        viewModel.onPasswordConfirmationChange("a brand new password")
        viewModel.onSubmit()

        viewModel.onCancel()
        auth.gate!!.complete(Unit)

        assertEquals(0, auth.signOuts)
        assertEquals(SessionState.SignedIn(TEST_USER_ID, TEST_EMAIL), auth.session.value)
    }
}
