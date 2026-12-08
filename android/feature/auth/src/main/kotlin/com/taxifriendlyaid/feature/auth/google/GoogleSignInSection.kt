package com.taxifriendlyaid.feature.auth.google

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.core.designsystem.component.TfaOutlinedButton
import com.taxifriendlyaid.core.designsystem.theme.TfaSpacing
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.auth.R

/**
 * The "Continue with Google" button and its messages. Shows nothing when the
 * build has no Google web client ID. Text only: Google's branding guidelines
 * ask for their official "G" mark, which is not bundled yet.
 */
@Composable
internal fun GoogleSignInSection(modifier: Modifier = Modifier, viewModel: GoogleSignInViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    if (!uiState.isAvailable) return

    val context = LocalContext.current
    val source = remember(context) { CredentialManagerGoogleTokenSource(context, viewModel.config.webClientId) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(TfaSpacing.sm)) {
        uiState.error?.let { ErrorBanner(message = it.userMessage()) }
        uiState.problem?.let { problem ->
            ErrorBanner(
                message = stringResource(
                    when (problem) {
                        GoogleSignInProblem.NO_ACCOUNT -> R.string.feature_auth_google_no_account
                        GoogleSignInProblem.FAILED -> R.string.feature_auth_google_failed
                    },
                ),
            )
        }
        TfaOutlinedButton(
            text = stringResource(R.string.feature_auth_continue_with_google),
            onClick = { viewModel.signIn(source) },
            loading = uiState.isSigningIn,
        )
    }
}
