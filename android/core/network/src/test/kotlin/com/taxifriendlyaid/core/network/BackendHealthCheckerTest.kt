package com.taxifriendlyaid.core.network

import com.taxifriendlyaid.core.common.coroutines.DispatcherProvider
import com.taxifriendlyaid.core.common.result.AppError
import com.taxifriendlyaid.core.common.result.AppResult
import com.taxifriendlyaid.core.common.result.errorOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendHealthCheckerTest {
    private val config = BackendConfig("https://abcdefghijklmnop.supabase.co/", "sb_publishable_abc123")

    private val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
    }

    /** Records what the checker asked for and answers with a canned status or failure. */
    private class FakeConnection(url: URL, private val status: Int = 200, private val failure: IOException? = null) :
        HttpURLConnection(url) {
        var disconnected = false
        val headers = mutableMapOf<String, String>()

        override fun connect() = Unit

        override fun disconnect() {
            disconnected = true
        }

        override fun usingProxy() = false

        override fun setRequestProperty(key: String, value: String) {
            headers[key] = value
        }

        override fun getResponseCode(): Int = failure?.let { throw it } ?: status
    }

    private fun checkerReturning(
        status: Int = 200,
        failure: IOException? = null,
    ): Pair<BackendHealthChecker, () -> FakeConnection> {
        var connection: FakeConnection? = null
        val checker = BackendHealthChecker(config, dispatchers) { url ->
            FakeConnection(url, status, failure).also { connection = it }
        }
        return checker to { connection ?: error("no connection was opened") }
    }

    @Test
    fun `a healthy backend yields success and sends the anon key to the health endpoint`() = runBlocking {
        val (checker, connection) = checkerReturning(status = 200)

        assertEquals(AppResult.Success(Unit), checker.check())
        assertEquals("https://abcdefghijklmnop.supabase.co/auth/v1/health", connection().url.toString())
        assertEquals("sb_publishable_abc123", connection().headers["apikey"])
        assertTrue("connection must be released", connection().disconnected)
    }

    @Test
    fun `an unusable configuration is reported without any network call`() = runBlocking {
        var opened = false
        val checker = BackendHealthChecker(BackendConfig("", ""), dispatchers) { url ->
            opened = true
            FakeConnection(url)
        }

        assertEquals(AppError.NotConfigured, checker.check().errorOrNull())
        assertTrue(!opened)
    }

    @Test
    fun `a rejected key is reported as forbidden`() = runBlocking {
        assertEquals(AppError.Forbidden, checkerReturning(status = 401).first.check().errorOrNull())
        assertEquals(AppError.Forbidden, checkerReturning(status = 403).first.check().errorOrNull())
    }

    @Test
    fun `a connection failure is reported as a network error and still releases the connection`() = runBlocking {
        val (checker, connection) = checkerReturning(failure = IOException("unreachable"))

        assertEquals(AppError.Network, checker.check().errorOrNull())
        assertTrue(connection().disconnected)
    }

    @Test
    fun `a server error is reported as unexpected`() = runBlocking {
        val error = checkerReturning(status = 503).first.check().errorOrNull()
        assertTrue("was $error", error is AppError.Unexpected)
    }
}
