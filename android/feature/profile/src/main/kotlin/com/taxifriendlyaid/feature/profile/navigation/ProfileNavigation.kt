package com.taxifriendlyaid.feature.profile.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.taxifriendlyaid.feature.profile.ProfileRoute
import com.taxifriendlyaid.feature.profile.edit.EditProfileRoute
import kotlinx.serialization.Serializable

@Serializable
data object ProfileDestination

@Serializable
internal data object EditProfileDestination

fun NavController.navigateToProfile() = navigate(ProfileDestination) { launchSingleTop = true }

/** The profile screens, added to the app's signed-in graph. */
fun NavGraphBuilder.profileScreens(navController: NavController) {
    composable<ProfileDestination> {
        ProfileRoute(
            onBack = { navController.popBackStack() },
            onEditDetails = { navController.navigate(EditProfileDestination) { launchSingleTop = true } },
        )
    }
    composable<EditProfileDestination> {
        EditProfileRoute(onDone = { navController.popBackStack() })
    }
}
