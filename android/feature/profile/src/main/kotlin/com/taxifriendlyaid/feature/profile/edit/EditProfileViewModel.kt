package com.taxifriendlyaid.feature.profile.edit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.profile.ProfileRepository
import com.taxifriendlyaid.core.domain.validation.AccountRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.account.UserProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditProfileUiState(
    val isLoading: Boolean = true,
    val loadError: AppError? = null,
    val fullName: String = "",
    val phone: String = "",
    val fullNameError: FieldError? = null,
    val phoneError: FieldError? = null,
    val isSaving: Boolean = false,
    val error: AppError? = null,
    /** Set once the changes are stored: the screen closes. */
    val saved: Boolean = false,
)

/**
 * Edits the name and phone number on the account. The phone number is
 * optional, but when given it must include the country code, because the
 * database stores it in E.164 form and never guesses a country.
 */
@HiltViewModel
class EditProfileViewModel @Inject constructor(private val profileRepository: ProfileRepository) : ViewModel() {
    private val state = MutableStateFlow(EditProfileUiState())
    val uiState: StateFlow<EditProfileUiState> = state.asStateFlow()

    init {
        load()
    }

    fun load() {
        state.update { it.copy(isLoading = true, loadError = null) }
        viewModelScope.launch {
            val cached = profileRepository.profile.first()
            if (cached != null) {
                fill(cached)
                return@launch
            }
            when (val result = profileRepository.refresh()) {
                is AppResult.Success -> fill(result.value)
                is AppResult.Failure -> state.update { it.copy(isLoading = false, loadError = result.error) }
            }
        }
    }

    fun onFullNameChange(value: String) = state.update { it.copy(fullName = value, fullNameError = null, error = null) }

    fun onPhoneChange(value: String) = state.update { it.copy(phone = value, phoneError = null, error = null) }

    fun onSave() {
        val current = state.value
        if (current.isLoading || current.isSaving) return
        val fullNameError = AccountRules.validateFullName(current.fullName)
        val phoneError = AccountRules.validatePhone(current.phone, required = false)
        if (fullNameError != null || phoneError != null) {
            state.update { it.copy(fullNameError = fullNameError, phoneError = phoneError) }
            return
        }

        val fullName = AccountRules.normalizeFullName(current.fullName)
        val phone = AccountRules.normalizePhone(current.phone).ifEmpty { null }
        state.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            when (val result = profileRepository.updateProfile(fullName, phone)) {
                is AppResult.Success -> state.update { it.copy(isSaving = false, saved = true) }
                is AppResult.Failure -> state.update { it.copy(isSaving = false, error = result.error) }
            }
        }
    }

    private fun fill(profile: UserProfile) = state.update {
        it.copy(isLoading = false, fullName = profile.fullName, phone = profile.phone.orEmpty())
    }
}
