package com.taxifriendlyaid.feature.profile.driver

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.driver.DriverOnboardingRepository
import com.taxifriendlyaid.core.domain.validation.DriverRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import com.taxifriendlyaid.core.model.driver.VehicleCategory
import com.taxifriendlyaid.core.model.driver.VehicleDetails
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VehicleUiState(
    val isLoading: Boolean = true,
    val loadError: AppError? = null,
    val registrationNumber: String = "",
    val make: String = "",
    val model: String = "",
    val color: String = "",
    val modelYear: String = "",
    val vin: String = "",
    val category: VehicleCategory = VehicleCategory.STANDARD,
    val seats: String = DEFAULT_SEATS.toString(),
    val registrationNumberError: FieldError? = null,
    val makeError: FieldError? = null,
    val modelError: FieldError? = null,
    val colorError: FieldError? = null,
    val modelYearError: FieldError? = null,
    val vinError: FieldError? = null,
    val seatsError: FieldError? = null,
    /** An approved driver who changes the vehicle goes back to review; the form says so before saving. */
    val changeRequiresReview: Boolean = false,
    val isSaving: Boolean = false,
    val error: AppError? = null,
    val saved: Boolean = false,
) {
    internal val hasFieldErrors: Boolean
        get() = listOf(registrationNumberError, makeError, modelError, colorError, modelYearError, vinError, seatsError)
            .any { it != null }

    companion object {
        const val DEFAULT_SEATS = 4
    }
}

/** The vehicle a driver will use. A driver has one active vehicle; saving replaces its details. */
@HiltViewModel
class VehicleViewModel @Inject constructor(
    private val repository: DriverOnboardingRepository,
    private val clock: Clock,
) : ViewModel() {
    private val state = MutableStateFlow(VehicleUiState())
    val uiState: StateFlow<VehicleUiState> = state.asStateFlow()

    init {
        load()
    }

    fun load() {
        state.update { it.copy(isLoading = true, loadError = null) }
        viewModelScope.launch {
            when (val result = repository.load()) {
                is AppResult.Success -> {
                    val onboarding = result.value
                    val details = onboarding.vehicle?.details
                    state.update {
                        val loaded = it.copy(
                            isLoading = false,
                            changeRequiresReview = onboarding.status == DriverVerificationStatus.APPROVED,
                        )
                        if (details == null) {
                            loaded
                        } else {
                            loaded.copy(
                                registrationNumber = details.registrationNumber,
                                make = details.make,
                                model = details.model,
                                color = details.color,
                                modelYear = details.modelYear?.toString().orEmpty(),
                                vin = details.vin.orEmpty(),
                                category = details.category,
                                seats = details.seats.toString(),
                            )
                        }
                    }
                }

                is AppResult.Failure -> state.update { it.copy(isLoading = false, loadError = result.error) }
            }
        }
    }

    fun onRegistrationNumberChange(value: String) =
        state.update { it.copy(registrationNumber = value, registrationNumberError = null, error = null) }

    fun onMakeChange(value: String) = state.update { it.copy(make = value, makeError = null, error = null) }

    fun onModelChange(value: String) = state.update { it.copy(model = value, modelError = null, error = null) }

    fun onColorChange(value: String) = state.update { it.copy(color = value, colorError = null, error = null) }

    fun onModelYearChange(value: String) =
        state.update { it.copy(modelYear = value.filter(Char::isDigit).take(4), modelYearError = null, error = null) }

    fun onVinChange(value: String) = state.update { it.copy(vin = value, vinError = null, error = null) }

    fun onCategoryChange(value: VehicleCategory) = state.update { it.copy(category = value, error = null) }

    fun onSeatsChange(value: String) = state.update {
        it.copy(seats = value.filter(Char::isDigit).take(1), seatsError = null, error = null)
    }

    fun onSave() {
        val current = state.value
        if (current.isLoading || current.isSaving) return
        val seats = current.seats.toIntOrNull()
        val checked = current.copy(
            registrationNumberError = DriverRules.validateRegistration(current.registrationNumber),
            makeError = DriverRules.validateMake(current.make),
            modelError = DriverRules.validateModel(current.model),
            colorError = DriverRules.validateColor(current.color),
            modelYearError = DriverRules.validateModelYear(current.modelYear, LocalDate.now(clock).year),
            vinError = DriverRules.validateVin(current.vin),
            seatsError = if (seats == null) FieldError.REQUIRED else DriverRules.validateSeats(seats),
        )
        if (checked.hasFieldErrors || seats == null) {
            state.value = checked
            return
        }

        val details = VehicleDetails(
            registrationNumber = DriverRules.normalizeRegistration(current.registrationNumber),
            make = current.make.trim(),
            model = current.model.trim(),
            color = current.color.trim(),
            modelYear = current.modelYear.trim().toIntOrNull(),
            vin = DriverRules.normalizeVin(current.vin).ifEmpty { null },
            category = current.category,
            seats = seats,
        )
        state.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            when (val result = repository.saveVehicle(details)) {
                is AppResult.Success -> state.update { it.copy(isSaving = false, saved = true) }
                is AppResult.Failure -> state.update { it.copy(isSaving = false, error = result.error) }
            }
        }
    }
}
