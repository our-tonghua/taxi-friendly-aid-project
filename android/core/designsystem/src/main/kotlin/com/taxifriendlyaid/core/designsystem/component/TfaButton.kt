package com.taxifriendlyaid.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.taxifriendlyaid.core.designsystem.theme.TfaSpacing

private val ButtonMinHeight = 52.dp

/**
 * The main action of a screen. While [loading], it shows progress next to its
 * label and ignores taps, so an action cannot be submitted twice.
 */
@Composable
fun TfaButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.fillMaxWidth().heightIn(min = ButtonMinHeight),
        shape = MaterialTheme.shapes.small,
    ) {
        ButtonContent(text = text, loading = loading)
    }
}

/** A secondary action, visually quieter than [TfaButton]. */
@Composable
fun TfaOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.fillMaxWidth().heightIn(min = ButtonMinHeight),
        shape = MaterialTheme.shapes.small,
    ) {
        ButtonContent(text = text, loading = loading)
    }
}

@Composable
private fun ButtonContent(text: String, loading: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TfaSpacing.sm),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = LocalContentColor.current,
            )
        }
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}
