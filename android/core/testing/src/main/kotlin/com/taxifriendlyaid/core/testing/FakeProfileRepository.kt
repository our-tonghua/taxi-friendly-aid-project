package com.taxifriendlyaid.core.testing

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.profile.ProfileRepository
import com.taxifriendlyaid.core.model.account.UserProfile
import com.taxifriendlyaid.core.model.account.UserRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A [ProfileRepository] backed by an in-memory profile. Failures can be injected per operation. */
class FakeProfileRepository(initial: UserProfile? = testProfile()) : ProfileRepository {
    /** What the "backend" holds. [refresh] copies it into [profile]. */
    var stored: UserProfile? = initial

    private val cached = MutableStateFlow<UserProfile?>(null)
    override val profile: StateFlow<UserProfile?> = cached

    var gate: CompletableDeferred<Unit>? = null
    var refreshError: AppError? = null
    var updateError: AppError? = null
    var becomeDriverError: AppError? = null

    val updates = mutableListOf<Pair<String, String?>>()
    var refreshes = 0
        private set
    var becomeDriverCalls = 0
        private set

    override suspend fun refresh(): AppResult<UserProfile> {
        refreshes++
        gate?.await()
        refreshError?.let { return AppResult.Failure(it) }
        val profile = stored ?: return AppResult.Failure(AppError.NotFound)
        cached.value = profile
        return AppResult.Success(profile)
    }

    override suspend fun updateProfile(fullName: String, phone: String?): AppResult<UserProfile> {
        updates += fullName to phone
        gate?.await()
        updateError?.let { return AppResult.Failure(it) }
        val updated = stored?.copy(fullName = fullName, phone = phone) ?: return AppResult.Failure(AppError.NotFound)
        stored = updated
        cached.value = updated
        return AppResult.Success(updated)
    }

    override suspend fun becomeDriver(): AppResult<UserProfile> {
        becomeDriverCalls++
        gate?.await()
        becomeDriverError?.let { return AppResult.Failure(it) }
        val current = stored ?: return AppResult.Failure(AppError.NotFound)
        val updated = current.copy(roles = current.roles + UserRole.DRIVER)
        stored = updated
        cached.value = updated
        return AppResult.Success(updated)
    }
}
