package com.taxifriendlyaid.feature.auth.register

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.core.designsystem.component.TfaButton
import com.taxifriendlyaid.core.designsystem.component.TfaPasswordField
import com.taxifriendlyaid.core.designsystem.component.TfaTextField
import com.taxifriendlyaid.core.designsystem.theme.TfaSpacing
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.domain.validation.AccountRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.account.AccountType
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.auth.R
import com.taxifriendlyaid.feature.auth.signin.emailErrorMessage

@Composable
internal fun RegisterRoute(
    onBack: () -> Unit,
    onVerificationRequired: (email: String) -> Unit,
    onSignIn: (email: String) -> Unit,
    viewModel: RegisterViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.verificationEmail) {
        uiState.verificationEmail?.let { email ->
            viewModel.onVerificationHandled()
            onVerificationRequired(email)
        }
    }
    RegisterScreen(
        uiState = uiState,
        onAccountTypeChange = viewModel::onAccountTypeChange,
        onFullNameChange = viewModel::onFullNameChange,
        onEmailChange = viewModel::onEmailChange,
        onPasswordChange = viewModel::onPasswordChange,
        onPasswordConfirmationChange = viewModel::onPasswordConfirmationChange,
        onSubmit = viewModel::onSubmit,
        onBack = onBack,
        onSignIn = { onSignIn(uiState.email.trim()) },
    )
}

@Composable
internal fun RegisterScreen(
    uiState: RegisterUiState,
    onAccountTypeChange: (AccountType) -> Unit,
    onFullNameChange: (String) -> Unit,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onPasswordConfirmationChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val editable = !uiState.isSubmitting
    TfaScreen(
        title = stringResource(R.string.feature_auth_create_account),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        FormColumn(contentPadding = padding) {
            uiState.error?.let { ErrorBanner(message = it.userMessage()) }

            AccountTypeChoice(selected = uiState.accountType, onSelect = onAccountTypeChange, enabled = editable)

            TfaTextField(
                value = uiState.fullName,
                onValueChange = onFullNameChange,
                label = stringResource(R.string.feature_auth_full_name),
                modifier = Modifier.semantics { contentType = ContentType.PersonFullName },
                error = uiState.fullNameError?.userMessage(),
                enabled = editable,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                ),
            )
            TfaTextField(
                value = uiState.email,
                onValueChange = onEmailChange,
                label = stringResource(R.string.feature_auth_email),
                modifier = Modifier.semantics { contentType = ContentType.NewUsername + ContentType.EmailAddress },
                error = uiState.emailError?.let { emailErrorMessage(it) },
                enabled = editable,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            )
            TfaPasswordField(
                value = uiState.password,
                onValueChange = onPasswordChange,
                label = stringResource(R.string.feature_auth_password),
                modifier = Modifier.semantics { contentType = ContentType.NewPassword },
                error = uiState.passwordError?.let { passwordErrorMessage(it) },
                supportingText = stringResource(R.string.feature_auth_password_rule, AccountRules.PASSWORD_MIN_LENGTH),
                enabled = editable,
                imeAction = ImeAction.Next,
            )
            TfaPasswordField(
                value = uiState.passwordConfirmation,
                onValueChange = onPasswordConfirmationChange,
                label = stringResource(R.string.feature_auth_password_confirmation),
                modifier = Modifier.semantics { contentType = ContentType.NewPassword },
                error = uiState.passwordConfirmationError?.let { confirmationErrorMessage(it) },
                enabled = editable,
                imeAction = ImeAction.Done,
                onImeAction = onSubmit,
            )
            TfaButton(
                text = stringResource(R.string.feature_auth_create_account),
                onClick = onSubmit,
                loading = uiState.isSubmitting,
            )
            TextButton(onClick = onSignIn, enabled = editable, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.feature_auth_have_account))
            }
        }
    }
}

/** Passenger or driver, as a group of radio cards that each explain what the choice means. */
@Composable
private fun AccountTypeChoice(selected: AccountType, onSelect: (AccountType) -> Unit, enabled: Boolean) {
    Column(
        modifier = Modifier.selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(TfaSpacing.sm),
    ) {
        Text(
            text = stringResource(R.string.feature_auth_account_type_label),
            style = MaterialTheme.typography.titleSmall,
        )
        AccountType.entries.forEach { type ->
            val (title, description) = when (type) {
                AccountType.PASSENGER ->
                    R.string.feature_auth_account_type_passenger to
                        R.string.feature_auth_account_type_passenger_description

                AccountType.DRIVER ->
                    R.string.feature_auth_account_type_driver to R.string.feature_auth_account_type_driver_description
            }
            ChoiceCard(
                title = stringResource(title),
                description = stringResource(description),
                selected = type == selected,
                onClick = { onSelect(type) },
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun ChoiceCard(title: String, description: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean) {
    val shape = MaterialTheme.shapes.medium
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = shape,
        color = if (selected) colors.secondaryContainer else colors.surface,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) colors.primary else colors.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .selectable(selected = selected, onClick = onClick, enabled = enabled, role = Role.RadioButton),
    ) {
        Row(
            modifier = Modifier.padding(TfaSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TfaSpacing.md),
        ) {
            // The whole card is the radio button; this one only shows the state.
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Text(text = description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun passwordErrorMessage(error: FieldError): String = when (error) {
    FieldError.TOO_SHORT -> stringResource(R.string.feature_auth_password_rule, AccountRules.PASSWORD_MIN_LENGTH)
    FieldError.TOO_LONG -> stringResource(R.string.feature_auth_password_too_long)
    else -> error.userMessage()
}

@Composable
private fun confirmationErrorMessage(error: FieldError): String = when (error) {
    FieldError.MISMATCH -> stringResource(R.string.feature_auth_password_mismatch)
    else -> error.userMessage()
}

@Preview(showBackground = true, heightDp = 1000)
@Composable
private fun RegisterScreenPreview() {
    TfaTheme {
        RegisterScreen(
            uiState = RegisterUiState(accountType = AccountType.DRIVER, fullName = "Pat Driver", email = "pat@example"),
            onAccountTypeChange = {},
            onFullNameChange = {},
            onEmailChange = {},
            onPasswordChange = {},
            onPasswordConfirmationChange = {},
            onSubmit = {},
            onBack = {},
            onSignIn = {},
        )
    }
}
