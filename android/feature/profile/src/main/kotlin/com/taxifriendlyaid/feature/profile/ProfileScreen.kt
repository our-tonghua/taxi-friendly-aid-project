package com.taxifriendlyaid.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.core.designsystem.component.TfaOutlinedButton
import com.taxifriendlyaid.core.designsystem.theme.TfaSpacing
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.model.ThemeMode
import com.taxifriendlyaid.core.model.account.AccountStatus
import com.taxifriendlyaid.core.model.account.UserProfile
import com.taxifriendlyaid.core.model.account.UserRole
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.LoadingScreen
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage

@Composable
internal fun ProfileRoute(
    onBack: () -> Unit,
    onEditDetails: () -> Unit,
    onOpenDriverOnboarding: () -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.driverOnboardingRequested) {
        if (uiState.driverOnboardingRequested) {
            viewModel.onDriverOnboardingOpened()
            onOpenDriverOnboarding()
        }
    }
    ProfileScreen(
        uiState = uiState,
        onBack = onBack,
        onEditDetails = onEditDetails,
        onOpenDriverOnboarding = onOpenDriverOnboarding,
        onRetry = viewModel::refresh,
        onThemeModeChange = viewModel::onThemeModeChange,
        onSignOut = viewModel::onSignOut,
        onBecomeDriver = viewModel::onBecomeDriver,
    )
}

@Composable
internal fun ProfileScreen(
    uiState: ProfileUiState,
    onBack: () -> Unit,
    onEditDetails: () -> Unit,
    onOpenDriverOnboarding: () -> Unit,
    onRetry: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    onBecomeDriver: () -> Unit = {},
) {
    TfaScreen(title = stringResource(R.string.feature_profile_title), onBack = onBack, modifier = modifier) { padding ->
        val profile = uiState.profile
        if (profile == null && uiState.isLoading) {
            LoadingScreen()
            return@TfaScreen
        }
        FormColumn(contentPadding = padding) {
            uiState.error?.let { error ->
                ErrorBanner(message = error.userMessage())
                TfaOutlinedButton(
                    text = stringResource(R.string.feature_profile_retry),
                    onClick = onRetry,
                    loading = uiState.isLoading,
                )
            }
            if (profile != null) {
                AccountSection(profile)
                TfaOutlinedButton(text = stringResource(R.string.feature_profile_edit_title), onClick = onEditDetails)
                HorizontalDivider()
                SectionTitle(stringResource(R.string.feature_profile_driving))
                if (profile.isDriver) {
                    TfaOutlinedButton(
                        text = stringResource(R.string.feature_profile_driver_title),
                        onClick = onOpenDriverOnboarding,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.feature_profile_become_driver_description),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    uiState.becomeDriverError?.let { ErrorBanner(message = it.userMessage()) }
                    TfaOutlinedButton(
                        text = stringResource(R.string.feature_profile_become_driver),
                        onClick = onBecomeDriver,
                        loading = uiState.isBecomingDriver,
                    )
                }
            }

            HorizontalDivider()
            SectionTitle(stringResource(R.string.feature_profile_appearance))
            ThemeChoice(selected = uiState.themeMode, onSelect = onThemeModeChange)

            HorizontalDivider()
            TfaOutlinedButton(
                text = stringResource(R.string.feature_profile_sign_out),
                onClick = onSignOut,
                loading = uiState.isSigningOut,
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

@Composable
private fun AccountSection(profile: UserProfile) {
    Column(verticalArrangement = Arrangement.spacedBy(TfaSpacing.xs)) {
        Text(
            text = profile.fullName.ifBlank { profile.displayName },
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        profile.email?.let { Text(text = it, style = MaterialTheme.typography.bodyLarge) }
        Text(
            text = profile.phone ?: stringResource(R.string.feature_profile_no_phone),
            style = MaterialTheme.typography.bodyLarge,
            color = if (profile.phone ==
                null
            ) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
        Text(
            text = profile.roles.sortedBy { it.ordinal }.map { stringResource(it.labelRes()) }.joinToString(" · "),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ThemeChoice(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    Column(modifier = Modifier.selectableGroup()) {
        ThemeMode.entries.forEach { mode ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TfaSpacing.minTouchTarget)
                    .selectable(selected = mode == selected, onClick = { onSelect(mode) }, role = Role.RadioButton),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TfaSpacing.md),
            ) {
                RadioButton(selected = mode == selected, onClick = null)
                Text(text = stringResource(mode.labelRes()), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

private fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.SYSTEM -> R.string.feature_profile_theme_system
    ThemeMode.LIGHT -> R.string.feature_profile_theme_light
    ThemeMode.DARK -> R.string.feature_profile_theme_dark
}

private fun UserRole.labelRes(): Int = when (this) {
    UserRole.PASSENGER -> R.string.feature_profile_role_passenger
    UserRole.DRIVER -> R.string.feature_profile_role_driver
    UserRole.SUPPORT -> R.string.feature_profile_role_support
    UserRole.ADMIN -> R.string.feature_profile_role_admin
}

@Preview(showBackground = true)
@Composable
private fun ProfileScreenPreview() {
    TfaTheme {
        ProfileScreen(
            uiState = ProfileUiState(
                profile = UserProfile(
                    id = "1",
                    email = "pat@example.com",
                    fullName = "Pat Passenger",
                    phone = "+447700900123",
                    locale = "en",
                    status = AccountStatus.ACTIVE,
                    roles = setOf(UserRole.PASSENGER, UserRole.DRIVER),
                ),
            ),
            onBack = {},
            onEditDetails = {},
            onOpenDriverOnboarding = {},
            onRetry = {},
            onThemeModeChange = {},
            onSignOut = {},
        )
    }
}
