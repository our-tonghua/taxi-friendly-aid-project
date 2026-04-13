package com.taxifriendlyaid.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.datastore.UserPreferencesRepository
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.model.ThemeMode
import com.taxifriendlyaid.core.model.account.SessionState
import com.taxifriendlyaid.core.network.BackendConfig
import com.taxifriendlyaid.core.network.BackendConfigProblem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import javax.inject.Provider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

sealed interface MainUiState {
    /** Preferences have not been read yet. The first frame is held back until they are. */
    data object Loading : MainUiState

    data class Ready(val themeMode: ThemeMode, val content: AppContent) : MainUiState
}

/** What fills the window. Each kind of content has its own navigation, so nothing leaks between them. */
sealed interface AppContent {
    /** The build has no usable Supabase configuration, so nothing else can work. */
    data class BackendNotConfigured(val problem: BackendConfigProblem) : AppContent

    /**
     * A stored session is being read or refreshed. Offline this can last until
     * the network returns, so it is an in-app screen rather than a held frame.
     */
    data object RestoringSession : AppContent

    data object SignedOut : AppContent

    /** A password-reset code was accepted; nothing else is shown until a new password is saved. */
    data class PasswordRecovery(val email: String?) : AppContent

    /** Keyed by user, so a different account never inherits the previous one's screens. */
    data class SignedIn(val userId: String) : AppContent
}

@HiltViewModel
class MainViewModel @Inject constructor(
    userPreferencesRepository: UserPreferencesRepository,
    backendConfig: BackendConfig,
    // A Provider, because creating the repository creates the Supabase client,
    // which refuses an unusable configuration.
    authRepository: Provider<AuthRepository>,
) : ViewModel() {
    private val content: Flow<AppContent> =
        backendConfig.problem()?.let { problem -> flowOf(AppContent.BackendNotConfigured(problem)) }
            ?: authRepository.get().sessionState.map { it.toContent() }

    val uiState: StateFlow<MainUiState> =
        combine(userPreferencesRepository.userPreferences, content) { preferences, content ->
            MainUiState.Ready(themeMode = preferences.themeMode, content = content)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = MainUiState.Loading,
        )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

internal fun SessionState.toContent(): AppContent = when (this) {
    SessionState.Loading -> AppContent.RestoringSession
    SessionState.SignedOut -> AppContent.SignedOut
    is SessionState.PasswordRecovery -> AppContent.PasswordRecovery(email)
    is SessionState.SignedIn -> AppContent.SignedIn(userId)
}
