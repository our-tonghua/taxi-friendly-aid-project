package com.taxifriendlyaid.feature.profile

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.model.ThemeMode
import com.taxifriendlyaid.core.model.account.SessionState
import com.taxifriendlyaid.core.testing.FakeAuthRepository
import com.taxifriendlyaid.core.testing.FakeProfileRepository
import com.taxifriendlyaid.core.testing.FakeUserPreferencesRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.TEST_EMAIL
import com.taxifriendlyaid.core.testing.TEST_USER_ID
import com.taxifriendlyaid.core.testing.testProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class ProfileViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val profiles = FakeProfileRepository()
    private val auth = FakeAuthRepository(initial = SessionState.SignedIn(TEST_USER_ID, TEST_EMAIL))
    private val preferences = FakeUserPreferencesRepository()

    private fun TestScope.subscribedViewModel(): ProfileViewModel {
        val viewModel = ProfileViewModel(profiles, auth, preferences)
        backgroundScope.launch { viewModel.uiState.collect {} }
        return viewModel
    }

    @Test
    fun `the profile is loaded when the screen opens`() = runTest(mainDispatcherRule.testDispatcher) {
        val viewModel = subscribedViewModel()

        assertEquals(1, profiles.refreshes)
        assertEquals(testProfile(), viewModel.uiState.value.profile)
        assertFalse(viewModel.uiState.value.isLoading)
    }

    @Test
    fun `a failed load can be retried`() = runTest(mainDispatcherRule.testDispatcher) {
        profiles.refreshError = AppError.Network
        val viewModel = subscribedViewModel()
        assertEquals(AppError.Network, viewModel.uiState.value.error)
        assertNull(viewModel.uiState.value.profile)

        profiles.refreshError = null
        viewModel.refresh()

        assertNull(viewModel.uiState.value.error)
        assertEquals(testProfile(), viewModel.uiState.value.profile)
    }

    @Test
    fun `the theme choice is saved on this device`() = runTest(mainDispatcherRule.testDispatcher) {
        val viewModel = subscribedViewModel()

        viewModel.onThemeModeChange(ThemeMode.DARK)

        assertEquals(ThemeMode.DARK, viewModel.uiState.value.themeMode)
    }

    @Test
    fun `signing out ends the session once`() = runTest(mainDispatcherRule.testDispatcher) {
        val viewModel = subscribedViewModel()
        profiles.gate = CompletableDeferred()

        viewModel.onSignOut()
        viewModel.onSignOut()

        assertEquals(1, auth.signOuts)
        assertEquals(SessionState.SignedOut, auth.session.value)
    }
}
