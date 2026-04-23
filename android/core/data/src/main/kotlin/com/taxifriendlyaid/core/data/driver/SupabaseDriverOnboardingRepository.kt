package com.taxifriendlyaid.core.data.driver

import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.data.NotADriverException
import com.taxifriendlyaid.core.data.requireUserId
import com.taxifriendlyaid.core.data.supabaseCall
import com.taxifriendlyaid.core.domain.driver.DriverOnboardingRepository
import com.taxifriendlyaid.core.domain.validation.DocumentRules
import com.taxifriendlyaid.core.model.driver.DocumentUpload
import com.taxifriendlyaid.core.model.driver.DriverOnboarding
import com.taxifriendlyaid.core.model.driver.VehicleDetails
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.storage.storage
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Singleton
internal class SupabaseDriverOnboardingRepository @Inject constructor(private val client: SupabaseClient) :
    DriverOnboardingRepository {
    override suspend fun load(): AppResult<DriverOnboarding> = supabaseCall {
        val userId = client.requireUserId()
        val status = client.postgrest.rpc("driver_onboarding_status")
            .decodeList<OnboardingStatusRow>()
            .firstOrNull() ?: throw NotADriverException()
        val profile = client.from("driver_profiles")
            .select { filter { eq("user_id", userId) } }
            .decodeSingle<DriverProfileRow>()
        val vehicle = activeVehicle<VehicleRow>(userId, Columns.ALL)
        val documents = client.from("driver_documents")
            .select { filter { eq("driver_id", userId) } }
            .decodeList<DocumentRow>()
        buildOnboarding(status, profile, vehicle, documents)
    }

    override suspend fun saveLicense(number: String, country: String, expiresOn: LocalDate): AppResult<Unit> =
        supabaseCall {
            val userId = client.requireUserId()
            client.from("driver_profiles").update(
                {
                    set("license_number", number)
                    set("license_country", country)
                    set("license_expires_on", expiresOn.toString())
                },
            ) {
                filter { eq("user_id", userId) }
            }
        }

    override suspend fun saveVehicle(details: VehicleDetails): AppResult<Unit> = supabaseCall {
        val userId = client.requireUserId()
        val vehicle = details.toJson()
        val existing = activeVehicle<IdRow>(userId, Columns.list("id"))
        if (existing == null) {
            // driver_id defaults to auth.uid() in the database.
            client.from("vehicles").insert(body = buildJsonArray { add(vehicle) })
        } else {
            client.from("vehicles").update(body = vehicle) { filter { eq("id", existing.id) } }
        }
    }

    override suspend fun uploadDocument(upload: DocumentUpload): AppResult<Unit> = supabaseCall {
        val userId = client.requireUserId()
        val extension = requireNotNull(DocumentRules.fileExtension(upload.mimeType)) {
            "Unsupported document type ${upload.mimeType}"
        }
        // Storage policies only accept files inside the uploader's own folder,
        // and the database only accepts a row that points there.
        val path = "$userId/${upload.type.storageKey}-${UUID.randomUUID()}.$extension"
        client.storage.from(DOCUMENTS_BUCKET).upload(path, upload.bytes) { upsert = false }
        client.from("driver_documents").insert(
            body = buildJsonArray {
                add(
                    buildJsonObject {
                        put("document_type", upload.type.storageKey)
                        put("storage_path", path)
                        put("expires_on", upload.expiresOn?.toString())
                    },
                )
            },
        )
    }

    override suspend fun submitForReview(): AppResult<Unit> =
        supabaseCall { client.postgrest.rpc("driver_submit_for_review") }

    private suspend inline fun <reified T : Any> activeVehicle(userId: String, columns: Columns): T? =
        client.from("vehicles")
            .select(columns) {
                filter {
                    eq("driver_id", userId)
                    eq("is_active", true)
                }
            }
            .decodeSingleOrNull<T>()

    private companion object {
        const val DOCUMENTS_BUCKET = "driver-documents"
    }
}

/** Only the columns a driver may write (see the drivers migration). */
internal fun VehicleDetails.toJson(): JsonObject = buildJsonObject {
    put("registration_number", registrationNumber)
    put("make", make)
    put("model", model)
    put("color", color)
    put("model_year", modelYear)
    put("vin", vin)
    put("category", category.storageKey)
    put("seats", seats)
}
