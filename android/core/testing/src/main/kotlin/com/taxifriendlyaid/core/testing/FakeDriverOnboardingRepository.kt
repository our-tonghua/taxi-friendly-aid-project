package com.taxifriendlyaid.core.testing

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.driver.DriverOnboardingRepository
import com.taxifriendlyaid.core.model.driver.DocumentUpload
import com.taxifriendlyaid.core.model.driver.DriverLicense
import com.taxifriendlyaid.core.model.driver.DriverOnboarding
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import com.taxifriendlyaid.core.model.driver.Vehicle
import com.taxifriendlyaid.core.model.driver.VehicleDetails
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred

/** A [DriverOnboardingRepository] holding onboarding state in memory. */
class FakeDriverOnboardingRepository(var stored: DriverOnboarding = testOnboarding()) : DriverOnboardingRepository {
    var gate: CompletableDeferred<Unit>? = null
    var loadError: AppError? = null
    var saveError: AppError? = null
    var uploadError: AppError? = null
    var submitError: AppError? = null

    val savedLicenses = mutableListOf<DriverLicense>()
    val savedVehicles = mutableListOf<VehicleDetails>()
    val uploads = mutableListOf<DocumentUpload>()
    var submissions = 0
        private set

    override suspend fun load(): AppResult<DriverOnboarding> {
        gate?.await()
        loadError?.let { return AppResult.Failure(it) }
        return AppResult.Success(stored)
    }

    override suspend fun saveLicense(number: String, country: String, expiresOn: LocalDate): AppResult<Unit> {
        val license = DriverLicense(number, country, expiresOn)
        savedLicenses += license
        gate?.await()
        saveError?.let { return AppResult.Failure(it) }
        stored = stored.copy(license = license)
        return AppResult.Success(Unit)
    }

    override suspend fun saveVehicle(details: VehicleDetails): AppResult<Unit> {
        savedVehicles += details
        gate?.await()
        saveError?.let { return AppResult.Failure(it) }
        stored = stored.copy(vehicle = Vehicle(id = stored.vehicle?.id ?: "vehicle-1", details = details))
        return AppResult.Success(Unit)
    }

    override suspend fun uploadDocument(upload: DocumentUpload): AppResult<Unit> {
        uploads += upload
        gate?.await()
        uploadError?.let { return AppResult.Failure(it) }
        return AppResult.Success(Unit)
    }

    override suspend fun submitForReview(): AppResult<Unit> {
        submissions++
        gate?.await()
        submitError?.let { return AppResult.Failure(it) }
        stored = stored.copy(status = DriverVerificationStatus.PENDING_REVIEW)
        return AppResult.Success(Unit)
    }
}
