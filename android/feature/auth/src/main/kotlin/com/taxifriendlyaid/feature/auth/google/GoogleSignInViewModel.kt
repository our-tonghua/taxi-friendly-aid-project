package com.taxifriendlyaid.feature.auth.google

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.model.account.GoogleSignInConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class GoogleSignInProblem {
    NO_ACCOUNT,
    FAILED,
}

data class GoogleSignInUiState(
    val isAvailable: Boolean,
    val isSigningIn: Boolean = false,
    val problem: GoogleSignInProblem? = null,
    val error: AppError? = null,
)

/**
 * Sign in with Google. Google gets the SHA-256 hash of a fresh random nonce
 * and puts it in the ID token; Supabase gets the raw nonce and checks the
 * hash, which ties the token to this sign-in. A first sign-in creates a
 * passenger account. As with email sign-in, the app moves on by itself when
 * the session appears.
 */
@HiltViewModel
class GoogleSignInViewModel @Inject constructor(private val auth: AuthRepository, val config: GoogleSignInConfig) :
    ViewModel() {
    private val state = MutableStateFlow(GoogleSignInUiState(isAvailable = config.isEnabled))
    val uiState: StateFlow<GoogleSignInUiState> = state.asStateFlow()

    private val random = SecureRandom()

    fun signIn(source: GoogleTokenSource) {
        val current = state.value
        if (!current.isAvailable || current.isSigningIn) return
        state.update { it.copy(isSigningIn = true, problem = null, error = null) }

        val rawNonce = ByteArray(NONCE_BYTES).also(random::nextBytes).let {
            Base64.getUrlEncoder().withoutPadding().encodeToString(it)
        }
        viewModelScope.launch {
            when (val token = source.requestIdToken(sha256Hex(rawNonce))) {
                is GoogleTokenResult.Token -> {
                    val result = auth.signInWithGoogle(token.idToken, rawNonce)
                    state.update { it.copy(isSigningIn = false, error = (result as? AppResult.Failure)?.error) }
                }

                GoogleTokenResult.Cancelled -> state.update { it.copy(isSigningIn = false) }

                GoogleTokenResult.NoAccount -> state.update {
                    it.copy(isSigningIn = false, problem = GoogleSignInProblem.NO_ACCOUNT)
                }

                GoogleTokenResult.Failed -> state.update {
                    it.copy(isSigningIn = false, problem = GoogleSignInProblem.FAILED)
                }
            }
        }
    }

    internal companion object {
        private const val NONCE_BYTES = 32

        fun sha256Hex(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
