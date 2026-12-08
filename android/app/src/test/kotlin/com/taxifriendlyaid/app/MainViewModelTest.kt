package com.taxifriendlyaid.app

import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.model.ThemeMode
import com.taxifriendlyaid.core.model.account.SessionState
import com.taxifriendlyaid.core.network.BackendConfig
import com.taxifriendlyaid.core.network.BackendConfigProblem
import com.taxifriendlyaid.core.testing.FakeAuthRepository
import com.taxifriendlyaid.core.testing.FakeUserPreferencesRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.TEST_EMAIL
import com.taxifriendlyaid.core.testing.TEST_USER_ID
import javax.inject.Provider
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MainViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val preferences = FakeUserPreferencesRepository()
    private val auth = FakeAuthRepository(initial = SessionState.Loading)
    private val configured =
        BackendConfig(supabaseUrl = "https://project.supabase.co", supabaseAnonKey = "sb_publishable_test")

    private fun viewModel(
        config: BackendConfig = configured,
        repository: Provider<AuthRepository> = Provider {
            auth
        },
    ) = MainViewModel(preferences, config, repository)

    private fun TestScope.subscribe(viewModel: MainViewModel) {
        backgroundScope.launch { viewModel.uiState.collect {} }
    }

    private val MainViewModel.ready: MainUiState.Ready
        get() = uiState.value as MainUiState.Ready

    @Test
    fun `an unusable configuration is reported without creating the Supabase client`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val viewModel = viewModel(
                config = BackendConfig(supabaseUrl = "", supabaseAnonKey = ""),
                repository = Provider { error("The Supabase-backed repository must not be created") },
            )
            subscribe(viewModel)

            assertEquals(AppContent.BackendNotConfigured(BackendConfigProblem.MISSING_URL), viewModel.ready.content)
        }

    @Test
    fun `the content follows the session`() = runTest(mainDispatcherRule.testDispatcher) {
        val viewModel = viewModel()
        subscribe(viewModel)
        assertEquals(AppContent.RestoringSession, viewModel.ready.content)

        auth.session.value = SessionState.SignedOut
        assertEquals(AppContent.SignedOut, viewModel.ready.content)

        auth.session.value = SessionState.PasswordRecovery(TEST_USER_ID, TEST_EMAIL)
        assertEquals(AppContent.PasswordRecovery(TEST_EMAIL), viewModel.ready.content)

        auth.session.value = SessionState.SignedIn(TEST_USER_ID, TEST_EMAIL)
        assertEquals(AppContent.SignedIn(TEST_USER_ID), viewModel.ready.content)
    }

    @Test
    fun `the theme comes from the saved preferences`() = runTest(mainDispatcherRule.testDispatcher) {
        val viewModel = viewModel()
        subscribe(viewModel)
        assertEquals(ThemeMode.SYSTEM, viewModel.ready.themeMode)

        preferences.setThemeMode(ThemeMode.DARK)

        assertEquals(ThemeMode.DARK, viewModel.ready.themeMode)
    }
}
