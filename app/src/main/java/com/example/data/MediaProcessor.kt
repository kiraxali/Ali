package com.example.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import com.example.util.ResolvedPerformance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "MediaProcessor"

sealed interface MediaResult {
    data class Success(val attachment: PendingAttachment) : MediaResult
    data class Error(val message: String) : MediaResult
}

object MediaProcessor {

    const val MAX_ATTACHMENTS = 5
    const val MAX_SINGLE_FILE_BYTES = 12L * 1024L * 1024L // 12 MB
    const val MAX_SOURCE_IMAGE_BYTES = 25L * 1024L * 1024L // 25 MB safety cap before downsampling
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
        val resolver = context.contentResolver
        try {
            val (displayName, reportedSize) = queryDisplayNameAndSize(resolver, uri, fallback = "photo.jpg")
            if (reportedSize > MAX_SOURCE_IMAGE_BYTES) {
                return@withContext MediaResult.Error("That image is too large to decode safely.")
            }

            val maxDim = performance.maxImageDimensionPx

            // 1. Prefer ImageDecoder on API 28+: single-open, EXIF auto-rotate, HEIC/HEIF/AVIF/WebP/Photo Picker native.
            val decodedFromImageDecoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                decodeWithImageDecoder(resolver, uri, maxDim, performance.isLiteActive)
            } else {
                null
            }

            // 2. Fallback: open stream once via resilient multi-method resolver & decode bytes (handles virtual/cloud URIs).
            val decodedBitmap = decodedFromImageDecoder ?: run {
                val rawBytes = openStreamWithFallback(resolver, uri, "image/*")?.use { stream ->
                    readBoundedBytes(stream, MAX_SOURCE_IMAGE_BYTES)
                } ?: return@withContext MediaResult.Error(
                    "Couldn't open that image (${uri.scheme ?: "unknown"} source). Try saving it to your device and selecting it again.",
                )

                if (rawBytes.isEmpty()) {
                    return@withContext MediaResult.Error("That image file appears to be empty.")
                }

                decodeFromByteArray(rawBytes, maxDim, performance.isLiteActive)
                    ?: return@withContext MediaResult.Error("Unsupported or corrupted image file.")
            }

            // 3. Scale cleanly to maxDim on the longest edge & compress to JPEG off-main-thread.
            val scaled = scaleDownIfNeeded(decodedBitmap, maxDim)
            val compressedBytes = compressBitmapToJpeg(scaled, performance.jpegQuality)
            val outWidth = scaled.width
            val outHeight = scaled.height

            if (scaled !== decodedBitmap) decodedBitmap.recycle()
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
        } catch (e: FileTooLargeException) {
            MediaResult.Error("That image is too large to decode safely.")
        } catch (e: OutOfMemoryError) {
            MediaResult.Error("Not enough memory to process that image. Try a smaller photo.")
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException reading image scheme=${uri.scheme} auth=${uri.authority}", e)
            MediaResult.Error("Access to that image was revoked. Please pick it again.")
        } catch (e: IOException) {
            Log.w(TAG, "IOException reading image scheme=${uri.scheme} auth=${uri.authority}", e)
            MediaResult.Error("Couldn't read that image file. Please try again.")
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected error reading image scheme=${uri.scheme} auth=${uri.authority}", e)
            MediaResult.Error("Couldn't open that image. Please try another photo.")
        }
    }

    suspend fun processDocument(
        context: Context,
        uri: Uri,
    ): MediaResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        try {
            val (displayName, reportedSize) = queryDisplayNameAndSize(resolver, uri, fallback = "document")
            if (reportedSize > MAX_SINGLE_FILE_BYTES) {
                return@withContext MediaResult.Error("That file is too large. Keep attachments under 12 MB each.")
            }

            val detectedMime = resolver.getType(uri) ?: inferMimeFromName(displayName)
            if (detectedMime !in SUPPORTED_DOCUMENT_MIME_TYPES && !detectedMime.startsWith("text/")) {
                return@withContext MediaResult.Error(
                    "Unsupported file type. Choose a PDF, TXT, MD, CSV, or JSON file.",
                )
            }

            val bytes = openStreamWithFallback(resolver, uri, detectedMime)?.use { stream ->
                readBoundedBytes(stream, MAX_SINGLE_FILE_BYTES)
            } ?: return@withContext MediaResult.Error("Couldn't open that document.")

            if (bytes.isEmpty()) {
                return@withContext MediaResult.Error("That document appears to be empty.")
            }

            MediaResult.Success(
                PendingAttachment(
                    id = UUID.randomUUID().toString(),
                    displayName = displayName,
                    mimeType = if (detectedMime.startsWith("text/") ||
                        detectedMime == "application/pdf" ||
                        detectedMime == "application/json" ||
                        detectedMime == "application/xml"
                    ) {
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
            Log.w(TAG, "IOException reading document scheme=${uri.scheme} auth=${uri.authority}", e)
            MediaResult.Error("Couldn't read that document.")
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException reading document scheme=${uri.scheme} auth=${uri.authority}", e)
            MediaResult.Error("Access to that document was revoked. Please pick it again.")
        }
    }

    private fun decodeWithImageDecoder(
        resolver: ContentResolver,
        uri: Uri,
        maxDim: Int,
        isLiteActive: Boolean,
    ): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return try {
            val source = ImageDecoder.createSource(resolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.memorySizePolicy = if (isLiteActive) {
                    ImageDecoder.MEMORY_POLICY_LOW_RAM
                } else {
                    ImageDecoder.MEMORY_POLICY_DEFAULT
                }
                val srcW = info.size.width
                val srcH = info.size.height
                val largest = max(srcW, srcH)
                if (largest > maxDim && srcW > 0 && srcH > 0) {
                    val ratio = maxDim.toFloat() / largest.toFloat()
                    val targetW = (srcW * ratio).roundToInt().coerceAtLeast(1)
                    val targetH = (srcH * ratio).roundToInt().coerceAtLeast(1)
                    decoder.setTargetSize(targetW, targetH)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ImageDecoder failed for scheme=${uri.scheme} auth=${uri.authority}; falling back to stream", e)
            null
        }
    }

    /**
     * Tries multiple Android ContentResolver pathways because Samsung Gallery, Google Photos,
     * and cloud/virtual Photo Picker providers sometimes return null from openInputStream()
     * while succeeding via openTypedAssetFileDescriptor or openFileDescriptor.
     */
    private fun openStreamWithFallback(
        resolver: ContentResolver,
        uri: Uri,
        preferredMime: String,
    ): InputStream? {
        runCatching { resolver.openInputStream(uri) }.getOrNull()?.let { return it }
        runCatching { resolver.openTypedAssetFileDescriptor(uri, preferredMime, null)?.createInputStream() }
            .getOrNull()?.let { return it }
        if (preferredMime != "*/*") {
            runCatching { resolver.openTypedAssetFileDescriptor(uri, "*/*", null)?.createInputStream() }
                .getOrNull()?.let { return it }
        }
        runCatching { resolver.openAssetFileDescriptor(uri, "r")?.createInputStream() }
            .getOrNull()?.let { return it }
        runCatching {
            resolver.openFileDescriptor(uri, "r")?.let { ParcelFileDescriptor.AutoCloseInputStream(it) }
        }.getOrNull()?.let { return it }
        return null
    }

    private fun decodeFromByteArray(
        rawBytes: ByteArray,
        maxDim: Int,
        isLiteActive: Boolean,
    ): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
            return null
        }

        val sampleSize = calculateInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDim)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = if (isLiteActive) {
                Bitmap.Config.RGB_565
            } else {
                Bitmap.Config.ARGB_8888
            }
        }
        return BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Long): ByteArray {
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
        resolver: ContentResolver,
        uri: Uri,
        fallback: String,
    ): Pair<String, Long> {
        var name = fallback
        var size = -1L
        runCatching {
            resolver.query(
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
