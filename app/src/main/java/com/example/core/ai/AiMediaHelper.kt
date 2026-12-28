package com.example.core.ai

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "AiMediaHelper"

data class AiCameraCaptureTarget(
    val file: File,
    val uri: Uri
)

sealed interface AiImagePrepareResult {
    data class Success(val attachment: AiImageAttachment) : AiImagePrepareResult
    data object UnsupportedType : AiImagePrepareResult
    data object TooLarge : AiImagePrepareResult
    data class Failed(val detail: String = "") : AiImagePrepareResult
}

/**
 * Handles safe camera temp files/URIs, explicit OEM-compatible camera intents with ClipData and
 * URI grants, direct File + ImageDecoder (API 28+ HEIC/EXIF) + BitmapFactory decoding,
 * bounded JPEG compression (max 1280px <= 4 MB), and Rust-first validation.
 */
object AiMediaHelper {

    private const val MAX_DIMENSION_PX = 1280
    private const val CAMERA_SUBDIR = "camera_uploads"

    fun createCameraCaptureTarget(context: Context): AiCameraCaptureTarget {
        val dir = File(context.cacheDir, CAMERA_SUBDIR).apply { mkdirs() }
        pruneOldCameraCaptures(dir)
        val file = File(dir, "ai_photo_${System.currentTimeMillis()}.jpg")
        runCatching {
            if (!file.exists()) {
                file.createNewFile()
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return AiCameraCaptureTarget(file = file, uri = uri)
    }

    /**
     * Builds a hardened ACTION_IMAGE_CAPTURE intent with ClipData and explicit per-package URI
     * grants so Xiaomi/MIUI/HyperOS, Samsung, OPPO, and Vivo camera apps can reliably write JPEG bytes.
     */
    fun createCameraCaptureIntent(context: Context, photoUri: Uri): Intent {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
            clipData = ClipData.newUri(context.contentResolver, "ai_camera_capture", photoUri)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        runCatching {
            val matches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            for (resolveInfo in matches) {
                val pkg = resolveInfo.activityInfo?.packageName ?: continue
                context.grantUriPermission(
                    pkg,
                    photoUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }.onFailure {
            Log.w(TAG, "Unable to pre-grant camera URI permission", it)
        }
        return intent
    }

    fun revokeCameraUriGrants(context: Context, photoUri: Uri?) {
        if (photoUri == null) return
        runCatching {
            context.revokeUriPermission(
                photoUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
    }

    suspend fun decodeAndCompressCameraResult(
        context: Context,
        filePath: String?,
        uri: Uri?,
        fallbackThumbnail: Bitmap?,
        fallbackLabel: String = "Photo",
        maxDimensionPx: Int = MAX_DIMENSION_PX,
        maxBytes: Int = AiCoreEngine.MAX_IMAGE_BYTES.toInt(),
        fallbackDataUri: Uri? = null
    ): AiImagePrepareResult = withContext(Dispatchers.IO) {
        try {
            // 1. Prefer reading directly from the File we own (avoids OEM ContentResolver revocation issues).
            if (!filePath.isNullOrBlank()) {
                val file = File(filePath)
                if (file.exists() && file.length() == 0L) {
                    // Some OEM cameras finish flushing the JPEG slightly after returning from the Activity.
                    delay(180L)
                }
                if (file.exists() && file.length() > 0L) {
                    val fileResult = decodeAndCompressFile(
                        file = file,
                        label = fallbackLabel,
                        maxDimensionPx = maxDimensionPx,
                        maxBytes = maxBytes
                    )
                    if (fileResult is AiImagePrepareResult.Success) {
                        return@withContext fileResult
                    }
                    Log.w(TAG, "Direct file decode failed for $filePath: $fileResult")
                }
            }

            // 2. Fallback to reading the FileProvider content URI.
            if (uri != null) {
                val uriResult = decodeAndCompressImage(
                    context = context,
                    uri = uri,
                    fallbackLabel = fallbackLabel,
                    maxDimensionPx = maxDimensionPx,
                    maxBytes = maxBytes
                )
                if (uriResult is AiImagePrepareResult.Success) {
                    return@withContext uriResult
                }
            }

            // 3. Fallback to any MediaStore / content URI returned by OEM camera apps in intent.data.
            if (fallbackDataUri != null && fallbackDataUri != uri) {
                val dataUriResult = decodeAndCompressImage(
                    context = context,
                    uri = fallbackDataUri,
                    fallbackLabel = fallbackLabel,
                    maxDimensionPx = maxDimensionPx,
                    maxBytes = maxBytes
                )
                if (dataUriResult is AiImagePrepareResult.Success) {
                    return@withContext dataUriResult
                }
            }

            // 4. Last-resort fallback if an OEM camera returned a thumbnail Bitmap in Intent extras instead of writing EXTRA_OUTPUT.
            if (fallbackThumbnail != null && !fallbackThumbnail.isRecycled) {
                return@withContext compressAndValidateBitmap(
                    source = fallbackThumbnail,
                    label = fallbackLabel,
                    maxDimensionPx = maxDimensionPx,
                    maxBytes = maxBytes,
                    recycleSourceIfReplaced = false
                )
            }

            AiImagePrepareResult.Failed("Camera returned an empty image file.")
        } catch (t: Throwable) {
            Log.e(TAG, "decodeAndCompressCameraResult failed", t)
            AiImagePrepareResult.Failed(t.javaClass.simpleName)
        }
    }

    suspend fun decodeAndCompressFile(
        file: File,
        label: String = "Photo",
        maxDimensionPx: Int = MAX_DIMENSION_PX,
        maxBytes: Int = AiCoreEngine.MAX_IMAGE_BYTES.toInt()
    ): AiImagePrepareResult = withContext(Dispatchers.IO) {
        try {
            if (!file.exists() || file.length() <= 0L) {
                return@withContext AiImagePrepareResult.Failed("Image file is empty.")
            }

            val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching {
                    val src = ImageDecoder.createSource(file)
                    ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.isMutableRequired = false
                        val w = info.size.width
                        val h = info.size.height
                        val (tw, th) = fitWithin(w, h, maxDimensionPx)
                        if (tw != w || th != h) {
                            decoder.setTargetSize(tw, th)
                        }
                    }
                }.onFailure {
                    Log.w(TAG, "ImageDecoder failed on file, falling back to BitmapFactory", it)
                }.getOrNull()
            } else {
                null
            }

            val bitmap = decoded ?: run {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                FileInputStream(file).use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    return@withContext AiImagePrepareResult.Failed("Unreadable image bounds.")
                }
                val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val raw = FileInputStream(file).use { BitmapFactory.decodeStream(it, null, opts) }
                    ?: return@withContext AiImagePrepareResult.Failed("Bitmap decode returned null.")
                applyExifOrientationFromFile(file, raw)
            }

            compressAndValidateBitmap(
                source = bitmap,
                label = label,
                maxDimensionPx = maxDimensionPx,
                maxBytes = maxBytes,
                recycleSourceIfReplaced = true
            )
        } catch (t: Throwable) {
            Log.e(TAG, "decodeAndCompressFile failed", t)
            AiImagePrepareResult.Failed(t.javaClass.simpleName)
        }
    }

    suspend fun decodeAndCompressImage(
        context: Context,
        uri: Uri,
        fallbackLabel: String = "Photo",
        maxDimensionPx: Int = MAX_DIMENSION_PX,
        maxBytes: Int = AiCoreEngine.MAX_IMAGE_BYTES.toInt()
    ): AiImagePrepareResult = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val rawMime = resolver.getType(uri)?.lowercase()?.trim().orEmpty()
            // Allow any image/* format (AVIF, BMP, GIF, HEIC, etc.) to be decoded and re-encoded to JPEG;
            // reject explicitly non-image MIME types (e.g. application/pdf, video/*) upfront via Rust Core.
            if (rawMime.isNotBlank() && rawMime != "application/octet-stream" && !rawMime.startsWith("image/")) {
                if (AiCoreEngine.validateImageAttachment(rawMime, 1L) == "UNSUPPORTED_IMAGE_TYPE") {
                    return@withContext AiImagePrepareResult.UnsupportedType
                }
            }

            val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching {
                    val src = ImageDecoder.createSource(resolver, uri)
                    ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.isMutableRequired = false
                        val w = info.size.width
                        val h = info.size.height
                        val (tw, th) = fitWithin(w, h, maxDimensionPx)
                        if (tw != w || th != h) {
                            decoder.setTargetSize(tw, th)
                        }
                    }
                }.onFailure {
                    Log.w(TAG, "ImageDecoder failed on uri, falling back to BitmapFactory", it)
                }.getOrNull()
            } else {
                null
            }

            val bitmap = decoded ?: run {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                } ?: return@withContext AiImagePrepareResult.Failed("Cannot open image stream.")
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    return@withContext AiImagePrepareResult.Failed("Unreadable image bounds.")
                }

                val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val raw = resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: return@withContext AiImagePrepareResult.Failed("Bitmap decode returned null.")
                applyExifOrientation(context, uri, raw)
            }

            val label = queryDisplayName(context, uri) ?: fallbackLabel
            compressAndValidateBitmap(
                source = bitmap,
                label = label,
                maxDimensionPx = maxDimensionPx,
                maxBytes = maxBytes,
                recycleSourceIfReplaced = true
            )
        } catch (t: Throwable) {
            Log.e(TAG, "decodeAndCompressImage failed", t)
            AiImagePrepareResult.Failed(t.javaClass.simpleName)
        }
    }

    private fun compressAndValidateBitmap(
        source: Bitmap,
        label: String,
        maxDimensionPx: Int,
        maxBytes: Int,
        recycleSourceIfReplaced: Boolean
    ): AiImagePrepareResult {
        val scaled = scaleDownIfNeeded(source, maxDimensionPx)
        if (recycleSourceIfReplaced && scaled !== source && !source.isRecycled) {
            source.recycle()
        }

        var quality = 85
        var jpegBytes = ByteArray(0)
        while (quality >= 55) {
            val out = ByteArrayOutputStream()
            val ok = scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (!ok) {
                if (recycleSourceIfReplaced && !scaled.isRecycled) scaled.recycle()
                return AiImagePrepareResult.Failed("JPEG compression failed.")
            }
            jpegBytes = out.toByteArray()
            if (jpegBytes.size <= maxBytes) break
            quality -= 10
        }

        val validationCode = AiCoreEngine.validateImageAttachment("image/jpeg", jpegBytes.size.toLong())
        if (validationCode == "IMAGE_TOO_LARGE") {
            if (recycleSourceIfReplaced && !scaled.isRecycled) scaled.recycle()
            return AiImagePrepareResult.TooLarge
        }
        if (validationCode != "OK") {
            if (recycleSourceIfReplaced && !scaled.isRecycled) scaled.recycle()
            return AiImagePrepareResult.Failed(validationCode)
        }

        val finalBitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
        if (finalBitmap != null && finalBitmap !== scaled && (recycleSourceIfReplaced || scaled !== source) && !scaled.isRecycled) {
            scaled.recycle()
        }
        val resultBitmap = finalBitmap ?: scaled
        return AiImagePrepareResult.Success(
            AiImageAttachment(
                mimeType = "image/jpeg",
                sizeBytes = jpegBytes.size.toLong(),
                label = label.take(40),
                bitmap = resultBitmap,
                jpegBytes = jpegBytes
            )
        )
    }

    private fun pruneOldCameraCaptures(dir: File) {
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith("ai_photo_") && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    fun stripMarkdownForSpeech(raw: String): String = AiCoreEngine.stripMarkdownForSpeech(raw)

    private fun fitWithin(width: Int, height: Int, maxDim: Int): Pair<Int, Int> {
        val largest = max(width, height)
        if (largest <= maxDim || width <= 0 || height <= 0) return width to height
        val ratio = maxDim.toFloat() / largest.toFloat()
        return (width * ratio).roundToInt().coerceAtLeast(1) to (height * ratio).roundToInt().coerceAtLeast(1)
    }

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
        val (targetW, targetH) = fitWithin(source.width, source.height, maxDim)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    private fun applyExifOrientationFromFile(file: File, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        return rotateBitmapIfNeeded(bitmap, orientation)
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
        return rotateBitmapIfNeeded(bitmap, orientation)
    }

    private fun rotateBitmapIfNeeded(bitmap: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        return runCatching {
            val matrix = Matrix().apply { postRotate(degrees) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap && !bitmap.isRecycled) {
                bitmap.recycle()
            }
            rotated
        }.getOrDefault(bitmap)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()
}

/**
 * Lightweight 16kHz mono AAC/M4A voice recorder stored in app cache for Gemini Audio transcription
 * when OEM devices lack system Google Speech Recognition services.
 */
class AiVoiceRecorderHelper {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null

    fun startRecording(context: Context): Boolean {
        cancelAndCleanup()
        val appCtx = context.applicationContext ?: context
        val dir = File(appCtx.cacheDir, "voice_uploads").apply { mkdirs() }
        val file = File(dir, "ai_voice_${System.currentTimeMillis()}.m4a")
        return runCatching {
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appCtx)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(16_000)
            mr.setAudioEncodingBitRate(32_000)
            mr.setAudioChannels(1)
            mr.setMaxDuration(45_000)
            mr.setMaxFileSize(2L * 1024L * 1024L)
            mr.setOutputFile(file.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr
            outputFile = file
            true
        }.getOrElse { err ->
            Log.e(TAG, "Failed to start audio recording", err)
            runCatching { file.delete() }
            recorder = null
            outputFile = null
            false
        }
    }

    fun stopAndReadBytes(): ByteArray? {
        val mr = recorder
        val file = outputFile
        recorder = null
        outputFile = null
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.reset() }
            runCatching { mr.release() }
        }
        if (file == null || !file.exists() || file.length() <= 0L) {
            runCatching { file?.delete() }
            return null
        }
        return runCatching {
            file.readBytes().takeIf { it.isNotEmpty() && it.size <= 2 * 1024 * 1024 }
        }.getOrNull().also {
            runCatching { file.delete() }
        }
    }

    fun cancelAndCleanup() {
        val mr = recorder
        val file = outputFile
        recorder = null
        outputFile = null
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.reset() }
            runCatching { mr.release() }
        }
        runCatching { file?.delete() }
    }
}
