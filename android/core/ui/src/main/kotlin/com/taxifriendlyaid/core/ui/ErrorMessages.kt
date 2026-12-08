package com.taxifriendlyaid.core.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.domain.validation.FieldError

/**
 * A message a person can act on for any [AppError]. Business codes shared by
 * several screens are translated here; a screen can handle its own codes
 * first and fall back to this.
 */
@Composable
fun AppError.userMessage(): String = stringResource(messageRes())

@StringRes
fun AppError.messageRes(): Int = when (this) {
    AppError.Network -> R.string.core_ui_error_network
    AppError.Unauthorized -> R.string.core_ui_error_session_expired
    AppError.Forbidden -> R.string.core_ui_error_forbidden
    AppError.NotFound -> R.string.core_ui_error_not_found
    AppError.NotConfigured -> R.string.core_ui_error_not_configured
    is AppError.Business -> businessMessages[code] ?: R.string.core_ui_error_generic
    is AppError.Validation -> R.string.core_ui_error_invalid_input
    is AppError.Unexpected -> R.string.core_ui_error_generic
}

/** Codes from Supabase Auth, the database functions and the data layer that any screen may meet. */
private val businessMessages: Map<String, Int> = mapOf(
    "invalid_credentials" to R.string.core_ui_error_invalid_credentials,
    "email_not_confirmed" to R.string.core_ui_error_email_not_confirmed,
    "weak_password" to R.string.core_ui_error_weak_password,
    "same_password" to R.string.core_ui_error_same_password,
    "otp_expired" to R.string.core_ui_error_code_expired,
    "over_email_send_rate_limit" to R.string.core_ui_error_rate_limited,
    "over_request_rate_limit" to R.string.core_ui_error_rate_limited,
    "rate_limited" to R.string.core_ui_error_rate_limited,
    "email_address_invalid" to R.string.core_ui_error_invalid_email,
    "signup_disabled" to R.string.core_ui_error_signup_disabled,
    "user_banned" to R.string.core_ui_error_account_not_active,
    "account_not_active" to R.string.core_ui_error_account_not_active,
    "invalid_input" to R.string.core_ui_error_invalid_input,
    "validation_failed" to R.string.core_ui_error_invalid_input,
    "already_exists" to R.string.core_ui_error_already_exists,
    "file_too_large" to R.string.core_ui_error_file_too_large,
    "unsupported_file_type" to R.string.core_ui_error_unsupported_file_type,
    "not_a_driver" to R.string.core_ui_error_not_a_driver,
)

/** A generic message for a rejected field. Screens use more specific wording where they can. */
@Composable
fun FieldError.userMessage(): String = stringResource(
    when (this) {
        FieldError.REQUIRED -> R.string.core_ui_field_required
        FieldError.INVALID -> R.string.core_ui_field_invalid
        FieldError.TOO_SHORT -> R.string.core_ui_field_too_short
        FieldError.TOO_LONG -> R.string.core_ui_field_too_long
        FieldError.MISMATCH -> R.string.core_ui_field_mismatch
        FieldError.NOT_IN_FUTURE -> R.string.core_ui_field_not_in_future
        FieldError.OUT_OF_RANGE -> R.string.core_ui_field_out_of_range
        FieldError.UNSUPPORTED_TYPE -> R.string.core_ui_error_unsupported_file_type
        FieldError.TOO_LARGE -> R.string.core_ui_error_file_too_large
    },
)
