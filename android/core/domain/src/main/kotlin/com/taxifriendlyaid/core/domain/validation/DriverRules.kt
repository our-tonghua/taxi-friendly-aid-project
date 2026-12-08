package com.taxifriendlyaid.core.domain.validation

import java.time.LocalDate

/**
 * Validation for driver onboarding. Normalization matches the database
 * triggers on `driver_profiles` and `vehicles`, and the patterns match their
 * check constraints, so what passes here is stored exactly as shown.
 */
object DriverRules {
    const val MAKE_MODEL_MAX_LENGTH = 40
    const val COLOR_MAX_LENGTH = 30
    const val MIN_MODEL_YEAR = 1980
    val SEATS_RANGE = 1..8

    /** A licence valid for longer than this is almost certainly mistyped. */
    private const val MAX_LICENSE_YEARS_AHEAD = 50L

    private val licensePattern = Regex("^[A-Z0-9-]{4,30}$")
    private val countryPattern = Regex("^[A-Z]{2}$")
    private val registrationPattern = Regex("^[A-Z0-9]{2,12}$")

    /** VINs never contain I, O or Q. */
    private val vinPattern = Regex("^[A-HJ-NPR-Z0-9]{11,17}$")

    /** As the database stores it: upper case, no whitespace. */
    fun normalizeLicenseNumber(input: String): String = input.uppercase().filterNot { it.isWhitespace() }

    fun validateLicenseNumber(input: String): FieldError? {
        val number = normalizeLicenseNumber(input)
        return when {
            number.isEmpty() -> FieldError.REQUIRED
            !licensePattern.matches(number) -> FieldError.INVALID
            else -> null
        }
    }

    /** ISO 3166-1 alpha-2, as the database stores it. */
    fun normalizeCountry(input: String): String = input.trim().uppercase()

    fun validateCountry(input: String): FieldError? {
        val country = normalizeCountry(input)
        return when {
            country.isEmpty() -> FieldError.REQUIRED
            !countryPattern.matches(country) -> FieldError.INVALID
            else -> null
        }
    }

    /** The backend counts a licence only if it expires after today. */
    fun validateLicenseExpiry(expiresOn: LocalDate?, today: LocalDate): FieldError? = when {
        expiresOn == null -> FieldError.REQUIRED
        !expiresOn.isAfter(today) -> FieldError.NOT_IN_FUTURE
        expiresOn.isAfter(today.plusYears(MAX_LICENSE_YEARS_AHEAD)) -> FieldError.OUT_OF_RANGE
        else -> null
    }

    /** As the database stores it: upper case, without spaces or dashes. */
    fun normalizeRegistration(input: String): String = input.uppercase().filterNot { it.isWhitespace() || it == '-' }

    fun validateRegistration(input: String): FieldError? {
        val registration = normalizeRegistration(input)
        return when {
            registration.isEmpty() -> FieldError.REQUIRED
            !registrationPattern.matches(registration) -> FieldError.INVALID
            else -> null
        }
    }

    fun normalizeVin(input: String): String = input.trim().uppercase()

    /** The VIN is optional. */
    fun validateVin(input: String): FieldError? {
        val vin = normalizeVin(input)
        return when {
            vin.isEmpty() -> null
            !vinPattern.matches(vin) -> FieldError.INVALID
            else -> null
        }
    }

    fun validateMake(input: String): FieldError? = requiredText(input, MAKE_MODEL_MAX_LENGTH)

    fun validateModel(input: String): FieldError? = requiredText(input, MAKE_MODEL_MAX_LENGTH)

    fun validateColor(input: String): FieldError? = requiredText(input, COLOR_MAX_LENGTH)

    /** The model year is optional; when given it must be a plausible year. */
    fun validateModelYear(input: String, currentYear: Int): FieldError? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val year = text.toIntOrNull() ?: return FieldError.INVALID
        return if (year in MIN_MODEL_YEAR..currentYear + 1) null else FieldError.OUT_OF_RANGE
    }

    fun validateSeats(seats: Int): FieldError? = if (seats in SEATS_RANGE) null else FieldError.OUT_OF_RANGE

    private fun requiredText(input: String, maxLength: Int): FieldError? {
        val text = input.trim()
        return when {
            text.isEmpty() -> FieldError.REQUIRED
            text.length > maxLength -> FieldError.TOO_LONG
            else -> null
        }
    }
}
