package com.example.core.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface AiImagePrepareResult {
    data class Success(val attachment: AiImageAttachment) : AiImagePrepareResult
    data object UnsupportedType : AiImagePrepareResult
    data object TooLarge : AiImagePrepareResult
    data object Failed : AiImagePrepareResult
}

/**
 * Handles safe camera temp URIs, bounded downscaling/compression (max 1280px JPEG <= 4 MB),
 * EXIF orientation correction, and Rust-first validation for Gemini multimodal prompts.
 * Never requests broad storage permissions; works strictly with Photo Picker and FileProvider URIs.
 */
object AiMediaHelper {

    private const val MAX_DIMENSION_PX = 1280
    private const val CAMERA_SUBDIR = "camera_uploads"

    fun createTempCameraCaptureUri(context: Context): Uri {
        val dir = File(context.cacheDir, CAMERA_SUBDIR).apply { mkdirs() }
        pruneOldCameraCaptures(dir)
        val file = File(dir, "ai_photo_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun pruneOldCameraCaptures(dir: File) {
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith("ai_photo_") && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    suspend fun decodeAndCompressImage(
        context: Context,
        uri: Uri,
        fallbackLabel: String = "Photo",
        maxDimensionPx: Int = MAX_DIMENSION_PX,
        maxBytes: Int = AiCoreEngine.MAX_IMAGE_BYTES.toInt()
    ): AiImagePrepareResult = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val rawMime = resolver.getType(uri)?.lowercase().orEmpty()
            val normalizedMime = if (rawMime.isBlank() || rawMime == "application/octet-stream") {
                "image/jpeg"
            } else {
                rawMime
            }
            val mimeCheck = AiCoreEngine.validateImageAttachment(normalizedMime, 1L)
            if (mimeCheck == "UNSUPPORTED_IMAGE_TYPE") {
                return@withContext AiImagePrepareResult.UnsupportedType
            }

            // 1. Probe bounds without loading full bitmap into RAM
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return@withContext AiImagePrepareResult.Failed
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return@withContext AiImagePrepareResult.Failed
            }

            // 2. Compute safe power-of-two subsampling
            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@withContext AiImagePrepareResult.Failed

            // 3. Apply EXIF orientation if present
            val rotated = applyExifOrientation(context, uri, decoded)

            // 4. Scale down cleanly to fit maxDimensionPx
            val scaled = scaleDownIfNeeded(rotated, maxDimensionPx)
            if (scaled !== rotated && rotated !== decoded) {
                rotated.recycle()
            }
            if (scaled !== decoded && !decoded.isRecycled) {
                decoded.recycle()
            }

            // 5. Compress to JPEG within maxBytes cap
            var quality = 85
            var jpegBytes = ByteArray(0)
            while (quality >= 55) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                jpegBytes = out.toByteArray()
                if (jpegBytes.size <= maxBytes) break
                quality -= 10
            }

            val validationCode = AiCoreEngine.validateImageAttachment("image/jpeg", jpegBytes.size.toLong())
            if (validationCode == "IMAGE_TOO_LARGE") {
                scaled.recycle()
                return@withContext AiImagePrepareResult.TooLarge
            }
            if (validationCode != "OK") {
                scaled.recycle()
                return@withContext AiImagePrepareResult.Failed
            }

            val finalBitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
            if (finalBitmap != null && finalBitmap !== scaled) {
                scaled.recycle()
            }
            val resultBitmap = finalBitmap ?: scaled
            val label = queryDisplayName(context, uri) ?: fallbackLabel
            AiImagePrepareResult.Success(
                AiImageAttachment(
                    mimeType = "image/jpeg",
                    sizeBytes = jpegBytes.size.toLong(),
                    label = label.take(40),
                    bitmap = resultBitmap
                )
            )
        }.getOrElse {
            AiImagePrepareResult.Failed
        }
    }

    fun stripMarkdownForSpeech(raw: String): String = AiCoreEngine.stripMarkdownForSpeech(raw)

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        val largest = max(width, height)
        while ((largest / inSampleSize) > maxDim * 2) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxDim: Int): Bitmap {
        val largest = max(source.width, source.height)
        if (largest <= maxDim) return source
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetW = (source.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    private fun applyExifOrientation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        return runCatching {
            val matrix = Matrix().apply { postRotate(degrees) }
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()
}
