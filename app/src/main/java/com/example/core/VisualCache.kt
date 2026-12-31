package com.example.core

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.PixelCopy
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Ultra-lightweight, memory-bounded LRU cache for real website favicons
 * and low-res RGB_565 tab preview thumbnails.
 */
object VisualCache {
    // ~1 MB KB-bounded cache for 64x64 ARGB_8888 favicons (~16 KB each)
    private val faviconMem by lazy {
        object : LruCache<String, Bitmap>(1024) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }
    // ~1.6 MB KB-bounded cache for RGB_565 tab thumbnails (~150 KB each)
    private val thumbMem by lazy {
        object : LruCache<Long, Bitmap>(1600) {
            override fun sizeOf(key: Long, value: Bitmap): Int =
                (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }
    private val diskExecutor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "RustLight-VisualCache").apply { isDaemon = true }
        }
    }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val _thumbnailVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    val thumbnailVersion: kotlinx.coroutines.flow.StateFlow<Int> = _thumbnailVersion
    private val _faviconVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    val faviconVersion: kotlinx.coroutines.flow.StateFlow<Int> = _faviconVersion

    internal fun faviconFileName(cleanHost: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cleanHost.toByteArray(Charsets.UTF_8))
        val hex = buildString(24) {
            for (i in 0 until 12) {
                append("%02x".format(digest[i]))
            }
        }
        return "$hex.png"
    }

    fun saveFavicon(context: Context, host: String, icon: Bitmap?) {
        val cleanHost = UrlSanitizer.normalizeHost(host)
        if (cleanHost.isBlank() || icon == null || icon.isRecycled) return
        val scaled = runCatching {
            val targetSize = 64
            if (icon.width > targetSize || icon.height > targetSize) {
                Bitmap.createScaledBitmap(icon, targetSize, targetSize, true)
            } else {
                icon.copy(Bitmap.Config.ARGB_8888, false)
            }
        }.getOrNull() ?: return

        faviconMem.put(cleanHost, scaled)
        _faviconVersion.update { it + 1 }
        val appContext = context.applicationContext
        val fileName = faviconFileName(cleanHost)
        diskExecutor.execute {
            runCatching {
                val dir = File(appContext.cacheDir, "favicons").apply { mkdirs() }
                val file = File(dir, fileName)
                FileOutputStream(file).use { out ->
                    scaled.compress(Bitmap.CompressFormat.PNG, 90, out)
                }
            }
        }
    }

    private val httpClient by lazy {
        SharedHttpPool.client(
            connectTimeoutSecs = 4L,
            readTimeoutSecs = 5L,
            followRedirects = true
        )
    }
    private val inFlightFavicons = ConcurrentHashMap.newKeySet<String>()
    private val failedFetchTimestamps = ConcurrentHashMap<String, Long>()
    private const val FAILED_COOLDOWN_MS = 10 * 60 * 1000L

    fun getFavicon(context: Context, host: String): Bitmap? {
        val cleanHost = UrlSanitizer.normalizeHost(host)
        if (cleanHost.isBlank()) return null
        faviconMem.get(cleanHost)?.let { if (!it.isRecycled) return it }
        return runCatching {
            val dir = File(context.cacheDir, "favicons")
            val primary = File(dir, faviconFileName(cleanHost))
            val file = if (primary.exists()) primary else File(dir, "${cleanHost.hashCode()}.png")
            if (!file.exists()) return null
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            faviconMem.put(cleanHost, bmp)
            bmp
        }.getOrNull()
    }

    suspend fun ensureFavicon(
        context: Context,
        urlOrHost: String,
        forceRetry: Boolean = false
    ): Bitmap? {
        val extracted = UrlSanitizer.extractHost(urlOrHost).ifBlank { urlOrHost }
        val cleanHost = UrlSanitizer.normalizeHost(extracted)
        if (cleanHost.isBlank() || !cleanHost.contains('.')) return null

        getFavicon(context, cleanHost)?.let { return it }

        val now = System.currentTimeMillis()
        if (!forceRetry) {
            val failedAt = failedFetchTimestamps[cleanHost]
            if (failedAt != null && now - failedAt < FAILED_COOLDOWN_MS) return null
        }

        if (!inFlightFavicons.add(cleanHost)) return null
        val appContext = context.applicationContext
        return try {
            withContext(Dispatchers.IO) {
                val targetScheme = if (urlOrHost.startsWith("http://", true)) "http" else "https"
                val baseUrl = "$targetScheme://$cleanHost"

                var found: Bitmap? = tryDownloadBitmap("$baseUrl/favicon.ico")

                if (found == null) {
                    val headHtml = fetchHtmlHead(baseUrl)
                    if (!headHtml.isNullOrBlank()) {
                        val candidates = extractIconCandidates(headHtml, baseUrl)
                        for (candidate in candidates.take(4)) {
                            found = tryDownloadBitmap(candidate)
                            if (found != null) break
                        }
                    }
                }

                if (found == null && !cleanHost.startsWith("www.")) {
                    found = tryDownloadBitmap("$targetScheme://www.$cleanHost/favicon.ico")
                }

                if (found != null) {
                    failedFetchTimestamps.remove(cleanHost)
                    saveFavicon(appContext, cleanHost, found)
                    val cached = getFavicon(appContext, cleanHost)
                    if (cached != null && cached !== found && !found.isRecycled) {
                        found.recycle()
                    }
                    cached ?: found
                } else {
                    if (failedFetchTimestamps.size >= 256) {
                        val cutoff = System.currentTimeMillis() - FAILED_COOLDOWN_MS
                        failedFetchTimestamps.entries.removeIf { it.value < cutoff }
                        if (failedFetchTimestamps.size >= 256) {
                            failedFetchTimestamps.clear()
                        }
                    }
                    failedFetchTimestamps[cleanHost] = System.currentTimeMillis()
                    null
                }
            }
        } finally {
            inFlightFavicons.remove(cleanHost)
        }
    }

    private fun fetchHtmlHead(baseUrl: String): String? = runCatching {
        val req = Request.Builder()
            .url(baseUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val contentType = resp.header("Content-Type").orEmpty()
            if (!contentType.contains("html", ignoreCase = true) && contentType.isNotBlank()) return@use null
            val stream = resp.body?.byteStream() ?: return@use null
            val buf = ByteArray(24 * 1024)
            var total = 0
            while (total < buf.size) {
                val read = stream.read(buf, total, buf.size - total)
                if (read <= 0) break
                total += read
            }
            if (total <= 0) null else String(buf, 0, total, Charsets.UTF_8)
        }
    }.getOrNull()

    private fun tryDownloadBitmap(imageUrl: String): Bitmap? = runCatching {
        if (!imageUrl.startsWith("http://", true) && !imageUrl.startsWith("https://", true)) return null
        val req = Request.Builder()
            .url(imageUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("svg") || contentType.contains("html") || contentType.contains("text/")) {
                return@use null
            }
            val bytes = resp.body?.bytes() ?: return@use null
            if (bytes.isEmpty() || bytes.size > 256 * 1024) return@use null
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            val rawW = boundsOpts.outWidth
            val rawH = boundsOpts.outHeight
            if (rawW < 8 || rawH < 8) return@use null
            var sampleSize = 1
            while ((rawW / sampleSize) > 128 && (rawH / sampleSize) > 128) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return@use null
            if (bmp.width < 8 || bmp.height < 8) {
                bmp.recycle()
                return@use null
            }
            bmp
        }
    }.getOrNull()

    fun extractIconCandidates(htmlHead: String, baseUrl: String): List<String> {
        NativeBridge.extractIconCandidates(htmlHead, baseUrl)?.let { return it }
        val linkRegex = Regex("<link\\b[^>]*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val relRegex = Regex("""rel\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
        val hrefRegex = Regex("""href\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)

        val origin = baseUrl.trimEnd('/')
        val scheme = if (origin.startsWith("http://", true)) "http" else "https"
        val prioritized = mutableListOf<Pair<Int, String>>()

        for (match in linkRegex.findAll(htmlHead)) {
            val tag = match.value
            val relMatch = relRegex.find(tag) ?: continue
            val relVal = (relMatch.groupValues[1].ifEmpty { relMatch.groupValues[2].ifEmpty { relMatch.groupValues[3] } })
                .lowercase()
            val isIcon = relVal.contains("icon")
            if (!isIcon) continue

            val hrefMatch = hrefRegex.find(tag) ?: continue
            val rawHref = (hrefMatch.groupValues[1].ifEmpty { hrefMatch.groupValues[2].ifEmpty { hrefMatch.groupValues[3] } })
                .trim()
            if (rawHref.isBlank() || rawHref.startsWith("data:", true) || rawHref.lowercase().contains(".svg")) continue

            val resolved = when {
                rawHref.startsWith("https://", true) || rawHref.startsWith("http://", true) -> rawHref
                rawHref.startsWith("//") -> "$scheme:$rawHref"
                rawHref.startsWith("/") -> "$origin$rawHref"
                else -> "$origin/$rawHref"
            }

            val priority = when {
                relVal.contains("apple-touch-icon") -> 0
                resolved.lowercase().contains(".png") -> 1
                else -> 2
            }
            prioritized += priority to resolved
        }

        return prioritized.sortedBy { it.first }.map { it.second }.distinct()
    }

    /**
     * Captures a low-res preview using PixelCopy on API 26+ so we never force
     * Chromium into its crash-prone software webView.draw(canvas) path on
     * hardware-accelerated or headless emulators.
     */
    fun captureTabThumbnail(tabId: Long, webView: WebView?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (webView == null || !webView.isAttachedToWindow || !webView.isLaidOut) return
        if (webView.width <= 0 || webView.height <= 0) return

        runCatching {
            val activity = webView.context.findActivity() ?: return@runCatching
            val window = activity.window ?: return@runCatching
            val location = IntArray(2)
            webView.getLocationInWindow(location)
            val srcRect = Rect(
                location[0],
                location[1],
                location[0] + webView.width,
                location[1] + webView.height
            )
            if (srcRect.isEmpty) return@runCatching

            val tw = 220
            val aspect = (webView.height.toFloat() / webView.width.toFloat()).coerceIn(1.0f, 1.8f)
            val th = (tw * aspect).toInt().coerceIn(220, 360)

            val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.RGB_565)
            PixelCopy.request(
                window,
                srcRect,
                bmp,
                { result ->
                    if (result == PixelCopy.SUCCESS) {
                        thumbMem.put(tabId, bmp)
                        _thumbnailVersion.value++
                    } else if (!bmp.isRecycled) {
                        bmp.recycle()
                    }
                },
                mainHandler
            )
        }
    }

    private fun Context.findActivity(): Activity? {
        var ctx: Context? = this
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    fun getThumbnail(tabId: Long): Bitmap? =
        thumbMem.get(tabId)?.takeIf { !it.isRecycled }

    fun removeThumbnail(tabId: Long) {
        if (thumbMem.remove(tabId) != null) {
            _thumbnailVersion.value++
        }
    }

    fun clearThumbnails() {
        thumbMem.evictAll()
        _thumbnailVersion.value++
    }

    fun clearMemoryCaches() {
        thumbMem.evictAll()
        faviconMem.evictAll()
        failedFetchTimestamps.clear()
        inFlightFavicons.clear()
        _thumbnailVersion.value++
        _faviconVersion.value++
    }

    /**
     * Releases transient thumbnail bitmaps, unused favicon bitmaps, and transient network tracking
     * when Raswave enters Deep Freeze idle mode without deleting persisted disk favicons.
     */
    fun enterDeepFreezeCleanup(retainFaviconKb: Int = 128) {
        runCatching {
            thumbMem.evictAll()
            faviconMem.trimToSize(retainFaviconKb.coerceAtLeast(0))
            failedFetchTimestamps.clear()
            inFlightFavicons.clear()
            _thumbnailVersion.value++
            _faviconVersion.value++
        }
    }

    fun thumbnailCacheBytes(): Long = runCatching {
        thumbMem.snapshot().values.sumOf { bmp ->
            if (!bmp.isRecycled) bmp.allocationByteCount.toLong() else 0L
        }
    }.getOrDefault(0L)

    fun faviconMemoryCacheBytes(): Long = runCatching {
        faviconMem.snapshot().values.sumOf { bmp ->
            if (!bmp.isRecycled) bmp.allocationByteCount.toLong() else 0L
        }
    }.getOrDefault(0L)

    fun memoryCacheBytes(): Long = thumbnailCacheBytes() + faviconMemoryCacheBytes()

    fun thumbnailCount(): Int = runCatching { thumbMem.snapshot().size }.getOrDefault(0)

    fun clearAllCaches(context: Context) {
        clearMemoryCaches()
        val appContext = context.applicationContext
        diskExecutor.execute {
            runCatching {
                val dir = File(appContext.cacheDir, "favicons")
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
            }
        }
    }

    fun trimMemoryCaches(maxThumbnails: Int, maxFavicons: Int) {
        runCatching {
            thumbMem.trimToSize((maxThumbnails * 160).coerceAtLeast(0))
            faviconMem.trimToSize((maxFavicons * 20).coerceAtLeast(0))
            _thumbnailVersion.value++
        }
    }

    fun faviconDiskBytes(context: Context): Long =
        faviconDirBytes(File(context.cacheDir, "favicons"))

    internal fun faviconDirBytes(dir: File): Long {
        if (!dir.exists() || !dir.isDirectory) return 0L
        var total = 0L
        dir.listFiles()?.forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    fun pruneFaviconDiskCache(
        context: Context,
        targetMaxBytes: Long = 12L * 1024L * 1024L,
        maxFiles: Int = 250,
        maxAgeSecs: Long = 30L * 24L * 3600L,
        nowEpochSecs: Long = System.currentTimeMillis() / 1000L
    ): Int = pruneFaviconDir(
        dir = File(context.cacheDir, "favicons"),
        targetMaxBytes = targetMaxBytes,
        maxFiles = maxFiles,
        maxAgeSecs = maxAgeSecs,
        nowEpochSecs = nowEpochSecs
    )

    internal fun pruneFaviconDir(
        dir: File,
        targetMaxBytes: Long,
        maxFiles: Int,
        maxAgeSecs: Long,
        nowEpochSecs: Long
    ): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
        if (files.isEmpty()) return 0

        val evictNames = selectFaviconEvictions(
            files = files,
            targetMaxBytes = targetMaxBytes,
            maxFiles = maxFiles,
            maxAgeSecs = maxAgeSecs,
            nowEpochSecs = nowEpochSecs
        )
        if (evictNames.isEmpty()) return 0

        val byName = files.associateBy { it.name }
        var deleted = 0
        evictNames.forEach { name ->
            if (byName[name]?.delete() == true) {
                deleted++
            }
        }
        return deleted
    }

    internal fun selectFaviconEvictions(
        files: List<File>,
        targetMaxBytes: Long,
        maxFiles: Int,
        maxAgeSecs: Long,
        nowEpochSecs: Long
    ): List<String> {
        if (files.isEmpty()) return emptyList()
        val tsv = files.joinToString("\n") { f ->
            val modifiedSecs = (f.lastModified() / 1000L).coerceAtLeast(0L)
            "${f.name}\t${f.length().coerceAtLeast(0L)}\t$modifiedSecs"
        }
        NativeBridge.selectCacheEvictions(
            entriesTsv = tsv,
            targetMaxBytes = targetMaxBytes,
            maxFiles = maxFiles,
            maxAgeSecs = maxAgeSecs,
            nowEpochSecs = nowEpochSecs
        )?.let { return it }

        val ordered = files.sortedBy { it.lastModified() }
        var totalBytes = ordered.sumOf { it.length().coerceAtLeast(0L) }
        var totalCount = ordered.size
        val toEvict = mutableListOf<String>()
        for (f in ordered) {
            val modSecs = (f.lastModified() / 1000L).coerceAtLeast(0L)
            val expired = maxAgeSecs > 0L && nowEpochSecs > modSecs && (nowEpochSecs - modSecs) >= maxAgeSecs
            val overBytes = totalBytes > targetMaxBytes
            val overCount = maxFiles > 0 && totalCount > maxFiles
            if (expired || overBytes || overCount) {
                toEvict += f.name
                totalBytes = (totalBytes - f.length().coerceAtLeast(0L)).coerceAtLeast(0L)
                totalCount = (totalCount - 1).coerceAtLeast(0)
            }
        }
        return toEvict
    }
}
