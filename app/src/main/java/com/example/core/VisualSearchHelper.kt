package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.graphics.ImageDecoder
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File

data class VisualSearchResult(
    val url: String,
    val uploaded: Boolean
)

/**
 * Lightweight, memory-safe visual search helper.
 * Downsamples user-selected or captured images to at most 1024px JPEG on IO before uploading
 * via the shared OkHttp connection pool over strict HTTPS.
 */
object VisualSearchHelper {

    private const val MAX_UPLOAD_DIMENSION = 1024
    private const val JPEG_QUALITY = 82
    private const val LENS_UPLOAD_ENDPOINT = "https://lens.google.com/v3/upload"
    private const val UPLOAD_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private val LENS_RESULT_URL_REGEX = Regex(
        """https://(?:lens\.google\.com/search|www\.google\.com/search)[^"'<>\s\\]*""",
        RegexOption.IGNORE_CASE
    )

    fun fallbackVisualSearchUrl(engine: SearchEngine): String = when (engine) {
        SearchEngine.BING -> "https://www.bing.com/images/search"
        SearchEngine.YANDEX -> "https://yandex.com/images/"
        else -> "https://lens.google.com/"
    }

    fun extractLensResultUrl(responseUrl: String?, bodyHtml: String?): String? {
        if (!responseUrl.isNullOrBlank() &&
            responseUrl.startsWith("https://", ignoreCase = true) &&
            !responseUrl.contains("/v3/upload", ignoreCase = true)
        ) {
            return responseUrl
        }
        if (bodyHtml.isNullOrBlank()) return null
        val match = LENS_RESULT_URL_REGEX.find(bodyHtml)?.value ?: return null
        return match
            .replace("&amp;", "&")
            .replace("\\u003d", "=")
            .replace("\\u0026", "&")
            .takeIf { it.startsWith("https://", ignoreCase = true) }
    }

    fun encodeImageForUpload(context: Context, uri: Uri): ByteArray? {
        val appContext = context.applicationContext
        val bitmap = decodeDownsampled(appContext, uri, MAX_UPLOAD_DIMENSION) ?: return null
        return try {
            val out = ByteArrayOutputStream(64 * 1024)
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            if (ok && out.size() > 0) out.toByteArray() else null
        } catch (_: Throwable) {
            null
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    fun uploadAndResolveSearchUrl(
        context: Context,
        uri: Uri,
        engine: SearchEngine,
        tempCameraFilePath: String? = null
    ): VisualSearchResult {
        val fallback = fallbackVisualSearchUrl(engine)
        val jpegBytes = try {
            encodeImageForUpload(context, uri)
        } finally {
            if (!tempCameraFilePath.isNullOrBlank()) {
                runCatching { File(tempCameraFilePath).delete() }
            }
        }
        if (jpegBytes == null || jpegBytes.isEmpty()) {
            return VisualSearchResult(url = fallback, uploaded = false)
        }

        val client = SharedHttpPool.client(
            connectTimeoutSecs = 10L,
            readTimeoutSecs = 20L,
            writeTimeoutSecs = 20L,
            followRedirects = true,
            followSslRedirects = true
        )
        val requestBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "encoded_image",
                "search.jpg",
                jpegBytes.toRequestBody("image/jpeg".toMediaType())
            )
            .build()
        val request = Request.Builder()
            .url(LENS_UPLOAD_ENDPOINT)
            .header("User-Agent", UPLOAD_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .post(requestBody)
            .build()

        return runCatching {
            client.newCall(request).execute().use { response ->
                val finalUrl = response.request.url.toString()
                val htmlSnippet = if (response.isSuccessful) {
                    response.peekBody(128 * 1024L).string()
                } else {
                    null
                }
                val resolved = extractLensResultUrl(finalUrl, htmlSnippet)
                if (response.isSuccessful && resolved != null) {
                    VisualSearchResult(url = resolved, uploaded = true)
                } else {
                    VisualSearchResult(url = fallback, uploaded = false)
                }
            }
        }.getOrElse {
            VisualSearchResult(url = fallback, uploaded = false)
        }
    }

    private fun decodeDownsampled(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val (tw, th) = WallpaperStore.calculateTargetDimensions(
                        info.size.width,
                        info.size.height,
                        maxDimension
                    )
                    decoder.setTargetSize(tw, th)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = WallpaperStore.calculateInSampleSize(
                        bounds.outWidth,
                        bounds.outHeight,
                        maxDimension
                    )
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            }
        }.getOrNull()
    }
}
