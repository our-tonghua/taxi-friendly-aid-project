package com.taxifriendlyaid.core.network.session

import com.taxifriendlyaid.core.common.coroutines.DispatcherProvider
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.user.UserSession
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Keeps the Supabase session (access and refresh tokens, user) encrypted at
 * rest instead of in plain SharedPreferences, which is supabase-kt's default
 * on Android. A stored value that cannot be decrypted or parsed is deleted and
 * treated as signed out, so a lost key never leaves the app stuck.
 */
class EncryptedSessionManager(
    private val store: SessionStore,
    private val cipher: SessionCipher,
    private val dispatchers: DispatcherProvider,
) : SessionManager {
    override suspend fun saveSession(session: UserSession) = withContext(dispatchers.io) {
        val plaintext = json.encodeToString(UserSession.serializer(), session).encodeToByteArray()
        store.write(Base64.getEncoder().encodeToString(cipher.encrypt(plaintext)))
    }

    override suspend fun loadSession(): UserSession? = withContext(dispatchers.io) {
        val stored = store.read() ?: return@withContext null
        try {
            val plaintext = cipher.decrypt(Base64.getDecoder().decode(stored))
            json.decodeFromString(UserSession.serializer(), plaintext.decodeToString())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // The contents are never logged: they hold the refresh token.
            store.clear()
            null
        }
    }

    override suspend fun deleteSession() = withContext(dispatchers.io) { store.clear() }

    private companion object {
        /** supabase-kt requires encodeDefaults for sessions it reads back. */
        val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}
