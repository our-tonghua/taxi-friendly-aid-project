package com.taxifriendlyaid.feature.profile.driver

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
import com.taxifriendlyaid.core.ui.InfoBanner
import com.taxifriendlyaid.core.ui.LoadingScreen
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.profile.R
import java.time.LocalDate

@Composable
internal fun LicenseRoute(onDone: () -> Unit, viewModel: LicenseViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.saved) {
        if (uiState.saved) onDone()
    }
    LicenseScreen(
        uiState = uiState,
        onNumberChange = viewModel::onNumberChange,
        onCountryChange = viewModel::onCountryChange,
        onExpiresOnChange = viewModel::onExpiresOnChange,
        onSave = viewModel::onSave,
        onRetry = viewModel::load,
        onBack = onDone,
    )
}

@Composable
internal fun LicenseScreen(
    uiState: LicenseUiState,
    onNumberChange: (String) -> Unit,
    onCountryChange: (String) -> Unit,
    onExpiresOnChange: (LocalDate) -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TfaScreen(
        title = stringResource(R.string.feature_profile_driver_step_license),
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
            if (uiState.changeRequiresReview) {
                InfoBanner(message = stringResource(R.string.feature_profile_license_change_review))
            }
            uiState.error?.let { ErrorBanner(message = it.userMessage()) }
            val editable = !uiState.isSaving
            TfaTextField(
                value = uiState.number,
                onValueChange = onNumberChange,
                label = stringResource(R.string.feature_profile_license_number),
                error = uiState.numberError?.let { error ->
                    if (error ==
                        FieldError.INVALID
                    ) {
                        stringResource(R.string.feature_profile_license_number_invalid)
                    } else {
                        error.userMessage()
                    }
                },
                enabled = editable,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    keyboardType = KeyboardType.Ascii,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
            )
            TfaTextField(
                value = uiState.country,
                onValueChange = onCountryChange,
                label = stringResource(R.string.feature_profile_license_country),
                error = uiState.countryError?.let { error ->
                    if (error ==
                        FieldError.INVALID
                    ) {
                        stringResource(R.string.feature_profile_license_country_hint)
                    } else {
                        error.userMessage()
                    }
                },
                supportingText = stringResource(R.string.feature_profile_license_country_hint),
                enabled = editable,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    keyboardType = KeyboardType.Ascii,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
            )
            DateField(
                value = uiState.expiresOn,
                onValueChange = onExpiresOnChange,
                label = stringResource(R.string.feature_profile_license_expires_on),
                error = uiState.expiresOnError?.let { error ->
                    when (error) {
                        FieldError.NOT_IN_FUTURE -> stringResource(R.string.feature_profile_license_expired)
                        FieldError.OUT_OF_RANGE -> stringResource(R.string.feature_profile_date_too_far)
                        else -> error.userMessage()
                    }
                },
                enabled = editable,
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
private fun LicenseScreenPreview() {
    TfaTheme {
        LicenseScreen(
            uiState = LicenseUiState(
                isLoading = false,
                number = "AB123456",
                country = "GB",
                expiresOn = LocalDate.of(2031, 5, 1),
            ),
            onNumberChange = {},
            onCountryChange = {},
            onExpiresOnChange = {},
            onSave = {},
            onRetry = {},
            onBack = {},
        )
    }
}
