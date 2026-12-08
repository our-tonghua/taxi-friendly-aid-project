package com.taxifriendlyaid.core.model.account

/**
 * A role held by an account. Mirrors the `app_role` enum in the database.
 *
 * Roles are decided by the backend. The app reads them to choose what to show,
 * but never relies on them for authorization.
 */
enum class UserRole(val storageKey: String) {
    PASSENGER("passenger"),
    DRIVER("driver"),
    SUPPORT("support"),
    ADMIN("admin"),
    ;

    val isStaff: Boolean get() = this == SUPPORT || this == ADMIN

    companion object {
        /** Returns `null` for a value this app version does not know, so a new backend role cannot crash it. */
        fun fromStorageKey(key: String?): UserRole? = entries.firstOrNull { it.storageKey == key }
    }
}

/**
 * The kind of account a person can create when registering. Staff roles are
 * granted by administrators and cannot be chosen, so they are not listed here.
 */
enum class AccountType(val role: UserRole) {
    PASSENGER(UserRole.PASSENGER),
    DRIVER(UserRole.DRIVER),
    ;

    /** The value the sign-up trigger in the database reads from user metadata. */
    val storageKey: String get() = role.storageKey
}
