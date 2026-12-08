package com.taxifriendlyaid.app

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taxifriendlyaid.app.navigation.TfaNavHost
import com.taxifriendlyaid.app.ui.BackendNotConfiguredScreen
import com.taxifriendlyaid.core.designsystem.theme.TfaTheme
import com.taxifriendlyaid.core.designsystem.theme.isDarkTheme
import com.taxifriendlyaid.core.model.ThemeMode
import com.taxifriendlyaid.core.ui.LoadingScreen
import com.taxifriendlyaid.feature.auth.navigation.AuthNavHost
import com.taxifriendlyaid.feature.auth.recovery.SetNewPasswordRoute
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        holdFirstFrameUntilPreferencesLoad()

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val themeMode = (uiState as? MainUiState.Ready)?.themeMode ?: ThemeMode.SYSTEM
            val darkTheme = isDarkTheme(themeMode)

            // System bar icons must follow the theme the user chose in the app,
            // which can differ from the device setting.
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme },
                )
                onDispose {}
            }

            TfaTheme(themeMode = themeMode) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when (val content = (uiState as? MainUiState.Ready)?.content) {
                        null, AppContent.RestoringSession -> LoadingScreen()
                        is AppContent.BackendNotConfigured -> BackendNotConfiguredScreen(problem = content.problem)
                        AppContent.SignedOut -> AuthNavHost()
                        is AppContent.PasswordRecovery -> SetNewPasswordRoute(email = content.email)
                        is AppContent.SignedIn -> key(content.userId) { TfaNavHost() }
                    }
                }
            }
        }
    }

    /**
     * Keeps the launch window on screen until the saved theme is known, so a
     * user who chose the dark theme never sees a flash of the light one.
     */
    private fun holdFirstFrameUntilPreferencesLoad() {
        val content: View = findViewById(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (viewModel.uiState.value is MainUiState.Loading) return false
                    content.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
            },
        )
    }
}
