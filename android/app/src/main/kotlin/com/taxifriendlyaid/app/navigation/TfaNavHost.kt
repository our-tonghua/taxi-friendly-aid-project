package com.taxifriendlyaid.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.taxifriendlyaid.app.ui.start.StartRoute
import kotlinx.serialization.Serializable

/** Type-safe destinations of the root graph. Feature graphs are added here as they are built. */
@Serializable
data object StartDestination

@Composable
fun TfaNavHost(modifier: Modifier = Modifier, navController: NavHostController = rememberNavController()) {
    NavHost(
        navController = navController,
        startDestination = StartDestination,
        modifier = modifier,
    ) {
        composable<StartDestination> {
            StartRoute()
        }
    }
}
