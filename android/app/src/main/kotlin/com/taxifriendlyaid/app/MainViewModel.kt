package com.taxifriendlyaid.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.datastore.UserPreferencesRepository
import com.taxifriendlyaid.core.model.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

sealed interface MainUiState {
    /** Preferences have not been read yet. The first frame is held back until they are. */
    data object Loading : MainUiState

    data class Ready(val themeMode: ThemeMode) : MainUiState
}

@HiltViewModel
class MainViewModel @Inject constructor(userPreferencesRepository: UserPreferencesRepository) : ViewModel() {
    val uiState: StateFlow<MainUiState> =
        userPreferencesRepository.userPreferences
            .map<_, MainUiState> { MainUiState.Ready(it.themeMode) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = MainUiState.Loading,
            )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
