package com.taxifriendlyaid.core.domain.profile

import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.model.account.UserProfile
import kotlinx.coroutines.flow.Flow

/** The signed-in user's own profile and roles. */
interface ProfileRepository {
    /** The last profile loaded for the current session, or `null` before the first load. */
    val profile: Flow<UserProfile?>

    suspend fun refresh(): AppResult<UserProfile>

    /** [phone] is in E.164 form, or `null` to remove it. */
    suspend fun updateProfile(fullName: String, phone: String?): AppResult<UserProfile>

    /** Adds the driver role to this account and starts driver onboarding. */
    suspend fun becomeDriver(): AppResult<UserProfile>
}
