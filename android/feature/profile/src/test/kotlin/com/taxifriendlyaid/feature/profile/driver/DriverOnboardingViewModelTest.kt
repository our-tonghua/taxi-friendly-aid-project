package com.taxifriendlyaid.feature.profile.driver

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.model.driver.DocumentStatus
import com.taxifriendlyaid.core.model.driver.DriverDocument
import com.taxifriendlyaid.core.model.driver.DriverDocumentType
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import com.taxifriendlyaid.core.model.driver.OnboardingRequirement
import com.taxifriendlyaid.core.testing.FakeDriverOnboardingRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import com.taxifriendlyaid.core.testing.testOnboarding
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DriverOnboardingViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun document(type: DriverDocumentType, status: DocumentStatus, uploadedAt: Long, note: String? = null) =
        DriverDocument(
            id = "$type-$uploadedAt",
            type = type,
            status = status,
            expiresOn = LocalDate.of(2030, 1, 1),
            reviewNote = note,
            uploadedAt = Instant.ofEpochSecond(uploadedAt),
        )

    @Test
    fun `a new driver sees every step to do`() {
        val onboarding = testOnboarding(
            missing = listOf(
                OnboardingRequirement.NameAndPhone,
                OnboardingRequirement.LicenseDetails,
                OnboardingRequirement.ValidLicenseExpiry,
                OnboardingRequirement.ActiveVehicle,
                OnboardingRequirement.Document(DriverDocumentType.INSURANCE),
                OnboardingRequirement.Document(DriverDocumentType.DRIVING_LICENSE),
            ),
        )

        assertEquals(
            listOf(
                ChecklistItem(ChecklistStep.NameAndPhone, StepState.TO_DO),
                ChecklistItem(ChecklistStep.License, StepState.TO_DO),
                ChecklistItem(ChecklistStep.Vehicle, StepState.TO_DO),
                ChecklistItem(ChecklistStep.Document(DriverDocumentType.DRIVING_LICENSE), StepState.TO_DO),
                ChecklistItem(ChecklistStep.Document(DriverDocumentType.INSURANCE), StepState.TO_DO),
            ),
            onboarding.checklist(),
        )
    }

    @Test
    fun `an expired license date alone keeps the license step open`() {
        val onboarding = testOnboarding(missing = listOf(OnboardingRequirement.ValidLicenseExpiry))
        assertEquals(StepState.TO_DO, onboarding.checklist().single { it.step == ChecklistStep.License }.state)
    }

    @Test
    fun `documents show the state of their latest upload`() {
        val onboarding = testOnboarding(
            missing = listOf(OnboardingRequirement.Document(DriverDocumentType.INSURANCE)),
        ).copy(
            documents = listOf(
                document(DriverDocumentType.IDENTITY, DocumentStatus.PENDING, uploadedAt = 10),
                document(DriverDocumentType.VEHICLE_REGISTRATION, DocumentStatus.APPROVED, uploadedAt = 10),
                // Rejected, then uploaded again: the new upload counts.
                document(DriverDocumentType.DRIVING_LICENSE, DocumentStatus.REJECTED, uploadedAt = 5, note = "Blurry"),
                document(DriverDocumentType.DRIVING_LICENSE, DocumentStatus.PENDING, uploadedAt = 20),
                // Rejected and still missing: shows why.
                document(DriverDocumentType.INSURANCE, DocumentStatus.REJECTED, uploadedAt = 10, note = "Expired"),
            ),
        )

        val documents = onboarding.checklist().filter { it.step is ChecklistStep.Document }

        assertEquals(
            listOf(
                ChecklistItem(ChecklistStep.Document(DriverDocumentType.DRIVING_LICENSE), StepState.IN_REVIEW),
                ChecklistItem(ChecklistStep.Document(DriverDocumentType.VEHICLE_REGISTRATION), StepState.APPROVED),
                ChecklistItem(
                    ChecklistStep.Document(DriverDocumentType.INSURANCE),
                    StepState.REJECTED,
                    note = "Expired",
                ),
                ChecklistItem(ChecklistStep.Document(DriverDocumentType.IDENTITY), StepState.IN_REVIEW),
            ),
            documents,
        )
    }

    @Test
    fun `requirements unknown to this version are kept for display`() {
        val onboarding = testOnboarding(missing = listOf(OnboardingRequirement.Unknown("background_check")))
        assertEquals(listOf("background_check"), onboarding.unknownRequirements)
    }

    @Test
    fun `refreshing loads the onboarding state`() {
        val repository =
            FakeDriverOnboardingRepository(testOnboarding(missing = listOf(OnboardingRequirement.ActiveVehicle)))
        val viewModel = DriverOnboardingViewModel(repository)
        assertNull(viewModel.uiState.value.onboarding)

        viewModel.refresh()

        assertEquals(repository.stored, viewModel.uiState.value.onboarding)
        assertEquals(
            StepState.TO_DO,
            viewModel.uiState.value.checklist.single {
                it.step == ChecklistStep.Vehicle
            }.state,
        )
    }

    @Test
    fun `a failed load shows the error and can be retried`() {
        val repository = FakeDriverOnboardingRepository()
        repository.loadError = AppError.Business("not_a_driver")
        val viewModel = DriverOnboardingViewModel(repository)

        viewModel.refresh()
        assertEquals(AppError.Business("not_a_driver"), viewModel.uiState.value.error)

        repository.loadError = null
        viewModel.refresh()
        assertNull(viewModel.uiState.value.error)
        assertEquals(repository.stored, viewModel.uiState.value.onboarding)
    }

    @Test
    fun `a complete draft can be sent and then shows as under review`() {
        val repository = FakeDriverOnboardingRepository(testOnboarding(missing = emptyList()))
        val viewModel = DriverOnboardingViewModel(repository)
        viewModel.refresh()
        assertTrue(viewModel.uiState.value.showsSubmit)
        assertTrue(viewModel.uiState.value.canSubmit)

        viewModel.onSubmit()

        assertEquals(1, repository.submissions)
        assertEquals(DriverVerificationStatus.PENDING_REVIEW, viewModel.uiState.value.onboarding?.status)
        assertFalse(viewModel.uiState.value.showsSubmit)
        assertNull(viewModel.uiState.value.submitError)
    }

    @Test
    fun `an incomplete draft cannot be sent`() {
        val repository =
            FakeDriverOnboardingRepository(testOnboarding(missing = listOf(OnboardingRequirement.ActiveVehicle)))
        val viewModel = DriverOnboardingViewModel(repository)
        viewModel.refresh()
        assertTrue(viewModel.uiState.value.showsSubmit)
        assertFalse(viewModel.uiState.value.canSubmit)

        viewModel.onSubmit()

        assertEquals(0, repository.submissions)
    }

    @Test
    fun `a refused submission shows why and reloads the checklist`() {
        val repository = FakeDriverOnboardingRepository(testOnboarding(missing = emptyList()))
        val viewModel = DriverOnboardingViewModel(repository)
        viewModel.refresh()
        repository.submitError = AppError.Business("requirements_missing", "active_vehicle")
        repository.stored = testOnboarding(missing = listOf(OnboardingRequirement.ActiveVehicle))

        viewModel.onSubmit()

        assertEquals(AppError.Business("requirements_missing", "active_vehicle"), viewModel.uiState.value.submitError)
        assertEquals(
            StepState.TO_DO,
            viewModel.uiState.value.checklist.single {
                it.step == ChecklistStep.Vehicle
            }.state,
        )
    }

    @Test
    fun `submitting is offered again after a rejection`() {
        val repository =
            FakeDriverOnboardingRepository(
                testOnboarding(status = DriverVerificationStatus.REJECTED, missing = emptyList()),
            )
        val viewModel = DriverOnboardingViewModel(repository)
        viewModel.refresh()
        assertTrue(viewModel.uiState.value.canSubmit)
    }
}
