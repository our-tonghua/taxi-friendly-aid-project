package com.taxifriendlyaid.core.data

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.common.result.appResultOf
import com.taxifriendlyaid.core.network.mapSupabaseError
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth

/** Thrown inside a [supabaseCall] block when an operation needs a session and there is none. */
internal class NotSignedInException : Exception("No signed-in user")

/** Thrown inside a [supabaseCall] block when a driver-only operation is attempted by someone without a driver profile. */
internal class NotADriverException : Exception("The signed-in user is not a driver")

/** The same code the database functions raise for this case. */
internal const val NOT_A_DRIVER = "not_a_driver"

/** Runs a Supabase operation and reports its outcome as an [AppResult]. */
internal inline fun <T> supabaseCall(block: () -> T): AppResult<T> = appResultOf(
    mapError = { exception ->
        when (exception) {
            is NotSignedInException -> AppError.Unauthorized
            is NotADriverException -> AppError.Business(NOT_A_DRIVER)
            else -> mapSupabaseError(exception)
        }
    },
    block = block,
)

/** The signed-in user's id, as the backend's `auth.uid()` will see it. */
internal fun SupabaseClient.requireUserId(): String = auth.currentUserOrNull()?.id ?: throw NotSignedInException()
