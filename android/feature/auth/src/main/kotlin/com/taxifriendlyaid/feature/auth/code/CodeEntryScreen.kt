package com.taxifriendlyaid.feature.auth.code

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.taxifriendlyaid.core.designsystem.component.TfaButton
import com.taxifriendlyaid.core.designsystem.component.TfaTextField
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.InfoBanner
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.auth.R

/** Entering an emailed code, with the option to ask for a new one. */
@Composable
internal fun CodeEntryScreen(
    title: String,
    message: String,
    uiState: CodeEntryUiState,
    onCodeChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onResend: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TfaScreen(title = title, onBack = onBack, modifier = modifier) { padding ->
        FormColumn(contentPadding = padding) {
            Text(text = message, style = MaterialTheme.typography.bodyLarge)
            uiState.error?.let { ErrorBanner(message = it.userMessage()) }
            if (uiState.codeResent && uiState.error == null) {
                InfoBanner(message = stringResource(R.string.feature_auth_code_resent))
            }

            TfaTextField(
                value = uiState.code,
                onValueChange = onCodeChange,
                label = stringResource(R.string.feature_auth_code),
                error = uiState.codeError?.let { codeErrorMessage(it) },
                supportingText = stringResource(R.string.feature_auth_code_supporting),
                enabled = !uiState.isSubmitting,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
            )
            TfaButton(
                text = stringResource(R.string.feature_auth_verify),
                onClick = onSubmit,
                loading = uiState.isSubmitting,
            )
            TextButton(
                onClick = onResend,
                enabled = uiState.resendCooldownSeconds == 0 && !uiState.isResending && !uiState.isSubmitting,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val seconds = uiState.resendCooldownSeconds
                Text(
                    if (seconds > 0) {
                        stringResource(R.string.feature_auth_resend_code_in, formatCountdown(seconds))
                    } else {
                        stringResource(R.string.feature_auth_resend_code)
                    },
                )
            }
        }
    }
}

/** 75 seconds reads as "1:15". */
internal fun formatCountdown(seconds: Int): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

@Composable
private fun codeErrorMessage(error: FieldError): String = when (error) {
    FieldError.INVALID -> stringResource(R.string.feature_auth_code_invalid)
    else -> error.userMessage()
}

@Preview(showBackground = true)
@Composable
private fun CodeEntryScreenPreview() {
    TfaTheme {
        CodeEntryScreen(
            title = "Confirm your email",
            message = "Enter the code we emailed to pat@example.com.",
            uiState = CodeEntryUiState(email = "pat@example.com", code = "1234", resendCooldownSeconds = 42),
            onCodeChange = {},
            onSubmit = {},
            onResend = {},
            onBack = {},
        )
    }
}
