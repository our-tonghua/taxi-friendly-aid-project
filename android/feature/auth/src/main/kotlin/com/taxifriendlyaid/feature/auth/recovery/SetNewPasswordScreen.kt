package com.taxifriendlyaid.feature.auth.recovery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.core.designsystem.component.TfaButton
import com.taxifriendlyaid.core.designsystem.component.TfaPasswordField
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.domain.validation.AccountRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.auth.R

/**
 * Shown by the app while the session is in password recovery, after a reset
 * code was accepted. Back cancels the reset and signs out.
 */
@Composable
fun SetNewPasswordRoute(
    email: String?,
    modifier: Modifier = Modifier,
    viewModel: SetNewPasswordViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    BackHandler(enabled = !uiState.isBusy, onBack = viewModel::onCancel)
    SetNewPasswordScreen(
        email = email,
        uiState = uiState,
        onPasswordChange = viewModel::onPasswordChange,
        onPasswordConfirmationChange = viewModel::onPasswordConfirmationChange,
        onSubmit = viewModel::onSubmit,
        onCancel = viewModel::onCancel,
        modifier = modifier,
    )
}

@Composable
internal fun SetNewPasswordScreen(
    email: String?,
    uiState: SetNewPasswordUiState,
    onPasswordChange: (String) -> Unit,
    onPasswordConfirmationChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val editable = !uiState.isBusy
    TfaScreen(title = stringResource(R.string.feature_auth_set_password_title), modifier = modifier) { padding ->
        FormColumn(contentPadding = padding) {
            if (email != null) {
                Text(
                    text = stringResource(R.string.feature_auth_set_password_message, email),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            uiState.error?.let { ErrorBanner(message = it.userMessage()) }
            TfaPasswordField(
                value = uiState.password,
                onValueChange = onPasswordChange,
                label = stringResource(R.string.feature_auth_new_password),
                modifier = Modifier.semantics { contentType = ContentType.NewPassword },
                error = uiState.passwordError?.let { error ->
                    when (error) {
                        FieldError.TOO_SHORT ->
                            stringResource(R.string.feature_auth_password_rule, AccountRules.PASSWORD_MIN_LENGTH)

                        FieldError.TOO_LONG -> stringResource(R.string.feature_auth_password_too_long)

                        else -> error.userMessage()
                    }
                },
                supportingText = stringResource(R.string.feature_auth_password_rule, AccountRules.PASSWORD_MIN_LENGTH),
                enabled = editable,
                imeAction = ImeAction.Next,
            )
            TfaPasswordField(
                value = uiState.passwordConfirmation,
                onValueChange = onPasswordConfirmationChange,
                label = stringResource(R.string.feature_auth_password_confirmation),
                modifier = Modifier.semantics { contentType = ContentType.NewPassword },
                error = uiState.passwordConfirmationError?.let { error ->
                    if (error == FieldError.MISMATCH) {
                        stringResource(R.string.feature_auth_password_mismatch)
                    } else {
                        error.userMessage()
                    }
                },
                enabled = editable,
                imeAction = ImeAction.Done,
                onImeAction = onSubmit,
            )
            TfaButton(
                text = stringResource(R.string.feature_auth_save_password),
                onClick = onSubmit,
                loading = uiState.isSubmitting,
                enabled = !uiState.isCancelling,
            )
            TextButton(onClick = onCancel, enabled = editable, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.feature_auth_cancel_reset))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SetNewPasswordScreenPreview() {
    TfaTheme {
        SetNewPasswordScreen(
            email = "pat@example.com",
            uiState = SetNewPasswordUiState(),
            onPasswordChange = {},
            onPasswordConfirmationChange = {},
            onSubmit = {},
            onCancel = {},
        )
    }
}
