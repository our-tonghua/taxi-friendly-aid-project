package com.taxifriendlyaid.feature.profile.driver

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.designsystem.component.TfaButton
import com.taxifriendlyaid.core.designsystem.component.TfaOutlinedButton
import com.taxifriendlyaid.core.designsystem.theme.TfaSpacing
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.model.driver.DriverDocumentType
import com.taxifriendlyaid.core.model.driver.DriverLicense
import com.taxifriendlyaid.core.model.driver.DriverOnboarding
import com.taxifriendlyaid.core.model.driver.DriverVerificationStatus
import com.taxifriendlyaid.core.model.driver.OnboardingRequirement
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.InfoBanner
import com.taxifriendlyaid.core.ui.LoadingScreen
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.profile.R

/** Where each step leads. A step without a destination is shown but cannot be opened. */
internal class DriverOnboardingActions(
    val onEditDetails: () -> Unit,
    val onEditLicense: (() -> Unit)? = null,
    val onEditVehicle: (() -> Unit)? = null,
    val onUploadDocument: ((DriverDocumentType) -> Unit)? = null,
)

@Composable
internal fun DriverOnboardingRoute(
    onBack: () -> Unit,
    actions: DriverOnboardingActions,
    viewModel: DriverOnboardingViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    DriverOnboardingScreen(
        uiState = uiState,
        onBack = onBack,
        onRetry = viewModel::refresh,
        actions = actions,
        onSubmit = viewModel::onSubmit,
    )
}

@Composable
internal fun DriverOnboardingScreen(
    uiState: DriverOnboardingUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    actions: DriverOnboardingActions,
    modifier: Modifier = Modifier,
    onSubmit: () -> Unit = {},
) {
    TfaScreen(
        title = stringResource(R.string.feature_profile_driver_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        val onboarding = uiState.onboarding
        if (onboarding == null && uiState.isLoading) {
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
            if (onboarding == null) return@FormColumn

            StatusBanner(onboarding)
            // While staff review a submission, or while suspended, nothing can be changed.
            val editable = onboarding.status != DriverVerificationStatus.PENDING_REVIEW &&
                onboarding.status != DriverVerificationStatus.SUSPENDED
            Column {
                uiState.checklist.forEach { item ->
                    ChecklistRow(item = item, onClick = if (editable) item.action(actions) else null)
                    HorizontalDivider()
                }
            }
            onboarding.unknownRequirements.forEach { key ->
                InfoBanner(message = stringResource(R.string.feature_profile_driver_unknown_requirement, key))
            }
            if (uiState.showsSubmit) {
                uiState.submitError?.let { error ->
                    ErrorBanner(
                        message = when ((error as? AppError.Business)?.code) {
                            "requirements_missing" -> stringResource(R.string.feature_profile_driver_submit_incomplete)

                            "invalid_verification_status" -> stringResource(
                                R.string.feature_profile_driver_submit_already,
                            )

                            else -> error.userMessage()
                        },
                    )
                }
                TfaButton(
                    text = stringResource(R.string.feature_profile_driver_submit),
                    onClick = onSubmit,
                    enabled = uiState.canSubmit,
                    loading = uiState.isSubmitting,
                )
                if (!onboarding.canSubmit) {
                    Text(
                        text = stringResource(R.string.feature_profile_driver_submit_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(onboarding: DriverOnboarding) {
    when (onboarding.status) {
        DriverVerificationStatus.DRAFT -> InfoBanner(
            message = stringResource(R.string.feature_profile_driver_status_draft),
        )

        DriverVerificationStatus.PENDING_REVIEW -> InfoBanner(
            message = stringResource(R.string.feature_profile_driver_status_pending),
        )

        DriverVerificationStatus.APPROVED -> InfoBanner(
            message = stringResource(R.string.feature_profile_driver_status_approved),
        )

        DriverVerificationStatus.REJECTED -> ErrorBanner(
            message =
                onboarding.reviewNote?.let { stringResource(R.string.feature_profile_driver_status_rejected_note, it) }
                    ?: stringResource(R.string.feature_profile_driver_status_rejected),
        )

        DriverVerificationStatus.SUSPENDED -> ErrorBanner(
            message = stringResource(R.string.feature_profile_driver_status_suspended),
        )
    }
}

private fun ChecklistItem.action(actions: DriverOnboardingActions): (() -> Unit)? = when (val step = step) {
    ChecklistStep.NameAndPhone -> actions.onEditDetails
    ChecklistStep.License -> actions.onEditLicense
    ChecklistStep.Vehicle -> actions.onEditVehicle
    is ChecklistStep.Document -> actions.onUploadDocument?.let { upload -> { upload(step.type) } }
}

@Composable
private fun ChecklistRow(item: ChecklistItem, onClick: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val (icon: ImageVector, tint: Color) = when (item.state) {
        StepState.DONE, StepState.APPROVED -> Icons.Filled.CheckCircle to colors.primary
        StepState.IN_REVIEW -> Icons.Filled.Info to colors.secondary
        StepState.REJECTED -> Icons.Filled.Warning to colors.error
        StepState.TO_DO -> Icons.Filled.Edit to colors.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TfaSpacing.minTouchTarget)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick, role = Role.Button) else Modifier)
            .padding(vertical = TfaSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TfaSpacing.md),
    ) {
        // The state is also written out below, so the icon is decorative.
        Icon(imageVector = icon, contentDescription = null, tint = tint)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(item.step.titleRes()), style = MaterialTheme.typography.titleMedium)
            Text(
                text = item.note?.let { stringResource(R.string.feature_profile_driver_state_rejected_note, it) }
                    ?: stringResource(item.state.labelRes()),
                style = MaterialTheme.typography.bodyMedium,
                color = if (item.state == StepState.REJECTED) colors.error else colors.onSurfaceVariant,
            )
        }
        if (onClick != null) {
            Icon(imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

internal fun ChecklistStep.titleRes(): Int = when (this) {
    ChecklistStep.NameAndPhone -> R.string.feature_profile_driver_step_name_phone
    ChecklistStep.License -> R.string.feature_profile_driver_step_license
    ChecklistStep.Vehicle -> R.string.feature_profile_driver_step_vehicle
    is ChecklistStep.Document -> type.labelRes()
}

internal fun DriverDocumentType.labelRes(): Int = when (this) {
    DriverDocumentType.DRIVING_LICENSE -> R.string.feature_profile_document_driving_license
    DriverDocumentType.VEHICLE_REGISTRATION -> R.string.feature_profile_document_vehicle_registration
    DriverDocumentType.INSURANCE -> R.string.feature_profile_document_insurance
    DriverDocumentType.IDENTITY -> R.string.feature_profile_document_identity
    DriverDocumentType.PROFILE_PHOTO -> R.string.feature_profile_document_profile_photo
}

private fun StepState.labelRes(): Int = when (this) {
    StepState.TO_DO -> R.string.feature_profile_driver_state_to_do
    StepState.DONE -> R.string.feature_profile_driver_state_done
    StepState.IN_REVIEW -> R.string.feature_profile_driver_state_in_review
    StepState.APPROVED -> R.string.feature_profile_driver_state_approved
    StepState.REJECTED -> R.string.feature_profile_driver_state_rejected
}

@Preview(showBackground = true, heightDp = 900)
@Composable
private fun DriverOnboardingScreenPreview() {
    TfaTheme {
        DriverOnboardingScreen(
            uiState = DriverOnboardingUiState(
                onboarding = DriverOnboarding(
                    status = DriverVerificationStatus.DRAFT,
                    missing = listOf(
                        OnboardingRequirement.ActiveVehicle,
                        OnboardingRequirement.Document(DriverDocumentType.INSURANCE),
                    ),
                    reviewNote = null,
                    license = DriverLicense(number = "AB123456", country = "GB", expiresOn = null),
                    vehicle = null,
                    documents = emptyList(),
                ),
            ),
            onBack = {},
            onRetry = {},
            actions = DriverOnboardingActions(onEditDetails = {}),
        )
    }
}
