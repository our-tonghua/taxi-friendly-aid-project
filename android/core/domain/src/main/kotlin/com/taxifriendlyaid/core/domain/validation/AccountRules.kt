package com.taxifriendlyaid.core.domain.validation

/**
 * Validation for account forms. Each rule mirrors a constraint the backend
 * enforces anyway, so a form can explain a problem before sending the request.
 * The backend remains the authority: passing these checks guarantees nothing.
 */
object AccountRules {
    /** Supabase Auth's `minimum_password_length` in supabase/config.toml. */
    const val PASSWORD_MIN_LENGTH = 10

    /** Supabase Auth hashes with bcrypt, which ignores bytes past 72. Longer passwords are refused, not truncated. */
    const val PASSWORD_MAX_BYTES = 72

    const val FULL_NAME_MIN_LENGTH = 2

    /** The `profiles.full_name` check constraint. */
    const val FULL_NAME_MAX_LENGTH = 120

    private const val EMAIL_MAX_LENGTH = 254
    private val emailPattern = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$")

    /** The `profiles.phone` check constraint: E.164, a plus sign and 7 to 15 digits. */
    private val phonePattern = Regex("^\\+[1-9][0-9]{6,14}$")

    /** Supabase Auth email codes are 6 digits by default and at most 10. */
    private val otpPattern = Regex("^[0-9]{6,10}$")

    private val whitespace = Regex("\\s+")
    private val phoneSeparators = Regex("[\\s().-]")

    fun normalizeEmail(input: String): String = input.trim().lowercase()

    fun validateEmail(input: String): FieldError? {
        val email = normalizeEmail(input)
        return when {
            email.isEmpty() -> FieldError.REQUIRED
            email.length > EMAIL_MAX_LENGTH || !emailPattern.matches(email) -> FieldError.INVALID
            else -> null
        }
    }

    fun validatePassword(input: String): FieldError? = when {
        input.isEmpty() -> FieldError.REQUIRED
        input.length < PASSWORD_MIN_LENGTH -> FieldError.TOO_SHORT
        input.toByteArray(Charsets.UTF_8).size > PASSWORD_MAX_BYTES -> FieldError.TOO_LONG
        else -> null
    }

    fun validatePasswordConfirmation(password: String, confirmation: String): FieldError? = when {
        confirmation.isEmpty() -> FieldError.REQUIRED
        confirmation != password -> FieldError.MISMATCH
        else -> null
    }

    fun normalizeFullName(input: String): String = input.trim().replace(whitespace, " ")

    fun validateFullName(input: String): FieldError? {
        val name = normalizeFullName(input)
        return when {
            name.isEmpty() -> FieldError.REQUIRED
            name.length < FULL_NAME_MIN_LENGTH -> FieldError.TOO_SHORT
            name.length > FULL_NAME_MAX_LENGTH -> FieldError.TOO_LONG
            else -> null
        }
    }

    /**
     * Removes spaces, dots, dashes and brackets, and turns an international
     * `00` prefix into `+`. A number without a country code is left without a
     * plus sign, so [validatePhone] rejects it instead of guessing the country.
     */
    fun normalizePhone(input: String): String {
        val compact = input.trim().replace(phoneSeparators, "")
        return when {
            compact.startsWith("+") -> compact
            compact.startsWith("00") -> "+" + compact.removePrefix("00")
            else -> compact
        }
    }

    fun validatePhone(input: String, required: Boolean): FieldError? {
        val phone = normalizePhone(input)
        return when {
            phone.isEmpty() -> if (required) FieldError.REQUIRED else null
            !phonePattern.matches(phone) -> FieldError.INVALID
            else -> null
        }
    }

    /** Codes are often pasted with spaces ("123 456"). */
    fun normalizeOtp(input: String): String = input.filterNot { it.isWhitespace() }

    fun validateOtp(input: String): FieldError? {
        val code = normalizeOtp(input)
        return when {
            code.isEmpty() -> FieldError.REQUIRED
            !otpPattern.matches(code) -> FieldError.INVALID
            else -> null
        }
    }
}
