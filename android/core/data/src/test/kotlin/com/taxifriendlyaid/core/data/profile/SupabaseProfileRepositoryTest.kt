package com.taxifriendlyaid.core.data.profile

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.common.result.getOrNull
import com.taxifriendlyaid.core.data.MockSupabase
import com.taxifriendlyaid.core.data.USER_EMAIL
import com.taxifriendlyaid.core.data.USER_ID
import com.taxifriendlyaid.core.data.bodyJson
import com.taxifriendlyaid.core.data.respondJson
import com.taxifriendlyaid.core.model.account.AccountStatus
import com.taxifriendlyaid.core.model.account.UserProfile
import com.taxifriendlyaid.core.model.account.UserRole
import io.github.jan.supabase.auth.auth
import io.ktor.client.request.HttpRequestData
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseProfileRepositoryTest {
    private val profileJson =
        """[{"id":"$USER_ID","full_name":"Pat Passenger","phone":null,"avatar_path":null,"locale":"en","status":"active"}]"""

    private fun MockSupabase.Companion.backend(): MockSupabase = MockSupabase { request ->
        when {
            request.url.encodedPath.endsWith("/profiles") -> respondJson(profileJson)

            request.url.encodedPath.endsWith("/user_roles") ->
                respondJson(
                    """[{"user_id":"$USER_ID","role":"passenger"},{"user_id":"$USER_ID","role":"driver"}]""",
                )

            else -> respondJson("null")
        }
    }

    private val expected = UserProfile(
        id = USER_ID,
        email = USER_EMAIL,
        fullName = "Pat Passenger",
        phone = null,
        locale = "en",
        status = AccountStatus.ACTIVE,
        roles = setOf(UserRole.PASSENGER, UserRole.DRIVER),
    )

    private fun HttpRequestData.query(name: String) = url.parameters[name]

    @Test
    fun `refresh reads the signed-in user's own profile and roles`() = runTest {
        val supabase = MockSupabase.backend()
        supabase.signIn()
        val repository = SupabaseProfileRepository(supabase.client)

        assertEquals(AppResult.Success(expected), repository.refresh())

        // Filtered by id: staff accounts can read other profiles too.
        assertEquals("eq.$USER_ID", supabase.request("GET", "/profiles").query("id"))
        assertEquals("eq.$USER_ID", supabase.request("GET", "/user_roles").query("user_id"))
        assertEquals(expected, repository.profile.first { it != null })
    }

    @Test
    fun `an update sends only the columns an owner may change`() = runTest {
        val supabase = MockSupabase.backend()
        supabase.signIn()
        val repository = SupabaseProfileRepository(supabase.client)

        val result = repository.updateProfile(fullName = "Pat Passenger", phone = null)

        assertEquals(expected, result.getOrNull())
        val update = supabase.request("PATCH", "/profiles")
        assertEquals("eq.$USER_ID", update.query("id"))
        val body = update.bodyJson().jsonObject
        assertEquals(setOf("full_name", "phone"), body.keys)
        assertEquals("Pat Passenger", body["full_name"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, body["phone"])
    }

    @Test
    fun `becoming a driver calls the backend function and reloads the roles`() = runTest {
        val supabase = MockSupabase.backend()
        supabase.signIn()
        val repository = SupabaseProfileRepository(supabase.client)

        assertTrue(repository.becomeDriver().getOrNull()!!.isDriver)
        supabase.request("POST", "/rpc/become_driver")
    }

    @Test
    fun `nothing is requested without a session`() = runTest {
        val supabase = MockSupabase.backend()
        val repository = SupabaseProfileRepository(supabase.client)

        assertEquals(AppResult.Failure(AppError.Unauthorized), repository.refresh())
        assertEquals(emptyList<HttpRequestData>(), supabase.requests)
    }

    @Test
    fun `a signed-out user never sees the previous user's profile`() = runTest {
        val supabase = MockSupabase.backend()
        supabase.signIn()
        val repository = SupabaseProfileRepository(supabase.client)
        repository.refresh()
        assertEquals(expected, repository.profile.first())

        supabase.client.auth.clearSession()

        assertNull(repository.profile.first())
    }
}
