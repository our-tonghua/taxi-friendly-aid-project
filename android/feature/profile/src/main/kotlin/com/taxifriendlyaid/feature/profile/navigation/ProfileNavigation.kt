package com.taxifriendlyaid.feature.profile.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.taxifriendlyaid.feature.profile.ProfileRoute
import com.taxifriendlyaid.feature.profile.driver.DriverOnboardingActions
import com.taxifriendlyaid.feature.profile.driver.DriverOnboardingRoute
import com.taxifriendlyaid.feature.profile.driver.LicenseRoute
import com.taxifriendlyaid.feature.profile.driver.VehicleRoute
import com.taxifriendlyaid.feature.profile.edit.EditProfileRoute
import kotlinx.serialization.Serializable

@Serializable
data object ProfileDestination

@Serializable
internal data object EditProfileDestination

@Serializable
internal data object DriverOnboardingDestination

@Serializable
internal data object LicenseDestination

@Serializable
internal data object VehicleDestination

fun NavController.navigateToProfile() = navigate(ProfileDestination) { launchSingleTop = true }

/** The profile screens, added to the app's signed-in graph. */
fun NavGraphBuilder.profileScreens(navController: NavController) {
    composable<ProfileDestination> {
        ProfileRoute(
            onBack = { navController.popBackStack() },
            onEditDetails = { navController.navigate(EditProfileDestination) { launchSingleTop = true } },
            onOpenDriverOnboarding = { navController.navigate(DriverOnboardingDestination) { launchSingleTop = true } },
        )
    }
    composable<DriverOnboardingDestination> {
        DriverOnboardingRoute(
            onBack = { navController.popBackStack() },
            actions = DriverOnboardingActions(
                onEditDetails = { navController.navigate(EditProfileDestination) { launchSingleTop = true } },
                onEditLicense = { navController.navigate(LicenseDestination) { launchSingleTop = true } },
                onEditVehicle = { navController.navigate(VehicleDestination) { launchSingleTop = true } },
            ),
        )
    }
    composable<LicenseDestination> {
        LicenseRoute(onDone = { navController.popBackStack() })
    }
    composable<VehicleDestination> {
        VehicleRoute(onDone = { navController.popBackStack() })
    }
    composable<EditProfileDestination> {
        EditProfileRoute(onDone = { navController.popBackStack() })
    }
}
