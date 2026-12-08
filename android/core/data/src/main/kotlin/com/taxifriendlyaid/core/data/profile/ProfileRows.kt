package com.taxifriendlyaid.core.data.profile

import com.taxifriendlyaid.core.model.account.AccountStatus
import com.taxifriendlyaid.core.model.account.UserProfile
import com.taxifriendlyaid.core.model.account.UserRole
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A row of `public.profiles`, as far as the app reads it. */
@Serializable
internal data class ProfileRow(
    val id: String,
    @SerialName("full_name") val fullName: String = "",
    val phone: String? = null,
    val locale: String = "en",
    val status: String,
)

/** A row of `public.user_roles`. */
@Serializable
internal data class RoleRow(val role: String)

internal fun ProfileRow.toModel(email: String?, roles: List<RoleRow>): UserProfile = UserProfile(
    id = id,
    email = email,
    fullName = fullName,
    phone = phone,
    locale = locale,
    // An unknown status is treated as not active, the safe reading.
    status = AccountStatus.fromStorageKey(status) ?: AccountStatus.SUSPENDED,
    roles = roles.mapNotNull { UserRole.fromStorageKey(it.role) }.toSet(),
)
