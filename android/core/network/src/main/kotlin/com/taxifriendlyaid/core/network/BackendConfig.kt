package com.taxifriendlyaid.core.network

import java.net.URI
import java.net.URISyntaxException
import java.util.Base64

/** Why a [BackendConfig] cannot be used. */
enum class BackendConfigProblem {
    MISSING_URL,
    INVALID_URL,
    INSECURE_URL,
    MISSING_KEY,

    /** A secret or service-role key was supplied where only the public anon key is allowed. */
    SECRET_KEY_IN_CLIENT,
}

/**
 * Public coordinates of the Supabase project this build talks to.
 *
 * Both values are public by design: row-level security protects the data, not
 * the secrecy of the anon key. A service-role key bypasses row-level security
 * and must never be compiled into the app, so [problem] refuses one outright.
 */
data class BackendConfig(val supabaseUrl: String, val supabaseAnonKey: String) {
    val isUsable: Boolean get() = problem() == null

    /** The first reason this configuration is unusable, or `null` if it is fine. */
    fun problem(): BackendConfigProblem? {
        if (supabaseUrl.isBlank()) return BackendConfigProblem.MISSING_URL
        val uri = try {
            URI(supabaseUrl.trim())
        } catch (_: URISyntaxException) {
            return BackendConfigProblem.INVALID_URL
        }
        if (uri.host.isNullOrBlank() || uri.scheme == null) return BackendConfigProblem.INVALID_URL
        if (!uri.scheme.equals("https", ignoreCase = true)) return BackendConfigProblem.INSECURE_URL
        if (supabaseAnonKey.isBlank()) return BackendConfigProblem.MISSING_KEY
        if (looksLikeSecretKey(supabaseAnonKey.trim())) return BackendConfigProblem.SECRET_KEY_IN_CLIENT
        return null
    }

    /** Never prints the key, so the config is safe to log. */
    override fun toString(): String = "BackendConfig(supabaseUrl=$supabaseUrl, supabaseAnonKey=<redacted>)"

    private companion object {
        const val SECRET_KEY_PREFIX = "sb_secret_"
        val serviceRoleClaim = Regex("\"role\"\\s*:\\s*\"service_role\"")

        /**
         * Recognizes both Supabase key formats: the `sb_secret_` API keys and
         * the legacy JWT keys, whose payload names the `service_role` role.
         */
        fun looksLikeSecretKey(key: String): Boolean {
            if (key.startsWith(SECRET_KEY_PREFIX)) return true
            val segments = key.split('.')
            if (segments.size != 3) return false
            val payload = try {
                String(Base64.getUrlDecoder().decode(segments[1]), Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                return false
            }
            return serviceRoleClaim.containsMatchIn(payload)
        }
    }
}
