package com.example.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Process
import java.io.File

enum class MemoryPressureLevel(val code: String) {
    NORMAL("NORMAL"),
    MODERATE("MODERATE"),
    ELEVATED("ELEVATED"),
    CRITICAL("CRITICAL");

    companion object {
        fun fromCode(code: String): MemoryPressureLevel =
            entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: NORMAL
    }
}

data class MemoryPlan(
    val pressureLevel: MemoryPressureLevel,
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

data class DeepFreezeDecision(
    val state: DeepFreezeState,
    val shouldDestroyAllWebViews: Boolean,
    val shouldTrimBitmaps: Boolean,
    val shouldPauseIdleJobs: Boolean,
    val freezeTabIds: List<Long>,
    val reason: String
)

/**
 * Memory-aware tab suspension & Deep Freeze telemetry engine.
 * Reports distinct OS memory metrics without double-counting shared pages or mistaking disk cacheDir for RAM.
 */
object MemorySaverManager {

    private fun readSelfVmRssMb(): Double = runCatching {
        val status = File("/proc/self/status")
        if (!status.exists()) return@runCatching 0.0
        status.useLines { lines ->
            for (line in lines) {
                if (line.startsWith("VmRSS:")) {
                    val kb = line.substringAfter("VmRSS:").trim().takeWhile(Char::isDigit).toLongOrNull()
                    if (kb != null && kb > 0L) return@useLines kb / 1024.0
                }
            }
            0.0
        }
    }.getOrDefault(0.0)

    private data class RendererProcessMemory(
        val pssMb: Double,
        val rssMb: Double,
        val processCount: Int,
        val available: Boolean
    )

    private fun measureRendererProcesses(
        am: ActivityManager,
        activeWebViewCount: Int
    ): RendererProcessMemory {
        val myUid = Process.myUid()
        val myPid = Process.myPid()
        val running = runCatching { am.runningAppProcesses }.getOrNull().orEmpty()
        val rendererPids = running.filter { proc ->
            proc.uid == myUid &&
                proc.pid != myPid &&
                (proc.processName.contains("sandboxed_process", ignoreCase = true) ||
                    proc.processName.contains("webview", ignoreCase = true) ||
                    proc.processName.contains("privileged_process", ignoreCase = true))
        }.map { it.pid }

        if (rendererPids.isEmpty()) {
            return RendererProcessMemory(
                pssMb = 0.0,
                rssMb = 0.0,
                processCount = 0,
                // When no WebView is active, 0 renderer processes is expected and accurate;
                // if activeWebViewCount > 0, isolated renderer stats are hidden by Android OS sandbox.
                available = activeWebViewCount == 0
            )
        }

        val infos = runCatching { am.getProcessMemoryInfo(rendererPids.toIntArray()) }.getOrNull().orEmpty()
        var totalPssKb = 0L
        var totalRssKb = 0L
        for (mi in infos) {
            totalPssKb += mi.totalPss.coerceAtLeast(0).toLong()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val rss = runCatching { mi.getMemoryStat("summary.total-rss")?.toLongOrNull() }.getOrNull()
                if (rss != null && rss > 0L) {
                    totalRssKb += rss
                }
            }
        }
        return RendererProcessMemory(
            pssMb = totalPssKb / 1024.0,
            rssMb = totalRssKb / 1024.0,
            processCount = rendererPids.size,
            available = infos.isNotEmpty()
        )
    }

    fun snapshot(
        context: Context,
        tabs: List<TabItem>,
        activeWebViewCount: Int = tabs.count { !it.isHome && !it.isSuspended },
        deepFreezeState: DeepFreezeState = if (tabs.none { !it.isHome && !it.isSuspended } && activeWebViewCount == 0) {
            DeepFreezeState.DEEP_FROZEN
        } else {
            DeepFreezeState.ACTIVE
        },
        deepFreezeReason: String = ""
    ): DeviceMemorySnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        runCatching { am.getMemoryInfo(info) }

        val rt = Runtime.getRuntime()
        val heapUsedMb = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L) / (1024.0 * 1024.0)
        val heapMaxMb = rt.maxMemory().coerceAtLeast(0L) / (1024.0 * 1024.0)
        val nativeHeapAllocatedMb = Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L) / (1024.0 * 1024.0)

        val selfMemInfo = Debug.MemoryInfo().also { mi ->
            val ok = runCatching { Debug.getMemoryInfo(mi); true }.getOrDefault(false)
            if (!ok) {
                runCatching { am.getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull() }
                    .getOrNull()?.let { fallbackMi ->
                        // Copy totalPss indirectly via fallback below if Debug.getMemoryInfo failed
                        mi.dalvikPss = fallbackMi.dalvikPss
                        mi.nativePss = fallbackMi.nativePss
                        mi.otherPss = fallbackMi.otherPss
                    }
            }
        }
        val appPssKb = selfMemInfo.totalPss.coerceAtLeast(0)
        val appPssMb = if (appPssKb > 0) {
            appPssKb / 1024.0
        } else {
            runCatching {
                am.getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull()?.totalPss?.coerceAtLeast(0) ?: 0
            }.getOrDefault(0) / 1024.0
        }

        val apiRssKb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { selfMemInfo.getMemoryStat("summary.total-rss")?.toLongOrNull() }.getOrNull() ?: 0L
        } else {
            0L
        }
        val appRssMb = if (apiRssKb > 0L) apiRssKb / 1024.0 else readSelfVmRssMb()

        val renderer = measureRendererProcesses(am, activeWebViewCount)
        val diskCacheBytes = dirSizeBytes(context.cacheDir)
        val bitmapCacheBytes = VisualCache.memoryCacheBytes() + WallpaperStore.estimatedRamCacheBytes()

        val live = tabs.count { !it.isHome && !it.isSuspended }
        val suspended = tabs.count { it.isSuspended }
        val frozen = tabs.count { !it.isHome && it.isSuspended }

        return DeviceMemorySnapshot(
            totalRamMb = info.totalMem / (1024L * 1024L),
            availableRamMb = info.availMem / (1024L * 1024L),
            isLowMemory = info.lowMemory,
            appProcessPssMb = appPssMb,
            appProcessRssMb = appRssMb,
            appHeapUsedMb = heapUsedMb,
            appHeapMaxMb = heapMaxMb,
            nativeHeapAllocatedMb = nativeHeapAllocatedMb,
            rendererProcessPssMb = renderer.pssMb,
            rendererProcessRssMb = renderer.rssMb,
            rendererProcessCount = renderer.processCount,
            rendererMeasurementAvailable = renderer.available,
            activeWebViewCount = activeWebViewCount,
            liveTabCount = live,
            suspendedTabCount = suspended,
            frozenTabCount = frozen,
            deepFreezeActive = deepFreezeState == DeepFreezeState.DEEP_FROZEN,
            deepFreezeState = deepFreezeState,
            deepFreezeReason = deepFreezeReason,
            diskCacheMb = diskCacheBytes / (1024.0 * 1024.0),
            bitmapCacheMb = bitmapCacheBytes / (1024.0 * 1024.0)
        )
    }

    fun evaluateDeepFreeze(
        tabs: List<TabItem>,
        activeTabId: Long,
        isForeground: Boolean,
        pressureLevel: MemoryPressureLevel,
        activeWebViewCount: Int,
        idleSecs: Long = 0L,
        forceDeepFreeze: Boolean = false,
        protectPinnedAndDirty: Boolean = true,
        isActivelyBrowsing: Boolean = isForeground,
        autoFreezeEnabled: Boolean = true,
        autoFreezeDelaySecs: Long = 45L
    ): DeepFreezeDecision {
        val effectivelyBrowsing = isForeground && isActivelyBrowsing
        val effectiveDelay = autoFreezeDelaySecs.coerceIn(30L, 60L)
        val idleAutoTriggered = autoFreezeEnabled && !effectivelyBrowsing && idleSecs >= effectiveDelay

        val liveWebTabs = tabs
            .filter { !it.isHome && !it.isSuspended }
            .sortedBy { it.lastActiveAt }

        val native = NativeBridge.evaluateDeepFreeze(
            tabs = tabs,
            activeTabId = activeTabId,
            isForeground = effectivelyBrowsing,
            pressureLevelCode = pressureLevel.code,
            activeWebViewCount = activeWebViewCount,
            idleSecs = if (autoFreezeEnabled) idleSecs else 0L,
            forceDeepFreeze = forceDeepFreeze,
            protectPinnedAndDirty = protectPinnedAndDirty
        )

        if (native != null && !idleAutoTriggered && (autoFreezeEnabled || pressureLevel == MemoryPressureLevel.CRITICAL || forceDeepFreeze || liveWebTabs.isEmpty())) {
            val mappedState = DeepFreezeState.fromCode(native.stateCode)
            // If user is foreground on a non-browsing screen (Home/AI/Settings/Tabs) and grace just started,
            // do not pause foreground UI idle jobs prematurely until Deep Freeze actually engages.
            val pauseIdleJobs = if (isForeground && !isActivelyBrowsing && mappedState != DeepFreezeState.DEEP_FROZEN) {
                false
            } else {
                native.shouldPauseIdleJobs
            }
            return DeepFreezeDecision(
                state = mappedState,
                shouldDestroyAllWebViews = native.shouldDestroyAllWebViews,
                shouldTrimBitmaps = native.shouldTrimBitmaps,
                shouldPauseIdleJobs = pauseIdleJobs,
                freezeTabIds = native.freezeTabIds,
                reason = native.reason
            )
        }

        if (forceDeepFreeze) {
            return DeepFreezeDecision(
                state = DeepFreezeState.DEEP_FROZEN,
                shouldDestroyAllWebViews = true,
                shouldTrimBitmaps = true,
                shouldPauseIdleJobs = true,
                freezeTabIds = liveWebTabs.map { it.id },
                reason = "explicit_deep_freeze"
            )
        }

        if (liveWebTabs.isEmpty()) {
            return DeepFreezeDecision(
                state = DeepFreezeState.DEEP_FROZEN,
                shouldDestroyAllWebViews = true,
                shouldTrimBitmaps = true,
                shouldPauseIdleJobs = true,
                freezeTabIds = emptyList(),
                reason = if (activeWebViewCount > 0) "orphan_webview_cleanup" else "no_active_web_tabs"
            )
        }

        if (!effectivelyBrowsing) {
            val aggressiveBgFreeze = pressureLevel == MemoryPressureLevel.CRITICAL ||
                (autoFreezeEnabled && pressureLevel == MemoryPressureLevel.ELEVATED && idleSecs >= minOf(30L, effectiveDelay)) ||
                idleAutoTriggered

            if (aggressiveBgFreeze) {
                val freezeIds = liveWebTabs
                    .filter { t ->
                        if (idleAutoTriggered) !t.hasUnsavedForm
                        else if (protectPinnedAndDirty) !t.hasUnsavedForm && !t.isPinned
                        else !t.hasUnsavedForm
                    }
                    .map { it.id }

                if (freezeIds.size == liveWebTabs.size) {
                    return DeepFreezeDecision(
                        state = DeepFreezeState.DEEP_FROZEN,
                        shouldDestroyAllWebViews = true,
                        shouldTrimBitmaps = true,
                        shouldPauseIdleJobs = true,
                        freezeTabIds = freezeIds,
                        reason = if (idleAutoTriggered) "idle_auto_deep_freeze" else "background_deep_freeze"
                    )
                }
                return DeepFreezeDecision(
                    state = DeepFreezeState.SOFT_SUSPENDED,
                    shouldDestroyAllWebViews = false,
                    shouldTrimBitmaps = true,
                    shouldPauseIdleJobs = !isForeground,
                    freezeTabIds = freezeIds,
                    reason = "background_partial_suspend"
                )
            }

            return DeepFreezeDecision(
                state = DeepFreezeState.SOFT_SUSPENDED,
                shouldDestroyAllWebViews = false,
                shouldTrimBitmaps = pressureLevel >= MemoryPressureLevel.ELEVATED,
                shouldPauseIdleJobs = !isForeground,
                freezeTabIds = emptyList(),
                reason = if (isForeground) "non_browsing_idle_grace" else "background_idle_grace"
            )
        }

        val hasSuspended = tabs.any { !it.isHome && it.isSuspended }
        return DeepFreezeDecision(
            state = if (hasSuspended && pressureLevel >= MemoryPressureLevel.ELEVATED) {
                DeepFreezeState.SOFT_SUSPENDED
            } else {
                DeepFreezeState.ACTIVE
            },
            shouldDestroyAllWebViews = false,
            shouldTrimBitmaps = pressureLevel >= MemoryPressureLevel.ELEVATED,
            shouldPauseIdleJobs = false,
            freezeTabIds = emptyList(),
            reason = if (hasSuspended) "foreground_mixed_tabs" else "foreground_active"
        )
    }

    fun computeMemoryPlan(
        context: Context,
        tabs: List<TabItem>,
        activeTabId: Long,
        mode: MemoryMode,
        forceLowRam: Boolean,
        trimLevel: Int = 0,
        nowMs: Long = System.currentTimeMillis(),
        activeWebViewCount: Int = tabs.count { !it.isHome && !it.isSuspended },
        deepFreezeState: DeepFreezeState = DeepFreezeState.ACTIVE,
        deepFreezeReason: String = ""
    ): Pair<DeviceMemorySnapshot, MemoryPlan> {
        val snap = snapshot(
            context = context,
            tabs = tabs,
            activeWebViewCount = activeWebViewCount,
            deepFreezeState = deepFreezeState,
            deepFreezeReason = deepFreezeReason
        )
        val plan = computeMemoryPlan(
            tabs = tabs,
            activeTabId = activeTabId,
            mode = mode,
            totalRamMb = snap.totalRamMb,
            availableRamMb = snap.availableRamMb,
            isLowMemory = snap.isLowMemory,
            heapUsedMb = snap.appHeapUsedMb.toLong(),
            heapMaxMb = snap.appHeapMaxMb.toLong(),
            trimLevel = trimLevel,
            forceLowRam = forceLowRam,
            nowMs = nowMs
        )
        return snap to plan
    }

    fun computeMemoryPlan(
        tabs: List<TabItem>,
        activeTabId: Long,
        mode: MemoryMode,
        totalRamMb: Long,
        availableRamMb: Long,
        isLowMemory: Boolean,
        heapUsedMb: Long,
        heapMaxMb: Long,
        trimLevel: Int = 0,
        forceLowRam: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): MemoryPlan {
        NativeBridge.computeMemoryPlan(
            tabs = tabs,
            activeTabId = activeTabId,
            mode = mode,
            nowMs = nowMs,
            totalRamMb = totalRamMb,
            availableRamMb = availableRamMb,
            androidLowMem = isLowMemory,
            heapUsedMb = heapUsedMb,
            heapMaxMb = heapMaxMb,
            trimLevel = trimLevel,
            forceLowRam = forceLowRam
        )?.let { native ->
            return MemoryPlan(
                pressureLevel = MemoryPressureLevel.fromCode(native.pressureLevel),
                deviceTier = native.deviceTier,
                maxLiveTabs = native.maxLiveTabs,
                maxThumbnails = native.maxThumbnails,
                maxFavicons = native.maxFavicons,
                maxCacheMb = native.maxCacheMb,
                shouldTrimCaches = native.shouldTrimCaches,
                shouldPauseTimers = native.shouldPauseTimers,
                heapRatioPct = native.heapRatioPct,
                suspendTabIds = native.suspendTabIds,
                reason = native.reason
            )
        }

        val heapRatioPct = if (heapMaxMb > 0L) ((heapUsedMb * 100L) / heapMaxMb).toInt().coerceIn(0, 100) else 0
        val availPct = if (totalRamMb > 0L) (availableRamMb * 100L) / totalRamMb else 50L
        val liveCount = tabs.count { !it.isHome && !it.isSuspended }

        val (level, reason) = when {
            isLowMemory || trimLevel >= 60 || trimLevel == 15 || heapRatioPct >= 90 || (totalRamMb > 0L && availableRamMb <= 180L) ->
                MemoryPressureLevel.CRITICAL to "critical_ram_or_heap_threshold"
            forceLowRam || trimLevel == 10 || trimLevel == 40 || heapRatioPct >= 78 || availPct <= 14L ->
                MemoryPressureLevel.ELEVATED to "elevated_ram_pressure_or_low_ram_mode"
            trimLevel == 20 || trimLevel == 5 || heapRatioPct >= 62 || availPct <= 24L || (totalRamMb in 1L..3200L && liveCount >= 3) ->
                MemoryPressureLevel.MODERATE to "moderate_pressure_or_background_ui_hidden"
            else ->
                MemoryPressureLevel.NORMAL to "healthy_headroom"
        }

        val tier = when {
            totalRamMb <= 0L -> "3GB_TIER"
            totalRamMb <= 2300L -> "2GB_TIER"
            totalRamMb <= 3400L -> "3GB_TIER"
            totalRamMb <= 5200L -> "4GB_TIER"
            totalRamMb <= 6800L -> "6GB_TIER"
            else -> "8GB_PLUS_TIER"
        }
        val (tierTabs, tierThumbs, tierFavicons, tierCacheMb) = when (tier) {
            "2GB_TIER" -> listOf(1, 4, 24, 32)
            "3GB_TIER" -> listOf(2, 6, 36, 64)
            "4GB_TIER" -> listOf(3, 10, 48, 96)
            "6GB_TIER" -> listOf(4, 12, 56, 128)
            else -> listOf(6, 14, 64, 160)
        }

        var maxLive = minOf(mode.maxActiveTabs, tierTabs).coerceAtLeast(1)
        var suspendAfterSecs = mode.suspendAfterSecs
        var maxThumbs = tierThumbs
        var maxFavicons = tierFavicons
        var cacheMb = minOf(mode.autoClearCacheMb, tierCacheMb.toLong())

        if (forceLowRam) {
            maxLive = 1
            suspendAfterSecs = minOf(suspendAfterSecs, 30L)
            maxThumbs = minOf(maxThumbs, 4)
            cacheMb = minOf(cacheMb, 32L)
        }
        when (level) {
            MemoryPressureLevel.CRITICAL -> {
                maxLive = 1
                suspendAfterSecs = minOf(suspendAfterSecs, 15L)
                maxThumbs = 2
                maxFavicons = 16
                cacheMb = minOf(cacheMb, 24L)
            }
            MemoryPressureLevel.ELEVATED -> {
                maxLive = (maxLive - 1).coerceAtLeast(1)
                suspendAfterSecs = minOf(suspendAfterSecs, 45L)
                maxThumbs = minOf(maxThumbs, 4)
                maxFavicons = minOf(maxFavicons, 24)
                cacheMb = minOf(cacheMb, 48L)
            }
            MemoryPressureLevel.MODERATE -> {
                suspendAfterSecs = minOf(suspendAfterSecs, 120L)
                maxThumbs = minOf(maxThumbs, 8)
            }
            MemoryPressureLevel.NORMAL -> Unit
        }

        val candidates = tabs
            .filter { it.id != activeTabId && !it.isHome && !it.isSuspended && !it.isPinned && !it.hasUnsavedForm }
            .sortedBy { it.lastActiveAt }

        var remainingLive = tabs.count { !it.isHome && !it.isSuspended }
        val toSuspend = mutableListOf<Long>()
        val aggressiveSuspend = level >= MemoryPressureLevel.MODERATE && maxLive <= 1
        for (tab in candidates) {
            val idleSecs = ((nowMs - tab.lastActiveAt).coerceAtLeast(0L)) / 1000L
            if (remainingLive > maxLive || idleSecs >= suspendAfterSecs || aggressiveSuspend) {
                toSuspend.add(tab.id)
                remainingLive = (remainingLive - 1).coerceAtLeast(0)
            }
        }

        return MemoryPlan(
            pressureLevel = level,
            deviceTier = tier,
            maxLiveTabs = maxLive,
            maxThumbnails = maxThumbs,
            maxFavicons = maxFavicons,
            maxCacheMb = cacheMb,
            shouldTrimCaches = level >= MemoryPressureLevel.ELEVATED,
            shouldPauseTimers = level >= MemoryPressureLevel.MODERATE || trimLevel == 20,
            heapRatioPct = heapRatioPct,
            suspendTabIds = toSuspend,
            reason = reason
        )
    }

    fun selectTabsToSuspend(
        tabs: List<TabItem>,
        activeTabId: Long,
        mode: MemoryMode,
        forceLowRam: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): List<Long> {
        NativeBridge.selectTabsToSuspend(tabs, activeTabId, mode, nowMs, forceLowRam)?.let {
            return it
        }
        val maxLive = if (forceLowRam) 1 else mode.maxActiveTabs.coerceAtLeast(1)
        val suspendAfterMs = if (forceLowRam) 20_000L else mode.suspendAfterSecs * 1000L

        val candidates = tabs
            .filter {
                it.id != activeTabId &&
                    !it.isHome &&
                    !it.isSuspended &&
                    !it.isPinned &&
                    !it.hasUnsavedForm
            }
            .sortedBy { it.lastActiveAt }

        var remainingLive = tabs.count { !it.isHome && !it.isSuspended }
        val toSuspend = mutableListOf<Long>()

        for (tab in candidates) {
            val idleMs = (nowMs - tab.lastActiveAt).coerceAtLeast(0L)
            if (remainingLive > maxLive || idleMs >= suspendAfterMs || forceLowRam) {
                toSuspend.add(tab.id)
                remainingLive = (remainingLive - 1).coerceAtLeast(0)
            }
        }
        return toSuspend
    }

    fun cacheDirBytes(context: Context): Long = dirSizeBytes(context.cacheDir)

    fun clearAppCache(context: Context): Long {
        val before = dirSizeBytes(context.cacheDir)
        context.cacheDir.listFiles()?.forEach { child ->
            // Preserve WebView's active Simple Cache Backend directory structure and SDK attestation caches;
            // WebView cache is cleared safely via WebView.clearCache(true) on the main thread.
            if (child.name == "WebView" ||
                child.name.contains("recaptcha", ignoreCase = true) ||
                child.name.contains("firebase", ignoreCase = true)
            ) {
                return@forEach
            }
            if (child.isDirectory) {
                deleteChildren(child)
                child.delete()
            } else {
                child.delete()
            }
        }
        val after = dirSizeBytes(context.cacheDir)
        return (before - after).coerceAtLeast(0L)
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.listFiles()?.forEach { f ->
            total += if (f.isDirectory) dirSizeBytes(f) else f.length()
        }
        return total
    }

    private fun deleteChildren(dir: File) {
        dir.listFiles()?.forEach { f ->
            if (f.isDirectory) {
                deleteChildren(f)
                f.delete()
            } else {
                f.delete()
            }
        }
    }
}
