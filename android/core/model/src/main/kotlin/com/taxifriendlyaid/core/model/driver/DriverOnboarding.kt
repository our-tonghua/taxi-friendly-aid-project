package com.taxifriendlyaid.core.model.driver

import java.time.Instant
import java.time.LocalDate

/** Mirrors the `driver_verification_status` enum in the database. */
enum class DriverVerificationStatus(val storageKey: String) {
    DRAFT("draft"),
    PENDING_REVIEW("pending_review"),
    APPROVED("approved"),
    REJECTED("rejected"),
    SUSPENDED("suspended"),
    ;

    /** A driver can (re)submit only from these states. */
    val canSubmit: Boolean get() = this == DRAFT || this == REJECTED

    companion object {
        fun fromStorageKey(key: String?): DriverVerificationStatus? = entries.firstOrNull { it.storageKey == key }
    }
}

/** Mirrors the `vehicle_category` enum in the database. */
enum class VehicleCategory(val storageKey: String) {
    STANDARD("standard"),
    COMFORT("comfort"),
    XL("xl"),
    ;

    companion object {
        fun fromStorageKey(key: String?): VehicleCategory? = entries.firstOrNull { it.storageKey == key }
    }
}

/** Mirrors the `driver_document_type` enum in the database. */
enum class DriverDocumentType(val storageKey: String) {
    DRIVING_LICENSE("driving_license"),
    VEHICLE_REGISTRATION("vehicle_registration"),
    INSURANCE("insurance"),
    IDENTITY("identity"),
    PROFILE_PHOTO("profile_photo"),
    ;

    companion object {
        fun fromStorageKey(key: String?): DriverDocumentType? = entries.firstOrNull { it.storageKey == key }
    }
}

/** Mirrors the `document_status` enum in the database. */
enum class DocumentStatus(val storageKey: String) {
    PENDING("pending"),
    APPROVED("approved"),
    REJECTED("rejected"),
    ;

    companion object {
        fun fromStorageKey(key: String?): DocumentStatus? = entries.firstOrNull { it.storageKey == key }
    }
}

/**
 * Something a driver still has to provide, as reported by the backend's
 * `driver_onboarding_status()` function.
 */
sealed interface OnboardingRequirement {
    data object NameAndPhone : OnboardingRequirement

    data object LicenseDetails : OnboardingRequirement

    data object ValidLicenseExpiry : OnboardingRequirement

    data object ActiveVehicle : OnboardingRequirement

    data class Document(val type: DriverDocumentType) : OnboardingRequirement

    /** A requirement this app version does not know yet. Shown generically rather than dropped. */
    data class Unknown(val key: String) : OnboardingRequirement

    companion object {
        private const val DOCUMENT_PREFIX = "document:"

        fun fromKey(key: String): OnboardingRequirement = when {
            key == "name_and_phone" -> NameAndPhone

            key == "license_details" -> LicenseDetails

            key == "valid_license_expiry" -> ValidLicenseExpiry

            key == "active_vehicle" -> ActiveVehicle

            key.startsWith(DOCUMENT_PREFIX) ->
                DriverDocumentType.fromStorageKey(key.removePrefix(DOCUMENT_PREFIX))?.let(::Document)
                    ?: Unknown(key)

            else -> Unknown(key)
        }
    }
}

data class DriverLicense(val number: String?, val country: String?, val expiresOn: LocalDate?)

/** A vehicle as entered by the driver, before or after it is stored. */
data class VehicleDetails(
    val registrationNumber: String,
    val make: String,
    val model: String,
    val color: String,
    val modelYear: Int?,
    val vin: String?,
    val category: VehicleCategory,
    val seats: Int,
)

data class Vehicle(val id: String, val details: VehicleDetails)

data class DriverDocument(
    val id: String,
    val type: DriverDocumentType,
    val status: DocumentStatus,
    val expiresOn: LocalDate?,
    val reviewNote: String?,
    val uploadedAt: Instant?,
)

/** Everything the driver onboarding screens show, read in one go. */
data class DriverOnboarding(
    val status: DriverVerificationStatus,
    val missing: List<OnboardingRequirement>,
    val reviewNote: String?,
    val license: DriverLicense,
    val vehicle: Vehicle?,
    val documents: List<DriverDocument>,
) {
    /** The backend accepts a submission only in these conditions; the app mirrors them to enable the button. */
    val canSubmit: Boolean get() = status.canSubmit && missing.isEmpty()

    /** The most recent document of each type, which is the one that counts. */
    val latestDocuments: Map<DriverDocumentType, DriverDocument>
        get() = documents
            .sortedByDescending { it.uploadedAt }
            .distinctBy { it.type }
            .associateBy { it.type }
}

/** A file chosen by the driver, ready to upload. */
class DocumentUpload(
    val type: DriverDocumentType,
    val bytes: ByteArray,
    val mimeType: String,
    val expiresOn: LocalDate?,
) {
    override fun toString(): String =
        "DocumentUpload(type=$type, mimeType=$mimeType, size=${bytes.size}, expiresOn=$expiresOn)"
}
