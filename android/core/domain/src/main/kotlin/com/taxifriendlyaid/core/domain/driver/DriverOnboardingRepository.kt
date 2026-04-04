package com.taxifriendlyaid.core.domain.driver

import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.model.driver.DocumentUpload
import com.taxifriendlyaid.core.model.driver.DriverOnboarding
import com.taxifriendlyaid.core.model.driver.VehicleDetails
import java.time.LocalDate

/**
 * A driver's own verification data. Staff review happens elsewhere; nothing
 * here can approve anything.
 */
interface DriverOnboardingRepository {
    suspend fun load(): AppResult<DriverOnboarding>

    /** Values must already be normalized (see DriverRules). Changing them after approval sends the driver back to review. */
    suspend fun saveLicense(number: String, country: String, expiresOn: LocalDate): AppResult<Unit>

    /** Updates the active vehicle, or registers one if there is none. */
    suspend fun saveVehicle(details: VehicleDetails): AppResult<Unit>

    suspend fun uploadDocument(upload: DocumentUpload): AppResult<Unit>

    suspend fun submitForReview(): AppResult<Unit>
}
