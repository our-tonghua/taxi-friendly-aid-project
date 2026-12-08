package com.taxifriendlyaid.feature.profile.driver.document

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.taxifriendlyaid.core.common.coroutines.DispatcherProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.withContext

/** A file the driver picked, read into memory for upload. */
class PickedFile(val name: String?, val mimeType: String?, val bytes: ByteArray) {
    override fun toString(): String = "PickedFile(name=$name, mimeType=$mimeType, size=${bytes.size})"
}

sealed interface FileReadResult {
    class Read(val file: PickedFile) : FileReadResult

    /** Larger than allowed. Detected before reading where the provider reports the size. */
    data object TooLarge : FileReadResult

    /** The file could not be opened, for example because the provider revoked access. */
    data object Failed : FileReadResult
}

/** Reads a document the driver chose with the system file picker. Kept behind an interface so ViewModels stay testable. */
interface DocumentFileReader {
    suspend fun read(uri: String, maxBytes: Long): FileReadResult
}

internal class ContentResolverDocumentReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: DispatcherProvider,
) : DocumentFileReader {
    override suspend fun read(uri: String, maxBytes: Long): FileReadResult = withContext(dispatchers.io) {
        val resolver = context.contentResolver
        val parsed = Uri.parse(uri)
        try {
            var name: String? = null
            var size: Long? = null
            resolver.query(
                parsed,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameColumn >= 0 && !cursor.isNull(nameColumn)) name = cursor.getString(nameColumn)
                    if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
                }
            }
            if ((size ?: 0) > maxBytes) return@withContext FileReadResult.TooLarge

            val bytes = resolver.openInputStream(parsed)?.use { it.readAtMost(maxBytes) }
                ?: return@withContext FileReadResult.Failed
            if (bytes.size > maxBytes) {
                FileReadResult.TooLarge
            } else {
                FileReadResult.Read(PickedFile(name = name, mimeType = resolver.getType(parsed), bytes = bytes))
            }
        } catch (_: IOException) {
            FileReadResult.Failed
        } catch (_: SecurityException) {
            FileReadResult.Failed
        }
    }

    /**
     * Reads at most one byte more than [limit], enough to tell that a file is
     * too large without reading all of it. (InputStream.readNBytes needs API 33.)
     */
    private fun InputStream.readAtMost(limit: Long): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE)
        while (output.size() <= limit) {
            val wanted = minOf(buffer.size.toLong(), limit + 1 - output.size()).toInt()
            val read = read(buffer, 0, wanted)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
