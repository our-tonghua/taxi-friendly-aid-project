package com.taxifriendlyaid.core.domain.validation

/**
 * What the private `driver-documents` storage bucket accepts. Mirrors its
 * `allowed_mime_types` and `file_size_limit`, set in the drivers migration.
 */
object DocumentRules {
    const val MAX_BYTES: Long = 10L * 1024 * 1024

    private val extensions = mapOf(
        "image/jpeg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "application/pdf" to "pdf",
    )

    val ALLOWED_MIME_TYPES: Set<String> = extensions.keys

    /** The file extension the upload is stored under, which also tells storage its content type. */
    fun fileExtension(mimeType: String): String? = extensions[mimeType]

    fun validate(mimeType: String?, sizeBytes: Long): FieldError? = when {
        mimeType == null || mimeType !in ALLOWED_MIME_TYPES -> FieldError.UNSUPPORTED_TYPE
        sizeBytes <= 0 -> FieldError.REQUIRED
        sizeBytes > MAX_BYTES -> FieldError.TOO_LARGE
        else -> null
    }
}
