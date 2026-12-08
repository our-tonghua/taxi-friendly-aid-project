package com.taxifriendlyaid.feature.auth.verify

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.feature.auth.R
import com.taxifriendlyaid.feature.auth.code.CodeEntryScreen

@Composable
internal fun VerifyEmailRoute(
    onBack: () -> Unit,
    onSignInRequired: (email: String) -> Unit,
    viewModel: VerifyEmailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.signInRequired) {
        if (uiState.signInRequired) {
            viewModel.onSignInHandled()
            onSignInRequired(uiState.email)
        }
    }
    CodeEntryScreen(
        title = stringResource(R.string.feature_auth_verify_email_title),
        message = stringResource(R.string.feature_auth_verify_email_message, uiState.email),
        uiState = uiState,
        onCodeChange = viewModel::onCodeChange,
        onSubmit = viewModel::onSubmit,
        onResend = viewModel::onResend,
        onBack = onBack,
    )
}
