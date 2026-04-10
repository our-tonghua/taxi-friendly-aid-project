package com.taxifriendlyaid.feature.auth.welcome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.taxifriendlyaid.core.designsystem.component.TfaButton
import com.taxifriendlyaid.core.designsystem.component.TfaOutlinedButton
import com.taxifriendlyaid.core.designsystem.theme.TfaSpacing
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.ui.MaxContentWidth
import com.taxifriendlyaid.feature.auth.R

/** The first screen a signed-out person sees. */
@Composable
fun WelcomeScreen(
    onSignIn: () -> Unit,
    onCreateAccount: (() -> Unit)?,
    modifier: Modifier = Modifier,
    alternativeSignIn: @Composable () -> Unit = {},
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(TfaSpacing.lg),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier.widthIn(max = MaxContentWidth).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(TfaSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.feature_auth_app_name),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.feature_auth_welcome_tagline),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(TfaSpacing.xl))
            if (onCreateAccount != null) {
                TfaButton(text = stringResource(R.string.feature_auth_create_account), onClick = onCreateAccount)
                TfaOutlinedButton(text = stringResource(R.string.feature_auth_sign_in), onClick = onSignIn)
            } else {
                TfaButton(text = stringResource(R.string.feature_auth_sign_in), onClick = onSignIn)
            }
            alternativeSignIn()
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WelcomeScreenPreview() {
    TfaTheme {
        WelcomeScreen(onSignIn = {}, onCreateAccount = {})
    }
}
