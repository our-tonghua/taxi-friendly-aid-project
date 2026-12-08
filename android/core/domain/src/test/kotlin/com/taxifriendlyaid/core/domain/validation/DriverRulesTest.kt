package com.taxifriendlyaid.core.domain.validation

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DriverRulesTest {
    private val today = LocalDate.of(2026, 12, 8)

    @Test
    fun `licence numbers are stored upper case without whitespace`() {
        assertEquals("D-1234567", DriverRules.normalizeLicenseNumber(" d-123 4567 "))
        assertNull(DriverRules.validateLicenseNumber("d-123 4567"))
        assertEquals(FieldError.REQUIRED, DriverRules.validateLicenseNumber("   "))
        assertEquals(FieldError.INVALID, DriverRules.validateLicenseNumber("abc"))
        assertEquals(FieldError.INVALID, DriverRules.validateLicenseNumber("AB_12345"))
        assertEquals(FieldError.INVALID, DriverRules.validateLicenseNumber("A".repeat(31)))
    }

    @Test
    fun `countries are two-letter codes`() {
        assertEquals("MD", DriverRules.normalizeCountry(" md "))
        assertNull(DriverRules.validateCountry("us"))
        assertEquals(FieldError.REQUIRED, DriverRules.validateCountry(""))
        assertEquals(FieldError.INVALID, DriverRules.validateCountry("USA"))
        assertEquals(FieldError.INVALID, DriverRules.validateCountry("U1"))
    }

    @Test
    fun `a licence must expire after today, within a plausible horizon`() {
        assertEquals(FieldError.REQUIRED, DriverRules.validateLicenseExpiry(null, today))
        assertEquals(FieldError.NOT_IN_FUTURE, DriverRules.validateLicenseExpiry(today, today))
        assertEquals(FieldError.NOT_IN_FUTURE, DriverRules.validateLicenseExpiry(today.minusDays(1), today))
        assertNull(DriverRules.validateLicenseExpiry(today.plusDays(1), today))
        assertEquals(FieldError.OUT_OF_RANGE, DriverRules.validateLicenseExpiry(today.plusYears(51), today))
    }

    @Test
    fun `registration numbers lose spaces and dashes, as the database trigger does`() {
        assertEquals("AB12345C", DriverRules.normalizeRegistration("ab-12345 c"))
        assertNull(DriverRules.validateRegistration("ab-12345 c"))
        assertEquals(FieldError.REQUIRED, DriverRules.validateRegistration(" - "))
        assertEquals(FieldError.INVALID, DriverRules.validateRegistration("A"))
        assertEquals(FieldError.INVALID, DriverRules.validateRegistration("ABCDEFGHIJKLM"))
        assertEquals(FieldError.INVALID, DriverRules.validateRegistration("AB/123"))
    }

    @Test
    fun `the VIN is optional but must be well formed when given`() {
        assertNull(DriverRules.validateVin(""))
        assertNull(DriverRules.validateVin(" 1hgcm82633a004352 "))
        assertEquals("1HGCM82633A004352", DriverRules.normalizeVin(" 1hgcm82633a004352 "))
        assertEquals(FieldError.INVALID, DriverRules.validateVin("1HGCM82633A00435O"))
        assertEquals(FieldError.INVALID, DriverRules.validateVin("SHORT"))
    }

    @Test
    fun `descriptive vehicle fields are required and length-limited`() {
        assertEquals(FieldError.REQUIRED, DriverRules.validateMake(" "))
        assertNull(DriverRules.validateMake("Skoda"))
        assertEquals(FieldError.TOO_LONG, DriverRules.validateModel("x".repeat(41)))
        assertNull(DriverRules.validateColor("x".repeat(30)))
        assertEquals(FieldError.TOO_LONG, DriverRules.validateColor("x".repeat(31)))
    }

    @Test
    fun `the model year is optional and must be plausible`() {
        assertNull(DriverRules.validateModelYear("", currentYear = 2026))
        assertNull(DriverRules.validateModelYear("1980", currentYear = 2026))
        assertNull(DriverRules.validateModelYear("2027", currentYear = 2026))
        assertEquals(FieldError.OUT_OF_RANGE, DriverRules.validateModelYear("2028", currentYear = 2026))
        assertEquals(FieldError.OUT_OF_RANGE, DriverRules.validateModelYear("1979", currentYear = 2026))
        assertEquals(FieldError.INVALID, DriverRules.validateModelYear("twenty", currentYear = 2026))
    }

    @Test
    fun `seats are between one and eight`() {
        assertEquals(FieldError.OUT_OF_RANGE, DriverRules.validateSeats(0))
        assertNull(DriverRules.validateSeats(1))
        assertNull(DriverRules.validateSeats(8))
        assertEquals(FieldError.OUT_OF_RANGE, DriverRules.validateSeats(9))
    }
}
