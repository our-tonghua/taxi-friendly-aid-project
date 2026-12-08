package com.taxifriendlyaid.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.taxifriendlyaid.app.ui.home.HomeRoute
import com.taxifriendlyaid.feature.profile.navigation.navigateToProfile
import com.taxifriendlyaid.feature.profile.navigation.profileScreens
import kotlinx.serialization.Serializable

/** Type-safe destinations of the signed-in graph. Feature graphs are added here as they are built. */
@Serializable
data object HomeDestination

/** Everything a signed-in person can reach. The signed-out screens live in the auth feature's own host. */
@Composable
fun TfaNavHost(modifier: Modifier = Modifier, navController: NavHostController = rememberNavController()) {
    NavHost(
        navController = navController,
        startDestination = HomeDestination,
        modifier = modifier,
    ) {
        composable<HomeDestination> {
            HomeRoute(onOpenProfile = navController::navigateToProfile)
        }
        profileScreens(navController)
    }
}
