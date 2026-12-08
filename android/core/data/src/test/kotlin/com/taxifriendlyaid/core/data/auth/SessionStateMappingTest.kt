package com.taxifriendlyaid.core.data.auth

import com.taxifriendlyaid.core.data.USER_EMAIL
import com.taxifriendlyaid.core.data.USER_ID
import com.taxifriendlyaid.core.data.session
import com.taxifriendlyaid.core.model.account.SessionState
import io.github.jan.supabase.auth.status.RefreshFailureCause
import io.github.jan.supabase.auth.status.SessionStatus
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionStateMappingTest {
    private val signedIn = SessionState.SignedIn(USER_ID, USER_EMAIL)
    private val authenticated = SessionStatus.Authenticated(session())

    @Suppress("DEPRECATION") // The cause is required by the constructor.
    private val refreshFailure = SessionStatus.RefreshFailure(RefreshFailureCause.NetworkError(IOException("offline")))

    @Test
    fun `an authenticated session is signed in, or in recovery while a reset code is being used`() {
        assertEquals(signedIn, nextSessionState(SessionState.Loading, authenticated, recoveryInProgress = false))
        assertEquals(
            SessionState.PasswordRecovery(USER_ID, USER_EMAIL),
            nextSessionState(SessionState.SignedOut, authenticated, recoveryInProgress = true),
        )
    }

    @Test
    fun `no session means signed out`() {
        assertEquals(
            SessionState.SignedOut,
            nextSessionState(signedIn, SessionStatus.NotAuthenticated(isSignOut = true), false),
        )
        assertEquals(
            SessionState.SignedOut,
            nextSessionState(SessionState.Loading, SessionStatus.NotAuthenticated(), false),
        )
    }

    @Test
    fun `initializing is loading, unless someone is already signed in`() {
        assertEquals(SessionState.Loading, nextSessionState(SessionState.Loading, SessionStatus.Initializing, false))
        assertEquals(signedIn, nextSessionState(signedIn, SessionStatus.Initializing, false))
    }

    @Test
    fun `a refresh failure while signed in keeps the user signed in`() {
        assertEquals(signedIn, nextSessionState(signedIn, refreshFailure, false))
        assertEquals(SessionState.SignedOut, nextSessionState(SessionState.Loading, refreshFailure, false))
    }
}
