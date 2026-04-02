package com.taxifriendlyaid.core.model.account

/** Mirrors the `account_status` enum in the database. */
enum class AccountStatus(val storageKey: String) {
    ACTIVE("active"),
    SUSPENDED("suspended"),
    DEACTIVATED("deactivated"),
    ;

    companion object {
        fun fromStorageKey(key: String?): AccountStatus? = entries.firstOrNull { it.storageKey == key }
    }
}
