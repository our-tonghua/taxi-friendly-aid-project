package com.taxifriendlyaid.feature.auth.signin

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.taxifriendlyaid.core.designsystem.component.TfaOutlinedButton
import com.taxifriendlyaid.core.designsystem.component.TfaPasswordField
import com.taxifriendlyaid.core.designsystem.component.TfaTextField
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.InfoBanner
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.auth.R

@Composable
fun SignInRoute(
    onBack: () -> Unit,
    onForgotPassword: ((email: String) -> Unit)?,
    onVerifyEmail: ((email: String) -> Unit)?,
    onCreateAccount: (() -> Unit)?,
    alternativeSignIn: @Composable () -> Unit = {},
    viewModel: SignInViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SignInScreen(
        uiState = uiState,
        onEmailChange = viewModel::onEmailChange,
        onPasswordChange = viewModel::onPasswordChange,
        onSubmit = viewModel::onSubmit,
        onBack = onBack,
        onForgotPassword = onForgotPassword?.let { forgot -> { forgot(uiState.email.trim()) } },
        onVerifyEmail = onVerifyEmail,
        onCreateAccount = onCreateAccount,
        alternativeSignIn = alternativeSignIn,
    )
}

@Composable
fun SignInScreen(
    uiState: SignInUiState,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onForgotPassword: (() -> Unit)?,
    onVerifyEmail: ((email: String) -> Unit)?,
    onCreateAccount: (() -> Unit)?,
    modifier: Modifier = Modifier,
    alternativeSignIn: @Composable () -> Unit = {},
) {
    TfaScreen(title = stringResource(R.string.feature_auth_sign_in), onBack = onBack, modifier = modifier) { padding ->
        FormColumn(contentPadding = padding) {
            uiState.error?.let { ErrorBanner(message = it.userMessage()) }
            if (uiState.emailVerified && uiState.error == null) {
                InfoBanner(message = stringResource(R.string.feature_auth_email_verified))
            }

            TfaTextField(
                value = uiState.email,
                onValueChange = onEmailChange,
                label = stringResource(R.string.feature_auth_email),
                modifier = Modifier.semantics { contentType = ContentType.Username + ContentType.EmailAddress },
                error = uiState.emailError?.let { emailErrorMessage(it) },
                enabled = !uiState.isSubmitting,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            )
            TfaPasswordField(
                value = uiState.password,
                onValueChange = onPasswordChange,
                label = stringResource(R.string.feature_auth_password),
                modifier = Modifier.semantics { contentType = ContentType.Password },
                error = uiState.passwordError?.userMessage(),
                enabled = !uiState.isSubmitting,
                imeAction = ImeAction.Done,
                onImeAction = onSubmit,
            )
            if (onForgotPassword != null) {
                TextButton(onClick = onForgotPassword, enabled = !uiState.isSubmitting) {
                    Text(stringResource(R.string.feature_auth_forgot_password))
                }
            }
            TfaButton(
                text = stringResource(R.string.feature_auth_sign_in),
                onClick = onSubmit,
                loading = uiState.isSubmitting,
            )
            alternativeSignIn()
            val unverifiedEmail = uiState.unverifiedEmail
            if (unverifiedEmail != null && onVerifyEmail != null) {
                TfaOutlinedButton(
                    text = stringResource(R.string.feature_auth_enter_verification_code),
                    onClick = { onVerifyEmail(unverifiedEmail) },
                )
            }
            if (onCreateAccount != null) {
                TextButton(onClick = onCreateAccount, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.feature_auth_no_account))
                }
            }
        }
    }
}

@Composable
internal fun emailErrorMessage(error: FieldError): String = when (error) {
    FieldError.INVALID -> stringResource(R.string.feature_auth_email_invalid)
    else -> error.userMessage()
}

@Preview(showBackground = true)
@Composable
private fun SignInScreenPreview() {
    TfaTheme {
        SignInScreen(
            uiState = SignInUiState(email = "pat@example.com", emailError = null),
            onEmailChange = {},
            onPasswordChange = {},
            onSubmit = {},
            onBack = {},
            onForgotPassword = {},
            onVerifyEmail = {},
            onCreateAccount = {},
        )
    }
}
