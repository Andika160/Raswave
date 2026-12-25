package com.example.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object AppUpdater {

    const val GITHUB_LATEST_RELEASE_URL = "https://api.github.com/repos/Andika160/Raswave/releases/latest"

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun resolveDirectApkUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", true) && !trimmed.startsWith("http://", true)) return trimmed
        // Convert tmpfiles.org/<id>/<file> -> tmpfiles.org/dl/<id>/<file>
        val tmpMatch = Regex("""^(https?://(?:www\.)?tmpfiles\.org)/(?!dl/)([^/]+/[^?#]+)$""", RegexOption.IGNORE_CASE)
            .find(trimmed)
        if (tmpMatch != null) {
            return "${tmpMatch.groupValues[1]}/dl/${tmpMatch.groupValues[2]}"
        }
        return trimmed
    }

    fun parseUpdateManifest(jsonText: String): AppUpdateInfo? {
        val trimmed = jsonText.trim()
        if (!trimmed.startsWith("{")) return null

        val versionName = extractJsonString(trimmed, "versionName")
            ?: extractJsonString(trimmed, "version")
            ?: return null
        val versionCode = extractJsonInt(trimmed, "versionCode")
            ?: versionNameToCode(versionName)
        val apkUrl = extractJsonString(trimmed, "apkUrl")
            ?: extractJsonString(trimmed, "downloadUrl")
            ?: extractJsonString(trimmed, "url")
            ?: return null
        if (!apkUrl.startsWith("https://", true) && !apkUrl.startsWith("http://", true)) return null
        val changelog = extractJsonString(trimmed, "changelog")
            ?: extractJsonString(trimmed, "notes")
            ?: ""

        return AppUpdateInfo(
            versionName = versionName,
            versionCode = versionCode,
            apkUrl = apkUrl,
            changelog = changelog
        )
    }

    fun isNewerVersion(
        remoteCode: Int,
        remoteName: String,
        currentCode: Int = BuildConfig.VERSION_CODE,
        currentName: String = BuildConfig.VERSION_NAME
    ): Boolean {
        if (remoteCode > currentCode) return true
        return compareSemver(remoteName, currentName) > 0
    }

    fun compareSemver(a: String, b: String): Int {
        val partsA = a.trim().removePrefix("v").split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val partsB = b.trim().removePrefix("v").split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val len = maxOf(partsA.size, partsB.size, 3)
        for (i in 0 until len) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun parseTagToVersionCode(tagName: String): Int {
        val clean = tagName.trim().removePrefix("v").removePrefix("V")
        val parts = clean.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val major = parts.getOrElse(0) { 0 }
        val minor = parts.getOrElse(1) { 0 }
        val patch = parts.getOrElse(2) { 0 }
        return major * 1_000_000 + minor * 1_000 + patch
    }

    private fun versionNameToCode(name: String): Int = parseTagToVersionCode(name)

    fun parseGithubLatestRelease(jsonText: String): GithubReleaseInfo? {
        val trimmed = jsonText.trim()
        if (!trimmed.startsWith("{")) return null

        val tagName = extractTopLevelJsonString(trimmed, "tag_name")?.trim().orEmpty()
        if (tagName.isBlank()) return null

        val releaseName = extractTopLevelJsonString(trimmed, "name")?.trim().takeUnless { it.isNullOrBlank() } ?: tagName
        val releaseBody = extractTopLevelJsonString(trimmed, "body").orEmpty().trim()
        val versionCode = parseTagToVersionCode(tagName)
        if (versionCode <= 0) return null

        val apkUrl = extractApkDownloadUrlFromAssets(trimmed) ?: ""
        return GithubReleaseInfo(
            tagName = tagName,
            name = releaseName,
            body = releaseBody,
            versionCode = versionCode,
            apkDownloadUrl = apkUrl
        )
    }

    suspend fun checkGithubLatestRelease(
        currentVersionCode: Int = BuildConfig.VERSION_CODE
    ): GithubReleaseInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(GITHUB_LATEST_RELEASE_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Raswave/${BuildConfig.VERSION_NAME}")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val release = parseGithubLatestRelease(body) ?: return@use null
                if (release.versionCode > currentVersionCode) release else null
            }
        }.getOrNull()
    }

    fun openUrlInBrowser(context: Context, rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", true) && !trimmed.startsWith("http://", true)) return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    suspend fun checkUpdateFromManifest(manifestUrl: String): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = manifestUrl.trim()
            require(trimmed.startsWith("https://", true) || trimmed.startsWith("http://", true)) {
                "Invalid update URL"
            }
            val req = Request.Builder()
                .url(trimmed)
                .header("User-Agent", "Raswave-Updater/${BuildConfig.VERSION_NAME}")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                val info = parseUpdateManifest(body) ?: error("Invalid update manifest")
                if (isNewerVersion(info.versionCode, info.versionName)) info else null
            }
        }
    }

    suspend fun downloadAndVerifyUpdateApk(
        context: Context,
        rawUrl: String,
        onProgress: (Int) -> Unit
    ): Result<AppUpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val resolvedUrl = resolveDirectApkUrl(rawUrl)
            require(resolvedUrl.startsWith("https://", true) || resolvedUrl.startsWith("http://", true)) {
                "Invalid APK link"
            }

            val updateDir = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }
            val destFile = File(updateDir, "raswave-update.apk")
            if (destFile.exists()) destFile.delete()

            val downloadedUrl = fetchToFileOrResolveHtml(resolvedUrl, destFile, onProgress)
            val pkgInfo = readArchivePackageInfo(context, destFile)
                ?: error("Downloaded file is not a valid Android APK (check the link)")

            if (pkgInfo.packageName != context.packageName) {
                destFile.delete()
                error("APK package (${pkgInfo.packageName}) does not match Raswave")
            }

            val remoteVersionName = pkgInfo.versionName ?: "Update"
            val remoteVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode
            }

            AppUpdateInfo(
                versionName = remoteVersionName,
                versionCode = remoteVersionCode,
                apkUrl = downloadedUrl,
                localApkPath = destFile.absolutePath
            )
        }
    }

    private fun fetchToFileOrResolveHtml(
        url: String,
        destFile: File,
        onProgress: (Int) -> Unit,
        depth: Int = 0
    ): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Raswave-Updater/${BuildConfig.VERSION_NAME}")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            val body = resp.body ?: error("Empty response")

            if (contentType.contains("text/html") && depth == 0) {
                val html = body.string()
                val dlHref = Regex("""href\s*=\s*["'](https?://[^"']*tmpfiles\.org/dl/[^"']+|/dl/[^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)
                val nextUrl = when {
                    dlHref == null -> null
                    dlHref.startsWith("/") -> {
                        val origin = Regex("""^(https?://[^/]+)""").find(url)?.groupValues?.getOrNull(1)
                        if (origin != null) "$origin$dlHref" else null
                    }
                    else -> dlHref
                }
                if (!nextUrl.isNullOrBlank()) {
                    return fetchToFileOrResolveHtml(nextUrl, destFile, onProgress, depth + 1)
                }
                error("Link returned a webpage instead of an APK file")
            }

            val total = body.contentLength()
            var downloaded = 0L
            var lastReported = -1
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (total > 0L) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress(pct)
                            }
                        }
                    }
                    output.flush()
                }
            }
            onProgress(100)
            return url
        }
    }

    fun inspectApk(context: Context, localPathOrUri: String): AppUpdateInfo? {
        if (localPathOrUri.isBlank()) return null
        val pkgInfo = if (localPathOrUri.startsWith("content://")) {
            val temp = File(File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }, "inspect_tmp.apk")
            val copied = runCatching {
                context.contentResolver.openInputStream(Uri.parse(localPathOrUri))?.use { ins ->
                    FileOutputStream(temp).use { out -> ins.copyTo(out) }
                    true
                } ?: false
            }.getOrDefault(false)
            if (!copied) return null
            val info = readArchivePackageInfo(context, temp)
            temp.delete()
            info
        } else {
            val f = File(localPathOrUri)
            if (!f.exists()) return null
            readArchivePackageInfo(context, f)
        } ?: return null

        if (pkgInfo.packageName != context.packageName) return null
        val verName = pkgInfo.versionName ?: return null
        val verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode
        }
        if (!isNewerVersion(verCode, verName)) return null

        return AppUpdateInfo(
            versionName = verName,
            versionCode = verCode,
            apkUrl = "",
            localApkPath = localPathOrUri
        )
    }

    private fun readArchivePackageInfo(context: Context, apkFile: File): android.content.pm.PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
        }.getOrNull()
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }

    fun installApk(context: Context, pathOrUri: String): Boolean {
        if (!canInstallPackages(context)) {
            openInstallPermissionSettings(context)
            return false
        }
        val contentUri = if (pathOrUri.startsWith("content://")) {
            Uri.parse(pathOrUri)
        } else {
            val file = File(pathOrUri)
            if (!file.exists()) return false
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun extractApkDownloadUrlFromAssets(json: String): String? {
        val keyIdx = json.indexOf("\"assets\"")
        if (keyIdx < 0) return null
        val arrStart = json.indexOf('[', keyIdx)
        if (arrStart < 0) return null

        var i = arrStart + 1
        var firstValidUrl: String? = null
        while (i < json.length) {
            val ch = json[i]
            if (ch == ']') break
            if (ch == '{') {
                val objEnd = findMatchingBrace(json, i)
                if (objEnd <= i) break
                val obj = json.substring(i, objEnd + 1)
                val dlUrl = extractJsonString(obj, "browser_download_url").orEmpty().trim()
                val assetName = extractJsonString(obj, "name").orEmpty().trim()
                val contentType = extractJsonString(obj, "content_type").orEmpty().trim()
                val isHttp = dlUrl.startsWith("https://", true) || dlUrl.startsWith("http://", true)
                if (isHttp) {
                    if (firstValidUrl == null) firstValidUrl = dlUrl
                    val isApk = assetName.endsWith(".apk", ignoreCase = true) ||
                        dlUrl.substringBefore('?').endsWith(".apk", ignoreCase = true) ||
                        contentType.equals("application/vnd.android.package-archive", ignoreCase = true)
                    if (isApk) return dlUrl
                }
                i = objEnd + 1
            } else {
                i++
            }
        }
        return firstValidUrl
    }

    private fun findMatchingBrace(json: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until json.length) {
            val c = json[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
        }
        return -1
    }

    private fun extractTopLevelJsonString(json: String, targetKey: String): String? {
        var i = json.indexOf('{')
        if (i < 0) return null
        i++
        var depth = 1
        while (i < json.length && depth > 0) {
            val c = json[i]
            when {
                c.isWhitespace() || c == ',' || c == ':' -> i++
                c == '{' || c == '[' -> { depth++; i++ }
                c == '}' || c == ']' -> { depth--; i++ }
                c == '"' -> {
                    val (str, nextIdx) = readJsonStringLiteral(json, i) ?: return null
                    if (depth == 1) {
                        var j = nextIdx
                        while (j < json.length && json[j].isWhitespace()) j++
                        if (j < json.length && json[j] == ':') {
                            j++
                            while (j < json.length && json[j].isWhitespace()) j++
                            if (str == targetKey) {
                                if (j < json.length && json[j] == '"') {
                                    return readJsonStringLiteral(json, j)?.first
                                }
                                return null
                            }
                            i = j
                            continue
                        }
                    }
                    i = nextIdx
                }
                else -> i++
            }
        }
        return null
    }

    private fun readJsonStringLiteral(json: String, startQuote: Int): Pair<String, Int>? {
        if (startQuote >= json.length || json[startQuote] != '"') return null
        var i = startQuote + 1
        var escaped = false
        while (i < json.length) {
            val c = json[i]
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> {
                    val raw = json.substring(startQuote + 1, i)
                    return unescapeJsonString(raw) to (i + 1)
                }
            }
            i++
        }
        return null
    }

    private fun extractJsonString(json: String, key: String): String? {
        val m = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(json) ?: return null
        return unescapeJsonString(m.groupValues[1])
    }

    private fun unescapeJsonString(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                val next = raw[i + 1]
                when (next) {
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'b' -> { sb.append('\b'); i += 2 }
                    'f' -> { sb.append('\u000C'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'u' -> {
                        if (i + 5 < raw.length) {
                            val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                            } else {
                                sb.append(next); i += 2
                            }
                        } else {
                            sb.append(next); i += 2
                        }
                    }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun extractJsonInt(json: String, key: String): Int? {
        val m = Regex(""""${Regex.escape(key)}"\s*:\s*(\d+)""").find(json) ?: return null
        return m.groupValues[1].toIntOrNull()
    }
}
