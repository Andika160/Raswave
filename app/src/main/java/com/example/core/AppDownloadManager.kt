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
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Real OkHttp multi-download queue with pause/resume HTTP Range support,
 * public Download folder (MediaStore), removable SD Card Download folder,
 * Storage Access Framework (SAF) custom folders, SHA-256 verification, and Room persistence.
 */
class AppDownloadManager(
    private val context: Context,
    private val downloadDao: DownloadDao,
    private val scope: CoroutineScope,
    private val onDownloadCompleted: ((localPath: String, fileName: String, mimeType: String) -> Unit)? = null
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val pausedFlags = ConcurrentHashMap<Long, Boolean>()
    private val channelId = "rustlight_downloads"

    init {
        ensureNotificationChannel()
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
        estimatedSizeBytes: Long = 0L
    ): String? {
        val safeUrl = url.trim()
        if (!safeUrl.startsWith("https://") && !safeUrl.startsWith("http://")) return null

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
            startDownload(id, safeUrl, chosenName, initialLocalPath, resolvedMime, resume = false)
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
        activeJobs.remove(item.id)?.cancel()
        scope.launch(Dispatchers.IO) {
            downloadDao.updateProgress(item.id, item.downloadedBytes, item.totalBytes, "PAUSED")
            notifyState(item.id.toInt(), item.fileName, "Paused · Tap to manage")
        }
    }

    fun resume(item: DownloadEntity) {
        pausedFlags[item.id] = false
        startDownload(item.id, item.url, item.fileName, item.localPath, item.mimeType, resume = true)
    }

    fun cancel(item: DownloadEntity) {
        pausedFlags[item.id] = false
        activeJobs.remove(item.id)?.cancel()
        scope.launch(Dispatchers.IO) {
            deleteLocalTarget(item.localPath)
            downloadDao.updateProgress(item.id, item.downloadedBytes, item.totalBytes, "CANCELLED")
            cancelNotification(item.id.toInt())
        }
    }

    fun delete(item: DownloadEntity) {
        activeJobs.remove(item.id)?.cancel()
        scope.launch(Dispatchers.IO) {
            deleteLocalTarget(item.localPath)
            downloadDao.deleteById(item.id)
            cancelNotification(item.id.toInt())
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

    private fun startDownload(
        id: Long,
        url: String,
        fileName: String,
        targetPathOrUri: String,
        mimeType: String,
        resume: Boolean
    ) {
        val notifId = id.toInt()
        val job = scope.launch(Dispatchers.IO) {
            var activeLocalPath = targetPathOrUri
            var isMediaStorePending = false
            try {
                val existingBytes = if (resume) getExistingSize(activeLocalPath) else 0L
                val reqBuilder = Request.Builder().url(url)
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }
                notifyProgress(notifId, fileName, existingBytes, 0L)

                client.newCall(reqBuilder.build()).execute().use { response ->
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
                            downloadDao.updateLocalPath(id, activeLocalPath)
                            context.contentResolver.openOutputStream(createdUri, "w")
                                ?: error("Cannot open selected folder stream")
                        }

                        activeLocalPath.startsWith("content://") && resume -> {
                            val existingUri = Uri.parse(activeLocalPath)
                            context.contentResolver.openOutputStream(existingUri, if (append) "wa" else "wt")
                                ?: error("Cannot resume custom folder download")
                        }

                        else -> {
                            val destFile = File(activeLocalPath)
                            destFile.parentFile?.mkdirs()
                            FileOutputStream(destFile, append)
                        }
                    }

                    var downloaded = if (append) existingBytes else 0L
                    downloadDao.updateProgress(id, downloaded, total, "DOWNLOADING")
                    notifyProgress(notifId, fileName, downloaded, total)

                    body.byteStream().use { input ->
                        outputStream.use { output ->
                            val buf = ByteArray(16 * 1024)
                            var lastDbEmit = 0L
                            var lastNotifEmit = 0L
                            while (true) {
                                if (pausedFlags[id] == true) {
                                    downloadDao.updateProgress(id, downloaded, total, "PAUSED")
                                    notifyState(notifId, fileName, "Paused · Tap to manage")
                                    return@launch
                                }
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastDbEmit > 350L) {
                                    downloadDao.updateProgress(id, downloaded, total, "DOWNLOADING")
                                    lastDbEmit = now
                                }
                                if (now - lastNotifEmit > 600L) {
                                    notifyProgress(notifId, fileName, downloaded, total)
                                    lastNotifEmit = now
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
                    notifyCompleted(notifId, fileName, activeLocalPath, resolvedMime, downloaded)
                    onDownloadCompleted?.invoke(activeLocalPath, fileName, resolvedMime)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isMediaStorePending) {
                    runCatching { context.contentResolver.delete(Uri.parse(activeLocalPath), null, null) }
                }
                if (pausedFlags[id] != true) {
                    val errText = e.message?.take(64) ?: "Network error"
                    downloadDao.updateProgress(
                        id,
                        getExistingSize(activeLocalPath),
                        0L,
                        "FAILED",
                        err = errText
                    )
                    notifyState(notifId, fileName, "Failed · $errText")
                }
            } finally {
                activeJobs.remove(id)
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
            val md = MessageDigest.getInstance("SHA-256")
            val stream = if (localPath.startsWith("content://")) {
                context.contentResolver.openInputStream(Uri.parse(localPath))
            } else {
                File(localPath).inputStream()
            } ?: return ""
            stream.use { ins ->
                val buf = ByteArray(16 * 1024)
                var read = ins.read(buf)
                while (read != -1) {
                    md.update(buf, 0, read)
                    read = ins.read(buf)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }.take(16)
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

    private fun formatSizeShort(bytes: Long): String {
        NativeBridge.formatBytes(bytes)?.let { return it }
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun notifyProgress(notificationId: Int, fileName: String, downloaded: Long, total: Long) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val hasTotal = total > 0L
            val percent = if (hasTotal) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
            val text = if (hasTotal) {
                "${formatSizeShort(downloaded)} / ${formatSizeShort(total)} · $percent%"
            } else {
                "${formatSizeShort(downloaded)} downloaded"
            }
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
