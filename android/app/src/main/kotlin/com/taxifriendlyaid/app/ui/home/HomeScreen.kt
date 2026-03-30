package com.taxifriendlyaid.app.ui.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.app.R
import com.taxifriendlyaid.core.designsystem.component.TfaOutlinedButton
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.model.account.AccountStatus
import com.taxifriendlyaid.core.model.account.UserProfile
import com.taxifriendlyaid.core.model.account.UserRole
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.InfoBanner
import com.taxifriendlyaid.core.ui.LoadingScreen
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage

@Composable
fun HomeRoute(onOpenProfile: () -> Unit, modifier: Modifier = Modifier, viewModel: HomeViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    HomeScreen(uiState = uiState, onRetry = viewModel::refresh, onOpenProfile = onOpenProfile, modifier = modifier)
}

@Composable
fun HomeScreen(uiState: HomeUiState, onRetry: () -> Unit, onOpenProfile: () -> Unit, modifier: Modifier = Modifier) {
    TfaScreen(
        title = stringResource(R.string.app_name),
        modifier = modifier,
        actions = {
            IconButton(onClick = onOpenProfile) {
                Icon(
                    imageVector = Icons.Filled.AccountCircle,
                    contentDescription = stringResource(R.string.home_profile),
                )
            }
        },
    ) { padding ->
        val profile = uiState.profile
        if (profile == null && uiState.isLoading) {
            LoadingScreen()
            return@TfaScreen
        }
        FormColumn(contentPadding = padding) {
            uiState.error?.let { error ->
                ErrorBanner(message = error.userMessage())
                TfaOutlinedButton(
                    text = stringResource(R.string.home_retry),
                    onClick = onRetry,
                    loading = uiState.isLoading,
                )
            }
            if (profile != null) {
                Text(
                    text = stringResource(R.string.home_greeting, profile.displayName),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading() },
                )
                InfoBanner(
                    message = stringResource(
                        if (profile.isDriver) R.string.home_driver_message else R.string.home_passenger_message,
                    ),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
    TfaTheme {
        HomeScreen(
            uiState = HomeUiState(
                profile = UserProfile(
                    id = "1",
                    email = "pat@example.com",
                    fullName = "Pat Driver",
                    phone = null,
                    locale = "en",
                    status = AccountStatus.ACTIVE,
                    roles = setOf(UserRole.DRIVER),
                ),
            ),
            onRetry = {},
            onOpenProfile = {},
        )
    }
}
