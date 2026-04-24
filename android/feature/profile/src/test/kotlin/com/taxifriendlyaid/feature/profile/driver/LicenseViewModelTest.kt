package com.taxifriendlyaid.feature.profile.driver

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.driver.DriverLicense
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import com.taxifriendlyaid.core.testing.FakeDriverOnboardingRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.testOnboarding
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LicenseViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val today = LocalDate.of(2026, 12, 8)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)
    private val repository = FakeDriverOnboardingRepository()

    private fun viewModel() = LicenseViewModel(repository, clock)

    @Test
    fun `the form starts with the stored license`() {
        repository.stored = testOnboarding(license = DriverLicense("AB123456", "GB", LocalDate.of(2030, 1, 31)))

        val state = viewModel().uiState.value

        assertFalse(state.isLoading)
        assertEquals("AB123456", state.number)
        assertEquals("GB", state.country)
        assertEquals(LocalDate.of(2030, 1, 31), state.expiresOn)
    }

    @Test
    fun `the country code is kept to two upper-case letters`() {
        val viewModel = viewModel()
        viewModel.onCountryChange("gbr")
        assertEquals("GB", viewModel.uiState.value.country)
    }

    @Test
    fun `missing details are reported per field`() {
        val viewModel = viewModel()

        viewModel.onSave()

        val state = viewModel.uiState.value
        assertEquals(FieldError.REQUIRED, state.numberError)
        assertEquals(FieldError.REQUIRED, state.countryError)
        assertEquals(FieldError.REQUIRED, state.expiresOnError)
        assertTrue(repository.savedLicenses.isEmpty())
    }

    @Test
    fun `a license expiring today is already expired`() {
        val viewModel = viewModel()
        viewModel.onNumberChange("AB123456")
        viewModel.onCountryChange("GB")
        viewModel.onExpiresOnChange(today)

        viewModel.onSave()

        assertEquals(FieldError.NOT_IN_FUTURE, viewModel.uiState.value.expiresOnError)
        assertTrue(repository.savedLicenses.isEmpty())
    }

    @Test
    fun `valid details are normalized, saved and close the form`() {
        val viewModel = viewModel()
        viewModel.onNumberChange(" ab 1234 56 ")
        viewModel.onCountryChange("gb")
        viewModel.onExpiresOnChange(today.plusDays(1))

        viewModel.onSave()

        assertEquals(listOf(DriverLicense("AB123456", "GB", today.plusDays(1))), repository.savedLicenses)
        assertTrue(viewModel.uiState.value.saved)
    }

    @Test
    fun `a rejected save shows the reason`() {
        repository.saveError = AppError.Business("invalid_input")
        val viewModel = viewModel()
        viewModel.onNumberChange("AB123456")
        viewModel.onCountryChange("GB")
        viewModel.onExpiresOnChange(today.plusYears(3))

        viewModel.onSave()

        assertEquals(AppError.Business("invalid_input"), viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.saved)
    }

    @Test
    fun `a failed load can be retried`() {
        repository.loadError = AppError.Network
        val viewModel = viewModel()
        assertEquals(AppError.Network, viewModel.uiState.value.loadError)

        repository.loadError = null
        viewModel.load()

        assertNull(viewModel.uiState.value.loadError)
    }

    @Test
    fun `an approved driver is warned that changes go back to review`() {
        assertFalse(viewModel().uiState.value.changeRequiresReview)
        repository.stored = testOnboarding(status = DriverVerificationStatus.APPROVED)
        assertTrue(viewModel().uiState.value.changeRequiresReview)
    }
}
