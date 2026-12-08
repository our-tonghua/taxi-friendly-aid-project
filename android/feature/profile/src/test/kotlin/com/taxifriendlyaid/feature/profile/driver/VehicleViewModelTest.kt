package com.taxifriendlyaid.feature.profile.driver

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import com.taxifriendlyaid.core.model.driver.Vehicle
import com.taxifriendlyaid.core.model.driver.VehicleCategory
import com.taxifriendlyaid.core.model.driver.VehicleDetails
import com.taxifriendlyaid.core.testing.FakeDriverOnboardingRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.testOnboarding
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VehicleViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val clock = Clock.fixed(LocalDate.of(2026, 12, 8).atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)
    private val repository = FakeDriverOnboardingRepository()
    private val prius = VehicleDetails("AB12CDE", "Toyota", "Prius", "Silver", 2022, null, VehicleCategory.COMFORT, 4)

    private fun viewModel() = VehicleViewModel(repository, clock)

    private fun VehicleViewModel.fillValid() {
        onRegistrationNumberChange("ab12 cde")
        onMakeChange(" Toyota ")
        onModelChange("Prius")
        onColorChange("Silver")
    }

    @Test
    fun `a new vehicle starts with four seats in the standard category`() {
        val state = viewModel().uiState.value
        assertEquals("4", state.seats)
        assertEquals(VehicleCategory.STANDARD, state.category)
        assertFalse(state.changeRequiresReview)
    }

    @Test
    fun `the form starts with the stored vehicle`() {
        repository.stored = testOnboarding().copy(vehicle = Vehicle("v1", prius))

        val state = viewModel().uiState.value

        assertEquals("AB12CDE", state.registrationNumber)
        assertEquals("2022", state.modelYear)
        assertEquals(VehicleCategory.COMFORT, state.category)
    }

    @Test
    fun `an approved driver is warned that changes go back to review`() {
        repository.stored = testOnboarding(status = DriverVerificationStatus.APPROVED)
        assertTrue(viewModel().uiState.value.changeRequiresReview)
    }

    @Test
    fun `required fields and impossible values are caught locally`() {
        val viewModel = viewModel()
        viewModel.onModelYearChange("1975")
        viewModel.onVinChange("OOO")
        viewModel.onSeatsChange("9")

        viewModel.onSave()

        val state = viewModel.uiState.value
        assertEquals(FieldError.REQUIRED, state.registrationNumberError)
        assertEquals(FieldError.REQUIRED, state.makeError)
        assertEquals(FieldError.OUT_OF_RANGE, state.modelYearError)
        assertEquals(FieldError.INVALID, state.vinError)
        assertEquals(FieldError.OUT_OF_RANGE, state.seatsError)
        assertTrue(repository.savedVehicles.isEmpty())
    }

    @Test
    fun `next year's models are accepted but not later ones`() {
        val viewModel = viewModel()
        viewModel.fillValid()
        viewModel.onModelYearChange("2028")
        viewModel.onSave()
        assertEquals(FieldError.OUT_OF_RANGE, viewModel.uiState.value.modelYearError)

        viewModel.onModelYearChange("2027")
        viewModel.onSave()
        assertEquals(2027, repository.savedVehicles.single().modelYear)
    }

    @Test
    fun `a valid vehicle is normalized, saved and closes the form`() {
        val viewModel = viewModel()
        viewModel.fillValid()
        viewModel.onVinChange(" jt2bf22k1w0123456 ")
        viewModel.onCategoryChange(VehicleCategory.XL)
        viewModel.onSeatsChange("6")

        viewModel.onSave()

        assertEquals(
            listOf(
                VehicleDetails(
                    "AB12CDE",
                    "Toyota",
                    "Prius",
                    "Silver",
                    null,
                    "JT2BF22K1W0123456",
                    VehicleCategory.XL,
                    6,
                ),
            ),
            repository.savedVehicles,
        )
        assertTrue(viewModel.uiState.value.saved)
    }

    @Test
    fun `a duplicate registration is reported`() {
        repository.saveError = AppError.Business("already_exists")
        val viewModel = viewModel()
        viewModel.fillValid()

        viewModel.onSave()

        assertEquals(AppError.Business("already_exists"), viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.saved)
    }
}
