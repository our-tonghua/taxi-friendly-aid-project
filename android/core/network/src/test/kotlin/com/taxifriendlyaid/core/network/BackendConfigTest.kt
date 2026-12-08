package com.taxifriendlyaid.core.network

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendConfigTest {
    private val url = "https://abcdefghijklmnop.supabase.co"

    private fun jwtWithRole(role: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = encoder.encodeToString("""{"iss":"supabase","ref":"abc","role":"$role","iat":1}""".toByteArray())
        return "$header.$payload.signature"
    }

    @Test
    fun `a https url with an anon key is usable`() {
        val config = BackendConfig(url, jwtWithRole("anon"))
        assertNull(config.problem())
        assertTrue(config.isUsable)
    }

    @Test
    fun `a publishable key is usable`() {
        assertNull(BackendConfig(url, "sb_publishable_abc123").problem())
    }

    @Test
    fun `blank values are reported as missing`() {
        assertEquals(BackendConfigProblem.MISSING_URL, BackendConfig("", "key").problem())
        assertEquals(BackendConfigProblem.MISSING_URL, BackendConfig("   ", "key").problem())
        assertEquals(BackendConfigProblem.MISSING_KEY, BackendConfig(url, " ").problem())
    }

    @Test
    fun `malformed urls are rejected`() {
        assertEquals(BackendConfigProblem.INVALID_URL, BackendConfig("not a url", "key").problem())
        assertEquals(BackendConfigProblem.INVALID_URL, BackendConfig("abcdefghijklmnop.supabase.co", "key").problem())
        assertEquals(BackendConfigProblem.INVALID_URL, BackendConfig("https://", "key").problem())
    }

    @Test
    fun `plain http is rejected`() {
        val config = BackendConfig("http://abcdefghijklmnop.supabase.co", jwtWithRole("anon"))
        assertEquals(BackendConfigProblem.INSECURE_URL, config.problem())
        assertFalse(config.isUsable)
    }

    @Test
    fun `a legacy service role jwt is refused`() {
        val config = BackendConfig(url, jwtWithRole("service_role"))
        assertEquals(BackendConfigProblem.SECRET_KEY_IN_CLIENT, config.problem())
    }

    @Test
    fun `a secret api key is refused`() {
        assertEquals(BackendConfigProblem.SECRET_KEY_IN_CLIENT, BackendConfig(url, "sb_secret_abc123").problem())
    }

    @Test
    fun `surrounding whitespace from a properties file is tolerated`() {
        assertNull(BackendConfig(" $url ", " ${jwtWithRole("anon")} ").problem())
        assertEquals(
            BackendConfigProblem.SECRET_KEY_IN_CLIENT,
            BackendConfig(url, " sb_secret_abc123 ").problem(),
        )
    }

    @Test
    fun `toString never reveals the key`() {
        val key = jwtWithRole("anon")
        assertFalse(BackendConfig(url, key).toString().contains(key))
    }
}
