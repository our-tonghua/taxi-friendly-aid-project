package com.taxifriendlyaid.feature.auth.recovery

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.core.designsystem.component.TfaButton
import com.taxifriendlyaid.core.designsystem.component.TfaTextField
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.auth.R
import com.taxifriendlyaid.feature.auth.signin.emailErrorMessage

@Composable
internal fun ForgotPasswordRoute(
    onBack: () -> Unit,
    onCodeSent: (email: String) -> Unit,
    viewModel: ForgotPasswordViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.codeSentTo) {
        uiState.codeSentTo?.let { email ->
            viewModel.onCodeStepHandled()
            onCodeSent(email)
        }
    }
    ForgotPasswordScreen(
        uiState = uiState,
        onEmailChange = viewModel::onEmailChange,
        onSubmit = viewModel::onSubmit,
        onBack = onBack,
    )
}

@Composable
internal fun ForgotPasswordScreen(
    uiState: ForgotPasswordUiState,
    onEmailChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TfaScreen(
        title = stringResource(R.string.feature_auth_forgot_password_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        FormColumn(contentPadding = padding) {
            Text(
                text = stringResource(R.string.feature_auth_forgot_password_message),
                style = MaterialTheme.typography.bodyLarge,
            )
            uiState.error?.let { ErrorBanner(message = it.userMessage()) }
            TfaTextField(
                value = uiState.email,
                onValueChange = onEmailChange,
                label = stringResource(R.string.feature_auth_email),
                modifier = Modifier.semantics { contentType = ContentType.Username + ContentType.EmailAddress },
                error = uiState.emailError?.let { emailErrorMessage(it) },
                enabled = !uiState.isSubmitting,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSubmit() }),
            )
            TfaButton(
                text = stringResource(R.string.feature_auth_send_code),
                onClick = onSubmit,
                loading = uiState.isSubmitting,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ForgotPasswordScreenPreview() {
    TfaTheme {
        ForgotPasswordScreen(
            uiState = ForgotPasswordUiState(email = "pat@example.com"),
            onEmailChange = {},
            onSubmit = {},
            onBack = {},
        )
    }
}
