package com.taxifriendlyaid.core.testing

import com.taxifriendlyaid.core.model.account.AccountStatus
import com.taxifriendlyaid.core.model.account.UserProfile
import com.taxifriendlyaid.core.model.account.UserRole
import com.taxifriendlyaid.core.model.driver.DriverLicense
import com.taxifriendlyaid.core.model.driver.DriverOnboarding
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import com.taxifriendlyaid.core.model.driver.OnboardingRequirement

const val TEST_USER_ID = "user-1"
const val TEST_EMAIL = "pat@example.com"

fun testProfile(
    fullName: String = "Pat Passenger",
    phone: String? = null,
    roles: Set<UserRole> = setOf(UserRole.PASSENGER),
    status: AccountStatus = AccountStatus.ACTIVE,
) = UserProfile(
    id = TEST_USER_ID,
    email = TEST_EMAIL,
    fullName = fullName,
    phone = phone,
    locale = "en",
    status = status,
    roles = roles,
)

fun testOnboarding(
    status: DriverVerificationStatus = DriverVerificationStatus.DRAFT,
    missing: List<OnboardingRequirement> = emptyList(),
    license: DriverLicense = DriverLicense(number = null, country = null, expiresOn = null),
) = DriverOnboarding(
    status = status,
    missing = missing,
    reviewNote = null,
    license = license,
    vehicle = null,
    documents = emptyList(),
)
