package com.taxifriendlyaid.feature.profile.edit

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.testing.FakeProfileRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.testProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EditProfileViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val profiles =
        FakeProfileRepository(initial = testProfile(fullName = "Pat Passenger", phone = "+447700900123"))

    @Test
    fun `the form starts with the stored details`() {
        val viewModel = EditProfileViewModel(profiles)

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals("Pat Passenger", state.fullName)
        assertEquals("+447700900123", state.phone)
    }

    @Test
    fun `a failed load is shown and can be retried`() {
        profiles.refreshError = AppError.Network
        val viewModel = EditProfileViewModel(profiles)
        assertEquals(AppError.Network, viewModel.uiState.value.loadError)

        profiles.refreshError = null
        viewModel.load()

        assertNull(viewModel.uiState.value.loadError)
        assertEquals("Pat Passenger", viewModel.uiState.value.fullName)
    }

    @Test
    fun `a phone number without a country code is rejected locally`() {
        val viewModel = EditProfileViewModel(profiles)
        viewModel.onPhoneChange("07700 900123")

        viewModel.onSave()

        assertEquals(FieldError.INVALID, viewModel.uiState.value.phoneError)
        assertTrue(profiles.updates.isEmpty())
    }

    @Test
    fun `details are normalized before saving`() {
        val viewModel = EditProfileViewModel(profiles)
        viewModel.onFullNameChange("  Pat   Q  Passenger ")
        viewModel.onPhoneChange("0044 (7700) 900-123")

        viewModel.onSave()

        assertEquals(listOf("Pat Q Passenger" to "+447700900123"), profiles.updates)
        assertTrue(viewModel.uiState.value.saved)
        assertEquals("Pat Q Passenger", profiles.profile.value?.fullName)
    }

    @Test
    fun `clearing the phone number removes it`() {
        val viewModel = EditProfileViewModel(profiles)
        viewModel.onPhoneChange("   ")

        viewModel.onSave()

        assertEquals(listOf("Pat Passenger" to null), profiles.updates)
    }

    @Test
    fun `a rejected save keeps the form open with the reason`() {
        profiles.updateError = AppError.Business("invalid_input")
        val viewModel = EditProfileViewModel(profiles)

        viewModel.onSave()

        assertEquals(AppError.Business("invalid_input"), viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.saved)
        assertFalse(viewModel.uiState.value.isSaving)
    }
}
