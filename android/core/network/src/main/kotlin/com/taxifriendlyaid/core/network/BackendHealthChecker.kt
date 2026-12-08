package com.taxifriendlyaid.core.network

import com.taxifriendlyaid.core.common.coroutines.DispatcherProvider
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.common.result.appResultOf
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.withContext

/**
 * Confirms that the configured Supabase project is reachable and accepts the
 * anon key, by calling the auth service's health endpoint.
 *
 * It uses a plain [HttpURLConnection] on purpose: the check must work before a
 * session exists and should not depend on the state of the Supabase client.
 */
class BackendHealthChecker(
    private val config: BackendConfig,
    private val dispatchers: DispatcherProvider,
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    suspend fun check(): AppResult<Unit> {
        if (!config.isUsable) return AppResult.Failure(AppError.NotConfigured)

        return withContext(dispatchers.io) {
            appResultOf(mapError = ::toAppError) {
                val connection = openConnection(URI(config.supabaseUrl.trim().trimEnd('/') + HEALTH_PATH).toURL())
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = TIMEOUT_MILLIS
                    connection.readTimeout = TIMEOUT_MILLIS
                    connection.setRequestProperty("apikey", config.supabaseAnonKey.trim())
                    val status = connection.responseCode
                    if (status !in HTTP_SUCCESS) throw UnexpectedStatusException(status)
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    private fun toAppError(exception: Exception): AppError = when (exception) {
        is UnexpectedStatusException ->
            if (exception.status == HTTP_UNAUTHORIZED || exception.status == HTTP_FORBIDDEN) {
                // The project answered but rejected the key: a configuration problem, not an outage.
                AppError.Forbidden
            } else {
                AppError.Unexpected(exception)
            }

        is IOException -> AppError.Network

        else -> AppError.Unexpected(exception)
    }

    private class UnexpectedStatusException(val status: Int) : Exception("Health check returned HTTP $status")

    private companion object {
        const val HEALTH_PATH = "/auth/v1/health"
        const val TIMEOUT_MILLIS = 5_000
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        val HTTP_SUCCESS = 200..299
    }
}
