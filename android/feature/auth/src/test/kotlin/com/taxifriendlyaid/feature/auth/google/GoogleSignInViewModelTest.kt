package com.taxifriendlyaid.feature.auth.google

import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.model.account.GoogleSignInConfig
import com.taxifriendlyaid.core.model.account.SessionState
import com.taxifriendlyaid.core.testing.FakeAuthRepository
import com.taxifriendlyaid.core.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GoogleSignInViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val auth = FakeAuthRepository()
    private val enabled = GoogleSignInConfig(webClientId = "123-abc.apps.googleusercontent.com")

    private class FakeSource(var result: GoogleTokenResult = GoogleTokenResult.Token("google-id-token")) :
        GoogleTokenSource {
        val nonces = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun requestIdToken(hashedNonce: String): GoogleTokenResult {
            nonces += hashedNonce
            gate?.await()
            return result
        }
    }

    @Test
    fun `without a web client ID the option is not offered`() {
        val viewModel = GoogleSignInViewModel(auth, GoogleSignInConfig(webClientId = " "))
        val source = FakeSource()

        viewModel.signIn(source)

        assertFalse(viewModel.uiState.value.isAvailable)
        assertTrue(source.nonces.isEmpty())
    }

    @Test
    fun `Google gets the hash of the nonce and Supabase gets the nonce itself`() {
        val viewModel = GoogleSignInViewModel(auth, enabled)
        val source = FakeSource()

        viewModel.signIn(source)

        val (idToken, rawNonce) = auth.googleSignIns.single()
        assertEquals("google-id-token", idToken)
        assertEquals(GoogleSignInViewModel.sha256Hex(rawNonce), source.nonces.single())
        assertNotEquals(rawNonce, source.nonces.single())
        assertTrue(rawNonce.length >= 32)
        assertTrue(auth.session.value is SessionState.SignedIn)
        assertFalse(viewModel.uiState.value.isSigningIn)
    }

    @Test
    fun `every attempt uses a new nonce`() {
        val viewModel = GoogleSignInViewModel(auth, enabled)
        val source = FakeSource(GoogleTokenResult.Cancelled)

        viewModel.signIn(source)
        viewModel.signIn(source)

        assertEquals(2, source.nonces.toSet().size)
    }

    @Test
    fun `the SHA-256 hex digest matches a known value`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            GoogleSignInViewModel.sha256Hex("abc"),
        )
    }

    @Test
    fun `closing the account picker is not an error`() {
        val viewModel = GoogleSignInViewModel(auth, enabled)

        viewModel.signIn(FakeSource(GoogleTokenResult.Cancelled))

        assertNull(viewModel.uiState.value.problem)
        assertNull(viewModel.uiState.value.error)
        assertTrue(auth.googleSignIns.isEmpty())
    }

    @Test
    fun `a device without a Google account says so`() {
        val viewModel = GoogleSignInViewModel(auth, enabled)
        viewModel.signIn(FakeSource(GoogleTokenResult.NoAccount))
        assertEquals(GoogleSignInProblem.NO_ACCOUNT, viewModel.uiState.value.problem)
    }

    @Test
    fun `a token Supabase refuses shows its error and stays signed out`() {
        auth.googleSignInResult = AppResult.Failure(AppError.Business("provider_disabled"))
        val viewModel = GoogleSignInViewModel(auth, enabled)

        viewModel.signIn(FakeSource())

        assertEquals(AppError.Business("provider_disabled"), viewModel.uiState.value.error)
        assertEquals(SessionState.SignedOut, auth.session.value)
    }

    @Test
    fun `a second tap while the picker is open is ignored`() {
        val viewModel = GoogleSignInViewModel(auth, enabled)
        val source = FakeSource().apply { gate = CompletableDeferred() }

        viewModel.signIn(source)
        viewModel.signIn(source)
        source.gate!!.complete(Unit)

        assertEquals(1, source.nonces.size)
        assertEquals(1, auth.googleSignIns.size)
    }
}
