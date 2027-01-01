package com.example.core

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

sealed class FileOpenResult {
    data object Opened : FileOpenResult()
    data object PermissionRequired : FileOpenResult()
    data object FileMissing : FileOpenResult()
    data object NoAppFound : FileOpenResult()
    data class Failed(val reason: String) : FileOpenResult()
}

/**
 * Crash-safe downloader file opener supporting APK installs, XAPK/APKS/APKM archives,
 * MediaStore URIs, SAF document URIs, internal files, and removable SD card paths.
 */
object AppFileOpener {

    fun buildMimeCandidates(fileName: String, storedMime: String?): List<String> {
        NativeBridge.buildMimeCandidates(fileName, storedMime)?.let { return it }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val list = linkedSetOf<String>()
        when (ext) {
            "apk" -> {
                list.add("application/vnd.android.package-archive")
            }
            "xapk", "apks", "apkm" -> {
                list.add("application/vnd.apkpure.xapk")
                list.add("application/zip")
                list.add("application/octet-stream")
                list.add("*/*")
            }
            else -> {
                val primary = AppDownloadManager.resolveMimeForFileName(fileName, storedMime)
                if (primary.isNotBlank()) list.add(primary)
                if (!primary.equals("*/*", ignoreCase = true)) {
                    list.add("*/*")
                }
            }
        }
        return list.toList()
    }

    fun isApkFile(fileName: String): Boolean {
        NativeBridge.isApkFile(fileName, "")?.let { return it }
        return fileName.trim().endsWith(".apk", ignoreCase = true)
    }

    /**
     * Resolves a shareable content:// URI on a background thread.
     * Copies SAF/unmapped SD card files into cacheDir so FileProvider & OEM installers never throw.
     */
    fun prepareShareableUri(
        context: Context,
        localPath: String,
        fileName: String,
        forApk: Boolean
    ): Uri? {
        if (localPath.isBlank()) return null

        val safeName = AppDownloadManager.sanitizeFileName(fileName.ifBlank { "file" })

        if (localPath.startsWith("content://")) {
            val uri = runCatching { Uri.parse(localPath) }.getOrNull() ?: return null
            if (!isContentUriReadable(context, uri)) return null

            val isSafDocument = runCatching {
                DocumentsContract.isDocumentUri(context, uri) ||
                    uri.authority.orEmpty().contains("documents", ignoreCase = true)
            }.getOrDefault(false)

            // OEM package installers frequently reject SAF document/tree URIs; stage a local copy via FileProvider.
            if (forApk && isSafDocument) {
                return copyContentUriToCache(context, uri, safeName, subDir = "updates")
                    ?: uri
            }
            return uri
        }

        if (localPath.startsWith("mediastore://")) return null

        val file = File(localPath)
        if (!file.exists() || !file.isFile || !file.canRead()) return null
        if (!isAllowedDownloadFile(context, file)) return null

        val providerUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file.canonicalFile)
        }.getOrNull()
        if (providerUri != null) return providerUri

        // Fallback for removable SD card or unmapped paths: stage into cacheDir and serve via FileProvider.
        return copyFileToCache(context, file.canonicalFile, safeName, subDir = if (forApk) "updates" else "shared")
    }

    internal fun isAllowedDownloadFile(context: Context, file: File): Boolean {
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val allowedRoots = buildList {
            runCatching { context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.canonicalFile }.getOrNull()?.let(::add)
            runCatching { File(context.filesDir, "downloads").canonicalFile }.getOrNull()?.let(::add)
            runCatching { File(context.cacheDir, "updates").canonicalFile }.getOrNull()?.let(::add)
            runCatching { File(context.cacheDir, "shared").canonicalFile }.getOrNull()?.let(::add)
            runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.canonicalFile }.getOrNull()?.let(::add)
        }
        return allowedRoots.any { root ->
            canonical.path.startsWith(root.path + File.separator)
        }
    }

    fun launchOpenIntent(
        context: Context,
        uri: Uri,
        fileName: String,
        storedMime: String?,
        forceApkInstall: Boolean
    ): FileOpenResult {
        val wantsApk = forceApkInstall || isApkFile(fileName)
        if (wantsApk && !AppUpdater.canInstallPackages(context)) {
            AppUpdater.openInstallPermissionSettings(context)
            return FileOpenResult.PermissionRequired
        }

        val flagNewTask = if (context !is Activity) Intent.FLAG_ACTIVITY_NEW_TASK else 0
        val clip = runCatching { ClipData.newRawUri(fileName, uri) }.getOrNull()

        if (wantsApk) {
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or flagNewTask)
                if (clip != null) clipData = clip
            }
            val directOk = runCatching {
                context.startActivity(installIntent)
                true
            }.getOrDefault(false)
            if (directOk) return FileOpenResult.Opened

            val chooserOk = runCatching {
                val chooser = Intent.createChooser(installIntent, fileName).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or flagNewTask)
                }
                context.startActivity(chooser)
                true
            }.getOrDefault(false)
            return if (chooserOk) FileOpenResult.Opened else FileOpenResult.NoAppFound
        }

        val candidates = buildMimeCandidates(fileName, storedMime)
        val selectedMime = candidates.firstOrNull { mime ->
            val probe = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching {
                context.packageManager.queryIntentActivities(probe, 0).isNotEmpty()
            }.getOrDefault(false)
        } ?: candidates.lastOrNull() ?: "*/*"

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, selectedMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or flagNewTask)
            if (clip != null) clipData = clip
        }

        val launchedChooser = runCatching {
            val chooser = Intent.createChooser(viewIntent, fileName).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or flagNewTask)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
        if (launchedChooser) return FileOpenResult.Opened

        val launchedDirect = runCatching {
            context.startActivity(viewIntent)
            true
        }.getOrDefault(false)
        return if (launchedDirect) FileOpenResult.Opened else FileOpenResult.NoAppFound
    }

    private fun isContentUriReadable(context: Context, uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrElse {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { true } ?: false
            }.getOrDefault(false)
        }
    }

    private const val CACHE_FILE_MAX_AGE_MS = 24L * 3600L * 1000L

    private fun copyContentUriToCache(
        context: Context,
        sourceUri: Uri,
        fileName: String,
        subDir: String
    ): Uri? {
        return runCatching {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                copyStreamToCache(context, input, fileName, subDir)
            }
        }.getOrNull()
    }

    private fun copyFileToCache(
        context: Context,
        sourceFile: File,
        fileName: String,
        subDir: String
    ): Uri? {
        return runCatching {
            sourceFile.inputStream().use { input ->
                copyStreamToCache(context, input, fileName, subDir)
            }
        }.getOrNull()
    }

    private fun copyStreamToCache(
        context: Context,
        input: InputStream,
        fileName: String,
        subDir: String
    ): Uri {
        val dir = File(context.cacheDir, subDir).apply { if (!exists()) mkdirs() }
        cleanupOldCacheFiles(dir, keepName = fileName)
        val dest = File(dir, fileName)
        FileOutputStream(dest).use { output ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                output.write(buf, 0, read)
            }
            output.flush()
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
    }

    private fun cleanupOldCacheFiles(dir: File, keepName: String) {
        val cutoffMs = System.currentTimeMillis() - CACHE_FILE_MAX_AGE_MS
        runCatching {
            dir.listFiles()?.forEach { child ->
                val isStale = child.lastModified() in 1L..cutoffMs
                if (child.isFile &&
                    isStale &&
                    child.name != keepName &&
                    child.name != "raswave-update.apk"
                ) {
                    child.delete()
                }
            }
        }
    }
}
