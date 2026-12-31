package com.example.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.example.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class DownloadTransferMetrics(
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val avgSpeedBytesPerSec: Long = 0L,
    val peakSpeedBytesPerSec: Long = 0L,
    val activeConnections: Int = 1,
    val connectionLabel: String = "",
    val firstByteLatencyMs: Long = -1L,
    val retryCount: Int = 0,
    val isRetrying: Boolean = false
)

/**
 * Adaptive OkHttp download manager with:
 * - Rust-backed policy, segment planner, Content-Range validator, and retry backoff
 * - Segmented 2–4 connection parallel HTTP Range downloads with strict 206 & ETag/Last-Modified validation
 * - Automatic single-connection fallback on non-Range, 429/503 limiting, or validator mismatch
 * - Streaming merge with single-pass SHA-256 verification and pre-flight free-space checks
 * - Priority queue, dynamic network-aware concurrency, Pause All / Resume All / Retry Failed
 * - Atomic sidecar resume metadata persisting across app restarts
 */
class AppDownloadManager(
    private val context: Context,
    private val downloadDao: DownloadDao,
    private val scope: CoroutineScope,
    private val onDownloadCompleted: ((localPath: String, fileName: String, mimeType: String) -> Unit)? = null,
    private val isIndonesianProvider: () -> Boolean = { false },
    private val lowRamModeProvider: () -> Boolean = { false },
    customHttpClient: OkHttpClient? = null,
    private val networkTierProviderOverride: (() -> DownloadNetworkTier)? = null,
    private val availableSpaceProviderOverride: ((String) -> Long)? = null,
    internal val allowLoopbackHttpForTests: Boolean = false,
    internal val forceSingleConnection: Boolean = false
) {
    private data class QueuedDownload(
        val id: Long,
        val url: String,
        val fileName: String,
        val targetPathOrUri: String,
        val mimeType: String,
        val resume: Boolean,
        val priority: DownloadPriority,
        val enqueuedSeq: Long
    )

    internal data class DownloadRequestMeta(
        val userAgent: String? = null,
        val referer: String? = null,
        val isPrivate: Boolean = false
    )

    private val httpClient: OkHttpClient = customHttpClient ?: SharedHttpPool.downloadClient(
        connectTimeoutSecs = 15L,
        readTimeoutSecs = 45L,
        writeTimeoutSecs = 30L,
        pingIntervalSecs = 20L
    )

    internal val metadataStore = DownloadMetadataStore(context)
    private val networkMonitor = DownloadNetworkMonitor(context) { _ ->
        synchronized(queueLock) { drainQueueLocked() }
    }

    private val queueLock = Any()
    private val queueSeq = AtomicLong(0L)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val pendingQueue = mutableListOf<QueuedDownload>()
    private val pausedFlags = ConcurrentHashMap<Long, Boolean>()
    private val priorities = ConcurrentHashMap<Long, DownloadPriority>()
    private val liveProgress = ConcurrentHashMap<Long, Pair<Long, Long>>()
    private val requestMeta = ConcurrentHashMap<Long, DownloadRequestMeta>()

    private val _downloadMetrics = MutableStateFlow<Map<Long, DownloadTransferMetrics>>(emptyMap())
    val downloadMetrics: StateFlow<Map<Long, DownloadTransferMetrics>> = _downloadMetrics.asStateFlow()

    private val _networkTier = MutableStateFlow(DownloadNetworkTier.WIFI)
    val networkTier: StateFlow<DownloadNetworkTier> = _networkTier.asStateFlow()

    private val channelId = "rustlight_downloads"

    private val transferEngine = AdaptiveDownloadTransfer(
        context = context,
        httpClient = httpClient,
        metadataStore = metadataStore,
        networkTierProvider = { currentNetworkTier() },
        lowRamModeProvider = lowRamModeProvider,
        availableSpaceProvider = { path -> queryAvailableSpaceBytes(path) },
        allowLoopbackHttpForTests = allowLoopbackHttpForTests,
        forceSingleConnection = forceSingleConnection,
        maxRedirects = MAX_REDIRECTS,
        dbEmitIntervalMs = DB_EMIT_INTERVAL_MS,
        dbEmitByteDelta = DB_EMIT_BYTE_DELTA,
        uiEmitIntervalMs = UI_EMIT_INTERVAL_MS,
        notifEmitIntervalMs = NOTIF_EMIT_INTERVAL_MS,
        isPaused = { id -> pausedFlags[id] == true },
        onLocalPathChanged = { id, path -> downloadDao.updateLocalPath(id, path) },
        onProgress = { id, downloaded, total, metrics, persistDb, notify ->
            liveProgress[id] = downloaded to total
            if (metrics != null) {
                setLiveMetrics(id, metrics)
            }
            if (persistDb) {
                downloadDao.updateProgress(id, downloaded, total, "DOWNLOADING")
            }
            if (notify) {
                val activeName = activeFileNames[id].orEmpty()
                if (activeName.isNotBlank()) {
                    notifyProgress(id.toInt(), activeName, downloaded, total, metrics)
                }
            }
        }
    )

    private val activeFileNames = ConcurrentHashMap<Long, String>()

    init {
        ensureNotificationChannel()
        if (networkTierProviderOverride == null) {
            networkMonitor.register()
        }
        _networkTier.value = currentNetworkTier()
    }

    fun release() {
        networkMonitor.unregister()
        synchronized(queueLock) {
            pendingQueue.clear()
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
        }
    }

    private fun currentNetworkTier(): DownloadNetworkTier {
        val tier = networkTierProviderOverride?.invoke() ?: networkMonitor.currentTier()
        _networkTier.value = tier
        return tier
    }

    private fun currentMaxConcurrentDownloads(): Int {
        return DownloadEnginePolicy.recommendPolicy(
            fileSizeBytes = 0L,
            acceptsRange = false,
            hasValidator = false,
            networkTier = currentNetworkTier(),
            lowRamMode = lowRamModeProvider()
        ).maxParallelDownloads.coerceIn(1, MAX_CONCURRENT_DOWNLOADS)
    }

    private fun queryAvailableSpaceBytes(targetPathOrUri: String): Long {
        availableSpaceProviderOverride?.let { return it(targetPathOrUri) }
        return runCatching {
            when {
                targetPathOrUri == PUBLIC_MEDIASTORE_DOWNLOADS || targetPathOrUri.startsWith("content://") ->
                    Environment.getExternalStorageDirectory().usableSpace
                else -> {
                    val f = File(targetPathOrUri)
                    val dir = f.parentFile ?: f
                    if (!dir.exists()) dir.mkdirs()
                    dir.usableSpace
                }
            }
        }.getOrDefault(Long.MAX_VALUE)
    }

    private fun isUrlAllowedForEngine(rawUrl: String): Boolean {
        if (isAllowedDownloadUrl(rawUrl)) return true
        if (!allowLoopbackHttpForTests) return false
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
        return parsed.scheme.equals("http", ignoreCase = true) &&
            (parsed.host == "127.0.0.1" || parsed.host.equals("localhost", ignoreCase = true))
    }

    private fun setLiveMetrics(id: Long, metrics: DownloadTransferMetrics) {
        _downloadMetrics.update { current -> current + (id to metrics) }
    }

    private fun clearLiveMetrics(id: Long) {
        _downloadMetrics.update { current -> if (current.containsKey(id)) current - id else current }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                channelId,
                "Raswave Downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    fun availableStorageLocations(
        customTreeUri: String = "",
        customFolderLabel: String = ""
    ): List<DownloadStorageOption> {
        val options = mutableListOf<DownloadStorageOption>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val primaryFree = runCatching {
                Environment.getExternalStorageDirectory().usableSpace
            }.getOrDefault(0L)
            options.add(
                DownloadStorageOption(
                    id = "public_downloads",
                    label = "Download",
                    freeSpaceLabel = listOfNotNull(
                        "/Download",
                        formatFreeSpace(primaryFree).takeIf { it.isNotBlank() }
                    ).joinToString(" · "),
                    path = PUBLIC_MEDIASTORE_DOWNLOADS
                )
            )
        } else {
            @Suppress("DEPRECATION")
            val pubDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val fallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(context.filesDir, "downloads")
            val primaryDir = if (pubDir != null && (pubDir.exists() || pubDir.mkdirs()) && pubDir.canWrite()) {
                pubDir
            } else {
                fallbackDir.apply { if (!exists()) mkdirs() }
            }
            options.add(
                DownloadStorageOption(
                    id = "public_downloads",
                    label = "Download",
                    freeSpaceLabel = formatFreeSpace(primaryDir.usableSpace),
                    path = primaryDir.absolutePath
                )
            )
        }

        detectSdCardDownloadOption()?.let { options.add(it) }

        if (customTreeUri.isNotBlank() && hasPersistedTreePermission(customTreeUri)) {
            options.add(
                DownloadStorageOption(
                    id = "custom_saf",
                    label = customFolderLabel.ifBlank { extractFolderDisplayName(customTreeUri) },
                    freeSpaceLabel = "Custom Folder",
                    path = customTreeUri
                )
            )
        }

        return options
    }

    private fun detectSdCardDownloadOption(): DownloadStorageOption? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sm = context.getSystemService(StorageManager::class.java)
            val removableVol = sm?.storageVolumes?.firstOrNull {
                it.isRemovable && it.state == Environment.MEDIA_MOUNTED
            }
            val volDir = removableVol?.directory
            if (volDir != null) {
                val sdDownload = File(volDir, Environment.DIRECTORY_DOWNLOADS)
                if ((sdDownload.exists() || sdDownload.mkdirs()) && sdDownload.canWrite()) {
                    return DownloadStorageOption(
                        id = "sd_card_download",
                        label = "SD Card (Download)",
                        freeSpaceLabel = listOfNotNull(
                            "/SDCard/Download",
                            formatFreeSpace(sdDownload.usableSpace).takeIf { it.isNotBlank() }
                        ).joinToString(" · "),
                        path = sdDownload.absolutePath
                    )
                }
            }
        }

        val externalDirs = context.getExternalFilesDirs(Environment.DIRECTORY_DOWNLOADS)
        for (index in 1 until externalDirs.size) {
            val dir = externalDirs[index] ?: continue
            if (Environment.getExternalStorageState(dir) == Environment.MEDIA_MOUNTED) {
                if (!dir.exists()) dir.mkdirs()
                return DownloadStorageOption(
                    id = "sd_card_$index",
                    label = "SD Card (Download)",
                    freeSpaceLabel = formatFreeSpace(dir.usableSpace),
                    path = dir.absolutePath
                )
            }
        }
        return null
    }

    private fun hasPersistedTreePermission(treeUriString: String): Boolean {
        val target = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return false
        return context.contentResolver.persistedUriPermissions.any {
            it.uri == target && it.isWritePermission
        }
    }

    fun guessFileName(url: String, contentDisposition: String?, mimeType: String?): String =
        Companion.guessFileName(url, contentDisposition, mimeType)

    fun sanitizeFileName(raw: String): String =
        Companion.sanitizeFileName(raw)

    fun getPriority(downloadId: Long): DownloadPriority =
        priorities[downloadId] ?: metadataStore.load(downloadId)?.priority ?: DownloadPriority.NORMAL

    fun setPriority(item: DownloadEntity, priority: DownloadPriority) {
        priorities[item.id] = priority
        scope.launch(Dispatchers.IO) {
            val existing = metadataStore.load(item.id)
            if (existing != null) {
                metadataStore.save(existing.copy(priority = priority))
            } else {
                metadataStore.save(
                    DownloadResumeMeta(
                        downloadId = item.id,
                        url = item.url,
                        totalBytes = item.totalBytes,
                        priority = priority
                    )
                )
            }
            synchronized(queueLock) {
                val idx = pendingQueue.indexOfFirst { it.id == item.id }
                if (idx >= 0) {
                    val updated = pendingQueue.removeAt(idx).copy(priority = priority)
                    pendingQueue.add(updated)
                    sortPendingLocked()
                }
            }
        }
    }

    companion object {
        const val PUBLIC_MEDIASTORE_DOWNLOADS = "mediastore://downloads"
        const val MAX_CONCURRENT_DOWNLOADS = 3
        private const val DB_EMIT_INTERVAL_MS = 750L
        private const val DB_EMIT_BYTE_DELTA = 256L * 1024L
        private const val UI_EMIT_INTERVAL_MS = 400L
        private const val NOTIF_EMIT_INTERVAL_MS = 800L
        private const val MAX_REDIRECTS = 5
        const val MAX_INLINE_DATA_BYTES = 25 * 1024 * 1024L
        const val MAX_BLOB_DOWNLOAD_BYTES = 64 * 1024 * 1024L

        data class ParsedDataDownload(
            val bytes: ByteArray,
            val mimeType: String
        )

        enum class DownloadCategory {
            ALL,
            APPS,
            DOCUMENTS,
            MEDIA,
            ARCHIVES,
            OTHER
        }

        fun categorizeFile(fileName: String, mimeType: String = ""): DownloadCategory {
            val lowerName = fileName.lowercase(java.util.Locale.ROOT)
            val ext = lowerName.substringAfterLast('.', "")
            val mime = mimeType.lowercase(java.util.Locale.ROOT)
            return when {
                ext in setOf("apk", "xapk", "apks", "apkm", "aab") ||
                    mime == "application/vnd.android.package-archive" ||
                    mime.contains("apkpure.xapk") -> DownloadCategory.APPS
                ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "md", "epub", "rtf") ||
                    mime == "application/pdf" ||
                    mime.startsWith("text/") ||
                    mime.contains("officedocument") ||
                    mime.contains("msword") -> DownloadCategory.DOCUMENTS
                ext in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic", "mp3", "m4a", "wav", "ogg", "flac", "mp4", "mkv", "webm", "mov", "avi") ||
                    mime.startsWith("image/") ||
                    mime.startsWith("audio/") ||
                    mime.startsWith("video/") -> DownloadCategory.MEDIA
                ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz") ||
                    mime.contains("zip") ||
                    mime.contains("rar") ||
                    mime.contains("7z") ||
                    mime.contains("tar") ||
                    mime.contains("gzip") -> DownloadCategory.ARCHIVES
                else -> DownloadCategory.OTHER
            }
        }

        fun formatBytesShort(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L)
            NativeBridge.formatBytes(safe)?.let { return it }
            if (safe < 1024L) return "$safe B"
            val kb = safe / 1024.0
            if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
            return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
        }

        fun computeMetrics(
            prevSpeedBps: Long,
            deltaBytes: Long,
            elapsedMs: Long,
            downloadedBytes: Long,
            totalBytes: Long
        ): DownloadTransferMetrics {
            NativeBridge.computeDownloadMetrics(
                prevSpeedBps = prevSpeedBps,
                deltaBytes = deltaBytes,
                elapsedMs = elapsedMs,
                downloadedBytes = downloadedBytes,
                totalBytes = totalBytes
            )?.let { return DownloadTransferMetrics(it.speedBytesPerSec, it.etaSeconds) }

            val safePrev = prevSpeedBps.coerceAtLeast(0L)
            val speed = if (elapsedMs <= 0L) {
                safePrev
            } else {
                val instant = (deltaBytes.coerceAtLeast(0L) * 1000L) / elapsedMs
                if (safePrev == 0L) instant else ((instant * 35L) + (safePrev * 65L)) / 100L
            }
            val eta = when {
                totalBytes <= 0L || speed <= 0L -> -1L
                downloadedBytes >= totalBytes -> 0L
                else -> (totalBytes - downloadedBytes + speed - 1L) / speed
            }
            return DownloadTransferMetrics(speedBytesPerSec = speed, etaSeconds = eta)
        }

        fun formatEta(etaSeconds: Long, isIndonesian: Boolean): String {
            if (etaSeconds < 0L) return ""
            NativeBridge.formatEtaSeconds(etaSeconds, isIndonesian)?.takeIf { it.isNotBlank() }?.let { return it }
            if (etaSeconds < 60L) {
                return if (isIndonesian) "${etaSeconds}d" else "${etaSeconds}s"
            }
            if (etaSeconds < 3600L) {
                val mins = etaSeconds / 60L
                val secs = etaSeconds % 60L
                return if (secs > 0L) {
                    if (isIndonesian) "${mins}m ${secs}d" else "${mins}m ${secs}s"
                } else {
                    "${mins}m"
                }
            }
            val hours = etaSeconds / 3600L
            val mins = (etaSeconds % 3600L) / 60L
            return if (mins > 0L) {
                if (isIndonesian) "${hours}j ${mins}m" else "${hours}h ${mins}m"
            } else if (isIndonesian) {
                "${hours}j"
            } else {
                "${hours}h"
            }
        }

        fun formatSpeedAndEta(metrics: DownloadTransferMetrics, isIndonesian: Boolean): String {
            if (metrics.speedBytesPerSec <= 0L) return ""
            val speedText = "${formatBytesShort(metrics.speedBytesPerSec)}/s"
            return if (metrics.etaSeconds >= 0L) {
                val etaText = formatEta(metrics.etaSeconds, isIndonesian)
                if (isIndonesian) "$speedText · sisa $etaText" else "$speedText · $etaText left"
            } else {
                speedText
            }
        }

        fun isAllowedDownloadUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (!trimmed.startsWith("https://", ignoreCase = true)) return false
            val parsed = trimmed.toHttpUrlOrNull() ?: return false
            return parsed.isHttps && parsed.host.isNotBlank()
        }

        /**
         * Returns true only for HTTPS-origin `blob:` URLs (`blob:https://host/...`),
         * preserving Raswave's HTTPS-only policy while enabling modern web app downloads
         * (e.g., ChatGPT, Claude, Gemini, GitHub, PDF/Markdown exporters).
         */
        fun isBlobDownloadUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (!trimmed.startsWith("blob:", ignoreCase = true)) return false
            val inner = trimmed.substring(5).trim()
            return isAllowedDownloadUrl(inner)
        }

        fun isDataDownloadUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (!trimmed.startsWith("data:", ignoreCase = true)) return false
            return trimmed.indexOf(',') > 4
        }

        fun isSupportedDownloadUrl(rawUrl: String): Boolean =
            isAllowedDownloadUrl(rawUrl) || isBlobDownloadUrl(rawUrl) || isDataDownloadUrl(rawUrl)

        fun sanitizeInlineDisplayUrl(rawUrl: String, resolvedMime: String): String {
            val trimmed = rawUrl.trim()
            return when {
                trimmed.startsWith("data:", ignoreCase = true) -> "data:${resolvedMime.ifBlank { "application/octet-stream" }};inline"
                trimmed.startsWith("blob:", ignoreCase = true) -> trimmed.take(240)
                else -> trimmed
            }
        }

        fun extractDataUrlMimeType(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            if (!trimmed.startsWith("data:", ignoreCase = true)) return null
            val commaIdx = trimmed.indexOf(',')
            if (commaIdx <= 4) return null
            val header = trimmed.substring(5, commaIdx)
            val mime = header.substringBefore(';').trim().lowercase(java.util.Locale.ROOT)
            return mime.takeIf { it.contains('/') && it.length <= 128 }
        }

        private val Base64AlphabetRegex = Regex("""^[A-Za-z0-9+/]+={0,2}$""")

        fun parseDataDownloadUrl(rawUrl: String, maxBytes: Long = MAX_INLINE_DATA_BYTES): ParsedDataDownload? {
            val trimmed = rawUrl.trim()
            if (!trimmed.startsWith("data:", ignoreCase = true)) return null
            val commaIdx = trimmed.indexOf(',')
            if (commaIdx <= 4) return null
            val header = trimmed.substring(5, commaIdx)
            val payload = trimmed.substring(commaIdx + 1)
            val parts = header.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            val isBase64 = parts.any { it.equals("base64", ignoreCase = true) }
            val mimeType = parts.firstOrNull { it.contains('/') }
                ?.lowercase(java.util.Locale.ROOT)
                ?: "text/plain"

            val bytes = runCatching {
                if (isBase64) {
                    val cleaned = payload.filterNot { it.isWhitespace() }
                    if (cleaned.isEmpty() || !Base64AlphabetRegex.matches(cleaned)) return null
                    val estimatedSize = (cleaned.length.toLong() * 3L) / 4L
                    if (estimatedSize > maxBytes) return null
                    Base64.decode(cleaned, Base64.DEFAULT)
                } else {
                    if (payload.length.toLong() > maxBytes * 3L) return null
                    val decoded = java.net.URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8")
                    decoded.toByteArray(Charsets.UTF_8)
                }
            }.getOrNull() ?: return null

            if (bytes.size.toLong() > maxBytes) return null
            return ParsedDataDownload(bytes = bytes, mimeType = mimeType)
        }

        fun computeSha256Hex(input: InputStream): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(16 * 1024)
            var read = input.read(buf)
            while (read != -1) {
                md.update(buf, 0, read)
                read = input.read(buf)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun extractFolderDisplayName(treeUriString: String): String {
            return runCatching {
                val uri = Uri.parse(treeUriString)
                val docId = DocumentsContract.getTreeDocumentId(uri)
                val sub = docId.substringAfter(':', docId).trim('/')
                when {
                    docId.startsWith("primary:", true) && sub.isBlank() -> "Internal Storage"
                    docId.startsWith("primary:", true) -> sub.substringAfterLast('/')
                        .ifBlank { sub }
                    sub.isBlank() -> "SD Card"
                    else -> "SD Card/${sub.substringAfterLast('/')}"
                }
            }.getOrDefault("Custom Folder")
        }

        private val KnownExtensions = setOf(
            "apk", "xapk", "apks", "apkm", "aab", "obb", "jar",
            "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso",
            "pdf", "epub", "mobi", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf", "md",
            "html", "htm", "json", "xml", "yaml", "yml",
            "jpg", "jpeg", "png", "webp", "gif", "svg", "bmp", "ico", "heic", "avif",
            "mp4", "mkv", "webm", "avi", "mov", "wmv", "flv", "m3u8", "ogv",
            "mp3", "m4a", "wav", "flac", "ogg", "opus", "aac",
            "exe", "msi", "dmg", "deb", "rpm", "sh", "bin"
        )

        private val ContentDispositionUtf8Regex = Regex(
            """filename\*\s*=\s*(?:UTF-8|utf-8)'[^']*'([^;\r\n]+)""",
            RegexOption.IGNORE_CASE
        )
        private val ContentDispositionQuotedRegex = Regex(
            """filename\s*=\s*"([^"]+)"""",
            RegexOption.IGNORE_CASE
        )
        private val ContentDispositionPlainRegex = Regex(
            """filename\s*=\s*([^;\r\n]+)""",
            RegexOption.IGNORE_CASE
        )

        fun guessFileName(url: String, contentDisposition: String?, mimeType: String?): String {
            val isBlobOrData = url.trim().startsWith("blob:", ignoreCase = true) ||
                url.trim().startsWith("data:", ignoreCase = true)
            val effectiveMime = mimeType?.takeIf { it.isNotBlank() }
                ?: if (url.trim().startsWith("data:", ignoreCase = true)) extractDataUrlMimeType(url) else null

            if (!isBlobOrData) {
                NativeBridge.guessFileName(url, contentDisposition, effectiveMime)?.let { return it }
            }
            var candidate = extractFromContentDisposition(contentDisposition)

            if (!isBlobOrData && candidate.isNullOrBlank()) {
                val pathPart = url.substringBefore('?').substringBefore('#')
                val lastSeg = pathPart.substringAfterLast('/', "").trim()
                if (lastSeg.isNotBlank() && lastSeg.lowercase() !in setOf("download", "get", "b", "file", "index", "apk", "xapk")) {
                    candidate = decodePercentOnly(lastSeg)
                }
            }

            if (!isBlobOrData && candidate.isNullOrBlank() && url.contains('?')) {
                val query = url.substringAfter('?').substringBefore('#')
                for (pair in query.split('&')) {
                    val key = pair.substringBefore('=').lowercase()
                    if (key in setOf("filename", "fn", "name", "file")) {
                        val value = decodePercentOnly(pair.substringAfter('=', "")).trim()
                        if (value.isNotBlank()) {
                            candidate = value
                            break
                        }
                    }
                }
            }

            val baseName = sanitizeFileName(candidate.orEmpty())
            val extLower = baseName.substringAfterLast('.', "").lowercase()
            val hasKnownExt = baseName.contains('.') && extLower in KnownExtensions

            if (hasKnownExt) return baseName

            val mimeExt = resolveExtensionFromMime(effectiveMime)
            val urlHintExt = if (isBlobOrData) null else resolveExtensionHintFromUrl(url)
            val bestExt = mimeExt ?: urlHintExt

            return when {
                bestExt != null && !baseName.lowercase().endsWith(".$bestExt") -> "$baseName.$bestExt"
                else -> baseName
            }
        }

        private fun extractFromContentDisposition(cd: String?): String? {
            if (cd.isNullOrBlank()) return null
            val raw = ContentDispositionUtf8Regex.find(cd)?.groupValues?.getOrNull(1)
                ?: ContentDispositionQuotedRegex.find(cd)?.groupValues?.getOrNull(1)
                ?: ContentDispositionPlainRegex.find(cd)?.groupValues?.getOrNull(1)?.trim()?.trim('"', '\'')
                ?: return null
            val decoded = decodePercentOnly(raw).trim()
            return decoded.substringAfterLast('/').substringAfterLast('\\').takeIf { it.isNotBlank() }
        }

        private fun decodePercentOnly(input: String): String {
            if (!input.contains('%')) return input
            return runCatching {
                java.net.URLDecoder.decode(input.replace("+", "%2B"), "UTF-8")
            }.getOrDefault(input)
        }

        private fun resolveExtensionFromMime(mimeType: String?): String? {
            val clean = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            if (clean.isBlank() || clean == "application/octet-stream" || clean == "binary/octet-stream") {
                return null
            }
            val mapped = when (clean) {
                "application/vnd.android.package-archive" -> "apk"
                "application/vnd.apkpure.xapk", "application/x-xapk", "application/xapk-package-archive" -> "xapk"
                "application/x-apkm" -> "apkm"
                "application/x-apks" -> "apks"
                "application/pdf" -> "pdf"
                "application/zip", "application/x-zip-compressed" -> "zip"
                "application/x-rar-compressed", "application/vnd.rar" -> "rar"
                "application/x-7z-compressed" -> "7z"
                "application/gzip", "application/x-gzip" -> "gz"
                "application/json" -> "json"
                "application/xml", "text/xml" -> "xml"
                "application/yaml", "application/x-yaml", "text/yaml", "text/x-yaml" -> "yaml"
                "text/markdown", "text/x-markdown" -> "md"
                "text/csv" -> "csv"
                "text/html" -> "html"
                "text/plain" -> "txt"
                "image/svg+xml" -> "svg"
                "image/jpeg" -> "jpg"
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                "video/mp4" -> "mp4"
                "video/webm" -> "webm"
                "audio/mpeg" -> "mp3"
                "audio/mp4" -> "m4a"
                "audio/ogg" -> "ogg"
                else -> runCatching {
                    MimeTypeMap.getSingleton()?.getExtensionFromMimeType(clean)
                }.getOrNull()
            }
            return mapped?.lowercase()?.takeIf { it.isNotBlank() && it != "bin" }
        }

        private fun resolveExtensionHintFromUrl(url: String): String? {
            val lower = url.lowercase()
            return when {
                lower.contains("/xapk/") || lower.contains("type=xapk") -> "xapk"
                lower.contains("/apk/") || lower.contains("type=apk") -> "apk"
                lower.contains("/apkm/") -> "apkm"
                lower.contains("/apks/") -> "apks"
                else -> null
            }
        }

        fun resolveMimeForFileName(fileName: String, fallbackMime: String?): String {
            NativeBridge.resolveMimeForFileName(fileName, fallbackMime)?.let { return it }
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return when (ext) {
                "apk" -> "application/vnd.android.package-archive"
                "xapk" -> "application/vnd.apkpure.xapk"
                "pdf" -> "application/pdf"
                "zip" -> "application/zip"
                "md" -> "text/markdown"
                "csv" -> "text/csv"
                "svg" -> "image/svg+xml"
                else -> fallbackMime?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                    ?: MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext)
                    ?: "application/octet-stream"
            }
        }

        fun sanitizeFileName(raw: String): String {
            val cleaned = raw.trim()
                .replace("..", "_")
                .replace('/', '_')
                .replace('\\', '_')
                .replace(Regex("[^a-zA-Z0-9._+()\\- ]"), "_")
                .trim('.', ' ')
            return cleaned.ifBlank { "download_${System.currentTimeMillis()}" }.take(120)
        }
    }

    fun enqueue(
        url: String,
        contentDisposition: String?,
        mimeType: String?,
        customFileName: String? = null,
        targetDirPath: String? = null,
        estimatedSizeBytes: Long = 0L,
        userAgent: String? = null,
        referer: String? = null,
        isPrivate: Boolean = false,
        priority: DownloadPriority = DownloadPriority.NORMAL
    ): String? {
        val safeUrl = url.trim()
        if (!isUrlAllowedForEngine(safeUrl)) return null

        val chosenName = if (!customFileName.isNullOrBlank()) {
            sanitizeFileName(customFileName)
        } else {
            guessFileName(safeUrl, contentDisposition, mimeType)
        }
        val resolvedMime = resolveMimeForFileName(chosenName, mimeType)
        val storageTarget = resolveStorageTarget(targetDirPath)

        val initialLocalPath = when {
            storageTarget == PUBLIC_MEDIASTORE_DOWNLOADS -> PUBLIC_MEDIASTORE_DOWNLOADS
            storageTarget.startsWith("content://") -> storageTarget
            else -> {
                val dir = File(storageTarget).apply { if (!exists()) mkdirs() }
                resolveUniqueFile(dir, chosenName).absolutePath
            }
        }

        scope.launch(Dispatchers.IO) {
            val id = downloadDao.insert(
                DownloadEntity(
                    fileName = chosenName,
                    url = safeUrl,
                    localPath = initialLocalPath,
                    mimeType = resolvedMime,
                    totalBytes = estimatedSizeBytes.coerceAtLeast(0L),
                    status = "QUEUED"
                )
            )
            priorities[id] = priority
            requestMeta[id] = DownloadRequestMeta(
                userAgent = userAgent?.takeIf { it.isNotBlank() },
                referer = referer?.takeIf { it.startsWith("https://", ignoreCase = true) },
                isPrivate = isPrivate
            )
            enqueueOrStart(
                QueuedDownload(
                    id = id,
                    url = safeUrl,
                    fileName = chosenName,
                    targetPathOrUri = initialLocalPath,
                    mimeType = resolvedMime,
                    resume = false,
                    priority = priority,
                    enqueuedSeq = queueSeq.incrementAndGet()
                )
            )
        }
        return chosenName
    }

    /**
     * Saves a locally staged file (captured from a `blob:` URL inside WebView) into the
     * user's configured Downloads destination, records it in Room, posts completion
     * notification, and deletes the temporary staging file afterwards.
     */
    fun saveStagedFile(
        stagedFilePath: String,
        sourceUrl: String,
        fileName: String,
        mimeType: String?,
        targetDirPath: String? = null
    ): String? {
        val stagedFile = File(stagedFilePath)
        if (!stagedFile.exists()) return null
        val chosenName = sanitizeFileName(fileName)
        val resolvedMime = resolveMimeForFileName(chosenName, mimeType)
        val displayUrl = sanitizeInlineDisplayUrl(sourceUrl, resolvedMime)
        val storageTarget = resolveStorageTarget(targetDirPath)
        val totalBytes = stagedFile.length().coerceAtLeast(0L)

        scope.launch(Dispatchers.IO) {
            persistInlineStream(
                displayUrl = displayUrl,
                chosenName = chosenName,
                resolvedMime = resolvedMime,
                storageTarget = storageTarget,
                expectedBytes = totalBytes,
                openSource = { stagedFile.inputStream() },
                cleanup = { runCatching { stagedFile.delete() } }
            )
        }
        return chosenName
    }

    /**
     * Decodes a `data:` URI (base64 or UTF-8 text) and saves it to Downloads without
     * using OkHttp or storing huge inline payloads in the Room database.
     */
    fun saveDataUrl(
        dataUrl: String,
        contentDisposition: String?,
        mimeType: String?,
        customFileName: String? = null,
        targetDirPath: String? = null
    ): String? {
        val parsed = parseDataDownloadUrl(dataUrl) ?: return null
        val effectiveMime = mimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: parsed.mimeType
        val chosenName = if (!customFileName.isNullOrBlank()) {
            sanitizeFileName(customFileName)
        } else {
            guessFileName(dataUrl, contentDisposition, effectiveMime)
        }
        val resolvedMime = resolveMimeForFileName(chosenName, effectiveMime)
        val displayUrl = sanitizeInlineDisplayUrl(dataUrl, resolvedMime)
        val storageTarget = resolveStorageTarget(targetDirPath)
        val payload = parsed.bytes

        scope.launch(Dispatchers.IO) {
            persistInlineStream(
                displayUrl = displayUrl,
                chosenName = chosenName,
                resolvedMime = resolvedMime,
                storageTarget = storageTarget,
                expectedBytes = payload.size.toLong(),
                openSource = { payload.inputStream() },
                cleanup = {}
            )
        }
        return chosenName
    }

    private suspend fun persistInlineStream(
        displayUrl: String,
        chosenName: String,
        resolvedMime: String,
        storageTarget: String,
        expectedBytes: Long,
        openSource: () -> InputStream,
        cleanup: () -> Unit
    ) {
        val initialLocalPath = when {
            storageTarget == PUBLIC_MEDIASTORE_DOWNLOADS -> PUBLIC_MEDIASTORE_DOWNLOADS
            storageTarget.startsWith("content://") -> storageTarget
            else -> {
                val dir = File(storageTarget).apply { if (!exists()) mkdirs() }
                resolveUniqueFile(dir, chosenName).absolutePath
            }
        }
        val id = downloadDao.insert(
            DownloadEntity(
                fileName = chosenName,
                url = displayUrl,
                localPath = initialLocalPath,
                mimeType = resolvedMime,
                totalBytes = expectedBytes,
                status = "DOWNLOADING"
            )
        )
        val notifId = id.toInt()
        var finalLocalPath = initialLocalPath
        var pendingMediaStoreUri: Uri? = null
        try {
            val out = when {
                storageTarget == PUBLIC_MEDIASTORE_DOWNLOADS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, chosenName)
                        put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val inserted = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: error("Cannot create file in Download folder")
                    pendingMediaStoreUri = inserted
                    finalLocalPath = inserted.toString()
                    downloadDao.updateLocalPath(id, finalLocalPath)
                    context.contentResolver.openOutputStream(inserted, "w")
                        ?: error("Cannot open Download output stream")
                }
                storageTarget.startsWith("content://") -> {
                    val treeUri = Uri.parse(storageTarget)
                    val docId = DocumentsContract.getTreeDocumentId(treeUri)
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val createdUri = DocumentsContract.createDocument(
                        context.contentResolver,
                        parentUri,
                        resolvedMime,
                        chosenName
                    ) ?: error("Cannot create file in selected folder")
                    finalLocalPath = createdUri.toString()
                    downloadDao.updateLocalPath(id, finalLocalPath)
                    context.contentResolver.openOutputStream(createdUri, "w")
                        ?: error("Cannot open selected folder stream")
                }
                else -> {
                    val dest = File(finalLocalPath)
                    dest.parentFile?.let { if (!it.exists()) it.mkdirs() }
                    dest.outputStream()
                }
            }

            val md = MessageDigest.getInstance("SHA-256")
            var written = 0L
            openSource().use { input ->
                out.use { output ->
                    val buf = ByteArray(16 * 1024)
                    var read = input.read(buf)
                    while (read != -1) {
                        output.write(buf, 0, read)
                        md.update(buf, 0, read)
                        written += read
                        read = input.read(buf)
                    }
                    output.flush()
                }
            }
            if (pendingMediaStoreUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(pendingMediaStoreUri, publish, null, null)
            }
            val shaHex = md.digest().joinToString("") { "%02x".format(it) }
            downloadDao.updateProgress(
                id = id,
                downloaded = written,
                total = written.coerceAtLeast(expectedBytes),
                status = "COMPLETED",
                sha = shaHex
            )
            notifyCompleted(notifId, chosenName, finalLocalPath, resolvedMime, written)
            onDownloadCompleted?.invoke(finalLocalPath, chosenName, resolvedMime)
        } catch (e: Exception) {
            if (pendingMediaStoreUri != null) {
                runCatching { context.contentResolver.delete(pendingMediaStoreUri, null, null) }
            } else if (!finalLocalPath.startsWith("mediastore://")) {
                deleteLocalTarget(finalLocalPath)
            }
            val errText = e.message?.take(100) ?: "Failed to save file"
            downloadDao.updateProgress(id, 0L, expectedBytes, "FAILED", err = errText)
            notifyState(notifId, chosenName, "Failed · $errText")
        } finally {
            cleanup()
        }
    }

    private fun resolveStorageTarget(requestedPath: String?): String {
        val trimmed = requestedPath?.trim().orEmpty()
        if (trimmed == PUBLIC_MEDIASTORE_DOWNLOADS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return PUBLIC_MEDIASTORE_DOWNLOADS
        }
        if (trimmed.startsWith("content://") && hasPersistedTreePermission(trimmed)) {
            return trimmed
        }
        if (trimmed.isNotBlank() && !trimmed.startsWith("content://") && !trimmed.startsWith("mediastore://")) {
            val candidate = File(trimmed)
            if ((candidate.exists() || candidate.mkdirs()) && candidate.canWrite()) {
                return candidate.absolutePath
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            PUBLIC_MEDIASTORE_DOWNLOADS
        } else {
            downloadDirFallback().absolutePath
        }
    }

    private fun formatFreeSpace(bytes: Long): String {
        if (bytes <= 0L) return ""
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) String.format(java.util.Locale.US, "%.1f GB free", gb)
        else "${bytes / (1024L * 1024L)} MB free"
    }

    fun pause(item: DownloadEntity) {
        pausedFlags[item.id] = true
        synchronized(queueLock) {
            pendingQueue.removeAll { it.id == item.id }
        }
        clearLiveMetrics(item.id)
        val jobToCancel = synchronized(queueLock) { activeJobs.remove(item.id) }
        jobToCancel?.cancel()
        val (liveDownloaded, liveTotal) = liveProgress[item.id] ?: (item.downloadedBytes to item.totalBytes)
        scope.launch(Dispatchers.IO) {
            if (pausedFlags[item.id] == true) {
                downloadDao.updateProgress(item.id, liveDownloaded, liveTotal, "PAUSED")
                notifyState(item.id.toInt(), item.fileName, "Paused · Tap to manage")
            }
            synchronized(queueLock) { drainQueueLocked() }
        }
    }

    fun pauseAll() {
        val toPause: List<Pair<Long, Job?>>
        val queuedIds: List<Long>
        synchronized(queueLock) {
            toPause = activeJobs.entries.map { it.key to it.value }
            activeJobs.clear()
            queuedIds = pendingQueue.map { it.id }
            pendingQueue.clear()
        }
        (toPause.map { it.first } + queuedIds).forEach { id ->
            pausedFlags[id] = true
            clearLiveMetrics(id)
        }
        toPause.forEach { it.second?.cancel() }
        scope.launch(Dispatchers.IO) {
            (toPause.map { it.first } + queuedIds).forEach { id ->
                val (dl, tot) = liveProgress[id] ?: (0L to 0L)
                val name = activeFileNames[id].orEmpty().ifBlank { "Download" }
                if (pausedFlags[id] == true) {
                    downloadDao.updateProgress(id, dl, tot, "PAUSED")
                    notifyState(id.toInt(), name, "Paused · Tap to manage")
                }
            }
        }
    }

    fun resume(item: DownloadEntity) {
        if (!isUrlAllowedForEngine(item.url)) {
            scope.launch(Dispatchers.IO) {
                downloadDao.updateProgress(
                    item.id,
                    item.downloadedBytes,
                    item.totalBytes,
                    "FAILED",
                    err = "Only HTTPS downloads are supported"
                )
            }
            return
        }
        pausedFlags.remove(item.id)
        enqueueOrStart(
            QueuedDownload(
                id = item.id,
                url = item.url,
                fileName = item.fileName,
                targetPathOrUri = item.localPath,
                mimeType = item.mimeType,
                resume = true,
                priority = getPriority(item.id),
                enqueuedSeq = queueSeq.incrementAndGet()
            )
        )
    }

    fun resumeAll(items: List<DownloadEntity>) {
        items
            .filter { it.status == "PAUSED" }
            .sortedBy { getPriority(it.id).rank }
            .forEach { resume(it) }
    }

    fun retry(item: DownloadEntity) {
        if (!isUrlAllowedForEngine(item.url)) {
            scope.launch(Dispatchers.IO) {
                downloadDao.updateProgress(
                    item.id,
                    item.downloadedBytes,
                    item.totalBytes,
                    "FAILED",
                    err = "Only HTTPS downloads are supported"
                )
            }
            return
        }
        pausedFlags.remove(item.id)
        val shouldResume = item.status == "FAILED" && item.downloadedBytes > 0L
        enqueueOrStart(
            QueuedDownload(
                id = item.id,
                url = item.url,
                fileName = item.fileName,
                targetPathOrUri = item.localPath,
                mimeType = item.mimeType,
                resume = shouldResume,
                priority = getPriority(item.id),
                enqueuedSeq = queueSeq.incrementAndGet()
            )
        )
    }

    fun retryFailed(items: List<DownloadEntity>) {
        items
            .filter { it.status == "FAILED" || it.status == "CANCELLED" }
            .sortedBy { getPriority(it.id).rank }
            .forEach { retry(it) }
    }

    fun cancel(item: DownloadEntity) {
        pausedFlags.remove(item.id)
        synchronized(queueLock) {
            pendingQueue.removeAll { it.id == item.id }
        }
        clearLiveMetrics(item.id)
        val jobToCancel = synchronized(queueLock) { activeJobs.remove(item.id) }
        jobToCancel?.cancel()
        val (liveDownloaded, liveTotal) = liveProgress.remove(item.id) ?: (item.downloadedBytes to item.totalBytes)
        requestMeta.remove(item.id)
        priorities.remove(item.id)
        activeFileNames.remove(item.id)
        scope.launch(Dispatchers.IO) {
            metadataStore.cleanupTempAndMeta(item.id)
            deleteLocalTarget(item.localPath)
            downloadDao.updateProgress(item.id, liveDownloaded, liveTotal, "CANCELLED")
            cancelNotification(item.id.toInt())
            synchronized(queueLock) { drainQueueLocked() }
        }
    }

    fun delete(item: DownloadEntity) {
        pausedFlags.remove(item.id)
        synchronized(queueLock) {
            pendingQueue.removeAll { it.id == item.id }
        }
        clearLiveMetrics(item.id)
        val jobToCancel = synchronized(queueLock) { activeJobs.remove(item.id) }
        jobToCancel?.cancel()
        liveProgress.remove(item.id)
        requestMeta.remove(item.id)
        priorities.remove(item.id)
        activeFileNames.remove(item.id)
        scope.launch(Dispatchers.IO) {
            metadataStore.cleanupTempAndMeta(item.id)
            deleteLocalTarget(item.localPath)
            downloadDao.deleteById(item.id)
            cancelNotification(item.id.toInt())
            synchronized(queueLock) { drainQueueLocked() }
        }
    }

    private fun sortPendingLocked() {
        pendingQueue.sortWith(compareBy<QueuedDownload> { it.priority.rank }.thenBy { it.enqueuedSeq })
    }

    private fun enqueueOrStart(req: QueuedDownload) {
        val queued = synchronized(queueLock) {
            if (activeJobs.containsKey(req.id) || pendingQueue.any { it.id == req.id }) {
                return
            }
            val limit = currentMaxConcurrentDownloads()
            if (activeJobs.size < limit) {
                startDownloadLocked(req)
                false
            } else {
                pendingQueue.add(req)
                sortPendingLocked()
                true
            }
        }
        if (queued) {
            scope.launch(Dispatchers.IO) {
                val existing = getExistingSize(req.targetPathOrUri)
                downloadDao.updateProgress(req.id, existing, 0L, "QUEUED")
                notifyState(req.id.toInt(), req.fileName, "Queued · Waiting for active download")
            }
        }
    }

    private fun drainQueueLocked() {
        val limit = currentMaxConcurrentDownloads()
        while (activeJobs.size < limit && pendingQueue.isNotEmpty()) {
            val next = pendingQueue.removeAt(0)
            if (pausedFlags[next.id] == true || activeJobs.containsKey(next.id)) continue
            startDownloadLocked(next)
        }
    }

    private fun deleteLocalTarget(localPath: String) {
        runCatching {
            if (localPath.startsWith("content://")) {
                val uri = Uri.parse(localPath)
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                } else {
                    context.contentResolver.delete(uri, null, null)
                }
            } else if (!localPath.startsWith("mediastore://")) {
                File(localPath).delete()
            }
        }
    }

    private fun isMediaStoreUriPending(localPath: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        if (!localPath.startsWith("content://media/")) return false
        return runCatching {
            val uri = Uri.parse(localPath)
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.IS_PENDING),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) c.getInt(0) == 1 else false
            } ?: true
        }.getOrDefault(true)
    }

    private fun startDownloadLocked(req: QueuedDownload) {
        val id = req.id
        val notifId = id.toInt()
        val meta = requestMeta[id] ?: DownloadRequestMeta()
        activeFileNames[id] = req.fileName

        val job = scope.launch(Dispatchers.IO) {
            var finishedCleanly = false
            var lastWrittenBytes = 0L
            var lastTotalBytes = 0L
            try {
                val existingBytes = if (req.resume) {
                    val segMeta = metadataStore.load(id)
                    if (segMeta?.isSegmented == true && segMeta.segments.isNotEmpty()) {
                        segMeta.segments.sumOf { seg ->
                            val f = metadataStore.segmentFile(id, seg.index)
                            if (f.exists()) f.length().coerceIn(0L, seg.length) else 0L
                        }
                    } else {
                        getExistingSize(req.targetPathOrUri)
                    }
                } else {
                    0L
                }
                lastWrittenBytes = existingBytes
                liveProgress[id] = existingBytes to 0L
                downloadDao.updateProgress(id, existingBytes, 0L, "DOWNLOADING")
                notifyProgress(notifId, req.fileName, existingBytes, 0L)

                val outcome = transferEngine.execute(
                    id = id,
                    url = req.url,
                    fileName = req.fileName,
                    initialTargetPathOrUri = req.targetPathOrUri,
                    mimeType = req.mimeType,
                    resume = req.resume,
                    priority = req.priority,
                    requestMeta = meta,
                    existingSizeProvider = ::getExistingSize,
                    isMediaStorePendingProvider = ::isMediaStoreUriPending,
                    sha256FromTarget = ::computeSha256
                )
                lastWrittenBytes = outcome.downloadedBytes
                lastTotalBytes = outcome.totalBytes

                if (outcome.paused || pausedFlags[id] == true) {
                    withContext(NonCancellable) {
                        clearLiveMetrics(id)
                        downloadDao.updateProgress(id, outcome.downloadedBytes, outcome.totalBytes, "PAUSED")
                        notifyState(notifId, req.fileName, "Paused · Tap to manage")
                    }
                    return@launch
                }

                val finalTotal = outcome.totalBytes.coerceAtLeast(outcome.downloadedBytes)
                downloadDao.updateProgress(
                    id = id,
                    downloaded = outcome.downloadedBytes,
                    total = finalTotal,
                    status = "COMPLETED",
                    sha = outcome.sha256
                )
                finishedCleanly = true
                notifyCompleted(notifId, req.fileName, outcome.finalLocalPath, outcome.mimeType, outcome.downloadedBytes)
                onDownloadCompleted?.invoke(outcome.finalLocalPath, req.fileName, outcome.mimeType)
            } catch (e: CancellationException) {
                if (pausedFlags[id] == true) {
                    withContext(NonCancellable) {
                        val (liveDl, liveTot) = liveProgress[id] ?: (lastWrittenBytes to lastTotalBytes)
                        downloadDao.updateProgress(id, liveDl.coerceAtLeast(lastWrittenBytes), liveTot.coerceAtLeast(lastTotalBytes), "PAUSED")
                        notifyState(notifId, req.fileName, "Paused · Tap to manage")
                    }
                }
                throw e
            } catch (e: Exception) {
                if (pausedFlags[id] != true) {
                    val errText = e.message?.take(100) ?: "Network error"
                    val (liveDl, liveTot) = liveProgress[id] ?: (lastWrittenBytes to lastTotalBytes)
                    downloadDao.updateProgress(
                        id = id,
                        downloaded = liveDl.coerceAtLeast(getExistingSize(req.targetPathOrUri)),
                        total = liveTot,
                        status = "FAILED",
                        err = errText
                    )
                    notifyState(notifId, req.fileName, "Failed · $errText")
                }
            } finally {
                clearLiveMetrics(id)
                if (finishedCleanly) {
                    pausedFlags.remove(id)
                    requestMeta.remove(id)
                    priorities.remove(id)
                    liveProgress.remove(id)
                    activeFileNames.remove(id)
                } else if (pausedFlags[id] != true) {
                    liveProgress.remove(id)
                }
                synchronized(queueLock) {
                    activeJobs.remove(id)
                    drainQueueLocked()
                }
            }
        }
        activeJobs[id] = job
    }

    private fun getExistingSize(localPath: String): Long {
        if (localPath.startsWith("mediastore://")) return 0L
        if (localPath.startsWith("content://")) {
            return runCatching {
                context.contentResolver.openFileDescriptor(Uri.parse(localPath), "r")?.use { it.statSize }
                    ?.coerceAtLeast(0L) ?: 0L
            }.getOrDefault(0L)
        }
        val f = File(localPath)
        return if (f.exists()) f.length() else 0L
    }

    private fun downloadDirFallback(): File {
        @Suppress("DEPRECATION")
        val pub = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = if (pub != null && (pub.exists() || pub.mkdirs()) && pub.canWrite()) {
            pub
        } else {
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "downloads")
        }
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun resolveUniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_($i)$ext")
            i++
        }
        return candidate
    }

    private fun computeSha256(localPath: String): String {
        return try {
            val stream = if (localPath.startsWith("content://")) {
                context.contentResolver.openInputStream(Uri.parse(localPath))
            } else {
                File(localPath).inputStream()
            } ?: return ""
            stream.use { ins -> computeSha256Hex(ins) }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun openDownloadsPendingIntent(requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_route", ScreenRoute.DOWNLOADS.name)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openFilePendingIntent(
        requestCode: Int,
        fileName: String,
        localPath: String,
        mimeType: String
    ): PendingIntent {
        val fileIntent = runCatching {
            val uri = if (localPath.startsWith("content://")) {
                Uri.parse(localPath)
            } else {
                val f = File(localPath)
                if (!f.exists()) return@runCatching null
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
            }
            val resolvedMime = Companion.resolveMimeForFileName(fileName, mimeType)
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, resolvedMime)
                clipData = runCatching { android.content.ClipData.newRawUri(fileName, uri) }.getOrNull()
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }.getOrNull()

        return if (fileIntent != null && runCatching { fileIntent.resolveActivity(context.packageManager) != null }.getOrDefault(false)) {
            PendingIntent.getActivity(
                context,
                requestCode + 5000,
                fileIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            openDownloadsPendingIntent(requestCode)
        }
    }

    private fun formatSizeShort(bytes: Long): String = Companion.formatBytesShort(bytes)

    private fun notifyProgress(
        notificationId: Int,
        fileName: String,
        downloaded: Long,
        total: Long,
        metrics: DownloadTransferMetrics? = null
    ) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val hasTotal = total > 0L
            val percent = if (hasTotal) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
            val baseText = if (hasTotal) {
                "${formatSizeShort(downloaded)} / ${formatSizeShort(total)} · $percent%"
            } else {
                "${formatSizeShort(downloaded)} downloaded"
            }
            val speedSummary = metrics?.let { formatSpeedAndEta(it, isIndonesianProvider()) }.orEmpty()
            val connSuffix = metrics?.connectionLabel?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            val text = if (speedSummary.isNotBlank()) "$baseText · $speedSummary$connSuffix" else "$baseText$connSuffix"
            val n = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(fileName)
                .setContentText(text)
                .setProgress(100, percent, !hasTotal)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setContentIntent(openDownloadsPendingIntent(notificationId))
                .build()
            nm.notify(notificationId, n)
        } catch (_: SecurityException) {
        }
    }

    private fun notifyCompleted(
        notificationId: Int,
        fileName: String,
        localPath: String,
        mimeType: String,
        downloaded: Long
    ) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val n = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(fileName)
                .setContentText("Download complete · Tap to open (${formatSizeShort(downloaded)})")
                .setProgress(0, 0, false)
                .setOngoing(false)
                .setAutoCancel(true)
                .setContentIntent(openFilePendingIntent(notificationId, fileName, localPath, mimeType))
                .addAction(
                    android.R.drawable.stat_sys_download_done,
                    "Downloads",
                    openDownloadsPendingIntent(notificationId + 10000)
                )
                .build()
            nm.notify(notificationId, n)
        } catch (_: SecurityException) {
        }
    }

    private fun notifyState(notificationId: Int, title: String, text: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val n = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setProgress(0, 0, false)
                .setOngoing(false)
                .setAutoCancel(true)
                .setContentIntent(openDownloadsPendingIntent(notificationId))
                .build()
            nm.notify(notificationId, n)
        } catch (_: SecurityException) {
        }
    }

    private fun cancelNotification(notificationId: Int) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notificationId)
        }
    }
}
