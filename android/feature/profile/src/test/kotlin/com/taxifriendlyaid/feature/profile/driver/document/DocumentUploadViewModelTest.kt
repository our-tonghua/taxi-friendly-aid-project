package com.taxifriendlyaid.feature.profile.driver.document

import androidx.lifecycle.SavedStateHandle
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.domain.validation.DocumentRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.driver.DriverDocumentType
import com.taxifriendlyaid.core.testing.FakeDriverOnboardingRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DocumentUploadViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val today = LocalDate.of(2026, 12, 8)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)
    private val repository = FakeDriverOnboardingRepository()

    private class FakeReader : DocumentFileReader {
        var result: FileReadResult = FileReadResult.Read(
            PickedFile(
                "insurance.pdf",
                "application/pdf",
                ByteArray(2_048) {
                    1
                },
            ),
        )
        val requests = mutableListOf<Pair<String, Long>>()

        override suspend fun read(uri: String, maxBytes: Long): FileReadResult {
            requests += uri to maxBytes
            return result
        }
    }

    private val reader = FakeReader()

    private fun viewModel(type: String = "insurance") =
        DocumentUploadViewModel(repository, reader, clock, SavedStateHandle(mapOf("type" to type)))

    @Test
    fun `the route names the document type`() {
        assertEquals(DriverDocumentType.INSURANCE, viewModel().uiState.value.type)
        assertTrue(viewModel().uiState.value.asksForExpiry)
        assertFalse(viewModel(type = "profile_photo").uiState.value.asksForExpiry)
        assertNull(viewModel(type = "passport_scan").uiState.value.type)
    }

    @Test
    fun `a picked file is read with the bucket's size limit and summarized`() {
        val viewModel = viewModel()

        viewModel.onFilePicked("content://docs/1")

        assertEquals(listOf("content://docs/1" to DocumentRules.MAX_BYTES), reader.requests)
        assertEquals("insurance.pdf", viewModel.uiState.value.fileName)
        assertEquals(2_048L, viewModel.uiState.value.fileSize)
        assertNull(viewModel.uiState.value.fileError)
    }

    @Test
    fun `files the bucket would refuse are rejected before upload`() {
        val viewModel = viewModel()

        reader.result = FileReadResult.Read(PickedFile("notes.docx", "application/msword", ByteArray(10)))
        viewModel.onFilePicked("content://docs/2")
        assertEquals(FieldError.UNSUPPORTED_TYPE, viewModel.uiState.value.fileError)

        reader.result = FileReadResult.TooLarge
        viewModel.onFilePicked("content://docs/3")
        assertEquals(FieldError.TOO_LARGE, viewModel.uiState.value.fileError)

        viewModel.onUpload()
        assertTrue(repository.uploads.isEmpty())
    }

    @Test
    fun `an unreadable file is reported`() {
        reader.result = FileReadResult.Failed
        val viewModel = viewModel()

        viewModel.onFilePicked("content://docs/4")

        assertTrue(viewModel.uiState.value.readFailed)
        assertNull(viewModel.uiState.value.fileName)
    }

    @Test
    fun `uploading without a file asks for one`() {
        val viewModel = viewModel()
        viewModel.onUpload()
        assertEquals(FieldError.REQUIRED, viewModel.uiState.value.fileError)
    }

    @Test
    fun `an expiry date in the past is refused`() {
        val viewModel = viewModel()
        viewModel.onFilePicked("content://docs/1")
        viewModel.onExpiresOnChange(today)

        viewModel.onUpload()

        assertEquals(FieldError.NOT_IN_FUTURE, viewModel.uiState.value.expiresOnError)
        assertTrue(repository.uploads.isEmpty())
    }

    @Test
    fun `a valid document is uploaded with its type, contents and expiry`() {
        val viewModel = viewModel()
        viewModel.onFilePicked("content://docs/1")
        viewModel.onExpiresOnChange(today.plusMonths(6))

        viewModel.onUpload()

        val upload = repository.uploads.single()
        assertEquals(DriverDocumentType.INSURANCE, upload.type)
        assertEquals("application/pdf", upload.mimeType)
        assertEquals(today.plusMonths(6), upload.expiresOn)
        assertArrayEquals(ByteArray(2_048) { 1 }, upload.bytes)
        assertTrue(viewModel.uiState.value.uploaded)
    }

    @Test
    fun `a failed upload keeps the file so it can be retried`() {
        repository.uploadError = AppError.Network
        val viewModel = viewModel()
        viewModel.onFilePicked("content://docs/1")

        viewModel.onUpload()
        assertEquals(AppError.Network, viewModel.uiState.value.error)

        repository.uploadError = null
        viewModel.onUpload()
        assertEquals(2, repository.uploads.size)
        assertTrue(viewModel.uiState.value.uploaded)
    }
}
