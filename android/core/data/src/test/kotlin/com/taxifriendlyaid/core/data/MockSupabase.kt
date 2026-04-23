package com.taxifriendlyaid.core.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.minimalConfig
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
import io.github.jan.supabase.storage.resumable.MemoryResumableCache
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

const val USER_ID = "6a1f3c1e-2c4b-4f8e-9d2a-0b6f2d1c9e7a"
const val USER_EMAIL = "pat@example.com"

/**
 * A real supabase-kt client whose HTTP traffic goes to [handler] instead of
 * the network. Every request is recorded, so tests assert on exactly what
 * would have been sent to Supabase.
 */
class MockSupabase(
    private val handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { respondJson("[]") },
) {
    val requests = mutableListOf<HttpRequestData>()

    val client: SupabaseClient =
        createSupabaseClient(supabaseUrl = "https://project.supabase.co", supabaseKey = "anon-key") {
            defaultLogLevel = LogLevel.NONE
            httpEngine = MockEngine { request ->
                requests += request
                handler(request)
            }
            install(Auth) { minimalConfig() }
            install(Postgrest)
            install(Storage) {
                // The default cache for resumable uploads lives in SharedPreferences,
                // which does not exist in a JVM unit test.
                resumable { cache = MemoryResumableCache() }
            }
        }

    suspend fun signIn(userId: String = USER_ID, email: String = USER_EMAIL) {
        client.auth.awaitInitialization()
        client.auth.importSession(session(userId, email))
    }

    fun request(method: String, pathSuffix: String): HttpRequestData =
        requests.single { it.method.value == method && it.url.encodedPath.endsWith(pathSuffix) }

    companion object
}

fun session(userId: String = USER_ID, email: String = USER_EMAIL) = UserSession(
    accessToken = "access-token",
    refreshToken = "refresh-token",
    expiresIn = 3600,
    tokenType = "bearer",
    user = UserInfo(aud = "authenticated", id = userId, email = email),
)

fun sessionJson(userId: String = USER_ID, email: String = USER_EMAIL): String =
    """
    {"access_token":"access-token","refresh_token":"refresh-token","expires_in":3600,"token_type":"bearer",
     "user":{"id":"$userId","aud":"authenticated","email":"$email"}}
    """.trimIndent()

fun MockRequestHandleScope.respondJson(json: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
    respond(json, status, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))

/** The request body as text, for asserting on what was sent. */
suspend fun HttpRequestData.bodyText(): String = body.toByteArray().decodeToString()

suspend fun HttpRequestData.bodyJson(): JsonElement = Json.parseToJsonElement(bodyText())
