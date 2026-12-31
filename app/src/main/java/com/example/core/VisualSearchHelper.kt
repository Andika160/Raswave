package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebSettings
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
 * via the shared OkHttp connection pool over strict HTTPS, preserving WebView session cookies
 * and User-Agent without pre-consuming the Google Lens 303 redirect.
 */
object VisualSearchHelper {

    private const val MAX_UPLOAD_DIMENSION = 1024
    private const val JPEG_QUALITY = 85
    private const val LENS_UPLOAD_BASE = "https://lens.google.com/v3/upload"
    private const val LENS_ORIGIN = "https://lens.google.com"
    private const val GOOGLE_WEB_URL = "https://www.google.com/"
    private const val UPLOAD_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val LENS_RESULT_URL_REGEX = Regex(
        """https://(?:lens\.google\.com/search|www\.google\.com/search)[^"'<>\s\\]*""",
        RegexOption.IGNORE_CASE
    )

    internal data class EncodedUploadImage(
        val bytes: ByteArray,
        val width: Int,
        val height: Int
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

    internal fun resolveResponseUrl(
        responseCode: Int,
        requestUrl: String,
        locationHeader: String?,
        bodyHtml: String?
    ): String? {
        if (responseCode in listOf(301, 302, 303, 307, 308) && !locationHeader.isNullOrBlank()) {
            val resolved = requestUrl.toHttpUrlOrNull()?.resolve(locationHeader.trim())?.toString()
                ?: locationHeader.trim()
            if (resolved.startsWith("https://", ignoreCase = true) &&
                !resolved.contains("/v3/upload", ignoreCase = true)
            ) {
                return resolved
            }
        }
        if (responseCode in 200..299) {
            return extractLensResultUrl(requestUrl, bodyHtml)
        }
        return null
    }

    internal fun mergeCookieStrings(vararg cookieHeaders: String?): String {
        val merged = LinkedHashMap<String, String>()
        cookieHeaders.forEach { raw ->
            if (raw.isNullOrBlank()) return@forEach
            raw.split(';').forEach { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val name = trimmed.substring(0, eq).trim()
                    if (name.isNotEmpty()) {
                        merged[name] = trimmed
                    }
                }
            }
        }
        return merged.values.joinToString("; ")
    }

    fun encodeImageForUpload(context: Context, uri: Uri): ByteArray? =
        encodeImageForUploadWithDimensions(context, uri)?.bytes

    private fun encodeImageForUploadWithDimensions(
        context: Context,
        uri: Uri
    ): EncodedUploadImage? {
        val appContext = context.applicationContext
        val bitmap = decodeDownsampled(appContext, uri, MAX_UPLOAD_DIMENSION) ?: return null
        return try {
            val out = ByteArrayOutputStream(64 * 1024)
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            val bytes = if (ok && out.size() > 0) out.toByteArray() else null
            bytes?.let { EncodedUploadImage(bytes = it, width = bitmap.width, height = bitmap.height) }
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
        language: AppLanguage = AppLanguage.ENGLISH,
        isPrivate: Boolean = false,
        tempCameraFilePath: String? = null
    ): VisualSearchResult {
        val fallback = fallbackVisualSearchUrl(engine)
        val encoded = try {
            encodeImageForUploadWithDimensions(context, uri)
        } finally {
            if (!tempCameraFilePath.isNullOrBlank()) {
                runCatching { File(tempCameraFilePath).delete() }
            }
        }
        if (encoded == null || encoded.bytes.isEmpty()) {
            return VisualSearchResult(url = fallback, uploaded = false)
        }

        val appContext = context.applicationContext
        val dm = appContext.resources.displayMetrics
        val vpw = (dm.widthPixels / dm.density.coerceAtLeast(1f)).toInt().coerceIn(320, 1440)
        val vph = (dm.heightPixels / dm.density.coerceAtLeast(1f)).toInt().coerceIn(480, 2400)
        val hl = if (language == AppLanguage.INDONESIAN) "id-ID" else "en-US"
        val endpointUrl = buildString {
            append(LENS_UPLOAD_BASE)
            append("?hl=").append(hl)
            append("&re=df")
            append("&st=").append(System.currentTimeMillis())
            append("&vpw=").append(vpw)
            append("&vph=").append(vph)
            append("&ep=gisbubu")
        }

        val userAgent = runCatching {
            WebSettings.getDefaultUserAgent(appContext)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: UPLOAD_USER_AGENT

        val cookieHeader = if (!isPrivate) {
            runCatching {
                val cm = CookieManager.getInstance()
                mergeCookieStrings(
                    cm.getCookie("$LENS_ORIGIN/"),
                    cm.getCookie(GOOGLE_WEB_URL)
                )
            }.getOrNull()
        } else {
            null
        }

        // Never follow redirects server-side: preserve the upload session cookies & let WebView
        // open the returned Google Lens search URL directly with matching UA and cookies.
        val client = SharedHttpPool.client(
            connectTimeoutSecs = 10L,
            readTimeoutSecs = 20L,
            writeTimeoutSecs = 20L,
            followRedirects = false,
            followSslRedirects = false
        )
        val requestBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "encoded_image",
                "search.jpg",
                encoded.bytes.toRequestBody("image/jpeg".toMediaType())
            )
            .addFormDataPart(
                "processed_image_dimensions",
                "${encoded.width},${encoded.height}"
            )
            .build()
        val requestBuilder = Request.Builder()
            .url(endpointUrl)
            .header("User-Agent", userAgent)
            .header("Origin", LENS_ORIGIN)
            .header("Referer", "$LENS_ORIGIN/")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", language.acceptLanguageHeader)
        if (!cookieHeader.isNullOrBlank()) {
            requestBuilder.header("Cookie", cookieHeader)
        }
        val request = requestBuilder.post(requestBody).build()

        return runCatching {
            client.newCall(request).execute().use { response ->
                val setCookies = response.headers("Set-Cookie")
                if (!isPrivate && setCookies.isNotEmpty()) {
                    runCatching {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        setCookies.forEach { cookie ->
                            cm.setCookie("$LENS_ORIGIN/", cookie)
                            cm.setCookie(GOOGLE_WEB_URL, cookie)
                        }
                        cm.flush()
                    }
                }
                val location = response.header("Location")
                val bodySnippet = if (response.isSuccessful) {
                    response.peekBody(128 * 1024L).string()
                } else {
                    null
                }
                val resolved = resolveResponseUrl(
                    responseCode = response.code,
                    requestUrl = response.request.url.toString(),
                    locationHeader = location,
                    bodyHtml = bodySnippet
                )
                if (resolved != null) {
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
                val orientation = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        ExifInterface(stream).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    } ?: ExifInterface.ORIENTATION_NORMAL
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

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
                val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                } ?: return null
                applyExifOrientation(raw, orientation)
            }
        }.getOrNull()
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated != bitmap && !bitmap.isRecycled) {
                bitmap.recycle()
            }
            rotated
        }.getOrDefault(bitmap)
    }
}
