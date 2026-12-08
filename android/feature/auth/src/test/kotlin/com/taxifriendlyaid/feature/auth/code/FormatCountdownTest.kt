package com.taxifriendlyaid.feature.auth.code

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatCountdownTest {
    @Test
    fun `seconds are shown as minutes and two-digit seconds`() {
        assertEquals("1:00", formatCountdown(60))
        assertEquals("0:42", formatCountdown(42))
        assertEquals("0:05", formatCountdown(5))
        assertEquals("1:15", formatCountdown(75))
    }
}
