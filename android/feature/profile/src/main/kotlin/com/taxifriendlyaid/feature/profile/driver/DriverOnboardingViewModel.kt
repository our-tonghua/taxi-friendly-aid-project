package com.taxifriendlyaid.feature.profile.driver

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.driver.DriverOnboardingRepository
import com.taxifriendlyaid.core.model.driver.DriverOnboarding
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DriverOnboardingUiState(
    val onboarding: DriverOnboarding? = null,
    val isLoading: Boolean = false,
    val error: AppError? = null,
) {
    val checklist: List<ChecklistItem> get() = onboarding?.checklist().orEmpty()
}

/**
 * The driver-verification overview. The screen calls [refresh] every time it
 * comes back into view, so steps completed on other screens show up at once.
 */
@HiltViewModel
class DriverOnboardingViewModel @Inject constructor(private val repository: DriverOnboardingRepository) : ViewModel() {
    private val state = MutableStateFlow(DriverOnboardingUiState())
    val uiState: StateFlow<DriverOnboardingUiState> = state.asStateFlow()

    fun refresh() {
        if (state.value.isLoading) return
        state.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            when (val result = repository.load()) {
                is AppResult.Success -> state.update { it.copy(isLoading = false, onboarding = result.value) }
                is AppResult.Failure -> state.update { it.copy(isLoading = false, error = result.error) }
            }
        }
    }
}
