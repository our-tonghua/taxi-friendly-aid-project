package com.taxifriendlyaid.feature.profile.driver

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.core.designsystem.component.TfaButton
import com.taxifriendlyaid.core.designsystem.component.TfaOutlinedButton
import com.taxifriendlyaid.core.designsystem.component.TfaTextField
import com.taxifriendlyaid.core.designsystem.theme.TfaSpacing
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.domain.validation.DriverRules
import com.taxifriendlyaid.core.domain.validation.FieldError
import com.taxifriendlyaid.core.model.driver.VehicleCategory
import com.taxifriendlyaid.core.ui.ErrorBanner
import com.taxifriendlyaid.core.ui.FormColumn
import com.taxifriendlyaid.core.ui.InfoBanner
import com.taxifriendlyaid.core.ui.LoadingScreen
import com.taxifriendlyaid.core.ui.TfaScreen
import com.taxifriendlyaid.core.ui.userMessage
import com.taxifriendlyaid.feature.profile.R

@Composable
internal fun VehicleRoute(onDone: () -> Unit, viewModel: VehicleViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.saved) {
        if (uiState.saved) onDone()
    }
    VehicleScreen(
        uiState = uiState,
        actions = VehicleFormActions(
            onRegistrationNumberChange = viewModel::onRegistrationNumberChange,
            onMakeChange = viewModel::onMakeChange,
            onModelChange = viewModel::onModelChange,
            onColorChange = viewModel::onColorChange,
            onModelYearChange = viewModel::onModelYearChange,
            onVinChange = viewModel::onVinChange,
            onCategoryChange = viewModel::onCategoryChange,
            onSeatsChange = viewModel::onSeatsChange,
            onSave = viewModel::onSave,
            onRetry = viewModel::load,
        ),
        onBack = onDone,
    )
}

internal class VehicleFormActions(
    val onRegistrationNumberChange: (String) -> Unit,
    val onMakeChange: (String) -> Unit,
    val onModelChange: (String) -> Unit,
    val onColorChange: (String) -> Unit,
    val onModelYearChange: (String) -> Unit,
    val onVinChange: (String) -> Unit,
    val onCategoryChange: (VehicleCategory) -> Unit,
    val onSeatsChange: (String) -> Unit,
    val onSave: () -> Unit,
    val onRetry: () -> Unit,
)

@Composable
internal fun VehicleScreen(
    uiState: VehicleUiState,
    actions: VehicleFormActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TfaScreen(
        title = stringResource(R.string.feature_profile_driver_step_vehicle),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        if (uiState.isLoading) {
            LoadingScreen()
            return@TfaScreen
        }
        FormColumn(contentPadding = padding) {
            uiState.loadError?.let { error ->
                ErrorBanner(message = error.userMessage())
                TfaOutlinedButton(text = stringResource(R.string.feature_profile_retry), onClick = actions.onRetry)
                return@FormColumn
            }
            if (uiState.changeRequiresReview) {
                InfoBanner(message = stringResource(R.string.feature_profile_vehicle_change_review))
            }
            uiState.error?.let { ErrorBanner(message = it.userMessage()) }
            val editable = !uiState.isSaving
            val upperCase = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                keyboardType = KeyboardType.Ascii,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Next,
            )
            val words = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next)
            val number = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next)

            TfaTextField(
                value = uiState.registrationNumber,
                onValueChange = actions.onRegistrationNumberChange,
                label = stringResource(R.string.feature_profile_vehicle_registration),
                error = uiState.registrationNumberError?.let {
                    invalidAs(it, R.string.feature_profile_vehicle_registration_invalid)
                },
                enabled = editable,
                keyboardOptions = upperCase,
            )
            TfaTextField(
                value = uiState.make,
                onValueChange = actions.onMakeChange,
                label = stringResource(R.string.feature_profile_vehicle_make),
                error = uiState.makeError?.userMessage(),
                enabled = editable,
                keyboardOptions = words,
            )
            TfaTextField(
                value = uiState.model,
                onValueChange = actions.onModelChange,
                label = stringResource(R.string.feature_profile_vehicle_model),
                error = uiState.modelError?.userMessage(),
                enabled = editable,
                keyboardOptions = words,
            )
            TfaTextField(
                value = uiState.color,
                onValueChange = actions.onColorChange,
                label = stringResource(R.string.feature_profile_vehicle_color),
                error = uiState.colorError?.userMessage(),
                enabled = editable,
                keyboardOptions = words,
            )
            TfaTextField(
                value = uiState.modelYear,
                onValueChange = actions.onModelYearChange,
                label = stringResource(R.string.feature_profile_vehicle_year),
                error = uiState.modelYearError?.let { error ->
                    if (error ==
                        FieldError.REQUIRED
                    ) {
                        error.userMessage()
                    } else {
                        stringResource(R.string.feature_profile_vehicle_year_invalid, DriverRules.MIN_MODEL_YEAR)
                    }
                },
                enabled = editable,
                keyboardOptions = number,
            )
            TfaTextField(
                value = uiState.vin,
                onValueChange = actions.onVinChange,
                label = stringResource(R.string.feature_profile_vehicle_vin),
                error = uiState.vinError?.let { invalidAs(it, R.string.feature_profile_vehicle_vin_invalid) },
                enabled = editable,
                keyboardOptions = upperCase,
            )
            TfaTextField(
                value = uiState.seats,
                onValueChange = actions.onSeatsChange,
                label = stringResource(R.string.feature_profile_vehicle_seats),
                error = uiState.seatsError?.let {
                    stringResource(
                        R.string.feature_profile_vehicle_seats_invalid,
                        DriverRules.SEATS_RANGE.first,
                        DriverRules.SEATS_RANGE.last,
                    )
                },
                supportingText = stringResource(R.string.feature_profile_vehicle_seats_hint),
                enabled = editable,
                keyboardOptions = number.copy(imeAction = ImeAction.Done),
            )
            Text(
                text = stringResource(R.string.feature_profile_vehicle_category),
                style = MaterialTheme.typography.titleSmall,
            )
            CategoryChoice(selected = uiState.category, onSelect = actions.onCategoryChange, enabled = editable)
            TfaButton(
                text = stringResource(R.string.feature_profile_save),
                onClick = actions.onSave,
                loading = uiState.isSaving,
            )
        }
    }
}

@Composable
private fun invalidAs(error: FieldError, invalidMessage: Int): String =
    if (error == FieldError.INVALID) stringResource(invalidMessage) else error.userMessage()

@Composable
private fun CategoryChoice(selected: VehicleCategory, onSelect: (VehicleCategory) -> Unit, enabled: Boolean) {
    Column(modifier = Modifier.selectableGroup()) {
        VehicleCategory.entries.forEach { category ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TfaSpacing.minTouchTarget)
                    .selectable(selected = category == selected, enabled = enabled, role = Role.RadioButton) {
                        onSelect(category)
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TfaSpacing.md),
            ) {
                RadioButton(selected = category == selected, onClick = null, enabled = enabled)
                Column {
                    Text(text = stringResource(category.labelRes()), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = stringResource(category.descriptionRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun VehicleCategory.labelRes(): Int = when (this) {
    VehicleCategory.STANDARD -> R.string.feature_profile_vehicle_category_standard
    VehicleCategory.COMFORT -> R.string.feature_profile_vehicle_category_comfort
    VehicleCategory.XL -> R.string.feature_profile_vehicle_category_xl
}

private fun VehicleCategory.descriptionRes(): Int = when (this) {
    VehicleCategory.STANDARD -> R.string.feature_profile_vehicle_category_standard_description
    VehicleCategory.COMFORT -> R.string.feature_profile_vehicle_category_comfort_description
    VehicleCategory.XL -> R.string.feature_profile_vehicle_category_xl_description
}

@Preview(showBackground = true, heightDp = 1200)
@Composable
private fun VehicleScreenPreview() {
    TfaTheme {
        VehicleScreen(
            uiState = VehicleUiState(
                isLoading = false,
                registrationNumber = "AB12CDE",
                make = "Toyota",
                model = "Prius",
                color = "Silver",
            ),
            actions = VehicleFormActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
            onBack = {},
        )
    }
}
