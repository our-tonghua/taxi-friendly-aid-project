package com.taxifriendlyaid.core.data.driver

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.data.MockSupabase
import com.taxifriendlyaid.core.data.USER_ID
import com.taxifriendlyaid.core.data.bodyJson
import com.taxifriendlyaid.core.data.respondJson
import com.taxifriendlyaid.core.model.driver.DocumentStatus
import com.taxifriendlyaid.core.model.driver.DocumentUpload
import com.taxifriendlyaid.core.model.driver.DriverDocument
import com.taxifriendlyaid.core.model.driver.DriverDocumentType
import com.taxifriendlyaid.core.model.driver.DriverLicense
import com.taxifriendlyaid.core.model.driver.DriverOnboarding
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import com.taxifriendlyaid.core.model.driver.OnboardingRequirement
import com.taxifriendlyaid.core.model.driver.VehicleCategory
import com.taxifriendlyaid.core.model.driver.VehicleDetails
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseDriverOnboardingRepositoryTest {
    private val vehicle = VehicleDetails(
        registrationNumber = "AB12345C",
        make = "Skoda",
        model = "Octavia",
        color = "Silver",
        modelYear = 2022,
        vin = null,
        category = VehicleCategory.STANDARD,
        seats = 4,
    )

    private fun HttpRequestData.path() = url.encodedPath

    private fun backend(activeVehicle: String = "[]", onboardingStatus: String? = null) = MockSupabase { request ->
        val path = request.path()
        when {
            path.endsWith("/rpc/driver_onboarding_status") -> respondJson(
                onboardingStatus
                    ?: """[{"verification_status":"draft","missing":["active_vehicle","document:insurance"]}]""",
            )

            path.endsWith("/driver_profiles") -> respondJson(
                """[{"user_id":"$USER_ID","license_number":"D1234567","license_country":"US","license_expires_on":"2030-01-31"}]""",
            )

            path.endsWith("/vehicles") && request.method.value == "GET" -> respondJson(activeVehicle)

            path.endsWith("/driver_documents") && request.method.value == "GET" -> respondJson(
                """[{"id":"doc-1","document_type":"identity","status":"pending","expires_on":null,"review_note":null,
                        "created_at":"2026-12-08T09:21:31.123456+00:00","storage_path":"x"}]""",
            )

            path.contains(
                "/storage/v1/object/",
            ) -> respondJson("""{"Key":"driver-documents/file","Id":"object-1"}""")

            path.endsWith("/rpc/driver_submit_for_review") -> respondJson(
                """{"code":"P0001","message":"requirements_missing","details":"active_vehicle","hint":null}""",
                HttpStatusCode.BadRequest,
            )

            else -> respondJson("")
        }
    }

    @Test
    fun `load combines status, licence, vehicle and documents`() = runTest {
        val supabase = backend()
        supabase.signIn()

        val result = SupabaseDriverOnboardingRepository(supabase.client).load()

        assertEquals(
            AppResult.Success(
                DriverOnboarding(
                    status = DriverVerificationStatus.DRAFT,
                    missing = listOf(
                        OnboardingRequirement.ActiveVehicle,
                        OnboardingRequirement.Document(DriverDocumentType.INSURANCE),
                    ),
                    reviewNote = null,
                    license = DriverLicense("D1234567", "US", LocalDate.of(2030, 1, 31)),
                    vehicle = null,
                    documents = listOf(
                        DriverDocument(
                            id = "doc-1",
                            type = DriverDocumentType.IDENTITY,
                            status = DocumentStatus.PENDING,
                            expiresOn = null,
                            reviewNote = null,
                            uploadedAt = Instant.parse("2026-12-08T09:21:31.123456Z"),
                        ),
                    ),
                ),
            ),
            result,
        )
    }

    @Test
    fun `someone without a driver profile gets the backend's not_a_driver code`() = runTest {
        val supabase = backend(onboardingStatus = "[]")
        supabase.signIn()

        assertEquals(
            AppResult.Failure(AppError.Business("not_a_driver")),
            SupabaseDriverOnboardingRepository(supabase.client).load(),
        )
    }

    @Test
    fun `the first vehicle is inserted with only the columns a driver may write`() = runTest {
        val supabase = backend(activeVehicle = "[]")
        supabase.signIn()

        assertEquals(AppResult.Success(Unit), SupabaseDriverOnboardingRepository(supabase.client).saveVehicle(vehicle))

        val inserted = supabase.request("POST", "/vehicles").bodyJson().jsonArray.single().jsonObject
        assertEquals(
            setOf("registration_number", "make", "model", "color", "model_year", "vin", "category", "seats"),
            inserted.keys,
        )
        assertEquals("standard", inserted["category"]?.jsonPrimitive?.content)
    }

    @Test
    fun `an existing active vehicle is updated in place`() = runTest {
        val supabase = backend(activeVehicle = """[{"id":"vehicle-1"}]""")
        supabase.signIn()

        SupabaseDriverOnboardingRepository(supabase.client).saveVehicle(vehicle)

        assertEquals("eq.vehicle-1", supabase.request("PATCH", "/vehicles").url.parameters["id"])
        assertTrue(supabase.requests.none { it.method.value == "POST" && it.path().endsWith("/vehicles") })
    }

    @Test
    fun `a document is stored in the driver's own folder and recorded with that path`() = runTest {
        val supabase = backend()
        supabase.signIn()
        val upload = DocumentUpload(DriverDocumentType.IDENTITY, byteArrayOf(1, 2, 3), "application/pdf", null)

        val result = SupabaseDriverOnboardingRepository(supabase.client).uploadDocument(upload)

        val sent = supabase.requests.map { "${it.method.value} ${it.url}" }
        assertEquals("requests: $sent", AppResult.Success(Unit), result)
        val file = supabase.requests.single { it.path().contains("/storage/v1/object/") }
        val storedPath = file.path().substringAfter("/storage/v1/object/driver-documents/")
        assertTrue("stored at $storedPath", storedPath.matches(Regex("$USER_ID/identity-[0-9a-f-]{36}\\.pdf")))
        val row = supabase.request("POST", "/driver_documents").bodyJson().jsonArray.single().jsonObject
        assertEquals(storedPath, row["storage_path"]?.jsonPrimitive?.content)
        assertEquals("identity", row["document_type"]?.jsonPrimitive?.content)
    }

    @Test
    fun `a refused submission reports what is still missing`() = runTest {
        val supabase = backend()
        supabase.signIn()

        assertEquals(
            AppResult.Failure(AppError.Business("requirements_missing", "active_vehicle")),
            SupabaseDriverOnboardingRepository(supabase.client).submitForReview(),
        )
    }
}
