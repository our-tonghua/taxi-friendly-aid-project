package com.taxifriendlyaid.core.model.driver

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriverOnboardingTest {
    private fun onboarding(
        status: DriverVerificationStatus = DriverVerificationStatus.DRAFT,
        missing: List<OnboardingRequirement> = emptyList(),
        documents: List<DriverDocument> = emptyList(),
    ) = DriverOnboarding(
        status = status,
        missing = missing,
        reviewNote = null,
        license = DriverLicense(number = null, country = null, expiresOn = null),
        vehicle = null,
        documents = documents,
    )

    private fun document(type: DriverDocumentType, status: DocumentStatus, uploadedAt: String) = DriverDocument(
        id = "$type-$uploadedAt",
        type = type,
        status = status,
        expiresOn = null,
        reviewNote = null,
        uploadedAt = Instant.parse(uploadedAt),
    )

    @Test
    fun `every enum round trips through its database key`() {
        DriverVerificationStatus.entries.forEach {
            assertEquals(it, DriverVerificationStatus.fromStorageKey(it.storageKey))
        }
        VehicleCategory.entries.forEach { assertEquals(it, VehicleCategory.fromStorageKey(it.storageKey)) }
        DriverDocumentType.entries.forEach { assertEquals(it, DriverDocumentType.fromStorageKey(it.storageKey)) }
        DocumentStatus.entries.forEach { assertEquals(it, DocumentStatus.fromStorageKey(it.storageKey)) }
        assertNull(DriverVerificationStatus.fromStorageKey("verified"))
    }

    @Test
    fun `requirement keys from the backend are parsed, and unknown ones are kept`() {
        assertEquals(OnboardingRequirement.NameAndPhone, OnboardingRequirement.fromKey("name_and_phone"))
        assertEquals(OnboardingRequirement.LicenseDetails, OnboardingRequirement.fromKey("license_details"))
        assertEquals(OnboardingRequirement.ValidLicenseExpiry, OnboardingRequirement.fromKey("valid_license_expiry"))
        assertEquals(OnboardingRequirement.ActiveVehicle, OnboardingRequirement.fromKey("active_vehicle"))
        assertEquals(
            OnboardingRequirement.Document(DriverDocumentType.INSURANCE),
            OnboardingRequirement.fromKey("document:insurance"),
        )
        assertEquals(
            OnboardingRequirement.Unknown("document:passport"),
            OnboardingRequirement.fromKey("document:passport"),
        )
        assertEquals(
            OnboardingRequirement.Unknown("background_check"),
            OnboardingRequirement.fromKey("background_check"),
        )
    }

    @Test
    fun `submission is possible only from draft or rejected with nothing missing`() {
        assertTrue(onboarding().canSubmit)
        assertTrue(onboarding(status = DriverVerificationStatus.REJECTED).canSubmit)
        assertFalse(onboarding(missing = listOf(OnboardingRequirement.ActiveVehicle)).canSubmit)
        assertFalse(onboarding(status = DriverVerificationStatus.PENDING_REVIEW).canSubmit)
        assertFalse(onboarding(status = DriverVerificationStatus.APPROVED).canSubmit)
        assertFalse(onboarding(status = DriverVerificationStatus.SUSPENDED).canSubmit)
    }

    @Test
    fun `the latest upload of each document type is the one shown`() {
        val rejected = document(DriverDocumentType.INSURANCE, DocumentStatus.REJECTED, "2026-12-01T10:00:00Z")
        val replacement = document(DriverDocumentType.INSURANCE, DocumentStatus.PENDING, "2026-12-02T10:00:00Z")
        val identity = document(DriverDocumentType.IDENTITY, DocumentStatus.APPROVED, "2026-11-30T10:00:00Z")

        val latest = onboarding(documents = listOf(rejected, identity, replacement)).latestDocuments

        assertEquals(setOf(DriverDocumentType.INSURANCE, DriverDocumentType.IDENTITY), latest.keys)
        assertEquals(replacement, latest[DriverDocumentType.INSURANCE])
    }

    @Test
    fun `an upload never prints its file contents`() {
        val upload =
            DocumentUpload(DriverDocumentType.IDENTITY, byteArrayOf(1, 2, 3), "image/jpeg", LocalDate.of(2030, 1, 1))
        assertEquals(
            "DocumentUpload(type=IDENTITY, mimeType=image/jpeg, size=3, expiresOn=2030-01-01)",
            upload.toString(),
        )
    }
}
