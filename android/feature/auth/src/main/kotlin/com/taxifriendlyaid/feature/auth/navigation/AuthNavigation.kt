package com.taxifriendlyaid.feature.auth.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.taxifriendlyaid.feature.auth.signin.SignInRoute
import com.taxifriendlyaid.feature.auth.welcome.WelcomeScreen
import kotlinx.serialization.Serializable

@Serializable
internal data object WelcomeDestination

/** [email] pre-fills the form, for example after verifying an address. */
@Serializable
internal data class SignInDestination(val email: String = "")

/**
 * Everything a signed-out person can do. The app shows this while there is no
 * session and replaces it as soon as one exists, so no screen here navigates
 * into the signed-in app itself.
 */
@Composable
fun AuthNavHost(modifier: Modifier = Modifier, navController: NavHostController = rememberNavController()) {
    NavHost(navController = navController, startDestination = WelcomeDestination, modifier = modifier) {
        composable<WelcomeDestination> {
            WelcomeScreen(
                onSignIn = { navController.navigate(SignInDestination()) },
                onCreateAccount = null,
            )
        }
        composable<SignInDestination> {
            SignInRoute(
                onBack = { navController.popBackStack() },
                onForgotPassword = null,
                onVerifyEmail = null,
                onCreateAccount = null,
            )
        }
    }
}
