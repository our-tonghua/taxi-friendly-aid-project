package com.taxifriendlyaid.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.domain.profile.ProfileRepository
import com.taxifriendlyaid.core.model.account.UserProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val profile: UserProfile? = null,
    val isLoading: Boolean = false,
    val error: AppError? = null,
    val isSigningOut: Boolean = false,
)

/** The signed-in start screen until the map and the driver dashboard arrive. */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {
    private data class Status(
        val isLoading: Boolean = false,
        val error: AppError? = null,
        val isSigningOut: Boolean = false,
    )

    private val status = MutableStateFlow(Status())

    val uiState: StateFlow<HomeUiState> =
        combine(profileRepository.profile, status) { profile, status ->
            HomeUiState(
                profile = profile,
                isLoading = status.isLoading,
                error = status.error,
                isSigningOut = status.isSigningOut,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = HomeUiState(isLoading = true),
        )

    init {
        refresh()
    }

    fun refresh() {
        if (status.value.isLoading) return
        status.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            val result = profileRepository.refresh()
            status.update { it.copy(isLoading = false, error = (result as? AppResult.Failure)?.error) }
        }
    }

    fun signOut() {
        if (status.value.isSigningOut) return
        status.update { it.copy(isSigningOut = true) }
        // The session ends, and the app replaces this screen with the signed-out one.
        viewModelScope.launch { authRepository.signOut() }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
