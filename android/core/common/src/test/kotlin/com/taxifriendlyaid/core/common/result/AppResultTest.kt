package com.taxifriendlyaid.core.common.result

import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AppResultTest {
    private val failure: AppResult<Int> = AppResult.Failure(AppError.Network)

    @Test
    fun `map transforms a success and leaves a failure untouched`() {
        assertEquals(AppResult.Success(6), AppResult.Success(3).map { it * 2 })
        assertSame(failure, failure.map { it * 2 })
    }

    @Test
    fun `flatMap chains successes and stops at the first failure`() {
        val chained = AppResult.Success(3).flatMap { AppResult.Success(it + 1) }
        assertEquals(AppResult.Success(4), chained)

        var secondStepRan = false
        val stopped = failure.flatMap {
            secondStepRan = true
            AppResult.Success(it)
        }
        assertSame(failure, stopped)
        assertTrue(!secondStepRan)
    }

    @Test
    fun `flatMap surfaces a failure from the second step`() {
        val result = AppResult.Success(3).flatMap<Int, Int> { AppResult.Failure(AppError.Forbidden) }
        assertEquals(AppError.Forbidden, result.errorOrNull())
    }

    @Test
    fun `onSuccess and onFailure run only for their own case`() {
        val seen = mutableListOf<String>()
        AppResult.Success(1).onSuccess { seen += "success:$it" }.onFailure { seen += "failure" }
        failure.onSuccess { seen += "success" }.onFailure { seen += "failure:$it" }
        assertEquals(listOf("success:1", "failure:${AppError.Network}"), seen)
    }

    @Test
    fun `getOrNull and errorOrNull expose each side`() {
        assertEquals(5, AppResult.Success(5).getOrNull())
        assertNull(AppResult.Success(5).errorOrNull())
        assertNull(failure.getOrNull())
        assertEquals(AppError.Network, failure.errorOrNull())
    }

    @Test
    fun `appResultOf returns the value on success`() {
        assertEquals(AppResult.Success("ok"), appResultOf { "ok" })
    }

    @Test
    fun `appResultOf wraps an exception as Unexpected by default`() {
        val boom = IllegalStateException("boom")
        val result = appResultOf<String> { throw boom }
        assertEquals(AppError.Unexpected(boom), result.errorOrNull())
    }

    @Test
    fun `appResultOf applies the supplied error mapping`() {
        val result = appResultOf<String>(mapError = { AppError.Business(code = it.message.orEmpty()) }) {
            throw IllegalArgumentException("insufficient_funds")
        }
        assertEquals(AppError.Business("insufficient_funds"), result.errorOrNull())
    }

    @Test
    fun `appResultOf never swallows coroutine cancellation`() {
        try {
            appResultOf<String> { throw CancellationException("cancelled") }
            fail("CancellationException must propagate")
        } catch (expected: CancellationException) {
            assertEquals("cancelled", expected.message)
        }
    }
}
