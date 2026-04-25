package com.taxifriendlyaid.feature.profile.driver.document

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.core.designsystem.component.TfaButton
import com.taxifriendlyaid.core.designsystem.component.TfaOutlinedButton
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.domain.validation.DocumentRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.driver.DriverDocumentType
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.profile.R
import com.taxifriendlyaid.feature.profile.driver.DateField
import com.taxifriendlyaid.feature.profile.driver.labelRes
import java.time.LocalDate

@Composable
internal fun DocumentUploadRoute(onDone: () -> Unit, viewModel: DocumentUploadViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.uploaded) {
        if (uiState.uploaded) onDone()
    }
    // The system picker grants read access to the chosen file only; the app needs no storage permission.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.onFilePicked(it.toString()) }
    }
    DocumentUploadScreen(
        uiState = uiState,
        onChooseFile = { picker.launch(DocumentRules.ALLOWED_MIME_TYPES.toTypedArray()) },
        onExpiresOnChange = viewModel::onExpiresOnChange,
        onUpload = viewModel::onUpload,
        onBack = onDone,
    )
}

@Composable
internal fun DocumentUploadScreen(
    uiState: DocumentUploadUiState,
    onChooseFile: () -> Unit,
    onExpiresOnChange: (LocalDate) -> Unit,
    onUpload: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val type = uiState.type
    val title = type?.let { stringResource(it.labelRes()) } ?: stringResource(R.string.feature_profile_document_unknown)
    TfaScreen(title = title, onBack = onBack, modifier = modifier) { padding ->
        FormColumn(contentPadding = padding) {
            if (type == null) {
                ErrorBanner(message = stringResource(R.string.feature_profile_document_unknown))
                return@FormColumn
            }
            Text(
                text = stringResource(R.string.feature_profile_document_instructions, title.lowercase()),
                style = MaterialTheme.typography.bodyLarge,
            )
            uiState.error?.let { ErrorBanner(message = it.userMessage()) }
            if (uiState.readFailed) ErrorBanner(message = stringResource(R.string.feature_profile_document_read_failed))
            uiState.fileError?.let { error ->
                ErrorBanner(
                    message = when (error) {
                        FieldError.REQUIRED -> stringResource(R.string.feature_profile_document_choose_first)
                        else -> error.userMessage()
                    },
                )
            }
            uiState.fileName?.let { name ->
                val size = uiState.fileSize?.let { Formatter.formatShortFileSize(LocalContext.current, it) }.orEmpty()
                Text(
                    text = stringResource(R.string.feature_profile_document_selected, name, size),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            TfaOutlinedButton(
                text = stringResource(
                    if (uiState.fileName ==
                        null
                    ) {
                        R.string.feature_profile_document_choose
                    } else {
                        R.string.feature_profile_document_choose_other
                    },
                ),
                onClick = onChooseFile,
                enabled = !uiState.isBusy,
                loading = uiState.isReading,
            )
            if (uiState.asksForExpiry) {
                DateField(
                    value = uiState.expiresOn,
                    onValueChange = onExpiresOnChange,
                    label = stringResource(R.string.feature_profile_document_expires_on),
                    error = uiState.expiresOnError?.let { stringResource(R.string.feature_profile_document_expired) },
                    enabled = !uiState.isBusy,
                )
            }
            TfaButton(
                text = stringResource(R.string.feature_profile_document_upload),
                onClick = onUpload,
                enabled = !uiState.isReading,
                loading = uiState.isUploading,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DocumentUploadScreenPreview() {
    TfaTheme {
        DocumentUploadScreen(
            uiState = DocumentUploadUiState(
                type = DriverDocumentType.INSURANCE,
                fileName = "insurance.pdf",
                fileSize = 245_000,
            ),
            onChooseFile = {},
            onExpiresOnChange = {},
            onUpload = {},
            onBack = {},
        )
    }
}
