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
import android.webkit.CookieManager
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
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

data class DownloadTransferMetrics(
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L
)

/**
 * Real OkHttp multi-download queue with bounded concurrency, pause/resume HTTP Range support,
 * public Download folder (MediaStore), removable SD Card Download folder,
 * Storage Access Framework (SAF) custom folders, full SHA-256 verification, and Room persistence.
 */
class AppDownloadManager(
    private val context: Context,
    private val downloadDao: DownloadDao,
    private val scope: CoroutineScope,
    private val onDownloadCompleted: ((localPath: String, fileName: String, mimeType: String) -> Unit)? = null,
    private val isIndonesianProvider: () -> Boolean = { false }
) {
    private data class QueuedDownload(
        val id: Long,
        val url: String,
        val fileName: String,
        val targetPathOrUri: String,
        val mimeType: String,
        val resume: Boolean
    )

    private data class DownloadRequestMeta(
        val userAgent: String? = null,
        val referer: String? = null,
        val isPrivate: Boolean = false
    )

    private val client = SharedHttpPool.client(
        connectTimeoutSecs = 12L,
        readTimeoutSecs = 30L
    )

    private val noRedirectClient by lazy {
        client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val queueLock = Any()
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val pendingQueue = ConcurrentLinkedQueue<QueuedDownload>()
    private val pausedFlags = ConcurrentHashMap<Long, Boolean>()
    private val liveProgress = ConcurrentHashMap<Long, Pair<Long, Long>>()
    private val requestMeta = ConcurrentHashMap<Long, DownloadRequestMeta>()
    private val _downloadMetrics = MutableStateFlow<Map<Long, DownloadTransferMetrics>>(emptyMap())
    val downloadMetrics: StateFlow<Map<Long, DownloadTransferMetrics>> = _downloadMetrics.asStateFlow()
    private val channelId = "rustlight_downloads"

    init {
        ensureNotificationChannel()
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

        // 1. Primary public Download folder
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

        // 2. Removable SD Card (only if physically inserted & mounted) -> SD Card Download folder
        val sdCardOption = detectSdCardDownloadOption()
        if (sdCardOption != null) {
            options.add(sdCardOption)
        }

        // 3. Previously selected SAF custom folder (if permission still persisted)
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
        // Check StorageManager removable volumes first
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

        // Fallback to secondary external files Download directory on removable SD card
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

    companion object {
        const val PUBLIC_MEDIASTORE_DOWNLOADS = "mediastore://downloads"
        const val MAX_CONCURRENT_DOWNLOADS = 3
        private const val DB_EMIT_INTERVAL_MS = 750L
        private const val DB_EMIT_BYTE_DELTA = 256L * 1024L
        private const val NOTIF_EMIT_INTERVAL_MS = 800L
        private const val MAX_REDIRECTS = 5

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
            NativeBridge.guessFileName(url, contentDisposition, mimeType)?.let { return it }
            var candidate = extractFromContentDisposition(contentDisposition)

            if (candidate.isNullOrBlank()) {
                val pathPart = url.substringBefore('?').substringBefore('#')
                val lastSeg = pathPart.substringAfterLast('/', "").trim()
                if (lastSeg.isNotBlank() && lastSeg.lowercase() !in setOf("download", "get", "b", "file", "index", "apk", "xapk")) {
                    candidate = decodePercentOnly(lastSeg)
                }
            }

            if (candidate.isNullOrBlank() && url.contains('?')) {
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

            if (hasKnownExt) {
                return baseName
            }

            val mimeExt = resolveExtensionFromMime(mimeType)
            val urlHintExt = resolveExtensionHintFromUrl(url)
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
                "text/html" -> "html"
                "text/plain" -> "txt"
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
        isPrivate: Boolean = false
    ): String? {
        val safeUrl = url.trim()
        if (!isAllowedDownloadUrl(safeUrl)) return null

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
                    resume = false
                )
            )
        }
        return chosenName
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
        // Default: public Download folder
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
        pendingQueue.removeAll { it.id == item.id }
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

    fun resume(item: DownloadEntity) {
        if (!isAllowedDownloadUrl(item.url)) {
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
                resume = true
            )
        )
    }

    fun cancel(item: DownloadEntity) {
        pausedFlags.remove(item.id)
        pendingQueue.removeAll { it.id == item.id }
        clearLiveMetrics(item.id)
        val jobToCancel = synchronized(queueLock) { activeJobs.remove(item.id) }
        jobToCancel?.cancel()
        val (liveDownloaded, liveTotal) = liveProgress.remove(item.id) ?: (item.downloadedBytes to item.totalBytes)
        requestMeta.remove(item.id)
        scope.launch(Dispatchers.IO) {
            deleteLocalTarget(item.localPath)
            downloadDao.updateProgress(item.id, liveDownloaded, liveTotal, "CANCELLED")
            cancelNotification(item.id.toInt())
            synchronized(queueLock) { drainQueueLocked() }
        }
    }

    fun delete(item: DownloadEntity) {
        pausedFlags.remove(item.id)
        pendingQueue.removeAll { it.id == item.id }
        clearLiveMetrics(item.id)
        val jobToCancel = synchronized(queueLock) { activeJobs.remove(item.id) }
        jobToCancel?.cancel()
        liveProgress.remove(item.id)
        requestMeta.remove(item.id)
        scope.launch(Dispatchers.IO) {
            deleteLocalTarget(item.localPath)
            downloadDao.deleteById(item.id)
            cancelNotification(item.id.toInt())
            synchronized(queueLock) { drainQueueLocked() }
        }
    }

    private fun enqueueOrStart(req: QueuedDownload) {
        val queued = synchronized(queueLock) {
            if (activeJobs.containsKey(req.id) || pendingQueue.any { it.id == req.id }) {
                return
            }
            if (activeJobs.size < MAX_CONCURRENT_DOWNLOADS) {
                startDownloadLocked(req)
                false
            } else {
                pendingQueue.add(req)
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
        while (activeJobs.size < MAX_CONCURRENT_DOWNLOADS) {
            val next = pendingQueue.poll() ?: break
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

    private fun executeWithSafeRedirects(
        initialUrl: String,
        existingBytes: Long,
        meta: DownloadRequestMeta
    ): Response {
        var currentUrl = initialUrl
        val initialHost = UrlSanitizer.extractHost(initialUrl)

        for (hop in 0..MAX_REDIRECTS) {
            val parsed = currentUrl.toHttpUrlOrNull()
                ?: throw SecurityException("Invalid download URL")
            if (!parsed.isHttps) {
                throw SecurityException("Non-HTTPS redirect blocked")
            }
            val currentHost = UrlSanitizer.extractHost(currentUrl)
            val sameSite = initialHost.isNotBlank() && UrlSanitizer.isSameSite(initialHost, currentHost)

            val reqBuilder = Request.Builder().url(parsed)
            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }
            meta.userAgent?.let { ua -> reqBuilder.header("User-Agent", ua) }
            meta.referer?.let { ref ->
                if (sameSite) {
                    reqBuilder.header("Referer", ref)
                } else {
                    val refHttp = ref.toHttpUrlOrNull()
                    if (refHttp != null && refHttp.isHttps) {
                        reqBuilder.header("Referer", "https://${refHttp.host}/")
                    }
                }
            }
            if (!meta.isPrivate && sameSite) {
                val cookie = runCatching { CookieManager.getInstance().getCookie(currentUrl) }.getOrNull()
                if (!cookie.isNullOrBlank()) {
                    reqBuilder.header("Cookie", cookie)
                }
            }

            val response = noRedirectClient.newCall(reqBuilder.build()).execute()
            if (response.code in listOf(301, 302, 303, 307, 308)) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank() || hop == MAX_REDIRECTS) {
                    throw IllegalStateException("Too many redirects")
                }
                val resolved = parsed.resolve(location)
                    ?: throw IllegalStateException("Invalid redirect target")
                if (!resolved.isHttps) {
                    throw SecurityException("Non-HTTPS redirect blocked")
                }
                currentUrl = resolved.toString()
                continue
            }
            return response
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun startDownloadLocked(req: QueuedDownload) {
        val id = req.id
        val url = req.url
        val fileName = req.fileName
        val targetPathOrUri = req.targetPathOrUri
        val mimeType = req.mimeType
        val resume = req.resume
        val notifId = id.toInt()
        val meta = requestMeta[id] ?: DownloadRequestMeta()

        val job = scope.launch(Dispatchers.IO) {
            var activeLocalPath = targetPathOrUri
            var isMediaStorePending = resume && isMediaStoreUriPending(activeLocalPath)
            var createdThisAttempt = false
            var writtenBytes = 0L
            var currentTotal = 0L
            var finishedCleanly = false
            try {
                val existingBytes = if (resume) getExistingSize(activeLocalPath) else 0L
                liveProgress[id] = existingBytes to 0L
                notifyProgress(notifId, fileName, existingBytes, 0L)

                executeWithSafeRedirects(url, existingBytes, meta).use { response ->
                    if (!response.isSuccessful && response.code != 206) {
                        downloadDao.updateProgress(id, existingBytes, 0L, "FAILED", err = "HTTP ${response.code}")
                        notifyState(notifId, fileName, "Failed (HTTP ${response.code})")
                        return@launch
                    }

                    val body = response.body ?: run {
                        downloadDao.updateProgress(id, existingBytes, 0L, "FAILED", err = "Empty body")
                        notifyState(notifId, fileName, "Failed (empty response)")
                        return@launch
                    }

                    val contentLen = body.contentLength()
                    val append = response.code == 206 && existingBytes > 0L
                    val total = when {
                        contentLen > 0 && append -> existingBytes + contentLen
                        contentLen > 0 -> contentLen
                        else -> 0L
                    }
                    currentTotal = total
                    val resolvedMime = resolveMimeForFileName(
                        fileName,
                        response.header("Content-Type")?.substringBefore(';')?.trim() ?: mimeType
                    )

                    val outputStream: OutputStream = when {
                        activeLocalPath == PUBLIC_MEDIASTORE_DOWNLOADS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                            val values = ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                                put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                                put(MediaStore.MediaColumns.IS_PENDING, 1)
                            }
                            val inserted = context.contentResolver.insert(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                values
                            ) ?: error("Cannot create file in Download folder")
                            activeLocalPath = inserted.toString()
                            isMediaStorePending = true
                            createdThisAttempt = true
                            downloadDao.updateLocalPath(id, activeLocalPath)
                            context.contentResolver.openOutputStream(inserted, "w")
                                ?: error("Cannot open Download output stream")
                        }

                        activeLocalPath.startsWith("content://") && !resume -> {
                            val treeUri = Uri.parse(activeLocalPath)
                            val docId = DocumentsContract.getTreeDocumentId(treeUri)
                            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            val createdUri = DocumentsContract.createDocument(
                                context.contentResolver,
                                parentUri,
                                resolvedMime,
                                fileName
                            ) ?: error("Cannot create file in selected folder")
                            activeLocalPath = createdUri.toString()
                            createdThisAttempt = true
                            downloadDao.updateLocalPath(id, activeLocalPath)
                            context.contentResolver.openOutputStream(createdUri, "w")
                                ?: error("Cannot open selected folder stream")
                        }

                        activeLocalPath.startsWith("content://") && resume -> {
                            val existingUri = Uri.parse(activeLocalPath)
                            context.contentResolver.openOutputStream(existingUri, if (append) "wa" else "wt")
                                ?: error("Cannot resume download")
                        }

                        else -> {
                            val destFile = File(activeLocalPath)
                            destFile.parentFile?.mkdirs()
                            createdThisAttempt = !resume
                            FileOutputStream(destFile, append)
                        }
                    }

                    var downloaded = if (append) existingBytes else 0L
                    writtenBytes = downloaded
                    liveProgress[id] = downloaded to total
                    downloadDao.updateProgress(id, downloaded, total, "DOWNLOADING")
                    notifyProgress(notifId, fileName, downloaded, total)

                    body.byteStream().use { input ->
                        outputStream.use { output ->
                            val buf = ByteArray(16 * 1024)
                            var lastDbEmit = System.currentTimeMillis()
                            var lastDbBytes = downloaded
                            var lastNotifEmit = lastDbEmit
                            var lastMetricBytes = downloaded
                            var smoothedSpeedBps = 0L
                            while (true) {
                                if (pausedFlags[id] == true) {
                                    clearLiveMetrics(id)
                                    withContext(NonCancellable) {
                                        downloadDao.updateProgress(id, downloaded, total, "PAUSED")
                                        notifyState(notifId, fileName, "Paused · Tap to manage")
                                    }
                                    return@launch
                                }
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                downloaded += read
                                writtenBytes = downloaded
                                liveProgress[id] = downloaded to total
                                val now = System.currentTimeMillis()
                                if (now - lastDbEmit >= DB_EMIT_INTERVAL_MS || (downloaded - lastDbBytes) >= DB_EMIT_BYTE_DELTA) {
                                    downloadDao.updateProgress(id, downloaded, total, "DOWNLOADING")
                                    lastDbEmit = now
                                    lastDbBytes = downloaded
                                }
                                if (now - lastNotifEmit >= NOTIF_EMIT_INTERVAL_MS) {
                                    val elapsedMs = (now - lastNotifEmit).coerceAtLeast(1L)
                                    val deltaBytes = (downloaded - lastMetricBytes).coerceAtLeast(0L)
                                    val metrics = computeMetrics(
                                        prevSpeedBps = smoothedSpeedBps,
                                        deltaBytes = deltaBytes,
                                        elapsedMs = elapsedMs,
                                        downloadedBytes = downloaded,
                                        totalBytes = total
                                    )
                                    smoothedSpeedBps = metrics.speedBytesPerSec
                                    setLiveMetrics(id, metrics)
                                    notifyProgress(notifId, fileName, downloaded, total, metrics)
                                    lastNotifEmit = now
                                    lastMetricBytes = downloaded
                                }
                            }
                            output.flush()
                        }
                    }

                    if (isMediaStorePending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val finalizeValues = ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        }
                        context.contentResolver.update(Uri.parse(activeLocalPath), finalizeValues, null, null)
                        isMediaStorePending = false
                    }

                    val hash = computeSha256(activeLocalPath)
                    val finalTotal = total.coerceAtLeast(downloaded)
                    downloadDao.updateProgress(id, downloaded, finalTotal, "COMPLETED", sha = hash)
                    finishedCleanly = true
                    notifyCompleted(notifId, fileName, activeLocalPath, resolvedMime, downloaded)
                    onDownloadCompleted?.invoke(activeLocalPath, fileName, resolvedMime)
                }
            } catch (e: CancellationException) {
                if (pausedFlags[id] == true) {
                    withContext(NonCancellable) {
                        val savedBytes = writtenBytes.coerceAtLeast(getExistingSize(activeLocalPath))
                        downloadDao.updateProgress(id, savedBytes, currentTotal, "PAUSED")
                        notifyState(notifId, fileName, "Paused · Tap to manage")
                    }
                }
                throw e
            } catch (e: Exception) {
                if (isMediaStorePending && createdThisAttempt && writtenBytes <= 0L) {
                    runCatching { context.contentResolver.delete(Uri.parse(activeLocalPath), null, null) }
                }
                if (pausedFlags[id] != true) {
                    val errText = e.message?.take(80) ?: "Network error"
                    downloadDao.updateProgress(
                        id,
                        writtenBytes.coerceAtLeast(getExistingSize(activeLocalPath)),
                        currentTotal,
                        "FAILED",
                        err = errText
                    )
                    notifyState(notifId, fileName, "Failed · $errText")
                }
            } finally {
                clearLiveMetrics(id)
                if (finishedCleanly) {
                    pausedFlags.remove(id)
                    requestMeta.remove(id)
                    liveProgress.remove(id)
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
            val resolvedMime = AppDownloadManager.resolveMimeForFileName(fileName, mimeType)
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
            val text = if (speedSummary.isNotBlank()) "$baseText · $speedSummary" else baseText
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
