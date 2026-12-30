package com.example.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class DownloadNetworkTier(val code: String, val label: String) {
    OFFLINE("OFFLINE", "Offline"),
    SLOW("SLOW", "Slow"),
    CELLULAR("CELLULAR", "Cellular"),
    WIFI("WIFI", "Wi-Fi"),
    UNMETERED_FAST("UNMETERED_FAST", "Wi-Fi")
}

enum class DownloadPriority(val rank: Int) {
    HIGH(0),
    NORMAL(1),
    LOW(2)
}

data class DownloadPolicyDecision(
    val maxParallelDownloads: Int,
    val segmentsPerFile: Int,
    val ioBufferBytes: Int,
    val useMultiConnection: Boolean,
    val maxRetries: Int
)

data class DownloadSegmentState(
    val index: Int,
    val start: Long,
    val end: Long,
    @Volatile var downloaded: Long = 0L
) {
    val length: Long get() = if (end >= start) end - start + 1L else 0L
    val isComplete: Boolean get() = length > 0L && downloaded >= length
}

data class DownloadResumeMeta(
    val downloadId: Long,
    val url: String,
    val etag: String = "",
    val lastModified: String = "",
    val totalBytes: Long = 0L,
    val acceptsRange: Boolean = false,
    val isSegmented: Boolean = false,
    val segments: List<DownloadSegmentState> = emptyList(),
    val priority: DownloadPriority = DownloadPriority.NORMAL,
    val retryCount: Int = 0,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val validator: String get() = etag.ifBlank { lastModified }
    val hasStrongValidator: Boolean
        get() = (etag.isNotBlank() && !etag.trim().startsWith("W/", ignoreCase = true)) ||
            (etag.isBlank() && lastModified.isNotBlank())
}

/**
 * Adaptive download policy, segment planner, validator, and atomic sidecar persistence.
 * Delegates policy math to Rust Core via NativeBridge with identical Kotlin fallbacks.
 */
object DownloadEnginePolicy {
    const val SMALL_FILE_THRESHOLD_BYTES = 2L * 1024L * 1024L     // 2 MB
    const val MEDIUM_FILE_THRESHOLD_BYTES = 16L * 1024L * 1024L   // 16 MB
    const val LARGE_FILE_THRESHOLD_BYTES = 32L * 1024L * 1024L    // 32 MB
    const val MIN_SEGMENT_BYTES = 512L * 1024L                    // 512 KB
    const val DISK_HEADROOM_BYTES = 4L * 1024L * 1024L            // 4 MB headroom

    fun recommendPolicy(
        fileSizeBytes: Long,
        acceptsRange: Boolean,
        hasValidator: Boolean,
        networkTier: DownloadNetworkTier,
        lowRamMode: Boolean
    ): DownloadPolicyDecision {
        NativeBridge.recommendDownloadPolicy(
            fileSizeBytes = fileSizeBytes,
            acceptsRange = acceptsRange,
            hasValidator = hasValidator,
            networkTier = networkTier.code,
            lowRamMode = lowRamMode
        )?.let { n ->
            return DownloadPolicyDecision(
                maxParallelDownloads = n.maxParallelDownloads,
                segmentsPerFile = n.segmentsPerFile,
                ioBufferBytes = n.ioBufferBytes,
                useMultiConnection = n.useMultiConnection,
                maxRetries = n.maxRetries
            )
        }
        return recommendPolicyFallback(fileSizeBytes, acceptsRange, hasValidator, networkTier, lowRamMode)
    }

    internal fun recommendPolicyFallback(
        fileSizeBytes: Long,
        acceptsRange: Boolean,
        hasValidator: Boolean,
        networkTier: DownloadNetworkTier,
        lowRamMode: Boolean
    ): DownloadPolicyDecision {
        val maxParallel = when {
            networkTier == DownloadNetworkTier.OFFLINE -> 1
            networkTier == DownloadNetworkTier.SLOW || lowRamMode -> 1
            networkTier == DownloadNetworkTier.CELLULAR -> 2
            else -> 3
        }
        val ioBuffer = if (lowRamMode || fileSizeBytes < SMALL_FILE_THRESHOLD_BYTES) {
            32 * 1024
        } else {
            64 * 1024
        }
        val maxRetries = when (networkTier) {
            DownloadNetworkTier.OFFLINE -> 1
            DownloadNetworkTier.SLOW, DownloadNetworkTier.CELLULAR -> 4
            DownloadNetworkTier.WIFI, DownloadNetworkTier.UNMETERED_FAST -> 3
        }
        val canSegment = acceptsRange &&
            hasValidator &&
            fileSizeBytes >= SMALL_FILE_THRESHOLD_BYTES &&
            networkTier != DownloadNetworkTier.OFFLINE &&
            networkTier != DownloadNetworkTier.SLOW

        val segments = when {
            !canSegment -> 1
            lowRamMode -> if (fileSizeBytes >= MEDIUM_FILE_THRESHOLD_BYTES) 2 else 1
            networkTier == DownloadNetworkTier.CELLULAR ->
                if (fileSizeBytes >= MEDIUM_FILE_THRESHOLD_BYTES) 2 else 1
            fileSizeBytes >= LARGE_FILE_THRESHOLD_BYTES -> 4
            fileSizeBytes >= MEDIUM_FILE_THRESHOLD_BYTES -> 3
            else -> 2
        }
        return DownloadPolicyDecision(
            maxParallelDownloads = maxParallel,
            segmentsPerFile = segments,
            ioBufferBytes = ioBuffer,
            useMultiConnection = segments > 1,
            maxRetries = maxRetries
        )
    }

    fun planSegments(
        totalBytes: Long,
        requestedCount: Int,
        minSegmentBytes: Long = MIN_SEGMENT_BYTES
    ): List<DownloadSegmentState> {
        if (totalBytes <= 0L || requestedCount <= 0) return emptyList()
        NativeBridge.planDownloadSegments(totalBytes, requestedCount, minSegmentBytes)?.let { native ->
            return native.map { DownloadSegmentState(it.index, it.start, it.end, 0L) }
        }
        return planSegmentsFallback(totalBytes, requestedCount, minSegmentBytes)
    }

    internal fun planSegmentsFallback(
        totalBytes: Long,
        requestedCount: Int,
        minSegmentBytes: Long = MIN_SEGMENT_BYTES
    ): List<DownloadSegmentState> {
        if (totalBytes <= 0L || requestedCount <= 0) return emptyList()
        val safeMin = minSegmentBytes.coerceAtLeast(1L)
        val maxBySize = (totalBytes / safeMin).coerceAtLeast(1L).toInt()
        val count = requestedCount.coerceAtMost(maxBySize).coerceIn(1, 4)
        val base = totalBytes / count
        val rem = totalBytes % count
        val out = ArrayList<DownloadSegmentState>(count)
        var start = 0L
        for (i in 0 until count) {
            val len = base + if (i < rem) 1L else 0L
            val end = start + len - 1L
            out.add(DownloadSegmentState(i, start, end, 0L))
            start = end + 1L
        }
        return out
    }

    fun aggregateProgress(segments: List<DownloadSegmentState>): Long =
        segments.sumOf { it.downloaded.coerceIn(0L, it.length) }

    fun validateSegmentsComplete(segments: List<DownloadSegmentState>, totalBytes: Long): Boolean {
        if (totalBytes <= 0L || segments.isEmpty()) return false
        var expectedStart = 0L
        for (seg in segments) {
            if (seg.start != expectedStart || seg.end < seg.start) return false
            if (seg.downloaded != seg.length) return false
            expectedStart = seg.end + 1L
        }
        return expectedStart == totalBytes
    }

    fun validateContentRange(
        header: String?,
        expectedStart: Long,
        expectedEnd: Long,
        expectedTotal: Long = -1L
    ): Boolean {
        if (header.isNullOrBlank()) return false
        NativeBridge.validateContentRange(header, expectedStart, expectedEnd, expectedTotal)?.let { return it }
        return validateContentRangeFallback(header, expectedStart, expectedEnd, expectedTotal)
    }

    internal fun validateContentRangeFallback(
        header: String,
        expectedStart: Long,
        expectedEnd: Long,
        expectedTotal: Long
    ): Boolean {
        val trimmed = header.trim()
        if (!trimmed.startsWith("bytes ", ignoreCase = true)) return false
        val body = trimmed.substring(6).trim()
        val slashIdx = body.indexOf('/')
        if (slashIdx <= 0) return false
        val rangePart = body.substring(0, slashIdx)
        val totalPart = body.substring(slashIdx + 1).trim()
        val dashIdx = rangePart.indexOf('-')
        if (dashIdx <= 0) return false
        val start = rangePart.substring(0, dashIdx).trim().toLongOrNull() ?: return false
        val end = rangePart.substring(dashIdx + 1).trim().toLongOrNull() ?: return false
        if (start != expectedStart || end != expectedEnd || end < start) return false
        if (expectedTotal > 0L) {
            if (totalPart == "*") return false
            val parsedTotal = totalPart.toLongOrNull() ?: return false
            if (parsedTotal != expectedTotal) return false
        } else if (totalPart != "*" && totalPart.toLongOrNull() == null) {
            return false
        }
        return true
    }

    fun computeRetryBackoffMs(attempt: Int, baseMs: Long = 500L, maxMs: Long = 8_000L): Long {
        NativeBridge.computeRetryBackoffMs(attempt, baseMs, maxMs)?.let { return it }
        val shift = attempt.coerceIn(0, 10)
        val factor = 1L shl shift
        val raw = if (baseMs > 0L && factor > Long.MAX_VALUE / baseMs) Long.MAX_VALUE else baseMs * factor
        return raw.coerceAtMost(maxMs.coerceAtLeast(baseMs))
    }

    fun adaptConnections(currentConns: Int, baselineBps: Long, currentBps: Long, maxConns: Int): Int {
        NativeBridge.adaptDownloadConnections(currentConns, baselineBps, currentBps, maxConns)?.let { return it }
        val clampedMax = maxConns.coerceIn(1, 4)
        val cur = currentConns.coerceIn(1, clampedMax)
        if (baselineBps <= 0L || currentBps <= 0L) return cur
        if (cur > 1 && currentBps * 100L < baselineBps * 85L) return (cur / 2).coerceAtLeast(1)
        if (cur < clampedMax && currentBps * 100L >= baselineBps * 120L) return cur + 1
        return cur
    }

    fun parseTotalFromContentRange(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val total = header.substringAfter('/', "").trim()
        return if (total == "*") -1L else total.toLongOrNull()?.takeIf { it > 0L } ?: -1L
    }

    fun isValidatorMatch(storedEtag: String, storedLastMod: String, newEtag: String, newLastMod: String): Boolean {
        if (storedEtag.isNotBlank() && newEtag.isNotBlank()) {
            return storedEtag.trim() == newEtag.trim()
        }
        if (storedLastMod.isNotBlank() && newLastMod.isNotBlank()) {
            return storedLastMod.trim() == newLastMod.trim()
        }
        // If neither side has a validator we cannot prove identity safely for multi-segment resume.
        return storedEtag.isBlank() && storedLastMod.isBlank()
    }
}

/**
 * Atomic JSON sidecar store for segment/resume metadata under filesDir/download_meta/.
 * Zero Room schema migration overhead and cleaned automatically upon completion/cancel/delete.
 */
class DownloadMetadataStore(context: Context) {
    private val metaDir = File(context.applicationContext.filesDir, "download_meta")
    private val tempDir = File(context.applicationContext.filesDir, "download_tmp")

    fun metaFile(downloadId: Long): File = File(metaDir, "$downloadId.json")

    fun segmentFile(downloadId: Long, index: Int): File =
        File(tempDir, "dl_${downloadId}_seg_${index}.part")

    fun singleTempFile(downloadId: Long): File =
        File(tempDir, "dl_${downloadId}_single.part")

    fun ensureTempDir(): File {
        if (!tempDir.exists()) tempDir.mkdirs()
        return tempDir
    }

    fun save(meta: DownloadResumeMeta) {
        runCatching {
            if (!metaDir.exists()) metaDir.mkdirs()
            val arr = JSONArray()
            meta.segments.forEach { seg ->
                arr.put(
                    JSONObject()
                        .put("i", seg.index)
                        .put("s", seg.start)
                        .put("e", seg.end)
                        .put("d", seg.downloaded)
                )
            }
            val json = JSONObject()
                .put("id", meta.downloadId)
                .put("url", meta.url)
                .put("etag", meta.etag)
                .put("lm", meta.lastModified)
                .put("total", meta.totalBytes)
                .put("range", meta.acceptsRange)
                .put("seg", meta.isSegmented)
                .put("prio", meta.priority.name)
                .put("retry", meta.retryCount)
                .put("ts", System.currentTimeMillis())
                .put("segments", arr)
                .toString()

            val target = metaFile(meta.downloadId)
            val tmp = File(metaDir, "${meta.downloadId}.json.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun load(downloadId: Long): DownloadResumeMeta? = runCatching {
        val file = metaFile(downloadId)
        if (!file.exists() || !file.isFile) return null
        val obj = JSONObject(file.readText())
        val segArr = obj.optJSONArray("segments") ?: JSONArray()
        val segs = ArrayList<DownloadSegmentState>(segArr.length())
        for (idx in 0 until segArr.length()) {
            val sObj = segArr.getJSONObject(idx)
            segs.add(
                DownloadSegmentState(
                    index = sObj.getInt("i"),
                    start = sObj.getLong("s"),
                    end = sObj.getLong("e"),
                    downloaded = sObj.optLong("d", 0L)
                )
            )
        }
        val prio = runCatching {
            DownloadPriority.valueOf(obj.optString("prio", DownloadPriority.NORMAL.name))
        }.getOrDefault(DownloadPriority.NORMAL)
        DownloadResumeMeta(
            downloadId = obj.getLong("id"),
            url = obj.optString("url", ""),
            etag = obj.optString("etag", ""),
            lastModified = obj.optString("lm", ""),
            totalBytes = obj.optLong("total", 0L),
            acceptsRange = obj.optBoolean("range", false),
            isSegmented = obj.optBoolean("seg", false),
            segments = segs,
            priority = prio,
            retryCount = obj.optInt("retry", 0),
            updatedAtMs = obj.optLong("ts", 0L)
        )
    }.getOrNull()

    fun cleanupTempAndMeta(downloadId: Long) {
        runCatching {
            metaFile(downloadId).delete()
            File(metaDir, "$downloadId.json.tmp").delete()
            singleTempFile(downloadId).delete()
            tempDir.listFiles { f -> f.name.startsWith("dl_${downloadId}_") }?.forEach { it.delete() }
        }
    }

    fun cleanupSegmentsOnly(downloadId: Long) {
        runCatching {
            tempDir.listFiles { f -> f.name.startsWith("dl_${downloadId}_seg_") }?.forEach { it.delete() }
        }
    }

    fun availableTempBytes(): Long = runCatching {
        ensureTempDir().usableSpace
    }.getOrDefault(Long.MAX_VALUE)
}

/**
 * Lightweight ConnectivityManager classifier for adaptive concurrency and Wi-Fi/cellular handover detection.
 */
class DownloadNetworkMonitor(
    context: Context,
    private val onNetworkChanged: (DownloadNetworkTier) -> Unit = {}
) {
    private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    @Volatile
    private var registered = false
    @Volatile
    private var lastTier: DownloadNetworkTier = DownloadNetworkTier.WIFI

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val next = classify(networkCapabilities)
            if (next != lastTier) {
                lastTier = next
                onNetworkChanged(next)
            }
        }

        override fun onLost(network: Network) {
            val next = currentTier()
            if (next != lastTier) {
                lastTier = next
                onNetworkChanged(next)
            }
        }
    }

    fun register() {
        val manager = cm ?: return
        if (registered) return
        runCatching {
            lastTier = currentTier()
            manager.registerDefaultNetworkCallback(callback)
            registered = true
        }
    }

    fun unregister() {
        val manager = cm ?: return
        if (!registered) return
        runCatching {
            manager.unregisterNetworkCallback(callback)
        }
        registered = false
    }

    fun currentTier(): DownloadNetworkTier {
        val manager = cm ?: return DownloadNetworkTier.WIFI
        val active = manager.activeNetwork ?: return DownloadNetworkTier.OFFLINE
        val caps = manager.getNetworkCapabilities(active) ?: return DownloadNetworkTier.OFFLINE
        return classify(caps)
    }

    private fun classify(caps: NetworkCapabilities): DownloadNetworkTier {
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return DownloadNetworkTier.OFFLINE
        }
        val downKbps = caps.linkDownstreamBandwidthKbps
        if (downKbps in 1..600) {
            return DownloadNetworkTier.SLOW
        }
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && downKbps >= 25_000) {
                    DownloadNetworkTier.UNMETERED_FAST
                } else {
                    DownloadNetworkTier.WIFI
                }
            }
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> DownloadNetworkTier.CELLULAR
            else -> DownloadNetworkTier.WIFI
        }
    }
}
