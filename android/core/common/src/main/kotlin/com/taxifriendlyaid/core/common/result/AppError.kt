package com.taxifriendlyaid.core.common.result

/**
 * Every way an operation can fail, as far as the UI needs to tell them apart.
 *
 * Data sources map exceptions into this hierarchy once, at the boundary.
 * ViewModels and composables never see a raw exception.
 */
sealed interface AppError {
    /** The device is offline, the request timed out, or the server could not be reached. */
    data object Network : AppError

    /** There is no valid session: the user must sign in again. */
    data object Unauthorized : AppError

    /** The signed-in user is not allowed to do this. */
    data object Forbidden : AppError

    data object NotFound : AppError

    /** The app was built without backend configuration (see docs/DEVELOPMENT.md). */
    data object NotConfigured : AppError

    /**
     * The backend refused the request because of a business rule.
     *
     * @property code the stable snake_case code raised by the database function,
     * such as `insufficient_funds`. Screens map known codes to messages.
     */
    data class Business(val code: String, val detail: String? = null) : AppError

    /** Client-side input validation failed for [field]. */
    data class Validation(val field: String, val reason: String) : AppError

    /** Anything else. [cause] is kept for logging, never shown to the user. */
    data class Unexpected(val cause: Throwable? = null) : AppError
}
