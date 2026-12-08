package com.taxifriendlyaid.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.datastore.UserPreferencesRepository
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.domain.profile.ProfileRepository
import com.taxifriendlyaid.core.model.ThemeMode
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

data class ProfileUiState(
    val profile: UserProfile? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val isLoading: Boolean = false,
    val error: AppError? = null,
    val isSigningOut: Boolean = false,
    val isBecomingDriver: Boolean = false,
    val becomeDriverError: AppError? = null,
    /** Set once the account became a driver account: the screen opens driver verification. */
    val driverOnboardingRequested: Boolean = false,
)

/** The account overview: who is signed in, this device's appearance setting, and signing out. */
@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val authRepository: AuthRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
) : ViewModel() {
    private data class Status(
        val isLoading: Boolean = false,
        val error: AppError? = null,
        val isSigningOut: Boolean = false,
        val isBecomingDriver: Boolean = false,
        val becomeDriverError: AppError? = null,
        val driverOnboardingRequested: Boolean = false,
    )

    private val status = MutableStateFlow(Status())

    val uiState: StateFlow<ProfileUiState> =
        combine(profileRepository.profile, userPreferencesRepository.userPreferences, status) {
                profile,
                preferences,
                status,
            ->
            ProfileUiState(
                profile = profile,
                themeMode = preferences.themeMode,
                isLoading = status.isLoading,
                error = status.error,
                isSigningOut = status.isSigningOut,
                isBecomingDriver = status.isBecomingDriver,
                becomeDriverError = status.becomeDriverError,
                driverOnboardingRequested = status.driverOnboardingRequested,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = ProfileUiState(isLoading = true),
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

    fun onThemeModeChange(themeMode: ThemeMode) {
        viewModelScope.launch { userPreferencesRepository.setThemeMode(themeMode) }
    }

    fun onSignOut() {
        if (status.value.isSigningOut) return
        status.update { it.copy(isSigningOut = true) }
        // The session ends and the app replaces the signed-in screens.
        viewModelScope.launch { authRepository.signOut() }
    }

    /**
     * Adds the driver role. A passenger stays a passenger as well, and the
     * new driver can take rides only after verification.
     */
    fun onBecomeDriver() {
        if (status.value.isBecomingDriver) return
        status.update { it.copy(isBecomingDriver = true, becomeDriverError = null) }
        viewModelScope.launch {
            when (val result = profileRepository.becomeDriver()) {
                is AppResult.Success -> status.update {
                    it.copy(isBecomingDriver = false, driverOnboardingRequested = true)
                }

                is AppResult.Failure -> status.update {
                    it.copy(isBecomingDriver = false, becomeDriverError = result.error)
                }
            }
        }
    }

    /** The screen calls this once it has opened driver verification. */
    fun onDriverOnboardingOpened() = status.update { it.copy(driverOnboardingRequested = false) }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
