package com.taxifriendlyaid.core.data.auth

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.data.MockSupabase
import com.taxifriendlyaid.core.data.USER_EMAIL
import com.taxifriendlyaid.core.data.USER_ID
import com.taxifriendlyaid.core.data.bodyJson
import com.taxifriendlyaid.core.data.respondJson
import com.taxifriendlyaid.core.data.sessionJson
import com.taxifriendlyaid.core.model.account.AccountType
import com.taxifriendlyaid.core.model.account.EmailVerificationOutcome
import com.taxifriendlyaid.core.model.account.Registration
import com.taxifriendlyaid.core.model.account.RegistrationOutcome
import com.taxifriendlyaid.core.model.account.SessionState
import io.ktor.http.HttpStatusCode
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class SupabaseAuthRepositoryTest {
    private val userJson = """{"id":"$USER_ID","aud":"authenticated","email":"$USER_EMAIL"}"""

    @Test
    fun `registration sends the chosen account type and name as metadata and asks for verification`() = runTest {
        val supabase = MockSupabase { respondJson(userJson) }
        val repository = SupabaseAuthRepository(supabase.client)

        val result = repository.register(
            Registration("Dana Driver", USER_EMAIL, "correct horse battery", AccountType.DRIVER),
        )

        assertEquals(AppResult.Success(RegistrationOutcome.VERIFICATION_REQUIRED), result)
        val body = supabase.request("POST", "/auth/v1/signup").bodyJson().jsonObject
        assertEquals(USER_EMAIL, body["email"]?.jsonPrimitive?.content)
        val metadata = body["data"]!!.jsonObject
        assertEquals("driver", metadata["requested_role"]?.jsonPrimitive?.content)
        assertEquals("Dana Driver", metadata["full_name"]?.jsonPrimitive?.content)
        assertEquals(SessionState.SignedOut, repository.sessionState.first { it != SessionState.Loading })
    }

    @Test
    fun `signing in creates a signed-in session`() = runTest {
        val supabase = MockSupabase { respondJson(sessionJson()) }
        val repository = SupabaseAuthRepository(supabase.client)

        assertEquals(AppResult.Success(Unit), repository.signIn(USER_EMAIL, "correct horse battery"))

        assertEquals(
            SessionState.SignedIn(USER_ID, USER_EMAIL),
            repository.sessionState.first {
                it is SessionState.SignedIn
            },
        )
    }

    @Test
    fun `a Google ID token is exchanged for a session with its nonce`() = runTest {
        val supabase = MockSupabase { respondJson(sessionJson()) }
        val repository = SupabaseAuthRepository(supabase.client)

        assertEquals(AppResult.Success(Unit), repository.signInWithGoogle("google-id-token", "raw-nonce"))

        val request = supabase.request("POST", "/auth/v1/token")
        assertEquals("id_token", request.url.parameters["grant_type"])
        val body = request.bodyJson().jsonObject
        assertEquals("google-id-token", body["id_token"]?.jsonPrimitive?.content)
        assertEquals("google", body["provider"]?.jsonPrimitive?.content)
        assertEquals("raw-nonce", body["nonce"]?.jsonPrimitive?.content)
        assertEquals(
            SessionState.SignedIn(USER_ID, USER_EMAIL),
            repository.sessionState.first {
                it is SessionState.SignedIn
            },
        )
    }

    @Test
    fun `a rejected sign-in reports the Supabase Auth error code`() = runTest {
        val supabase = MockSupabase {
            respondJson(
                """{"code":400,"error_code":"invalid_credentials","msg":"Invalid login credentials"}""",
                HttpStatusCode.BadRequest,
            )
        }
        val repository = SupabaseAuthRepository(supabase.client)

        assertEquals(
            AppResult.Failure(AppError.Business("invalid_credentials")),
            repository.signIn(USER_EMAIL, "wrong password!"),
        )
    }

    @Test
    fun `email verification sends the code with the email type and signs in`() = runTest {
        val supabase = MockSupabase { respondJson(sessionJson()) }
        val repository = SupabaseAuthRepository(supabase.client)

        assertEquals(
            AppResult.Success(EmailVerificationOutcome.SIGNED_IN),
            repository.verifyEmail(USER_EMAIL, "123456"),
        )

        val body = supabase.request("POST", "/auth/v1/verify").bodyJson().jsonObject
        assertEquals("email", body["type"]?.jsonPrimitive?.content)
        assertEquals("123456", body["token"]?.jsonPrimitive?.content)
        assertEquals(USER_EMAIL, body["email"]?.jsonPrimitive?.content)
    }

    @Test
    fun `a reset code signs in into password recovery until the new password is saved`() = runTest {
        val supabase = MockSupabase { request ->
            if (request.url.encodedPath.endsWith("/auth/v1/user")) respondJson(userJson) else respondJson(sessionJson())
        }
        val repository = SupabaseAuthRepository(supabase.client)

        assertEquals(AppResult.Success(Unit), repository.verifyPasswordResetCode(USER_EMAIL, "654321"))
        assertEquals(
            "recovery",
            supabase.request("POST", "/auth/v1/verify").bodyJson().jsonObject["type"]?.jsonPrimitive?.content,
        )
        assertEquals(
            SessionState.PasswordRecovery(USER_ID, USER_EMAIL),
            repository.sessionState.first { it is SessionState.PasswordRecovery },
        )

        assertEquals(AppResult.Success(Unit), repository.updatePassword("a brand new passphrase"))
        assertEquals(
            SessionState.SignedIn(USER_ID, USER_EMAIL),
            repository.sessionState.first {
                it is SessionState.SignedIn
            },
        )
    }

    @Test
    fun `an expired reset code leaves the user signed out`() = runTest {
        val supabase = MockSupabase {
            respondJson(
                """{"code":403,"error_code":"otp_expired","msg":"Token has expired or is invalid"}""",
                HttpStatusCode.Forbidden,
            )
        }
        val repository = SupabaseAuthRepository(supabase.client)

        assertEquals(
            AppResult.Failure(AppError.Business("otp_expired")),
            repository.verifyPasswordResetCode(USER_EMAIL, "000000"),
        )
        assertEquals(SessionState.SignedOut, repository.sessionState.first { it != SessionState.Loading })
    }

    @Test
    fun `signing out works even when the server cannot be reached`() = runTest {
        val supabase = MockSupabase { request ->
            if (request.url.encodedPath.endsWith("/logout")) throw IOException("offline") else respondJson("{}")
        }
        supabase.signIn()
        val repository = SupabaseAuthRepository(supabase.client)
        assertEquals(
            SessionState.SignedIn(USER_ID, USER_EMAIL),
            repository.sessionState.first {
                it !=
                    SessionState.Loading
            },
        )

        repository.signOut()

        assertEquals(SessionState.SignedOut, repository.sessionState.first { it == SessionState.SignedOut })
    }
}
