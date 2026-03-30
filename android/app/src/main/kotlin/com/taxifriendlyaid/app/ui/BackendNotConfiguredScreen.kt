package com.taxifriendlyaid.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.taxifriendlyaid.app.R
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.network.BackendConfigProblem
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.TfaScreen

/**
 * Shown instead of the app when the build has no usable Supabase settings.
 * Only a developer can fix this, so the message names the setting to change.
 */
@Composable
fun BackendNotConfiguredScreen(problem: BackendConfigProblem, modifier: Modifier = Modifier) {
    TfaScreen(title = stringResource(R.string.app_name), modifier = modifier) { padding ->
        FormColumn(contentPadding = padding) {
            Text(
                text = stringResource(R.string.backend_not_configured_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            ErrorBanner(message = stringResource(problem.messageRes()))
        }
    }
}

private fun BackendConfigProblem.messageRes(): Int = when (this) {
    BackendConfigProblem.MISSING_URL, BackendConfigProblem.MISSING_KEY -> R.string.backend_status_not_configured
    BackendConfigProblem.INVALID_URL, BackendConfigProblem.INSECURE_URL -> R.string.backend_status_invalid_url
    BackendConfigProblem.SECRET_KEY_IN_CLIENT -> R.string.backend_status_secret_key
}

@Preview(showBackground = true)
@Composable
private fun BackendNotConfiguredScreenPreview() {
    TfaTheme {
        BackendNotConfiguredScreen(problem = BackendConfigProblem.MISSING_URL)
    }
}
