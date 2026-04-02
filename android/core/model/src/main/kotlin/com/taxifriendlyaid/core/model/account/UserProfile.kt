package com.taxifriendlyaid.core.model.account

/** The signed-in person's own account, as the backend reports it. */
data class UserProfile(
    val id: String,
    val email: String?,
    val fullName: String,
    val phone: String?,
    val locale: String,
    val status: AccountStatus,
    val roles: Set<UserRole>,
) {
    val isDriver: Boolean get() = UserRole.DRIVER in roles
    val isPassenger: Boolean get() = UserRole.PASSENGER in roles
    val isStaff: Boolean get() = roles.any { it.isStaff }

    /** A short name for greetings: the first word of the full name, falling back to the email address. */
    val displayName: String
        get() = fullName.trim().substringBefore(' ').ifBlank { email?.substringBefore('@').orEmpty() }
}
