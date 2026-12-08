package com.taxifriendlyaid.core.data.profile

import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.common.result.onSuccess
import com.taxifriendlyaid.core.data.requireUserId
import com.taxifriendlyaid.core.data.supabaseCall
import com.taxifriendlyaid.core.domain.profile.ProfileRepository
import com.taxifriendlyaid.core.model.account.UserProfile
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

@Singleton
internal class SupabaseProfileRepository @Inject constructor(private val client: SupabaseClient) : ProfileRepository {
    private val cache = MutableStateFlow<UserProfile?>(null)

    /** Only ever shows the profile of the user who is signed in now, never a previous one. */
    override val profile: Flow<UserProfile?> =
        combine(cache, client.auth.sessionStatus) { profile, status ->
            val userId = (status as? SessionStatus.Authenticated)?.session?.user?.id
            profile?.takeIf { it.id == userId }
        }

    override suspend fun refresh(): AppResult<UserProfile> =
        supabaseCall { load(client.requireUserId()) }.onSuccess { cache.value = it }

    override suspend fun updateProfile(fullName: String, phone: String?): AppResult<UserProfile> = supabaseCall {
        val userId = client.requireUserId()
        // Only these columns are writable by their owner (see the identity migration).
        client.from("profiles").update(
            {
                set("full_name", fullName)
                set("phone", phone)
            },
        ) {
            filter { eq("id", userId) }
        }
        load(userId)
    }.onSuccess { cache.value = it }

    override suspend fun becomeDriver(): AppResult<UserProfile> = supabaseCall {
        client.postgrest.rpc("become_driver")
        load(client.requireUserId())
    }.onSuccess { cache.value = it }

    private suspend fun load(userId: String): UserProfile {
        // Filter by id explicitly: staff can read other profiles too.
        val profile = client.from("profiles")
            .select { filter { eq("id", userId) } }
            .decodeSingle<ProfileRow>()
        val roles = client.from("user_roles")
            .select { filter { eq("user_id", userId) } }
            .decodeList<RoleRow>()
        return profile.toModel(email = client.auth.currentUserOrNull()?.email, roles = roles)
    }
}
