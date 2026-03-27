package com.taxifriendlyaid.core.model

/** How the app chooses between its light and dark themes. */
enum class ThemeMode(val storageKey: String) {
    /** Follow the device setting. */
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        /**
         * Resolves a persisted key. An unknown or missing key falls back to
         * [SYSTEM], so stored data written by a newer or older app version
         * can never crash the theme lookup.
         */
        fun fromStorageKey(key: String?): ThemeMode = entries.firstOrNull { it.storageKey == key } ?: SYSTEM
    }
}

/** Settings the user controls on this device. */
data class UserPreferences(val themeMode: ThemeMode = ThemeMode.SYSTEM)
