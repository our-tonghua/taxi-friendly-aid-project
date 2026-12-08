package com.taxifriendlyaid.app.ui.start

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.app.R
import com.taxifriendlyaid.core.designsystem.component.TfaCard
import com.taxifriendlyaid.core.designsystem.component.TfaOptionRow
import com.taxifriendlyaid.core.designsystem.theme.TfaSpacing
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.model.ThemeMode

/** Stateful entry point: owns the ViewModel and hands plain state to [StartScreen]. */
@Composable
fun StartRoute(modifier: Modifier = Modifier, viewModel: StartViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    StartScreen(
        uiState = uiState,
        onThemeModeSelected = viewModel::onThemeModeSelected,
        onRetryBackendCheck = viewModel::onRetryBackendCheck,
        modifier = modifier,
    )
}

@Composable
fun StartScreen(
    uiState: StartUiState,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onRetryBackendCheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = TfaSpacing.lg, vertical = TfaSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Content keeps a readable width on tablets and unfolded devices.
        Column(
            modifier = Modifier.widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(TfaSpacing.lg),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(TfaSpacing.sm)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.start_tagline),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AppearanceCard(selected = uiState.themeMode, onSelected = onThemeModeSelected)

            BackendCard(status = uiState.backendStatus, onRetry = onRetryBackendCheck)

            Text(
                text = stringResource(R.string.start_development_notice),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AppearanceCard(selected: ThemeMode, onSelected: (ThemeMode) -> Unit) {
    TfaCard(title = stringResource(R.string.start_appearance_title), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.selectableGroup()) {
            ThemeMode.entries.forEach { mode ->
                TfaOptionRow(
                    label = stringResource(mode.labelRes()),
                    selected = mode == selected,
                    onSelect = { onSelected(mode) },
                )
            }
        }
    }
}

@Composable
private fun BackendCard(status: BackendStatus, onRetry: () -> Unit) {
    TfaCard(title = stringResource(R.string.start_backend_title), modifier = Modifier.fillMaxWidth()) {
        Row(
            // Announce status changes (checking → connected) without moving focus.
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TfaSpacing.md),
        ) {
            if (status == BackendStatus.CHECKING) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            Text(
                text = stringResource(status.messageRes()),
                style = MaterialTheme.typography.bodyLarge,
                color = when (status) {
                    BackendStatus.CHECKING, BackendStatus.CONNECTED -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.error
                },
            )
        }
        if (status.canRetry) {
            OutlinedButton(onClick = onRetry, modifier = Modifier.padding(top = TfaSpacing.md)) {
                Text(text = stringResource(R.string.action_retry))
            }
        }
    }
}

@StringRes
private fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.SYSTEM -> R.string.theme_mode_system
    ThemeMode.LIGHT -> R.string.theme_mode_light
    ThemeMode.DARK -> R.string.theme_mode_dark
}

@StringRes
private fun BackendStatus.messageRes(): Int = when (this) {
    BackendStatus.NOT_CONFIGURED -> R.string.backend_status_not_configured
    BackendStatus.INVALID_URL -> R.string.backend_status_invalid_url
    BackendStatus.SECRET_KEY_IN_CLIENT -> R.string.backend_status_secret_key
    BackendStatus.CHECKING -> R.string.backend_status_checking
    BackendStatus.CONNECTED -> R.string.backend_status_connected
    BackendStatus.UNREACHABLE -> R.string.backend_status_unreachable
    BackendStatus.KEY_REJECTED -> R.string.backend_status_key_rejected
    BackendStatus.FAILED -> R.string.backend_status_failed
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun StartScreenLightPreview() {
    TfaTheme(themeMode = ThemeMode.LIGHT) {
        StartScreen(
            uiState = StartUiState(themeMode = ThemeMode.LIGHT, backendStatus = BackendStatus.CONNECTED),
            onThemeModeSelected = {},
            onRetryBackendCheck = {},
        )
    }
}

@Preview(name = "Dark, unreachable", showBackground = true, backgroundColor = 0xFF0E1514)
@Composable
private fun StartScreenDarkPreview() {
    TfaTheme(themeMode = ThemeMode.DARK) {
        StartScreen(
            uiState = StartUiState(themeMode = ThemeMode.DARK, backendStatus = BackendStatus.UNREACHABLE),
            onThemeModeSelected = {},
            onRetryBackendCheck = {},
        )
    }
}
