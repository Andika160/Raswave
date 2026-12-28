package com.example.core

import android.app.ActivityManager
import android.content.Context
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

/**
 * Memory-aware tab suspension engine & real device RAM telemetry reader.
 * Safely prioritizes low-RAM (2 GB / 3 GB) Android devices without dropping active, pinned, or dirty tabs.
 */
object MemorySaverManager {

    fun snapshot(context: Context, tabs: List<TabItem>): DeviceMemorySnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)

        val rt = Runtime.getRuntime()
        val heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0)
        val heapMaxMb = rt.maxMemory() / (1024.0 * 1024.0)

        val cacheBytes = dirSizeBytes(context.cacheDir)

        val live = tabs.count { !it.isHome && !it.isSuspended }
        val suspended = tabs.count { it.isSuspended }

        return DeviceMemorySnapshot(
            totalRamMb = info.totalMem / (1024L * 1024L),
            availableRamMb = info.availMem / (1024L * 1024L),
            isLowMemory = info.lowMemory,
            appHeapUsedMb = heapUsedMb,
            appHeapMaxMb = heapMaxMb,
            webViewCacheMb = cacheBytes / (1024.0 * 1024.0),
            liveTabCount = live,
            suspendedTabCount = suspended
        )
    }

    fun computeMemoryPlan(
        context: Context,
        tabs: List<TabItem>,
        activeTabId: Long,
        mode: MemoryMode,
        forceLowRam: Boolean,
        trimLevel: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<DeviceMemorySnapshot, MemoryPlan> {
        val snap = snapshot(context, tabs)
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
            // Preserve WebView's active Simple Cache Backend directory structure;
            // WebView cache is cleared safely via WebView.clearCache(true) on the main thread.
            if (child.name == "WebView") return@forEach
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
