package com.taxifriendlyaid.core.model.account

/** What a person submits to create an account. */
data class Registration(val fullName: String, val email: String, val password: String, val accountType: AccountType) {
    /** Never includes the password, so a registration can be logged safely. */
    override fun toString(): String =
        "Registration(fullName=$fullName, email=$email, password=<redacted>, accountType=$accountType)"
}

/** What happened after a registration was accepted. */
enum class RegistrationOutcome {
    /** The account exists and a verification code was emailed. */
    VERIFICATION_REQUIRED,

    /** The backend confirmed the account immediately and signed the person in. */
    SIGNED_IN,
}

/** What happened after an email verification code was accepted. */
enum class EmailVerificationOutcome {
    SIGNED_IN,

    /** The address is verified, but this device has no session: the person signs in next. */
    SIGN_IN_REQUIRED,
}
