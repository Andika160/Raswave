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

    data class NativeDownloadMetrics(val speedBytesPerSec: Long, val etaSeconds: Long)

    fun computeDownloadMetrics(
        prevSpeedBps: Long,
        deltaBytes: Long,
        elapsedMs: Long,
        downloadedBytes: Long,
        totalBytes: Long
    ): NativeDownloadMetrics? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeComputeDownloadMetrics(
                prevSpeedBps.coerceAtLeast(0L),
                deltaBytes.coerceAtLeast(0L),
                elapsedMs.coerceAtLeast(0L),
                downloadedBytes.coerceAtLeast(0L),
                totalBytes.coerceAtLeast(0L)
            )
        }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 2)
        if (parts.size < 2) return null
        return NativeDownloadMetrics(
            speedBytesPerSec = parts[0].toLongOrNull() ?: 0L,
            etaSeconds = parts[1].toLongOrNull() ?: -1L
        )
    }

    fun formatEtaSeconds(etaSeconds: Long, indonesian: Boolean): String? =
        if (isRustNativeLoaded && etaSeconds >= 0L) {
            runCatching { nativeFormatEtaSeconds(etaSeconds, indonesian) }.getOrNull()
        } else null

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

    // ---------- Batched Core Foundation (1.5.0) ----------

    sealed class SubresourceBatchResult {
        data class BlockedByShield(val decision: FilterDecision) : SubresourceBatchResult()
        data class BlockedByDataSaver(val savedBytes: Long) : SubresourceBatchResult()
    }

    data class NativeMemoryPlan(
        val pressureLevel: String,
        val deviceTier: String,
        val maxLiveTabs: Int,
        val maxThumbnails: Int,
        val maxFavicons: Int,
        val maxCacheMb: Long,
        val shouldTrimCaches: Boolean,
        val shouldPauseTimers: Boolean,
        val heapRatioPct: Int,
        val suspendTabIds: List<Long>,
        val reason: String
    )

    data class NativeHealthSummary(
        val status: String,
        val totalEvents: Long,
        val totalErrors: Long,
        val rendererCrashes: Long,
        val oomWarnings: Long
    )

    fun evaluateSubresourceBatch(
        url: String,
        pageHost: String,
        shieldsEnabled: Boolean,
        flagsMask: Int,
        dataSaverEnabled: Boolean,
        blockImages: Boolean
    ): SubresourceBatchResult? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeEvaluateSubresourceBatch(
                url = url,
                pageHost = pageHost,
                shieldsEnabled = shieldsEnabled,
                flagsMask = flagsMask,
                dataSaverEnabled = dataSaverEnabled,
                blockImages = blockImages
            )
        }.getOrNull() ?: return null
        if (raw.isEmpty()) return null
        val parts = raw.split('|', limit = 4)
        if (parts.size < 4) return null
        val bytes = parts[2].toLongOrNull() ?: 0L
        return when (parts[0]) {
            "AD" -> SubresourceBatchResult.BlockedByShield(
                FilterDecision(
                    blocked = true,
                    category = FilterCategory.fromCode(parts[1]),
                    estimatedBytesSaved = bytes,
                    matchedRule = parts[3]
                )
            )
            "DS" -> SubresourceBatchResult.BlockedByDataSaver(bytes)
            else -> null
        }
    }

    fun computeMemoryPlan(
        tabs: List<TabItem>,
        activeTabId: Long,
        mode: MemoryMode,
        nowMs: Long,
        totalRamMb: Long,
        availableRamMb: Long,
        androidLowMem: Boolean,
        heapUsedMb: Long,
        heapMaxMb: Long,
        trimLevel: Int,
        forceLowRam: Boolean
    ): NativeMemoryPlan? {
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
            nativeComputeMemoryPlan(
                tabsTsv = tsv,
                modeCode = mode.name,
                nowEpochSecs = (nowMs / 1000L).coerceAtLeast(0L),
                totalRamMb = totalRamMb.coerceAtLeast(0L),
                availRamMb = availableRamMb.coerceAtLeast(0L),
                androidLowMem = androidLowMem,
                heapUsedMb = heapUsedMb.coerceAtLeast(0L),
                heapMaxMb = heapMaxMb.coerceAtLeast(0L),
                trimLevel = trimLevel,
                forceLowRam = forceLowRam
            )
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val parts = raw.split('|', limit = 11)
        if (parts.size < 11) return null
        val suspendIds = if (parts[9].isBlank()) {
            emptyList()
        } else {
            parts[9].split(',').mapNotNull { it.trim().toLongOrNull() }
        }
        return NativeMemoryPlan(
            pressureLevel = parts[0],
            deviceTier = parts[1],
            maxLiveTabs = parts[2].toIntOrNull() ?: 1,
            maxThumbnails = parts[3].toIntOrNull() ?: 6,
            maxFavicons = parts[4].toIntOrNull() ?: 32,
            maxCacheMb = parts[5].toLongOrNull() ?: 48L,
            shouldTrimCaches = parts[6] == "1",
            shouldPauseTimers = parts[7] == "1",
            heapRatioPct = parts[8].toIntOrNull() ?: 0,
            suspendTabIds = suspendIds,
            reason = parts[10]
        )
    }

    data class NativeDeepFreezeDecision(
        val stateCode: String,
        val shouldDestroyAllWebViews: Boolean,
        val shouldTrimBitmaps: Boolean,
        val shouldPauseIdleJobs: Boolean,
        val freezeTabIds: List<Long>,
        val reason: String
    )

    fun evaluateDeepFreeze(
        tabs: List<TabItem>,
        activeTabId: Long,
        isForeground: Boolean,
        pressureLevelCode: String,
        activeWebViewCount: Int,
        idleSecs: Long,
        forceDeepFreeze: Boolean,
        protectPinnedAndDirty: Boolean
    ): NativeDeepFreezeDecision? {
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
            nativeEvaluateDeepFreeze(
                tabsTsv = tsv,
                isForeground = isForeground,
                pressureLevelCode = pressureLevelCode,
                activeWebViewCount = activeWebViewCount.coerceAtLeast(0),
                idleSecs = idleSecs.coerceAtLeast(0L),
                forceDeepFreeze = forceDeepFreeze,
                protectPinnedAndDirty = protectPinnedAndDirty
            )
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val parts = raw.split('|', limit = 6)
        if (parts.size < 6) return null
        val freezeIds = if (parts[4].isBlank()) {
            emptyList()
        } else {
            parts[4].split(',').mapNotNull { it.trim().toLongOrNull() }
        }
        return NativeDeepFreezeDecision(
            stateCode = parts[0],
            shouldDestroyAllWebViews = parts[1] == "1",
            shouldTrimBitmaps = parts[2] == "1",
            shouldPauseIdleJobs = parts[3] == "1",
            freezeTabIds = freezeIds,
            reason = parts[5]
        )
    }

    fun recordDiagnosticEvent(
        category: String,
        message: String,
        timestampMs: Long = System.currentTimeMillis()
    ): String? {
        if (!isRustNativeLoaded) return null
        return runCatching {
            nativeRecordDiagnosticEvent((timestampMs / 1000L).coerceAtLeast(0L), category, message)
        }.getOrNull()
    }

    fun getNativeHealthSummary(): NativeHealthSummary? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeGetNativeHealthSummary() }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 5)
        if (parts.size < 5) return null
        return NativeHealthSummary(
            status = parts[0],
            totalEvents = parts[1].toLongOrNull() ?: 0L,
            totalErrors = parts[2].toLongOrNull() ?: 0L,
            rendererCrashes = parts[3].toLongOrNull() ?: 0L,
            oomWarnings = parts[4].toLongOrNull() ?: 0L
        )
    }

    // ---------- Performance, Startup & Task Scheduler (1.5.0) ----------

    data class NativeStartupReport(
        val grade: String,
        val coldStartMs: Long,
        val rulesLoadMs: Long,
        val avgWarmResumeMs: Long,
        val warmSampleCount: Int
    )

    enum class TaskAction { RUN, DEFER, SKIP }

    data class NativeTaskSchedule(
        val action: TaskAction,
        val deferMs: Long,
        val reason: String
    )

    data class NativePerformanceSnapshot(
        val startupGrade: String,
        val coldStartMs: Long,
        val avgWarmResumeMs: Long,
        val statsFlushIntervalMs: Long,
        val pauseInactiveWebViews: Boolean,
        val deferBackgroundJobs: Boolean
    )

    fun recordStartupMetric(
        elapsedMs: Long,
        rulesLoadMs: Long = 0L,
        isCold: Boolean = true
    ): NativeStartupReport? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeRecordStartupMetric(
                elapsedMs = elapsedMs.coerceAtLeast(0L),
                rulesLoadMs = rulesLoadMs.coerceAtLeast(0L),
                isCold = isCold
            )
        }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 5)
        if (parts.size < 5) return null
        return NativeStartupReport(
            grade = parts[0],
            coldStartMs = parts[1].toLongOrNull() ?: elapsedMs,
            rulesLoadMs = parts[2].toLongOrNull() ?: rulesLoadMs,
            avgWarmResumeMs = parts[3].toLongOrNull() ?: 0L,
            warmSampleCount = parts[4].toIntOrNull() ?: 0
        )
    }

    fun evaluateTaskSchedule(
        taskId: String,
        priority: Int,
        isForeground: Boolean,
        isPageLoading: Boolean,
        pressureLevelCode: String,
        nowEpochSecs: Long = System.currentTimeMillis() / 1000L,
        lastRunEpochSecs: Long = 0L,
        minIntervalSecs: Long = 0L
    ): NativeTaskSchedule? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeEvaluateTaskSchedule(
                taskId = taskId,
                priority = priority,
                isForeground = isForeground,
                isPageLoading = isPageLoading,
                pressureLevelCode = pressureLevelCode,
                nowEpochSecs = nowEpochSecs.coerceAtLeast(0L),
                lastRunEpochSecs = lastRunEpochSecs.coerceAtLeast(0L),
                minIntervalSecs = minIntervalSecs.coerceAtLeast(0L)
            )
        }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 3)
        if (parts.size < 3) return null
        val action = when (parts[0]) {
            "DEFER" -> TaskAction.DEFER
            "SKIP" -> TaskAction.SKIP
            else -> TaskAction.RUN
        }
        return NativeTaskSchedule(
            action = action,
            deferMs = parts[1].toLongOrNull() ?: 0L,
            reason = parts[2]
        )
    }

    fun getPerformanceSnapshot(
        isForeground: Boolean,
        activeLoadingTabs: Int,
        pressureLevelCode: String
    ): NativePerformanceSnapshot? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeGetPerformanceSnapshot(
                isForeground = isForeground,
                activeLoadingTabs = activeLoadingTabs.coerceAtLeast(0),
                pressureLevelCode = pressureLevelCode
            )
        }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 6)
        if (parts.size < 6) return null
        return NativePerformanceSnapshot(
            startupGrade = parts[0],
            coldStartMs = parts[1].toLongOrNull() ?: 0L,
            avgWarmResumeMs = parts[2].toLongOrNull() ?: 0L,
            statsFlushIntervalMs = parts[3].toLongOrNull() ?: 350L,
            pauseInactiveWebViews = parts[4] == "1",
            deferBackgroundJobs = parts[5] == "1"
        )
    }

    // ---------- Network Telemetry, Redirects, Permissions & Security Audit (1.5.0) ----------

    data class NativeNetworkAssessment(
        val errorClass: String,
        val avgLatencyMs: Long,
        val failureRatePct: Int,
        val suggestDohTunnel: Boolean
    )

    data class NativeRedirectAnalysis(
        val verdict: String,
        val targetRisk: String,
        val reason: String
    )

    data class NativeDownloadRisk(
        val riskLevel: String,
        val isApk: Boolean,
        val reason: String
    )

    data class NativePermissionDecision(
        val allowed: Boolean,
        val reason: String
    )

    data class NativeSecurityAuditSummary(
        val posture: String,
        val totalEvents: Long,
        val tlsBlocks: Long,
        val threatBlocks: Long,
        val dnsBlocks: Long,
        val downgradeBlocks: Long
    )

    fun recordNetworkSample(
        latencyMs: Long,
        success: Boolean,
        statusCode: Int = if (success) 200 else 0,
        errorDesc: String = ""
    ): NativeNetworkAssessment? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeRecordNetworkSample(
                latencyMs = latencyMs.coerceAtLeast(0L),
                success = success,
                statusCode = statusCode,
                errorDesc = errorDesc
            )
        }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 4)
        if (parts.size < 4) return null
        return NativeNetworkAssessment(
            errorClass = parts[0],
            avgLatencyMs = parts[1].toLongOrNull() ?: latencyMs,
            failureRatePct = parts[2].toIntOrNull() ?: 0,
            suggestDohTunnel = parts[3] == "1"
        )
    }

    fun analyzeRedirect(fromUrl: String, toUrl: String, hopCount: Int): NativeRedirectAnalysis? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeAnalyzeRedirect(fromUrl, toUrl, hopCount.coerceAtLeast(0))
        }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 3)
        if (parts.size < 3) return null
        return NativeRedirectAnalysis(
            verdict = parts[0],
            targetRisk = parts[1],
            reason = parts[2]
        )
    }

    fun analyzeDownloadRisk(url: String, fileName: String, mimeType: String = ""): NativeDownloadRisk? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeAnalyzeDownloadRisk(url, fileName, mimeType)
        }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 3)
        if (parts.size < 3) return null
        return NativeDownloadRisk(
            riskLevel = parts[0],
            isApk = parts[1] == "1",
            reason = parts[2]
        )
    }

    data class NativeCanonicalOrigin(
        val origin: String,
        val scheme: String,
        val host: String,
        val port: Int?,
        val isHttps: Boolean,
        val isSecureContext: Boolean,
        val isSuspiciousPunycode: Boolean
    )

    data class NativePermissionPolicyResult(
        val actionCode: String,
        val canonicalOrigin: String,
        val reason: String
    )

    fun evaluateSitePermission(
        originUrl: String,
        permissionCode: String,
        isPrivate: Boolean
    ): NativePermissionDecision? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeEvaluateSitePermission(originUrl, permissionCode, isPrivate)
        }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 2)
        if (parts.size < 2) return null
        return NativePermissionDecision(
            allowed = parts[0] == "ALLOW",
            reason = parts[1]
        )
    }

    fun canonicalizeOrigin(rawUrl: String): NativeCanonicalOrigin? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeCanonicalizeOrigin(rawUrl)
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = raw.split('|', limit = 7)
        if (parts.size < 7) return null
        val portVal = parts[3].toIntOrNull()?.takeIf { it > 0 }
        return NativeCanonicalOrigin(
            origin = parts[0],
            scheme = parts[1],
            host = parts[2],
            port = portVal,
            isHttps = parts[4] == "1",
            isSecureContext = parts[5] == "1",
            isSuspiciousPunycode = parts[6] == "1"
        )
    }

    fun evaluateSitePermissionPolicy(
        originUrl: String,
        permissionCode: String,
        siteStateCode: String,
        defaultStateCode: String,
        isPrivate: Boolean,
        androidRuntimeGranted: Boolean
    ): NativePermissionPolicyResult? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeEvaluateSitePermissionPolicy(
                originUrl = originUrl,
                permissionCode = permissionCode,
                siteStateCode = siteStateCode,
                defaultStateCode = defaultStateCode,
                isPrivate = isPrivate,
                androidRuntimeGranted = androidRuntimeGranted
            )
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = raw.split('|', limit = 3)
        if (parts.size < 3) return null
        return NativePermissionPolicyResult(
            actionCode = parts[0],
            canonicalOrigin = parts[1],
            reason = parts[2]
        )
    }

    data class NativeMicrophoneDiagnostic(
        val statusCode: String,
        val canGrantWebView: Boolean,
        val shouldOpenAppSettings: Boolean,
        val canonicalOrigin: String
    )

    fun diagnoseMicrophoneAccess(
        originUrl: String,
        siteStateCode: String,
        defaultStateCode: String,
        isPrivate: Boolean,
        hasMicHardware: Boolean,
        androidPermGranted: Boolean,
        androidPermPermanentlyDenied: Boolean,
        androidPrivacyBlocked: Boolean,
        micInUseByOtherApp: Boolean
    ): NativeMicrophoneDiagnostic? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeDiagnoseMicrophoneAccess(
                originUrl = originUrl,
                siteStateCode = siteStateCode,
                defaultStateCode = defaultStateCode,
                isPrivate = isPrivate,
                hasMicHardware = hasMicHardware,
                androidPermGranted = androidPermGranted,
                androidPermPermanentlyDenied = androidPermPermanentlyDenied,
                androidPrivacyBlocked = androidPrivacyBlocked,
                micInUseByOtherApp = micInUseByOtherApp
            )
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = raw.split('|', limit = 4)
        if (parts.size < 4) return null
        return NativeMicrophoneDiagnostic(
            statusCode = parts[0],
            canGrantWebView = parts[1] == "1",
            shouldOpenAppSettings = parts[2] == "1",
            canonicalOrigin = parts[3]
        )
    }

    fun recordSecurityEvent(
        kindCode: String,
        detail: String,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        if (isRustNativeLoaded) {
            runCatching {
                nativeRecordSecurityEvent((timestampMs / 1000L).coerceAtLeast(0L), kindCode, detail)
            }
        }
    }

    fun getSecurityAuditSummary(): NativeSecurityAuditSummary? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeGetSecurityAuditSummary() }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 6)
        if (parts.size < 6) return null
        return NativeSecurityAuditSummary(
            posture = parts[0],
            totalEvents = parts[1].toLongOrNull() ?: 0L,
            tlsBlocks = parts[2].toLongOrNull() ?: 0L,
            threatBlocks = parts[3].toLongOrNull() ?: 0L,
            dnsBlocks = parts[4].toLongOrNull() ?: 0L,
            downgradeBlocks = parts[5].toLongOrNull() ?: 0L
        )
    }

    // ---------- Storage Eviction & Battery Idle Maintenance (1.5.0) ----------

    data class NativeIdleMaintenancePlan(
        val batteryProfile: String,
        val storageHealth: String,
        val runCacheEviction: Boolean,
        val runTempCleanup: Boolean,
        val runFilterSync: Boolean,
        val throttleBackgroundTimers: Boolean,
        val faviconTargetBytes: Long,
        val tabStateMaxAgeSecs: Long
    )

    fun planIdleMaintenance(
        power: DevicePowerSnapshot,
        pressureCode: String,
        cacheUsedBytes: Long,
        faviconDirBytes: Long,
        budgetMb: Long,
        isForeground: Boolean
    ): NativeIdleMaintenancePlan? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativePlanIdleMaintenance(
                levelPct = power.batteryLevelPct,
                isCharging = power.isCharging,
                powerSave = power.powerSaveMode,
                thermalStatus = power.thermalStatus,
                tempTenthsC = power.tempTenthsC,
                pressureCode = pressureCode,
                cacheUsedBytes = cacheUsedBytes.coerceAtLeast(0L),
                faviconDirBytes = faviconDirBytes.coerceAtLeast(0L),
                budgetMb = budgetMb.coerceAtLeast(16L),
                freeStorageMb = power.freeStorageMb.coerceAtLeast(0L),
                isForeground = isForeground
            )
        }.getOrNull() ?: return null
        val parts = raw.split('|', limit = 8)
        if (parts.size < 8) return null
        return NativeIdleMaintenancePlan(
            batteryProfile = parts[0],
            storageHealth = parts[1],
            runCacheEviction = parts[2] == "1",
            runTempCleanup = parts[3] == "1",
            runFilterSync = parts[4] == "1",
            throttleBackgroundTimers = parts[5] == "1",
            faviconTargetBytes = parts[6].toLongOrNull() ?: (12L * 1024L * 1024L),
            tabStateMaxAgeSecs = parts[7].toLongOrNull() ?: (14L * 24L * 3600L)
        )
    }

    fun selectCacheEvictions(
        entriesTsv: String,
        targetMaxBytes: Long,
        maxFiles: Int,
        maxAgeSecs: Long,
        nowEpochSecs: Long = System.currentTimeMillis() / 1000L
    ): List<String>? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeSelectCacheEvictions(
                entriesTsv = entriesTsv,
                targetMaxBytes = targetMaxBytes.coerceAtLeast(0L),
                maxFiles = maxFiles.coerceAtLeast(0),
                maxAgeSecs = maxAgeSecs.coerceAtLeast(0L),
                nowEpochSecs = nowEpochSecs.coerceAtLeast(0L)
            )
        }.getOrNull() ?: return null
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    fun trimMemory(level: Int) {
        if (isRustNativeLoaded) {
            runCatching { nativeTrimMemory(level) }
        }
    }

    // ---------- In-Page Translation Parser ----------

    fun parseTranslateResponse(json: String): Pair<String, String>? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeParseTranslateResponse(json) }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val sep = raw.indexOf('\u001f')
        if (sep <= 0) return null
        val detected = raw.substring(0, sep)
        val translated = raw.substring(sep + 1)
        return detected to translated
    }

    fun normalizeTranslateLang(langCode: String): String? =
        if (isRustNativeLoaded) {
            runCatching { nativeNormalizeTranslateLang(langCode) }.getOrNull()?.takeIf { it.isNotBlank() }
        } else null

    fun chunkTextForTranslation(text: String, maxChars: Int): List<String>? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching { nativeChunkTextForTranslation(text, maxChars) }.getOrNull() ?: return null
        if (raw.isEmpty()) return emptyList()
        return raw.split('\u001f').filter { it.isNotEmpty() }
    }

    fun deduplicateTranslateTexts(items: List<String>): Pair<List<String>, IntArray>? {
        if (!isRustNativeLoaded || items.isEmpty()) return null
        if (items.any { it.contains('\u001f') || it.contains('\u001e') }) return null
        val raw = runCatching {
            nativeDeduplicateTranslateTexts(items.joinToString("\u001f"))
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val sep = raw.indexOf('\u001e')
        if (sep <= 0) return null
        val indexParts = raw.substring(0, sep).split(',')
        if (indexParts.size != items.size) return null
        val indices = IntArray(indexParts.size) { idx ->
            indexParts[idx].toIntOrNull() ?: return null
        }
        val unique = raw.substring(sep + 1).split('\u001f')
        return unique to indices
    }

    fun translationCacheGet(sourceLang: String, targetLang: String, text: String): String? {
        if (!isRustNativeLoaded) return null
        return runCatching { nativeTranslationCacheGet(sourceLang, targetLang, text) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun translationCachePut(sourceLang: String, targetLang: String, text: String, translated: String) {
        if (!isRustNativeLoaded) return
        runCatching { nativeTranslationCachePut(sourceLang, targetLang, text, translated) }
    }

    fun translationCacheClear() {
        if (!isRustNativeLoaded) return
        runCatching { nativeTranslationCacheClear() }
    }

    fun translationCacheSize(): Int? =
        if (isRustNativeLoaded) runCatching { nativeTranslationCacheSize() }.getOrNull() else null

    fun startTranslationJob(tabId: Long, totalItems: Int): Long? =
        if (isRustNativeLoaded) runCatching { nativeStartTranslationJob(tabId, totalItems) }.getOrNull() else null

    fun updateTranslationJob(
        tabId: Long,
        generation: Long,
        stage: String,
        completed: Int,
        total: Int
    ): Boolean? = if (isRustNativeLoaded) {
        runCatching { nativeUpdateTranslationJob(tabId, generation, stage, completed, total) }.getOrNull()
    } else null

    fun isTranslationJobCurrent(tabId: Long, generation: Long): Boolean? =
        if (isRustNativeLoaded) runCatching { nativeIsTranslationJobCurrent(tabId, generation) }.getOrNull() else null

    fun cancelTranslationJob(tabId: Long) {
        if (!isRustNativeLoaded) return
        runCatching { nativeCancelTranslationJob(tabId) }
    }

    // ---------- First Launch Onboarding Core ----------

    data class NativeOnboardingDecision(
        val stepIndex: Int,
        val stepCode: String,
        val shouldExit: Boolean,
        val markCompleted: Boolean,
        val progressPct: Int,
        val canGoBack: Boolean,
        val canSkip: Boolean
    )

    fun shouldShowOnboarding(
        completed: Boolean,
        hasExistingUserData: Boolean,
        forceRestart: Boolean
    ): Boolean? = if (isRustNativeLoaded) {
        runCatching {
            nativeShouldShowOnboarding(completed, hasExistingUserData, forceRestart)
        }.getOrNull()
    } else null

    fun evaluateOnboardingTransition(
        currentStep: Int,
        actionCode: String
    ): NativeOnboardingDecision? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeEvaluateOnboardingTransition(currentStep.coerceIn(0, 3), actionCode)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val parts = raw.split('|', limit = 7)
        if (parts.size < 7) return null
        return NativeOnboardingDecision(
            stepIndex = parts[0].toIntOrNull()?.coerceIn(0, 3) ?: 0,
            stepCode = parts[1],
            shouldExit = parts[2] == "1",
            markCompleted = parts[3] == "1",
            progressPct = parts[4].toIntOrNull()?.coerceIn(0, 100) ?: 25,
            canGoBack = parts[5] == "1",
            canSkip = parts[6] == "1"
        )
    }

    fun normalizeOnboardingChoices(
        searchEngineCode: String,
        themeModeCode: String
    ): Pair<String, String>? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeNormalizeOnboardingChoices(searchEngineCode, themeModeCode)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val parts = raw.split('|', limit = 2)
        if (parts.size < 2) return null
        return parts[0] to parts[1]
    }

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
    private external fun nativeComputeDownloadMetrics(
        prevSpeedBps: Long,
        deltaBytes: Long,
        elapsedMs: Long,
        downloadedBytes: Long,
        totalBytes: Long
    ): String
    private external fun nativeFormatEtaSeconds(etaSecs: Long, indonesian: Boolean): String
    private external fun nativeExtractIconCandidates(html: String, pageUrl: String): String
    private external fun nativeParseSearchSuggestions(json: String, maxItems: Int): String
    private external fun nativeShouldOpenCrossSiteInNewTab(currentUrl: String, targetUrl: String, isUserGesture: Boolean, openExternalInNewTab: Boolean): Boolean
    private external fun nativeEstimateDataSaverBlockedBytes(requestUrl: String, isMainFrame: Boolean, dataSaverEnabled: Boolean, blockImages: Boolean): Long
    private external fun nativeBuildPrivacyHeaders(dnt: Boolean, gpc: Boolean, saveData: Boolean, acceptLanguage: String): String
    private external fun nativeClassifyUrlRisk(url: String): String
    private external fun nativeEvaluateSubresourceBatch(
        url: String,
        pageHost: String,
        shieldsEnabled: Boolean,
        flagsMask: Int,
        dataSaverEnabled: Boolean,
        blockImages: Boolean
    ): String?
    private external fun nativeComputeMemoryPlan(
        tabsTsv: String,
        modeCode: String,
        nowEpochSecs: Long,
        totalRamMb: Long,
        availRamMb: Long,
        androidLowMem: Boolean,
        heapUsedMb: Long,
        heapMaxMb: Long,
        trimLevel: Int,
        forceLowRam: Boolean
    ): String
    private external fun nativeRecordDiagnosticEvent(timestampSecs: Long, category: String, message: String): String
    private external fun nativeGetNativeHealthSummary(): String
    private external fun nativeRecordStartupMetric(elapsedMs: Long, rulesLoadMs: Long, isCold: Boolean): String
    private external fun nativeEvaluateTaskSchedule(
        taskId: String,
        priority: Int,
        isForeground: Boolean,
        isPageLoading: Boolean,
        pressureLevelCode: String,
        nowEpochSecs: Long,
        lastRunEpochSecs: Long,
        minIntervalSecs: Long
    ): String
    private external fun nativeGetPerformanceSnapshot(
        isForeground: Boolean,
        activeLoadingTabs: Int,
        pressureLevelCode: String
    ): String
    private external fun nativeRecordNetworkSample(
        latencyMs: Long,
        success: Boolean,
        statusCode: Int,
        errorDesc: String
    ): String
    private external fun nativeAnalyzeRedirect(
        fromUrl: String,
        toUrl: String,
        hopCount: Int
    ): String
    private external fun nativeAnalyzeDownloadRisk(
        url: String,
        fileName: String,
        mimeType: String
    ): String
    private external fun nativeEvaluateSitePermission(
        originUrl: String,
        permissionCode: String,
        isPrivate: Boolean
    ): String
    private external fun nativeCanonicalizeOrigin(rawUrl: String): String
    private external fun nativeEvaluateSitePermissionPolicy(
        originUrl: String,
        permissionCode: String,
        siteStateCode: String,
        defaultStateCode: String,
        isPrivate: Boolean,
        androidRuntimeGranted: Boolean
    ): String
    private external fun nativeDiagnoseMicrophoneAccess(
        originUrl: String,
        siteStateCode: String,
        defaultStateCode: String,
        isPrivate: Boolean,
        hasMicHardware: Boolean,
        androidPermGranted: Boolean,
        androidPermPermanentlyDenied: Boolean,
        androidPrivacyBlocked: Boolean,
        micInUseByOtherApp: Boolean
    ): String
    private external fun nativeRecordSecurityEvent(
        timestampSecs: Long,
        kindCode: String,
        detail: String
    )
    private external fun nativeGetSecurityAuditSummary(): String
    private external fun nativePlanIdleMaintenance(
        levelPct: Int,
        isCharging: Boolean,
        powerSave: Boolean,
        thermalStatus: Int,
        tempTenthsC: Int,
        pressureCode: String,
        cacheUsedBytes: Long,
        faviconDirBytes: Long,
        budgetMb: Long,
        freeStorageMb: Long,
        isForeground: Boolean
    ): String
    private external fun nativeSelectCacheEvictions(
        entriesTsv: String,
        targetMaxBytes: Long,
        maxFiles: Int,
        maxAgeSecs: Long,
        nowEpochSecs: Long
    ): String
    private external fun nativeTrimMemory(level: Int)
    private external fun nativeParseTranslateResponse(json: String): String
    private external fun nativeNormalizeTranslateLang(langCode: String): String
    private external fun nativeEvaluateDeepFreeze(
        tabsTsv: String,
        isForeground: Boolean,
        pressureLevelCode: String,
        activeWebViewCount: Int,
        idleSecs: Long,
        forceDeepFreeze: Boolean,
        protectPinnedAndDirty: Boolean
    ): String
    private external fun nativeShouldShowOnboarding(
        completed: Boolean,
        hasExistingUserData: Boolean,
        forceRestart: Boolean
    ): Boolean
    private external fun nativeEvaluateOnboardingTransition(
        currentStep: Int,
        actionCode: String
    ): String
    private external fun nativeNormalizeOnboardingChoices(
        searchEngineCode: String,
        themeModeCode: String
    ): String

    // ---------- Wallpaper Metadata & Decode Policy ----------

    data class NativeWallpaperConfig(
        val sourceCode: String,
        val builtinId: String,
        val blurDp: Float,
        val brightness: Float,
        val overlayDarkness: Float,
        val opacity: Float,
        val scaleCode: String,
        val positionCode: String
    )

    fun normalizeWallpaperConfig(
        sourceCode: String,
        builtinId: String,
        blurDp: Float,
        brightness: Float,
        overlayDarkness: Float,
        opacity: Float,
        scaleCode: String,
        positionCode: String
    ): NativeWallpaperConfig? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeNormalizeWallpaperConfig(
                sourceCode, builtinId, blurDp, brightness, overlayDarkness, opacity, scaleCode, positionCode
            )
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val p = raw.split('|', limit = 8)
        if (p.size < 8) return null
        return NativeWallpaperConfig(
            sourceCode = p[0],
            builtinId = p[1],
            blurDp = p[2].toFloatOrNull() ?: 0f,
            brightness = p[3].toFloatOrNull() ?: 1.0f,
            overlayDarkness = p[4].toFloatOrNull() ?: 0.35f,
            opacity = p[5].toFloatOrNull() ?: 1.0f,
            scaleCode = p[6],
            positionCode = p[7]
        )
    }

    fun recommendWallpaperMaxDim(
        screenLongestPx: Int,
        isThumbnail: Boolean,
        lowRamMode: Boolean
    ): Int? {
        if (!isRustNativeLoaded) return null
        return runCatching {
            nativeRecommendWallpaperMaxDim(screenLongestPx, isThumbnail, lowRamMode)
        }.getOrNull()?.takeIf { it > 0 }
    }

    fun calcWallpaperSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        maxDimension: Int
    ): Int? {
        if (!isRustNativeLoaded) return null
        return runCatching {
            nativeCalcWallpaperSampleSize(rawWidth, rawHeight, maxDimension)
        }.getOrNull()?.takeIf { it >= 1 }
    }

    private external fun nativeNormalizeWallpaperConfig(
        sourceCode: String,
        builtinId: String,
        blurDp: Float,
        brightness: Float,
        overlayDarkness: Float,
        opacity: Float,
        scaleCode: String,
        positionCode: String
    ): String

    private external fun nativeRecommendWallpaperMaxDim(
        screenLongestPx: Int,
        isThumbnail: Boolean,
        lowRamMode: Boolean
    ): Int

    private external fun nativeCalcWallpaperSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        maxDimension: Int
    ): Int

    // ---------- Adaptive Download Engine Policy (v1.24.0) ----------

    data class NativeDownloadPolicy(
        val maxParallelDownloads: Int,
        val segmentsPerFile: Int,
        val ioBufferBytes: Int,
        val useMultiConnection: Boolean,
        val maxRetries: Int
    )

    data class NativeSegmentRange(
        val index: Int,
        val start: Long,
        val end: Long
    )

    fun recommendDownloadPolicy(
        fileSizeBytes: Long,
        acceptsRange: Boolean,
        hasValidator: Boolean,
        networkTier: String,
        lowRamMode: Boolean
    ): NativeDownloadPolicy? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativeRecommendDownloadPolicy(fileSizeBytes, acceptsRange, hasValidator, networkTier, lowRamMode)
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val p = raw.split('|', limit = 5)
        if (p.size < 5) return null
        return NativeDownloadPolicy(
            maxParallelDownloads = p[0].toIntOrNull()?.coerceIn(1, 3) ?: 1,
            segmentsPerFile = p[1].toIntOrNull()?.coerceIn(1, 4) ?: 1,
            ioBufferBytes = p[2].toIntOrNull()?.coerceIn(16 * 1024, 128 * 1024) ?: 32 * 1024,
            useMultiConnection = p[3] == "1",
            maxRetries = p[4].toIntOrNull()?.coerceIn(1, 6) ?: 3
        )
    }

    fun planDownloadSegments(
        totalBytes: Long,
        requestedCount: Int,
        minSegmentBytes: Long = 512L * 1024L
    ): List<NativeSegmentRange>? {
        if (!isRustNativeLoaded) return null
        val raw = runCatching {
            nativePlanDownloadSegments(totalBytes, requestedCount, minSegmentBytes)
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        return raw.split(',').mapNotNull { token ->
            val parts = token.split(':')
            if (parts.size != 3) return@mapNotNull null
            val idx = parts[0].toIntOrNull() ?: return@mapNotNull null
            val start = parts[1].toLongOrNull() ?: return@mapNotNull null
            val end = parts[2].toLongOrNull() ?: return@mapNotNull null
            NativeSegmentRange(idx, start, end)
        }.takeIf { it.isNotEmpty() }
    }

    fun validateContentRange(
        header: String,
        expectedStart: Long,
        expectedEnd: Long,
        expectedTotal: Long = -1L
    ): Boolean? {
        if (!isRustNativeLoaded) return null
        return runCatching {
            nativeValidateContentRange(header, expectedStart, expectedEnd, expectedTotal)
        }.getOrNull()
    }

    fun computeRetryBackoffMs(attempt: Int, baseMs: Long, maxMs: Long): Long? {
        if (!isRustNativeLoaded) return null
        return runCatching {
            nativeComputeRetryBackoffMs(attempt, baseMs, maxMs)
        }.getOrNull()?.takeIf { it >= 0L }
    }

    fun adaptDownloadConnections(
        currentConns: Int,
        baselineBps: Long,
        currentBps: Long,
        maxConns: Int
    ): Int? {
        if (!isRustNativeLoaded) return null
        return runCatching {
            nativeAdaptDownloadConnections(currentConns, baselineBps, currentBps, maxConns)
        }.getOrNull()?.takeIf { it >= 1 }
    }

    private external fun nativeRecommendDownloadPolicy(
        fileSizeBytes: Long,
        acceptsRange: Boolean,
        hasValidator: Boolean,
        networkTier: String,
        lowRamMode: Boolean
    ): String

    private external fun nativePlanDownloadSegments(
        totalBytes: Long,
        requestedCount: Int,
        minSegmentBytes: Long
    ): String

    private external fun nativeValidateContentRange(
        header: String,
        expectedStart: Long,
        expectedEnd: Long,
        expectedTotal: Long
    ): Boolean

    private external fun nativeComputeRetryBackoffMs(
        attempt: Int,
        baseMs: Long,
        maxMs: Long
    ): Long

    private external fun nativeAdaptDownloadConnections(
        currentConns: Int,
        baselineBps: Long,
        currentBps: Long,
        maxConns: Int
    ): Int

    private external fun nativeChunkTextForTranslation(
        text: String,
        maxChars: Int
    ): String

    private external fun nativeDeduplicateTranslateTexts(
        packedTexts: String
    ): String

    private external fun nativeTranslationCacheGet(
        sourceLang: String,
        targetLang: String,
        text: String
    ): String

    private external fun nativeTranslationCachePut(
        sourceLang: String,
        targetLang: String,
        text: String,
        translated: String
    )

    private external fun nativeTranslationCacheClear()

    private external fun nativeTranslationCacheSize(): Int

    private external fun nativeStartTranslationJob(
        tabId: Long,
        totalItems: Int
    ): Long

    private external fun nativeUpdateTranslationJob(
        tabId: Long,
        generation: Long,
        stage: String,
        completed: Int,
        total: Int
    ): Boolean

    private external fun nativeIsTranslationJobCurrent(
        tabId: Long,
        generation: Long
    ): Boolean

    private external fun nativeCancelTranslationJob(
        tabId: Long
    )
}
