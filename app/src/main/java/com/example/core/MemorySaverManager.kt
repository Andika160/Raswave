package com.example.core

import android.app.ActivityManager
import android.content.Context
import java.io.File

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
