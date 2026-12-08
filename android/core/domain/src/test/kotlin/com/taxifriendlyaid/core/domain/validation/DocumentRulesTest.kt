package com.taxifriendlyaid.core.domain.validation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentRulesTest {
    @Test
    fun `only the file types the storage bucket accepts are allowed`() {
        assertEquals(
            setOf("image/jpeg", "image/png", "image/webp", "application/pdf"),
            DocumentRules.ALLOWED_MIME_TYPES,
        )
        assertNull(DocumentRules.validate("application/pdf", 1_000))
        assertEquals(FieldError.UNSUPPORTED_TYPE, DocumentRules.validate("image/gif", 1_000))
        assertEquals(FieldError.UNSUPPORTED_TYPE, DocumentRules.validate(null, 1_000))
    }

    @Test
    fun `files must be non-empty and at most 10 MiB`() {
        assertEquals(FieldError.REQUIRED, DocumentRules.validate("image/png", 0))
        assertNull(DocumentRules.validate("image/png", DocumentRules.MAX_BYTES))
        assertEquals(FieldError.TOO_LARGE, DocumentRules.validate("image/png", DocumentRules.MAX_BYTES + 1))
    }

    @Test
    fun `each allowed type has the extension storage uses to infer its content type`() {
        assertEquals(
            mapOf("image/jpeg" to "jpg", "image/png" to "png", "image/webp" to "webp", "application/pdf" to "pdf"),
            DocumentRules.ALLOWED_MIME_TYPES.associateWith { DocumentRules.fileExtension(it) },
        )
        assertNull(DocumentRules.fileExtension("image/gif"))
    }
}
