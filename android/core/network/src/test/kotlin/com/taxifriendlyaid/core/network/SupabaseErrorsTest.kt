package com.taxifriendlyaid.core.network

import com.taxifriendlyaid.core.common.result.AppError
import java.io.IOException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseErrorsTest {
    @Test
    fun `business rules raised by database functions keep their code and detail`() {
        assertEquals(
            AppError.Business("requirements_missing", "active_vehicle,document:insurance"),
            databaseError("P0001", "requirements_missing", "active_vehicle,document:insurance"),
        )
        assertEquals(AppError.Business("insufficient_funds"), databaseError("P0001", "insufficient_funds", ""))
    }

    @Test
    fun `permission errors distinguish a missing session from a missing permission`() {
        assertEquals(AppError.Unauthorized, databaseError("42501", "not_authenticated", null))
        assertEquals(AppError.Forbidden, databaseError("42501", "permission_denied", null))
        assertEquals(AppError.Forbidden, databaseError("42501", "permission denied for table vehicles", null))
        assertEquals(AppError.Unauthorized, databaseError("PGRST301", "JWT expired", null))
    }

    @Test
    fun `constraint violations become stable input errors`() {
        assertEquals(AppError.Business(ErrorCodes.ALREADY_EXISTS), databaseError("23505", "duplicate key", null))
        listOf("23502", "23503", "23514", "22001", "22007", "22008", "22P02").forEach {
            assertEquals(it, AppError.Business(ErrorCodes.INVALID_INPUT), databaseError(it, "violation", null))
        }
        assertEquals(AppError.NotFound, databaseError("PGRST116", "no rows", null))
    }

    @Test
    fun `unrecognized database errors are left for the caller to report as unexpected`() {
        assertNull(databaseError("XX000", "internal error", null))
        assertNull(databaseError(null, "something", null))
    }

    @Test
    fun `auth codes pass through, except those that mean the session is gone`() {
        assertEquals(AppError.Business("invalid_credentials"), authError("invalid_credentials"))
        assertEquals(AppError.Business("email_not_confirmed"), authError("email_not_confirmed"))
        assertEquals(AppError.Business("otp_expired"), authError("otp_expired"))
        assertEquals(AppError.Unauthorized, authError("session_not_found"))
        assertEquals(AppError.Unauthorized, authError("refresh_token_already_used"))
    }

    @Test
    fun `storage errors are recognized by status or by message`() {
        assertEquals(AppError.Business(ErrorCodes.FILE_TOO_LARGE), httpError(413, "Payload too large"))
        assertEquals(
            AppError.Business(ErrorCodes.FILE_TOO_LARGE),
            httpError(400, "The object exceeded the maximum allowed size"),
        )
        assertEquals(
            AppError.Business(ErrorCodes.UNSUPPORTED_FILE_TYPE),
            httpError(400, "mime type image/gif is not supported"),
        )
        assertEquals(AppError.Unauthorized, httpError(401, "Unauthorized"))
        assertEquals(AppError.Forbidden, httpError(403, "new row violates row-level security policy"))
        assertEquals(AppError.Business(ErrorCodes.RATE_LIMITED), httpError(429, "Too many requests"))
        assertNull(httpError(500, "Internal Server Error"))
    }

    @Test
    fun `network failures map to a network error and anything else to unexpected`() {
        assertEquals(AppError.Network, mapSupabaseError(IOException("connection reset")))
        assertEquals(AppError.Network, mapSupabaseError(UnknownHostException("example.supabase.co")))
        val error = mapSupabaseError(IllegalStateException("bug"))
        assertTrue(error is AppError.Unexpected)
    }
}
