package com.taxifriendlyaid.feature.auth.recovery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.feature.auth.R
import com.taxifriendlyaid.feature.auth.code.CodeEntryScreen

@Composable
internal fun ResetCodeRoute(onBack: () -> Unit, viewModel: ResetCodeViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    CodeEntryScreen(
        title = stringResource(R.string.feature_auth_forgot_password_title),
        message = stringResource(R.string.feature_auth_reset_code_message, uiState.email),
        uiState = uiState,
        onCodeChange = viewModel::onCodeChange,
        onSubmit = viewModel::onSubmit,
        onResend = viewModel::onResend,
        onBack = onBack,
    )
}
