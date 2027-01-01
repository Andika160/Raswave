package com.example.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/**
 * GitHub Releases updater for Raswave (`Andika160/Raswave`).
 * Parses `tag_name` using `major*1_000_000 + minor*1_000 + patch`, extracts release `name`, `body` (changelog),
 * and APK asset `browser_download_url`, and safely verifies package identity before installing.
 */
object AppUpdater {

    const val GITHUB_LATEST_RELEASE_URL = "https://api.github.com/repos/Andika160/Raswave/releases/latest"
    const val GITHUB_RELEASES_LIST_URL = "https://api.github.com/repos/Andika160/Raswave/releases?per_page=10"
    private const val MAX_JSON_BYTES = 512 * 1024
    private const val MAX_APK_BYTES = 150L * 1024L * 1024L
    private const val REPO_RELEASE_PATH_PREFIX = "/Andika160/Raswave/releases/download/"

    private fun readUtf8WithLimit(stream: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n == -1) break
            total += n
            if (total > maxBytes) error("Response payload exceeds ${maxBytes / 1024} KB limit")
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun githubReleaseByTagUrl(versionName: String): String {
        val clean = versionName.trim().removePrefix("v").removePrefix("V")
        return "https://api.github.com/repos/Andika160/Raswave/releases/tags/v$clean"
    }

    fun formatVersionWithChannel(versionName: String, channel: ReleaseChannel?): String =
        if (channel != null) "$versionName (${channel.label})" else versionName

    private val httpClient by lazy {
        SharedHttpPool.client(
            connectTimeoutSecs = 10L,
            readTimeoutSecs = 30L,
            followRedirects = true
        )
    }

    fun parseTagToVersionCode(tagName: String): Int {
        NativeBridge.parseTagToVersionCode(tagName)?.let { return it }
        val clean = tagName.trim().removePrefix("v").removePrefix("V")
        val parts = clean.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val major = parts.getOrElse(0) { 0 }
        val minor = parts.getOrElse(1) { 0 }
        val patch = parts.getOrElse(2) { 0 }
        return major * 1_000_000 + minor * 1_000 + patch
    }

    fun isNewerVersion(
        remoteCode: Int,
        remoteTagOrName: String,
        currentCode: Int = BuildConfig.VERSION_CODE,
        currentName: String = BuildConfig.VERSION_NAME
    ): Boolean {
        if (remoteCode > currentCode) return true
        return compareSemver(remoteTagOrName, currentName) > 0
    }

    fun compareSemver(a: String, b: String): Int {
        NativeBridge.compareSemver(a, b)?.let { return it }
        val partsA = a.trim().removePrefix("v").removePrefix("V").split('.')
            .map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val partsB = b.trim().removePrefix("v").removePrefix("V").split('.')
            .map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val len = maxOf(partsA.size, partsB.size, 3)
        for (i in 0 until len) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun parseGithubLatestRelease(jsonText: String): GithubReleaseInfo? {
        NativeBridge.parseGithubLatestRelease(jsonText)?.let { return it }
        val trimmed = jsonText.trim()
        if (!trimmed.startsWith("{")) return null

        val tagName = extractTopLevelJsonString(trimmed, "tag_name")?.trim().orEmpty()
        if (tagName.isBlank()) return null

        val releaseName = extractTopLevelJsonString(trimmed, "name")?.trim()
            .takeUnless { it.isNullOrBlank() } ?: tagName
        val releaseBody = extractTopLevelJsonString(trimmed, "body").orEmpty().trim()
        val versionCode = parseTagToVersionCode(tagName)
        if (versionCode <= 0) return null

        val apkUrl = extractApkDownloadUrlFromAssets(trimmed, strictApkOnly = true).orEmpty()
        return GithubReleaseInfo(
            tagName = tagName,
            name = releaseName,
            body = releaseBody,
            versionCode = versionCode,
            apkDownloadUrl = apkUrl
        )
    }

    fun parseGithubReleaseChannel(jsonText: String): ReleaseChannel? {
        val trimmed = jsonText.trim()
        if (!trimmed.startsWith("{")) return null
        val prerelease = extractTopLevelJsonBoolean(trimmed, "prerelease") ?: return null
        return if (prerelease) ReleaseChannel.BETA else ReleaseChannel.STABLE
    }

    fun parseHighestReleaseWithApk(jsonArrayText: String): GithubReleaseInfo? {
        val objects = splitTopLevelJsonObjects(jsonArrayText)
        var best: GithubReleaseInfo? = null
        for (obj in objects) {
            if (extractTopLevelJsonBoolean(obj, "draft") == true) continue
            val apkUrl = extractApkDownloadUrlFromAssets(obj, strictApkOnly = true) ?: continue
            val tagName = extractTopLevelJsonString(obj, "tag_name")?.trim().orEmpty()
            if (tagName.isBlank()) continue
            val versionCode = parseTagToVersionCode(tagName)
            if (versionCode <= 0) continue
            val releaseName = extractTopLevelJsonString(obj, "name")?.trim()
                .takeUnless { it.isNullOrBlank() } ?: tagName
            val releaseBody = extractTopLevelJsonString(obj, "body").orEmpty().trim()
            val isPrerelease = extractTopLevelJsonBoolean(obj, "prerelease") ?: false
            val candidate = GithubReleaseInfo(
                tagName = tagName,
                name = releaseName,
                body = releaseBody,
                versionCode = versionCode,
                apkDownloadUrl = apkUrl,
                isPrerelease = isPrerelease
            )
            val currentBest = best
            if (currentBest == null) {
                best = candidate
            } else {
                val cmp = compareSemver(candidate.tagName, currentBest.tagName)
                if (cmp > 0 || (cmp == 0 && candidate.versionCode > currentBest.versionCode)) {
                    best = candidate
                }
            }
        }
        return best
    }

    suspend fun checkGithubLatestRelease(
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        includeBeta: Boolean = false
    ): GithubReleaseCheckResult = withContext(Dispatchers.IO) {
        try {
            val targetUrl = if (includeBeta) GITHUB_RELEASES_LIST_URL else GITHUB_LATEST_RELEASE_URL
            val req = Request.Builder()
                .url(targetUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Raswave/${BuildConfig.VERSION_NAME}")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext GithubReleaseCheckResult.Error("GitHub HTTP ${resp.code}")
                }
                val body = resp.body?.byteStream()?.use { readUtf8WithLimit(it, MAX_JSON_BYTES) }.orEmpty()
                val release = if (includeBeta) {
                    val trimmed = body.trim()
                    if (!trimmed.startsWith("[")) {
                        return@withContext GithubReleaseCheckResult.Error("Invalid GitHub releases payload")
                    }
                    parseHighestReleaseWithApk(trimmed)
                        ?: return@withContext GithubReleaseCheckResult.UpToDate("v${BuildConfig.VERSION_NAME}")
                } else {
                    parseGithubLatestRelease(body)
                        ?: return@withContext GithubReleaseCheckResult.Error("Invalid GitHub release payload")
                }
                if (isNewerVersion(
                        remoteCode = release.versionCode,
                        remoteTagOrName = release.tagName,
                        currentCode = currentVersionCode,
                        currentName = BuildConfig.VERSION_NAME
                    )
                ) {
                    GithubReleaseCheckResult.UpdateAvailable(release)
                } else {
                    GithubReleaseCheckResult.UpToDate(release.tagName)
                }
            }
        } catch (e: Exception) {
            GithubReleaseCheckResult.Error(e.message ?: "Network error")
        }
    }

    suspend fun fetchReleaseChannelForVersion(
        versionName: String = BuildConfig.VERSION_NAME
    ): ReleaseChannel? = withContext(Dispatchers.IO) {
        val clean = versionName.trim().removePrefix("v").removePrefix("V")
        if (clean.isBlank()) return@withContext null
        runCatching {
            val req = Request.Builder()
                .url(githubReleaseByTagUrl(clean))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Raswave/${BuildConfig.VERSION_NAME}")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.byteStream()?.use { readUtf8WithLimit(it, MAX_JSON_BYTES) }.orEmpty()
                parseGithubReleaseChannel(body)
            }
        }.getOrNull()
    }

    private val ALLOWED_GITHUB_ASSET_HOSTS = setOf(
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    fun isAllowedGithubDownloadUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val host = parsed.host.lowercase().trimEnd('.')
        if (host.isBlank()) return false
        val path = parsed.encodedPath
        return when {
            host == "github.com" -> path.startsWith(REPO_RELEASE_PATH_PREFIX, ignoreCase = true)
            host == "api.github.com" -> path.startsWith("/repos/Andika160/Raswave/releases/assets/", ignoreCase = true)
            host in ALLOWED_GITHUB_ASSET_HOSTS -> true
            else -> false
        }
    }

    suspend fun downloadAndVerifyUpdateApk(
        context: Context,
        apkUrl: String,
        onProgress: (Int) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val targetUrl = apkUrl.trim()
            require(isAllowedGithubDownloadUrl(targetUrl)) {
                "URL APK harus HTTPS dari domain rilis GitHub yang valid"
            }

            val updateDir = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }
            val destFile = File(updateDir, "raswave-update.apk")
            if (destFile.exists()) destFile.delete()

            val req = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", "Raswave/${BuildConfig.VERSION_NAME}")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val finalUrl = resp.request.url.toString()
                if (!isAllowedGithubDownloadUrl(finalUrl)) {
                    error("Redirect unduhan menuju host tidak diizinkan")
                }
                val body = resp.body ?: error("Empty response")
                val total = body.contentLength()
                if (total > MAX_APK_BYTES) {
                    error("Ukuran APK melebihi batas aman 150 MB")
                }
                var downloaded = 0L
                var lastReported = -1
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) {
                                destFile.delete()
                                error("Ukuran APK melebihi batas aman 150 MB")
                            }
                            output.write(buf, 0, read)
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
            }

            val pkgInfo = readArchivePackageInfo(context, destFile)
                ?: run {
                    destFile.delete()
                    error("File yang diunduh bukan APK Android yang valid")
                }

            if (pkgInfo.packageName != context.packageName) {
                destFile.delete()
                error("Package ID APK (${pkgInfo.packageName}) tidak cocok dengan ${context.packageName}")
            }

            if (!verifyApkSignatureMatchesInstalled(context, destFile)) {
                destFile.delete()
                error("Tanda tangan APK tidak cocok dengan aplikasi terpasang. Pembaruan dibatalkan demi keamanan.")
            }

            destFile.absolutePath
        }
    }

    fun inspectApk(context: Context, localPathOrUri: String): GithubReleaseInfo? = runCatching {
        if (localPathOrUri.isBlank()) return@runCatching null
        val pkgInfo = if (localPathOrUri.startsWith("content://")) {
            val temp = File(File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }, "inspect_tmp.apk")
            val copied = runCatching {
                context.contentResolver.openInputStream(Uri.parse(localPathOrUri))?.use { ins ->
                    var copiedBytes = 0L
                    FileOutputStream(temp).use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n == -1) break
                            copiedBytes += n
                            if (copiedBytes > MAX_APK_BYTES) {
                                temp.delete()
                                return@use false
                            }
                            out.write(buf, 0, n)
                        }
                        true
                    }
                } ?: false
            }.getOrDefault(false)
            if (!copied) return@runCatching null
            val info = readArchivePackageInfo(context, temp)
            temp.delete()
            info
        } else {
            val f = File(localPathOrUri)
            if (!f.exists()) return@runCatching null
            readArchivePackageInfo(context, f)
        } ?: return@runCatching null

        if (pkgInfo.packageName != context.packageName) return@runCatching null
        val verName = pkgInfo.versionName ?: return@runCatching null
        val verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode
        }
        if (!isNewerVersion(verCode, verName)) return@runCatching null

        GithubReleaseInfo(
            tagName = "v$verName",
            name = "Raswave v$verName",
            body = "",
            versionCode = verCode,
            apkDownloadUrl = ""
        )
    }.getOrNull()

    private fun readArchivePackageInfo(context: Context, apkFile: File): android.content.pm.PackageInfo? {
        return runCatching {
            val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(flag.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flag)
            }
        }.getOrNull()
    }

    private fun verifyApkSignatureMatchesInstalled(context: Context, apkFile: File): Boolean {
        return runCatching {
            val installedInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            }
            val archiveInfo = readArchivePackageInfo(context, apkFile) ?: return false
            val installedDigests = extractActiveSignerDigests(installedInfo)
            val archiveDigests = extractActiveSignerDigests(archiveInfo)
            installedDigests.isNotEmpty() &&
                archiveDigests.isNotEmpty() &&
                archiveDigests == installedDigests
        }.getOrDefault(false)
    }

    private fun extractActiveSignerDigests(pkgInfo: android.content.pm.PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                val history = signingInfo.signingCertificateHistory
                if (history.isNullOrEmpty()) return emptySet()
                arrayOf(history.last())
            }
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        } ?: return emptySet()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return signatures.map { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    fun canInstallPackages(context: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.packageManager.canRequestPackageInstalls()
            } else {
                true
            }
        }.getOrDefault(false)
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

    private fun extractApkDownloadUrlFromAssets(json: String, strictApkOnly: Boolean = true): String? {
        val arrStart = findTopLevelKeyValueStart(json, "assets") ?: return null
        if (arrStart >= json.length || json[arrStart] != '[') return null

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
                if (isAllowedGithubDownloadUrl(dlUrl)) {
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
        return if (strictApkOnly) null else firstValidUrl
    }

    private fun splitTopLevelJsonObjects(jsonArray: String): List<String> {
        val trimmed = jsonArray.trim()
        if (!trimmed.startsWith("[")) return emptyList()
        val result = mutableListOf<String>()
        var i = 1
        while (i < trimmed.length) {
            val ch = trimmed[i]
            when {
                ch == ']' -> break
                ch == '{' -> {
                    val end = findMatchingBrace(trimmed, i)
                    if (end <= i) break
                    result.add(trimmed.substring(i, end + 1))
                    i = end + 1
                }
                ch == '"' -> {
                    val next = readJsonStringLiteral(trimmed, i)?.second ?: break
                    i = next
                }
                else -> i++
            }
        }
        return result
    }

    private fun extractTopLevelJsonBoolean(json: String, targetKey: String): Boolean? {
        val valStart = findTopLevelKeyValueStart(json, targetKey) ?: return null
        return when {
            json.startsWith("true", startIndex = valStart) -> {
                val end = valStart + 4
                if (end >= json.length || !json[end].isLetterOrDigit()) true else null
            }
            json.startsWith("false", startIndex = valStart) -> {
                val end = valStart + 5
                if (end >= json.length || !json[end].isLetterOrDigit()) false else null
            }
            else -> null
        }
    }

    private fun findTopLevelKeyValueStart(json: String, targetKey: String): Int? {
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
                            if (str == targetKey) return j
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
        val valStart = findTopLevelKeyValueStart(json, targetKey) ?: return null
        return if (valStart < json.length && json[valStart] == '"') {
            readJsonStringLiteral(json, valStart)?.first
        } else {
            null
        }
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
}
