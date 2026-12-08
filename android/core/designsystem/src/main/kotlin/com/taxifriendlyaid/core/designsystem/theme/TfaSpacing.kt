package com.taxifriendlyaid.core.designsystem.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The spacing scale. Screens use these steps instead of ad-hoc dp values so
 * padding and gaps stay consistent across features.
 */
object TfaSpacing {
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 16.dp
    val lg: Dp = 24.dp
    val xl: Dp = 32.dp
    val xxl: Dp = 48.dp

    /** Minimum size of anything the user can tap, per accessibility guidance. */
    val minTouchTarget: Dp = 48.dp
}
