package com.taxifriendlyaid.core.data.driver

import com.taxifriendlyaid.core.model.driver.DocumentStatus
import com.taxifriendlyaid.core.model.driver.DriverDocument
import com.taxifriendlyaid.core.model.driver.DriverDocumentType
import com.taxifriendlyaid.core.model.driver.DriverLicense
import com.taxifriendlyaid.core.model.driver.DriverOnboarding
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import com.taxifriendlyaid.core.model.driver.OnboardingRequirement
import com.taxifriendlyaid.core.model.driver.Vehicle
import com.taxifriendlyaid.core.model.driver.VehicleCategory
import com.taxifriendlyaid.core.model.driver.VehicleDetails
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A row returned by `public.driver_onboarding_status()`. */
@Serializable
internal data class OnboardingStatusRow(
    @SerialName("verification_status") val verificationStatus: String,
    val missing: List<String> = emptyList(),
    @SerialName("review_note") val reviewNote: String? = null,
)

@Serializable
internal data class DriverProfileRow(
    @SerialName("license_number") val licenseNumber: String? = null,
    @SerialName("license_country") val licenseCountry: String? = null,
    @SerialName("license_expires_on") val licenseExpiresOn: String? = null,
)

@Serializable
internal data class VehicleRow(
    val id: String,
    @SerialName("registration_number") val registrationNumber: String,
    val make: String,
    val model: String,
    val color: String,
    @SerialName("model_year") val modelYear: Int? = null,
    val vin: String? = null,
    val category: String,
    val seats: Int,
)

@Serializable
internal data class DocumentRow(
    val id: String,
    @SerialName("document_type") val documentType: String,
    val status: String,
    @SerialName("expires_on") val expiresOn: String? = null,
    @SerialName("review_note") val reviewNote: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
internal data class IdRow(val id: String)

internal fun buildOnboarding(
    status: OnboardingStatusRow,
    profile: DriverProfileRow,
    vehicle: VehicleRow?,
    documents: List<DocumentRow>,
): DriverOnboarding = DriverOnboarding(
    // An unknown status is treated like a draft: the driver can see what is missing, but nothing is unlocked.
    status = DriverVerificationStatus.fromStorageKey(status.verificationStatus) ?: DriverVerificationStatus.DRAFT,
    missing = status.missing.map(OnboardingRequirement::fromKey),
    reviewNote = status.reviewNote,
    license = DriverLicense(
        number = profile.licenseNumber,
        country = profile.licenseCountry,
        expiresOn = parseDate(profile.licenseExpiresOn),
    ),
    vehicle = vehicle?.toModel(),
    // Rows with a type or status this app version does not know are skipped rather than mislabelled.
    documents = documents.mapNotNull { it.toModel() },
)

internal fun VehicleRow.toModel(): Vehicle? {
    val category = VehicleCategory.fromStorageKey(category) ?: return null
    return Vehicle(
        id = id,
        details = VehicleDetails(
            registrationNumber = registrationNumber,
            make = make,
            model = model,
            color = color,
            modelYear = modelYear,
            vin = vin,
            category = category,
            seats = seats,
        ),
    )
}

internal fun DocumentRow.toModel(): DriverDocument? {
    val type = DriverDocumentType.fromStorageKey(documentType) ?: return null
    val status = DocumentStatus.fromStorageKey(status) ?: return null
    return DriverDocument(
        id = id,
        type = type,
        status = status,
        expiresOn = parseDate(expiresOn),
        reviewNote = reviewNote,
        uploadedAt = parseTimestamp(createdAt),
    )
}

internal fun parseDate(value: String?): LocalDate? = value?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** PostgREST renders `timestamptz` with an offset, e.g. `2026-12-08T09:21:31.123456+00:00`. */
internal fun parseTimestamp(value: String?): Instant? =
    value?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
