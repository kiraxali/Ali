package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import com.example.util.ResolvedPerformance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface MediaResult {
    data class Success(val attachment: PendingAttachment) : MediaResult
    data class Error(val message: String) : MediaResult
}

object MediaProcessor {

    const val MAX_ATTACHMENTS = 5
    const val MAX_SINGLE_FILE_BYTES = 12L * 1024L * 1024L // 12 MB
    const val MAX_TOTAL_PAYLOAD_BYTES = 18L * 1024L * 1024L // 18 MB (under Gemini 20 MB limit)

    val SUPPORTED_DOCUMENT_MIME_TYPES = arrayOf(
        "application/pdf",
        "text/plain",
        "text/markdown",
        "text/csv",
        "application/json",
        "text/xml",
        "application/xml",
    )

    suspend fun processImage(
        context: Context,
        uri: Uri,
        performance: ResolvedPerformance,
    ): MediaResult = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val (displayName, reportedSize) = queryDisplayNameAndSize(context, uri, fallback = "photo.jpg")
            if (reportedSize > 25L * 1024L * 1024L) {
                return@withContext MediaResult.Error("That image is too large to decode safely.")
            }

            // 1. Read bounds only (zero pixel allocation)
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            } ?: return@withContext MediaResult.Error("Couldn't open that image.")

            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
                return@withContext MediaResult.Error("Unsupported or corrupted image file.")
            }

            val maxDim = performance.maxImageDimensionPx
            val sampleSize = calculateInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDim)

            // 2. Decode subsampled bitmap (RGB_565 saves 50% RAM on low-end devices)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = if (performance.isLiteActive) {
                    Bitmap.Config.RGB_565
                } else {
                    Bitmap.Config.ARGB_8888
                }
            }
            val sampled = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@withContext MediaResult.Error("Couldn't decode that image.")

            // 3. Scale accurately to maxDim on the longest edge & compress to JPEG off-main-thread
            val scaled = scaleDownIfNeeded(sampled, maxDim)
            val compressedBytes = compressBitmapToJpeg(scaled, performance.jpegQuality)
            val outWidth = scaled.width
            val outHeight = scaled.height

            if (scaled !== sampled) sampled.recycle()
            scaled.recycle()

            if (compressedBytes.size.toLong() > MAX_SINGLE_FILE_BYTES) {
                return@withContext MediaResult.Error("Image is still over 12 MB after shrinking.")
            }

            val sanitizedName = ensureExtension(displayName, ".jpg")
            MediaResult.Success(
                PendingAttachment(
                    id = UUID.randomUUID().toString(),
                    displayName = sanitizedName,
                    mimeType = "image/jpeg",
                    type = AttachmentType.IMAGE,
                    bytes = compressedBytes,
                    originalSizeBytes = if (reportedSize > 0L) reportedSize else compressedBytes.size.toLong(),
                    previewUri = uri,
                    widthPx = outWidth,
                    heightPx = outHeight,
                ),
            )
        } catch (e: OutOfMemoryError) {
            MediaResult.Error("Not enough memory to process that image. Try a smaller photo.")
        } catch (e: IOException) {
            MediaResult.Error("Couldn't read that image file.")
        } catch (e: SecurityException) {
            MediaResult.Error("Access to that image was revoked. Please pick it again.")
        }
    }

    suspend fun processDocument(
        context: Context,
        uri: Uri,
    ): MediaResult = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val (displayName, reportedSize) = queryDisplayNameAndSize(context, uri, fallback = "document")
            if (reportedSize > MAX_SINGLE_FILE_BYTES) {
                return@withContext MediaResult.Error("That file is too large. Keep attachments under 12 MB each.")
            }

            val detectedMime = resolver.getType(uri) ?: inferMimeFromName(displayName)
            if (detectedMime !in SUPPORTED_DOCUMENT_MIME_TYPES && !detectedMime.startsWith("text/")) {
                return@withContext MediaResult.Error(
                    "Unsupported file type. Choose a PDF, TXT, MD, CSV, or JSON file.",
                )
            }

            val bytes = resolver.openInputStream(uri)?.use { stream ->
                readBoundedBytes(stream, MAX_SINGLE_FILE_BYTES)
            } ?: return@withContext MediaResult.Error("Couldn't open that document.")

            if (bytes.isEmpty()) {
                return@withContext MediaResult.Error("That document appears to be empty.")
            }

            MediaResult.Success(
                PendingAttachment(
                    id = UUID.randomUUID().toString(),
                    displayName = displayName,
                    mimeType = if (detectedMime.startsWith("text/") || detectedMime == "application/pdf" || detectedMime == "application/json" || detectedMime == "application/xml") {
                        detectedMime
                    } else {
                        "text/plain"
                    },
                    type = AttachmentType.DOCUMENT,
                    bytes = bytes,
                    originalSizeBytes = if (reportedSize > 0L) reportedSize else bytes.size.toLong(),
                    previewUri = null,
                ),
            )
        } catch (e: FileTooLargeException) {
            MediaResult.Error("That file is too large. Keep attachments under 12 MB each.")
        } catch (e: IOException) {
            MediaResult.Error("Couldn't read that document.")
        } catch (e: SecurityException) {
            MediaResult.Error("Access to that document was revoked. Please pick it again.")
        }
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Long): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) throw FileTooLargeException()
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        val largest = max(width, height)
        if (largest > maxDim) {
            val halfLargest = largest / 2
            while (halfLargest / inSampleSize >= maxDim) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = max(bitmap.width, bitmap.height)
        if (largest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        val matrix = Matrix().apply { postScale(targetW.toFloat() / bitmap.width, targetH.toFloat() / bitmap.height) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun compressBitmapToJpeg(bitmap: Bitmap, initialQuality: Int): ByteArray {
        var quality = initialQuality.coerceIn(50, 90)
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        // Extra safety pass if a high-detail image is still over 1.2 MB
        while (stream.size() > 1_200_000 && quality > 50) {
            quality -= 10
            stream.reset()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        }
        return stream.toByteArray()
    }

    private fun queryDisplayNameAndSize(
        context: Context,
        uri: Uri,
        fallback: String,
    ): Pair<String, Long> {
        var name = fallback
        var size = -1L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx).ifBlank { fallback }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        return name to size
    }

    private fun inferMimeFromName(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "txt", "log" -> "text/plain"
            "md", "markdown" -> "text/markdown"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "xml" -> "text/xml"
            else -> "application/octet-stream"
        }
    }

    private fun ensureExtension(name: String, ext: String): String {
        val base = name.substringBeforeLast('.').ifBlank { "photo" }
        return if (name.endsWith(".jpg", ignoreCase = true) || name.endsWith(".jpeg", ignoreCase = true)) {
            name
        } else {
            "$base$ext"
        }
    }

    private class FileTooLargeException : IOException()
}
