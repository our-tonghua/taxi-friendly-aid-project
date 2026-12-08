package com.taxifriendlyaid.core.network.session

import com.taxifriendlyaid.core.common.coroutines.DispatcherProvider
import io.github.jan.supabase.auth.user.UserSession
import java.security.GeneralSecurityException
import java.util.Base64
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class EncryptedSessionManagerTest {
    private object Immediate : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
    }

    private class MemoryStore(var value: String? = null) : SessionStore {
        override fun read(): String? = value

        override fun write(value: String) {
            this.value = value
        }

        override fun clear() {
            value = null
        }
    }

    /** Reversible but not the identity, with a marker so foreign data is rejected like a real AEAD would. */
    private class FakeCipher : SessionCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray =
            byteArrayOf(MARKER) + plaintext.map { (it.toInt() xor 0x5A).toByte() }

        override fun decrypt(ciphertext: ByteArray): ByteArray {
            if (ciphertext.isEmpty() || ciphertext[0] != MARKER) throw GeneralSecurityException("tag mismatch")
            return ciphertext.drop(1).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        }

        companion object {
            const val MARKER: Byte = 7
        }
    }

    private val store = MemoryStore()
    private val manager = EncryptedSessionManager(store, FakeCipher(), Immediate)
    private val session =
        UserSession(
            accessToken = "access-token-123",
            refreshToken = "refresh-token-456",
            expiresIn = 3600,
            tokenType = "bearer",
        )

    @Test
    fun `a saved session loads back unchanged`() = runBlocking {
        manager.saveSession(session)
        assertEquals(session, manager.loadSession())
    }

    @Test
    fun `the tokens are not stored in readable form`() = runBlocking {
        manager.saveSession(session)

        val stored = store.value!!
        val decoded = Base64.getDecoder().decode(stored).decodeToString()
        assertFalse(stored.contains("refresh-token-456"))
        assertFalse(decoded.contains("refresh-token-456"))
        assertFalse(decoded.contains("access-token-123"))
    }

    @Test
    fun `nothing stored means signed out`() = runBlocking {
        assertNull(manager.loadSession())
    }

    @Test
    fun `a value that no longer decrypts is deleted and treated as signed out`() = runBlocking {
        // As after the Keystore key is lost: the data is intact but the key is not.
        store.value = Base64.getEncoder().encodeToString(byteArrayOf(9, 1, 2, 3))

        assertNull(manager.loadSession())
        assertNull(store.value)
    }

    @Test
    fun `a corrupted value is deleted and treated as signed out`() = runBlocking {
        store.value = "not base64 at all %%%"

        assertNull(manager.loadSession())
        assertNull(store.value)
    }

    @Test
    fun `deleting removes the stored session`() = runBlocking {
        manager.saveSession(session)
        manager.deleteSession()
        assertNull(store.value)
        assertNull(manager.loadSession())
    }
}
