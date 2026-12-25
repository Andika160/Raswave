package com.example.core

/**
 * JNI bridge to rust_core (librustlight_core.so).
 * Gracefully detects whether the native .so binary is bundled in jniLibs;
 * never fakes native Rust execution when running on the JVM fallback engine.
 */
object NativeBridge {

    const val FLAG_AD_BLOCK: Int = 1 shl 0
    const val FLAG_ANTI_TRACKING: Int = 1 shl 1
    const val FLAG_FINGERPRINT: Int = 1 shl 2
    const val FLAG_STRICT_THIRD_PARTY: Int = 1 shl 3

    val isRustNativeLoaded: Boolean = try {
        System.loadLibrary("rustlight_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    val engineStatusLabel: String
        get() = if (isRustNativeLoaded) {
            try {
                nativeEngineVersion()
            } catch (_: Throwable) {
                "rustlight_core (JNI loaded)"
            }
        } else {
            "Kotlin Fallback (rust_core JNI ready)"
        }

    // ---------- AdBlock & Filtering ----------

    fun loadRules(rawRules: String): Int =
        if (isRustNativeLoaded) runCatching { nativeLoadRules(rawRules) }.getOrDefault(0) else 0

    fun replaceCustomRules(customRules: String): Int =
        if (isRustNativeLoaded) runCatching { nativeReplaceCustomRules(customRules) }.getOrDefault(0) else 0

    fun setSiteWhitelisted(host: String, whitelisted: Boolean) {
        if (isRustNativeLoaded) runCatching { nativeSetSiteWhitelisted(host, whitelisted) }
    }

    fun isKnownThreatDomain(host: String): Boolean? =
        if (isRustNativeLoaded) runCatching { nativeIsKnownThreatDomain(host) }.getOrNull() else null

    fun evaluateRequest(url: String, pageHost: String, strictThirdParty: Boolean): FilterDecision? {
        if (!isRustNativeLoaded) return null
        return parseFilterDecision(runCatching { nativeEvaluateRequest(url, pageHost, strictThirdParty) }.getOrNull())
    }

    fun evaluateRequestWithFlags(url: String, pageHost: String, flagsMask: Int): FilterDecision? {
        if (!isRustNativeLoaded) return null
        return parseFilterDecision(runCatching { nativeEvaluateRequestWithFlags(url, pageHost, flagsMask) }.getOrNull())
    }

    fun buildFilterFlags(settings: BrowserSettings): Int {
        var mask = 0
        if (settings.adBlockEnabled) mask = mask or FLAG_AD_BLOCK
        if (settings.antiTrackingEnabled) mask = mask or FLAG_ANTI_TRACKING
        if (settings.fingerprintProtectionEnabled) mask = mask or FLAG_FINGERPRINT
        if (settings.blockThirdPartyScripts) mask = mask or FLAG_STRICT_THIRD_PARTY
        return mask
    }

    private fun parseFilterDecision(raw: String?): FilterDecision? {
        if (raw.isNullOrEmpty()) return null
        val parts = raw.split('|', limit = 4)
        if (parts.size < 4) return null
        return FilterDecision(
            blocked = parts[0] == "1",
            category = FilterCategory.fromCode(parts[1]),
            estimatedBytesSaved = parts[2].toLongOrNull() ?: 0L,
            matchedRule = parts[3]
        )
    }

    // ---------- URL Sanitizer & Tracker ----------

    fun stripTrackingParams(url: String): String? =
        if (isRustNativeLoaded) runCatching { nativeStripTrackingParams(url) }.getOrNull() else null

    fun extractHost(url: String): String? =
        if (isRustNativeLoaded) runCatching { nativeExtractHost(url) }.getOrNull() else null

    fun isSameSite(hostA: String, hostB: String): Boolean? =
        if (isRustNativeLoaded) runCatching { nativeIsSameSite(hostA, hostB) }.getOrNull() else null

    fun upgradeToHttps(url: String): String? =
        if (isRustNativeLoaded) runCatching { nativeUpgradeToHttps(url) }.getOrNull() else null

    fun resolveUserInput(input: String, searchTemplate: String, httpsFirst: Boolean): String? =
        if (isRustNativeLoaded) runCatching { nativeResolveUserInput(input, searchTemplate, httpsFirst) }.getOrNull() else null

    // ---------- DNS / DoH Cache ----------

    data class NativeDohAnswer(val ip: String, val ttlSecs: Long, val blocked: Boolean)
    data class NativeDnsCacheEntry(val ip: String, val blocked: Boolean)

    fun parseDohJson(json: String): NativeDohAnswer? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeParseDohJson(json) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = raw.split('|', limit = 3)
        if (parts.size < 3) return null
        return NativeDohAnswer(
            ip = parts[0],
            ttlSecs = parts[1].toLongOrNull() ?: 300L,
            blocked = parts[2] == "1"
        )
    }

    fun dnsCacheGet(host: String): NativeDnsCacheEntry? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeDnsCacheGet(host) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = raw.split('|', limit = 2)
        if (parts.size < 2) return null
        return NativeDnsCacheEntry(ip = parts[0], blocked = parts[1] == "1")
    }

    fun dnsCachePut(host: String, ip: String, blocked: Boolean, ttlSecs: Long) {
        if (isRustNativeLoaded) runCatching { nativeDnsCachePut(host, ip, blocked, ttlSecs) }
    }

    fun dnsCacheClear() {
        if (isRustNativeLoaded) runCatching { nativeDnsCacheClear() }
    }

    // ---------- Memory Saver ----------

    fun selectTabsToSuspend(
        tabs: List<TabItem>,
        activeTabId: Long,
        mode: MemoryMode,
        nowMs: Long,
        forceLowRam: Boolean
    ): List<Long>? {
        if (!isRustNativeLoaded) return null
        val tsv = tabs
            .filter { !it.isHome }
            .joinToString("\n") { t ->
                val active = if (t.id == activeTabId) "1" else "0"
                val pinned = if (t.isPinned) "1" else "0"
                val suspended = if (t.isSuspended) "1" else "0"
                val dirty = if (t.hasUnsavedForm) "1" else "0"
                val lastSecs = (t.lastActiveAt / 1000L).coerceAtLeast(0L)
                "${t.id}\t$active\t$pinned\t$suspended\t$dirty\t$lastSecs"
            }
        val raw = runCatching {
            nativeSelectTabsToSuspend(tsv, mode.name, (nowMs / 1000L).coerceAtLeast(0L), forceLowRam)
        }.getOrNull() ?: return null
        if (raw.isBlank()) return emptyList()
        return raw.split(',').mapNotNull { it.trim().toLongOrNull() }
    }

    // ---------- Userscript Extension Engine ----------

    data class NativeParsedUserScript(
        val name: String,
        val version: String,
        val description: String,
        val runAt: ExtensionRunAt,
        val matchPatterns: List<String>
    )

    fun parseUserScript(script: String, fallbackName: String): NativeParsedUserScript? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeParseUserScript(script, fallbackName) }.getOrNull() ?: return null
        val lines = raw.split('\n', limit = 5)
        if (lines.size < 5) return null
        val runAt = if (lines[3] == "DOCUMENT_START") ExtensionRunAt.DOCUMENT_START else ExtensionRunAt.DOCUMENT_END
        val patterns = lines[4].split('\t').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("*://*/*") }
        return NativeParsedUserScript(
            name = lines[0],
            version = lines[1],
            description = lines[2],
            runAt = runAt,
            matchPatterns = patterns
        )
    }

    fun matchesUrlPatterns(patterns: List<String>, url: String): Boolean? {
        if (!isRustNativeLoaded) return null
        val joined = patterns.joinToString("\n")
        return runCatching { nativeMatchesUrlPatterns(joined, url) }.getOrNull()
    }

    // ---------- GitHub Release Updater ----------

    fun parseTagToVersionCode(tagName: String): Int? =
        if (isRustNativeLoaded) runCatching { nativeParseTagToVersionCode(tagName) }.getOrNull() else null

    fun compareSemver(verA: String, verB: String): Int? =
        if (isRustNativeLoaded) runCatching { nativeCompareSemver(verA, verB) }.getOrNull() else null

    fun parseGithubLatestRelease(jsonText: String): GithubReleaseInfo? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeParseGithubLatestRelease(jsonText) }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val parts = raw.split('\u001f', limit = 5)
        if (parts.size < 5) return null
        val code = parts[2].toIntOrNull() ?: return null
        return GithubReleaseInfo(
            tagName = parts[0],
            name = parts[1],
            versionCode = code,
            apkDownloadUrl = parts[3],
            body = parts[4]
        )
    }

    // ---------- Download & File Utilities ----------

    fun guessFileName(url: String, contentDisposition: String?, mimeType: String?): String? =
        if (isRustNativeLoaded) {
            runCatching {
                nativeGuessFileName(url, contentDisposition.orEmpty(), mimeType.orEmpty())
            }.getOrNull()?.takeIf { it.isNotBlank() }
        } else null

    fun isApkFile(fileName: String, mimeType: String = ""): Boolean? =
        if (isRustNativeLoaded) runCatching { nativeIsApkFile(fileName, mimeType) }.getOrNull() else null

    fun resolveMimeForFileName(fileName: String, fallbackMime: String?): String? =
        if (isRustNativeLoaded) {
            runCatching {
                nativeResolveMimeForFileName(fileName, fallbackMime.orEmpty())
            }.getOrNull()?.takeIf { it.isNotBlank() }
        } else null

    fun buildMimeCandidates(fileName: String, declaredMime: String?): List<String>? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeBuildMimeCandidates(fileName, declaredMime.orEmpty()) }.getOrNull() ?: return null
        return raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList().takeIf { it.isNotEmpty() }
    }

    fun formatBytes(bytes: Long): String? =
        if (isRustNativeLoaded) runCatching { nativeFormatBytes(bytes) }.getOrNull() else null

    fun sha256Hex(input: String): String? =
        if (isRustNativeLoaded) runCatching { nativeSha256Hex(input) }.getOrNull() else null

    // ---------- Favicon & Search Suggestions ----------

    fun extractIconCandidates(html: String, pageUrl: String): List<String>? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeExtractIconCandidates(html, pageUrl) }.getOrNull() ?: return null
        return raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    fun parseSearchSuggestions(json: String, maxItems: Int): List<String>? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeParseSearchSuggestions(json, maxItems) }.getOrNull() ?: return null
        return raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    // ---------- Data Saver & Cross-Site Navigation ----------

    fun shouldOpenCrossSiteInNewTab(
        currentUrl: String,
        targetUrl: String,
        isUserGesture: Boolean,
        openExternalInNewTab: Boolean
    ): Boolean? = if (isRustNativeLoaded) {
        runCatching {
            nativeShouldOpenCrossSiteInNewTab(currentUrl, targetUrl, isUserGesture, openExternalInNewTab)
        }.getOrNull()
    } else null

    fun estimateDataSaverBlockedBytes(
        requestUrl: String,
        isMainFrame: Boolean,
        dataSaverEnabled: Boolean,
        blockImages: Boolean
    ): Long? = if (isRustNativeLoaded) {
        runCatching {
            nativeEstimateDataSaverBlockedBytes(requestUrl, isMainFrame, dataSaverEnabled, blockImages)
        }.getOrNull()
    } else null

    // ---------- Security Headers & URL Risk ----------

    fun buildPrivacyHeaders(
        dnt: Boolean,
        gpc: Boolean,
        saveData: Boolean,
        acceptLanguage: String
    ): Map<String, String>? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeBuildPrivacyHeaders(dnt, gpc, saveData, acceptLanguage) }.getOrNull() ?: return null
        val map = mutableMapOf<String, String>()
        for (line in raw.lineSequence()) {
            val idx = line.indexOf('\t')
            if (idx > 0) {
                map[line.substring(0, idx)] = line.substring(idx + 1)
            }
        }
        return map
    }

    fun classifyUrlRisk(url: String): String? =
        if (isRustNativeLoaded) runCatching { nativeClassifyUrlRisk(url) }.getOrNull() else null

    // ---------- External JNI Declarations ----------

    private external fun nativeEngineVersion(): String
    private external fun nativeLoadRules(rules: String): Int
    private external fun nativeReplaceCustomRules(customRules: String): Int
    private external fun nativeSetSiteWhitelisted(host: String, whitelisted: Boolean)
    private external fun nativeIsKnownThreatDomain(host: String): Boolean
    private external fun nativeEvaluateRequest(url: String, pageHost: String, strictThirdParty: Boolean): String
    private external fun nativeEvaluateRequestWithFlags(url: String, pageHost: String, flagsMask: Int): String
    private external fun nativeStripTrackingParams(url: String): String
    private external fun nativeExtractHost(url: String): String
    private external fun nativeIsSameSite(hostA: String, hostB: String): Boolean
    private external fun nativeUpgradeToHttps(url: String): String
    private external fun nativeResolveUserInput(input: String, searchTemplate: String, httpsFirst: Boolean): String
    private external fun nativeParseDohJson(json: String): String
    private external fun nativeDnsCacheGet(host: String): String
    private external fun nativeDnsCachePut(host: String, ip: String, blocked: Boolean, ttlSecs: Long)
    private external fun nativeDnsCacheClear()
    private external fun nativeSelectTabsToSuspend(tabsTsv: String, modeCode: String, nowEpochSecs: Long, lowRamPressure: Boolean): String
    private external fun nativeParseUserScript(script: String, fallbackName: String): String
    private external fun nativeMatchesUrlPatterns(patternsJoined: String, url: String): Boolean
    private external fun nativeParseTagToVersionCode(tagName: String): Int
    private external fun nativeCompareSemver(verA: String, verB: String): Int
    private external fun nativeParseGithubLatestRelease(jsonText: String): String
    private external fun nativeGuessFileName(url: String, contentDisposition: String, mimeType: String): String
    private external fun nativeIsApkFile(fileName: String, mimeType: String): Boolean
    private external fun nativeResolveMimeForFileName(fileName: String, fallbackMime: String): String
    private external fun nativeBuildMimeCandidates(fileName: String, declaredMime: String): String
    private external fun nativeFormatBytes(bytes: Long): String
    private external fun nativeSha256Hex(input: String): String
    private external fun nativeExtractIconCandidates(html: String, pageUrl: String): String
    private external fun nativeParseSearchSuggestions(json: String, maxItems: Int): String
    private external fun nativeShouldOpenCrossSiteInNewTab(currentUrl: String, targetUrl: String, isUserGesture: Boolean, openExternalInNewTab: Boolean): Boolean
    private external fun nativeEstimateDataSaverBlockedBytes(requestUrl: String, isMainFrame: Boolean, dataSaverEnabled: Boolean, blockImages: Boolean): Long
    private external fun nativeBuildPrivacyHeaders(dnt: Boolean, gpc: Boolean, saveData: Boolean, acceptLanguage: String): String
    private external fun nativeClassifyUrlRisk(url: String): String
}
