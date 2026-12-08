package com.taxifriendlyaid.core.domain.validation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountRulesTest {
    @Test
    fun `emails are trimmed and lower-cased before checking`() {
        assertEquals("ada@example.com", AccountRules.normalizeEmail("  Ada@Example.COM "))
        assertNull(AccountRules.validateEmail("  Ada@Example.COM "))
    }

    @Test
    fun `malformed or missing emails are rejected`() {
        assertEquals(FieldError.REQUIRED, AccountRules.validateEmail("   "))
        listOf("ada", "ada@", "@example.com", "ada@example", "ada @example.com", "ada@example.c").forEach {
            assertEquals(it, FieldError.INVALID, AccountRules.validateEmail(it))
        }
        assertEquals(FieldError.INVALID, AccountRules.validateEmail("a".repeat(250) + "@x.com"))
    }

    @Test
    fun `passwords need at least ten characters and at most 72 bytes`() {
        assertEquals(FieldError.REQUIRED, AccountRules.validatePassword(""))
        assertEquals(FieldError.TOO_SHORT, AccountRules.validatePassword("123456789"))
        assertNull(AccountRules.validatePassword("1234567890"))
        assertNull(AccountRules.validatePassword("a".repeat(72)))
        assertEquals(FieldError.TOO_LONG, AccountRules.validatePassword("a".repeat(73)))
        // 25 three-byte characters are 75 bytes: too long for bcrypt even though only 25 characters.
        assertEquals(FieldError.TOO_LONG, AccountRules.validatePassword("€".repeat(25)))
    }

    @Test
    fun `the confirmation must match exactly`() {
        assertEquals(FieldError.REQUIRED, AccountRules.validatePasswordConfirmation("secret-pass", ""))
        assertEquals(FieldError.MISMATCH, AccountRules.validatePasswordConfirmation("secret-pass", "Secret-pass"))
        assertNull(AccountRules.validatePasswordConfirmation("secret-pass", "secret-pass"))
    }

    @Test
    fun `names collapse extra whitespace and respect the column limit`() {
        assertEquals("Ada King Lovelace", AccountRules.normalizeFullName("  Ada   King\tLovelace "))
        assertEquals(FieldError.REQUIRED, AccountRules.validateFullName("  "))
        assertEquals(FieldError.TOO_SHORT, AccountRules.validateFullName("A"))
        assertNull(AccountRules.validateFullName("Al"))
        assertNull(AccountRules.validateFullName("a".repeat(120)))
        assertEquals(FieldError.TOO_LONG, AccountRules.validateFullName("a".repeat(121)))
    }

    @Test
    fun `phone numbers are normalized to the E164 form the database stores`() {
        assertEquals("+14155550100", AccountRules.normalizePhone(" +1 (415) 555-0100 "))
        assertEquals("+442079460958", AccountRules.normalizePhone("0044 20 7946 0958"))
        assertEquals("+37369123456", AccountRules.normalizePhone("+373.69.123.456"))
        assertNull(AccountRules.validatePhone("+1 (415) 555-0100", required = true))
    }

    @Test
    fun `phone numbers without a country code are rejected rather than guessed`() {
        assertEquals(FieldError.INVALID, AccountRules.validatePhone("415 555 0100", required = true))
        assertEquals(FieldError.INVALID, AccountRules.validatePhone("+0123456789", required = true))
        assertEquals(FieldError.INVALID, AccountRules.validatePhone("+12345", required = true))
        assertEquals(FieldError.INVALID, AccountRules.validatePhone("+1234567890123456", required = true))
    }

    @Test
    fun `an empty phone is fine only when it is optional`() {
        assertNull(AccountRules.validatePhone(" ", required = false))
        assertEquals(FieldError.REQUIRED, AccountRules.validatePhone(" ", required = true))
    }

    @Test
    fun `verification codes are six to ten digits, spaces ignored`() {
        assertEquals("123456", AccountRules.normalizeOtp(" 123 456 "))
        assertNull(AccountRules.validateOtp("123 456"))
        assertNull(AccountRules.validateOtp("1234567890"))
        assertEquals(FieldError.REQUIRED, AccountRules.validateOtp(""))
        assertEquals(FieldError.INVALID, AccountRules.validateOtp("12345"))
        assertEquals(FieldError.INVALID, AccountRules.validateOtp("12345a"))
        assertEquals(FieldError.INVALID, AccountRules.validateOtp("12345678901"))
    }
}
