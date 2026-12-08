package com.taxifriendlyaid.feature.auth.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.taxifriendlyaid.feature.auth.signin.SignInRoute
import com.taxifriendlyaid.feature.auth.verify.VerifyEmailRoute
import com.taxifriendlyaid.feature.auth.welcome.WelcomeScreen
import kotlinx.serialization.Serializable

@Serializable
internal data object WelcomeDestination

/** [email] pre-fills the form. [emailVerified] says the address was just confirmed. */
@Serializable
internal data class SignInDestination(val email: String = "", val emailVerified: Boolean = false)

/** [codeJustSent] is true when Supabase sent the code a moment ago, so resending waits a minute. */
@Serializable
internal data class VerifyEmailDestination(val email: String, val codeJustSent: Boolean = false)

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
                onVerifyEmail = { email -> navController.navigate(VerifyEmailDestination(email = email)) },
                onCreateAccount = null,
            )
        }
        composable<VerifyEmailDestination> {
            VerifyEmailRoute(
                onBack = { navController.popBackStack() },
                onSignInRequired = { email ->
                    navController.navigate(SignInDestination(email = email, emailVerified = true)) {
                        popUpTo<WelcomeDestination>()
                    }
                },
            )
        }
    }
}
