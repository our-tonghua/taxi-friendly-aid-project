package com.taxifriendlyaid.feature.profile.driver

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.driver.DriverOnboardingRepository
import com.taxifriendlyaid.core.domain.validation.DriverRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LicenseUiState(
    val isLoading: Boolean = true,
    val loadError: AppError? = null,
    val number: String = "",
    val country: String = "",
    val expiresOn: LocalDate? = null,
    /** An approved driver who changes the license goes back to review; the form says so before saving. */
    val changeRequiresReview: Boolean = false,
    val numberError: FieldError? = null,
    val countryError: FieldError? = null,
    val expiresOnError: FieldError? = null,
    val isSaving: Boolean = false,
    val error: AppError? = null,
    val saved: Boolean = false,
)

/** The driver's license details: number, issuing country and expiry date. */
@HiltViewModel
class LicenseViewModel @Inject constructor(
    private val repository: DriverOnboardingRepository,
    private val clock: Clock,
) : ViewModel() {
    private val state = MutableStateFlow(LicenseUiState())
    val uiState: StateFlow<LicenseUiState> = state.asStateFlow()

    init {
        load()
    }

    fun load() {
        state.update { it.copy(isLoading = true, loadError = null) }
        viewModelScope.launch {
            when (val result = repository.load()) {
                is AppResult.Success -> {
                    val license = result.value.license
                    state.update {
                        it.copy(
                            isLoading = false,
                            changeRequiresReview = result.value.status == DriverVerificationStatus.APPROVED,
                            number = license.number.orEmpty(),
                            country = license.country.orEmpty(),
                            expiresOn = license.expiresOn,
                        )
                    }
                }

                is AppResult.Failure -> state.update { it.copy(isLoading = false, loadError = result.error) }
            }
        }
    }

    fun onNumberChange(value: String) = state.update { it.copy(number = value, numberError = null, error = null) }

    /** Country codes are two letters, so anything longer is cut off while typing. */
    fun onCountryChange(value: String) =
        state.update { it.copy(country = value.trim().take(2).uppercase(), countryError = null, error = null) }

    fun onExpiresOnChange(value: LocalDate) = state.update {
        it.copy(expiresOn = value, expiresOnError = null, error = null)
    }

    fun onSave() {
        val current = state.value
        if (current.isLoading || current.isSaving) return
        val today = LocalDate.now(clock)
        val numberError = DriverRules.validateLicenseNumber(current.number)
        val countryError = DriverRules.validateCountry(current.country)
        val expiresOnError = DriverRules.validateLicenseExpiry(current.expiresOn, today)
        if (numberError != null || countryError != null || expiresOnError != null) {
            state.update {
                it.copy(numberError = numberError, countryError = countryError, expiresOnError = expiresOnError)
            }
            return
        }

        state.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            val result = repository.saveLicense(
                number = DriverRules.normalizeLicenseNumber(current.number),
                country = DriverRules.normalizeCountry(current.country),
                expiresOn = requireNotNull(current.expiresOn),
            )
            when (result) {
                is AppResult.Success -> state.update { it.copy(isSaving = false, saved = true) }
                is AppResult.Failure -> state.update { it.copy(isSaving = false, error = result.error) }
            }
        }
    }
}
