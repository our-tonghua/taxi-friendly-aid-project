package com.taxifriendlyaid.feature.profile.edit

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.core.designsystem.component.TfaButton
import com.taxifriendlyaid.core.designsystem.component.TfaOutlinedButton
import com.taxifriendlyaid.core.designsystem.component.TfaTextField
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.LoadingScreen
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.profile.R

@Composable
internal fun EditProfileRoute(onDone: () -> Unit, viewModel: EditProfileViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.saved) {
        if (uiState.saved) onDone()
    }
    EditProfileScreen(
        uiState = uiState,
        onFullNameChange = viewModel::onFullNameChange,
        onPhoneChange = viewModel::onPhoneChange,
        onSave = viewModel::onSave,
        onRetry = viewModel::load,
        onBack = onDone,
    )
}

@Composable
internal fun EditProfileScreen(
    uiState: EditProfileUiState,
    onFullNameChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TfaScreen(
        title = stringResource(R.string.feature_profile_edit_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        if (uiState.isLoading) {
            LoadingScreen()
            return@TfaScreen
        }
        FormColumn(contentPadding = padding) {
            uiState.loadError?.let { error ->
                ErrorBanner(message = error.userMessage())
                TfaOutlinedButton(text = stringResource(R.string.feature_profile_retry), onClick = onRetry)
                return@FormColumn
            }
            uiState.error?.let { ErrorBanner(message = it.userMessage()) }
            val editable = !uiState.isSaving
            TfaTextField(
                value = uiState.fullName,
                onValueChange = onFullNameChange,
                label = stringResource(R.string.feature_profile_full_name),
                modifier = Modifier.semantics { contentType = ContentType.PersonFullName },
                error = uiState.fullNameError?.userMessage(),
                enabled = editable,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
            )
            TfaTextField(
                value = uiState.phone,
                onValueChange = onPhoneChange,
                label = stringResource(R.string.feature_profile_phone),
                modifier = Modifier.semantics { contentType = ContentType.PhoneNumber },
                error = uiState.phoneError?.let { error ->
                    if (error ==
                        FieldError.INVALID
                    ) {
                        stringResource(R.string.feature_profile_phone_invalid)
                    } else {
                        error.userMessage()
                    }
                },
                supportingText = stringResource(R.string.feature_profile_phone_hint),
                enabled = editable,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSave() }),
            )
            TfaButton(
                text = stringResource(R.string.feature_profile_save),
                onClick = onSave,
                loading = uiState.isSaving,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun EditProfileScreenPreview() {
    TfaTheme {
        EditProfileScreen(
            uiState = EditProfileUiState(isLoading = false, fullName = "Pat Passenger", phone = "+44 7700 900123"),
            onFullNameChange = {},
            onPhoneChange = {},
            onSave = {},
            onRetry = {},
            onBack = {},
        )
    }
}
