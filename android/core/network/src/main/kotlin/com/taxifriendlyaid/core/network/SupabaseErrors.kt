package com.taxifriendlyaid.core.network

import com.taxifriendlyaid.core.common.result.AppError
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.exception.AuthWeakPasswordException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import java.io.IOException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Stable error codes the app produces itself, in addition to the codes the
 * database functions raise (`insufficient_funds`, `requirements_missing`, …)
 * and the Supabase Auth codes (`invalid_credentials`, `otp_expired`, …).
 */
object ErrorCodes {
    const val WEAK_PASSWORD = "weak_password"
    const val INVALID_INPUT = "invalid_input"
    const val ALREADY_EXISTS = "already_exists"
    const val FILE_TOO_LARGE = "file_too_large"
    const val UNSUPPORTED_FILE_TYPE = "unsupported_file_type"
    const val RATE_LIMITED = "rate_limited"
}

/**
 * Maps anything supabase-kt throws to an [AppError]. Used as the `mapError`
 * argument of `appResultOf` by every data source, so the rest of the app
 * never sees a Supabase or Ktor exception.
 */
fun mapSupabaseError(exception: Exception): AppError = when (exception) {
    is AuthWeakPasswordException -> AppError.Business(ErrorCodes.WEAK_PASSWORD, exception.reasons.joinToString(","))

    is AuthRestException -> authError(exception.error)

    is PostgrestRestException ->
        databaseError(exception.code, exception.error, (exception.details as? JsonPrimitive)?.contentOrNull)

    is RestException -> httpError(exception.statusCode, exception.error)

    // Connection failures and timeouts from Ktor are all IOExceptions.
    is IOException -> AppError.Network

    else -> null
} ?: AppError.Unexpected(exception)

private val sessionErrorCodes = setOf(
    "bad_jwt",
    "no_authorization",
    "session_not_found",
    "session_expired",
    "refresh_token_not_found",
    "refresh_token_already_used",
)

/** Supabase Auth reports a machine-readable code with every error. */
internal fun authError(code: String): AppError =
    if (code in sessionErrorCodes) AppError.Unauthorized else AppError.Business(code)

/**
 * PostgREST errors carry the PostgreSQL SQLSTATE. The database functions raise
 * business rules as `P0001` with a stable code as the message, and missing
 * permissions as `42501` (see docs/API.md). Returns `null` for anything else.
 */
internal fun databaseError(sqlState: String?, message: String, detail: String?): AppError? = when {
    sqlState == "P0001" -> AppError.Business(message, detail?.takeIf { it.isNotBlank() })

    sqlState == "42501" && message == "not_authenticated" -> AppError.Unauthorized

    sqlState == "42501" -> AppError.Forbidden

    // PGRST30x: the JWT is missing, expired or invalid.
    sqlState != null && sqlState.startsWith("PGRST30") -> AppError.Unauthorized

    // PGRST116: a single row was requested and none is visible.
    sqlState == "PGRST116" -> AppError.NotFound

    sqlState == "23505" -> AppError.Business(ErrorCodes.ALREADY_EXISTS)

    sqlState in invalidInputStates -> AppError.Business(ErrorCodes.INVALID_INPUT)

    else -> null
}

/** Check, not-null and foreign-key violations, and values PostgreSQL cannot parse. */
private val invalidInputStates = setOf("23502", "23503", "23514", "22001", "22007", "22008", "22P02")

/** Storage and other plain HTTP errors. Returns `null` when the status says nothing useful. */
internal fun httpError(statusCode: Int, error: String): AppError? {
    val text = error.lowercase()
    return when {
        statusCode == 413 || "payload too large" in text || "maximum allowed size" in text ->
            AppError.Business(ErrorCodes.FILE_TOO_LARGE)

        statusCode == 415 || "mime type" in text -> AppError.Business(ErrorCodes.UNSUPPORTED_FILE_TYPE)

        statusCode == 401 -> AppError.Unauthorized

        statusCode == 403 -> AppError.Forbidden

        statusCode == 404 -> AppError.NotFound

        statusCode == 409 -> AppError.Business(ErrorCodes.ALREADY_EXISTS)

        statusCode == 429 -> AppError.Business(ErrorCodes.RATE_LIMITED)

        else -> null
    }
}
