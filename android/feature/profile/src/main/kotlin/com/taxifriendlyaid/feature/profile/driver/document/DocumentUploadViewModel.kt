package com.taxifriendlyaid.feature.profile.driver.document

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.driver.DriverOnboardingRepository
import com.taxifriendlyaid.core.domain.validation.DocumentRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.driver.DocumentUpload
import com.taxifriendlyaid.core.model.driver.DriverDocumentType
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DocumentUploadUiState(
    /** `null` when the route named a document type this version does not know. */
    val type: DriverDocumentType?,
    val fileName: String? = null,
    val fileSize: Long? = null,
    val fileError: FieldError? = null,
    val readFailed: Boolean = false,
    val expiresOn: LocalDate? = null,
    val expiresOnError: FieldError? = null,
    val isReading: Boolean = false,
    val isUploading: Boolean = false,
    val error: AppError? = null,
    val uploaded: Boolean = false,
) {
    /** A profile photo does not expire; the other documents usually do. */
    val asksForExpiry: Boolean get() = type != null && type != DriverDocumentType.PROFILE_PHOTO
    val isBusy: Boolean get() = isReading || isUploading
}

/**
 * Uploads one driver document. The file is checked against what the private
 * storage bucket accepts (JPEG, PNG, WebP or PDF, at most 10 MiB) before any
 * of it is sent, and a file that is too large is not read in full.
 */
@HiltViewModel
class DocumentUploadViewModel @Inject constructor(
    private val repository: DriverOnboardingRepository,
    private val reader: DocumentFileReader,
    private val clock: Clock,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val state = MutableStateFlow(
        DocumentUploadUiState(type = DriverDocumentType.fromStorageKey(savedStateHandle.get<String>(TYPE_ARGUMENT))),
    )
    val uiState: StateFlow<DocumentUploadUiState> = state.asStateFlow()

    /** Kept out of the UI state: it can be megabytes, and data-class equality would compare it by reference anyway. */
    private var picked: PickedFile? = null

    fun onFilePicked(uri: String) {
        if (state.value.isBusy) return
        picked = null
        state.update {
            it.copy(
                isReading = true,
                fileName = null,
                fileSize = null,
                fileError = null,
                readFailed = false,
                error = null,
            )
        }
        viewModelScope.launch {
            when (val result = reader.read(uri, DocumentRules.MAX_BYTES)) {
                is FileReadResult.Read -> {
                    val file = result.file
                    val problem = DocumentRules.validate(file.mimeType, file.bytes.size.toLong())
                    if (problem == null) picked = file
                    state.update {
                        it.copy(
                            isReading = false,
                            fileName = file.name,
                            fileSize = file.bytes.size.toLong(),
                            fileError = problem,
                        )
                    }
                }

                FileReadResult.TooLarge -> state.update { it.copy(isReading = false, fileError = FieldError.TOO_LARGE) }

                FileReadResult.Failed -> state.update { it.copy(isReading = false, readFailed = true) }
            }
        }
    }

    fun onExpiresOnChange(value: LocalDate) = state.update {
        it.copy(expiresOn = value, expiresOnError = null, error = null)
    }

    fun onUpload() {
        val current = state.value
        val type = current.type ?: return
        if (current.isBusy) return
        val file = picked
        val expiresOnError = current.expiresOn?.let {
            if (it.isAfter(LocalDate.now(clock))) null else FieldError.NOT_IN_FUTURE
        }
        if (file == null || expiresOnError != null) {
            state.update {
                it.copy(
                    fileError = if (file ==
                        null
                    ) {
                        it.fileError ?: FieldError.REQUIRED
                    } else {
                        it.fileError
                    },
                    expiresOnError = expiresOnError,
                )
            }
            return
        }

        val upload = DocumentUpload(
            type = type,
            bytes = file.bytes,
            mimeType = requireNotNull(file.mimeType),
            expiresOn = current.expiresOn.takeIf { current.asksForExpiry },
        )
        state.update { it.copy(isUploading = true, error = null) }
        viewModelScope.launch {
            when (val result = repository.uploadDocument(upload)) {
                is AppResult.Success -> {
                    picked = null
                    state.update { it.copy(isUploading = false, uploaded = true) }
                }

                is AppResult.Failure -> state.update { it.copy(isUploading = false, error = result.error) }
            }
        }
    }

    internal companion object {
        /** Property name of the upload route, read back from saved state. */
        const val TYPE_ARGUMENT = "type"
    }
}
