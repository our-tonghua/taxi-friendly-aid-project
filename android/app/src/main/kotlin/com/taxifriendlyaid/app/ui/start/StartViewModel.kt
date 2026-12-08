package com.taxifriendlyaid.app.ui.start

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.datastore.UserPreferencesRepository
import com.taxifriendlyaid.core.model.ThemeMode
import com.taxifriendlyaid.core.network.BackendConfig
import com.taxifriendlyaid.core.network.BackendConfigProblem
import com.taxifriendlyaid.core.network.BackendHealthChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the start screen knows about the backend this build points at. */
enum class BackendStatus {
    NOT_CONFIGURED,
    INVALID_URL,
    SECRET_KEY_IN_CLIENT,
    CHECKING,
    CONNECTED,
    UNREACHABLE,
    KEY_REJECTED,
    FAILED,
    ;

    /** A new check can change the outcome only when the configuration itself is usable. */
    val canRetry: Boolean get() = this == UNREACHABLE || this == KEY_REJECTED || this == FAILED
}

data class StartUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val backendStatus: BackendStatus = BackendStatus.CHECKING,
)

@HiltViewModel
class StartViewModel @Inject constructor(
    private val userPreferencesRepository: UserPreferencesRepository,
    private val backendConfig: BackendConfig,
    private val healthChecker: BackendHealthChecker,
) : ViewModel() {
    private val backendStatus = MutableStateFlow(statusFor(backendConfig.problem()) ?: BackendStatus.CHECKING)

    val uiState: StateFlow<StartUiState> =
        combine(userPreferencesRepository.userPreferences, backendStatus) { preferences, status ->
            StartUiState(themeMode = preferences.themeMode, backendStatus = status)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = StartUiState(backendStatus = backendStatus.value),
        )

    init {
        checkBackend()
    }

    fun onThemeModeSelected(themeMode: ThemeMode) {
        viewModelScope.launch { userPreferencesRepository.setThemeMode(themeMode) }
    }

    fun onRetryBackendCheck() {
        if (backendStatus.value.canRetry) checkBackend()
    }

    private fun checkBackend() {
        if (!backendConfig.isUsable) return
        backendStatus.value = BackendStatus.CHECKING
        viewModelScope.launch {
            backendStatus.value = when (val result = healthChecker.check()) {
                is AppResult.Success -> BackendStatus.CONNECTED

                is AppResult.Failure -> when (result.error) {
                    AppError.Network -> BackendStatus.UNREACHABLE
                    AppError.Forbidden -> BackendStatus.KEY_REJECTED
                    AppError.NotConfigured -> BackendStatus.NOT_CONFIGURED
                    else -> BackendStatus.FAILED
                }
            }
        }
    }

    private fun statusFor(problem: BackendConfigProblem?): BackendStatus? = when (problem) {
        null -> null
        BackendConfigProblem.MISSING_URL, BackendConfigProblem.MISSING_KEY -> BackendStatus.NOT_CONFIGURED
        BackendConfigProblem.INVALID_URL, BackendConfigProblem.INSECURE_URL -> BackendStatus.INVALID_URL
        BackendConfigProblem.SECRET_KEY_IN_CLIENT -> BackendStatus.SECRET_KEY_IN_CLIENT
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
