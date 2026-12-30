package com.example.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.CookieManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal data class TransferOutcome(
    val finalLocalPath: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val mimeType: String,
    val sha256: String,
    val paused: Boolean = false,
    val metrics: DownloadTransferMetrics = DownloadTransferMetrics()
)

internal class AdaptiveDownloadTransfer(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val metadataStore: DownloadMetadataStore,
    private val networkTierProvider: () -> DownloadNetworkTier,
    private val lowRamModeProvider: () -> Boolean,
    private val availableSpaceProvider: (String) -> Long,
    private val allowLoopbackHttpForTests: Boolean,
    private val forceSingleConnection: Boolean = false,
    private val maxRedirects: Int = 5,
    private val dbEmitIntervalMs: Long = 750L,
    private val dbEmitByteDelta: Long = 256L * 1024L,
    private val uiEmitIntervalMs: Long = 400L,
    private val notifEmitIntervalMs: Long = 800L,
    private val isPaused: (Long) -> Boolean,
    private val onLocalPathChanged: suspend (id: Long, path: String) -> Unit,
    private val onProgress: suspend (
        id: Long,
        downloaded: Long,
        total: Long,
        metrics: DownloadTransferMetrics?,
        persistDb: Boolean,
        notify: Boolean
    ) -> Unit
) {
    private class FallbackToSingleException(message: String) : IOException(message)
    private class ValidatorChangedException(message: String) : IOException(message)
    private class InsufficientStorageException(message: String) : IOException(message)

    private data class ProbeInfo(
        val finalUrl: String,
        val totalBytes: Long,
        val acceptsRange: Boolean,
        val etag: String,
        val lastModified: String,
        val contentType: String?,
        val firstByteLatencyMs: Long
    )

    private fun isUrlAllowed(rawUrl: String): Boolean {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
        if (parsed.isHttps && parsed.host.isNotBlank()) return true
        return allowLoopbackHttpForTests &&
            parsed.scheme.equals("http", ignoreCase = true) &&
            (parsed.host == "127.0.0.1" || parsed.host.equals("localhost", ignoreCase = true))
    }

    suspend fun execute(
        id: Long,
        url: String,
        fileName: String,
        initialTargetPathOrUri: String,
        mimeType: String,
        resume: Boolean,
        priority: DownloadPriority,
        requestMeta: AppDownloadManager.DownloadRequestMeta,
        existingSizeProvider: (String) -> Long,
        isMediaStorePendingProvider: (String) -> Boolean,
        sha256FromTarget: (String) -> String
    ): TransferOutcome {
        val startMs = System.currentTimeMillis()
        val storedMeta = metadataStore.load(id)
        val tier = networkTierProvider()
        val lowRam = lowRamModeProvider()
        val retryCounter = AtomicInteger(storedMeta?.retryCount ?: 0)
        val peakSpeed = AtomicLong(0L)
        var firstByteLatencyMs = -1L

        val probe = probeServer(url, requestMeta)
        if (probe != null && probe.firstByteLatencyMs >= 0L) {
            firstByteLatencyMs = probe.firstByteLatencyMs
        }

        val knownTotal = probe?.totalBytes?.takeIf { it > 0L } ?: (storedMeta?.totalBytes ?: 0L)
        val hasStrongValidator = probe?.let {
            DownloadResumeMeta(id, url, it.etag, it.lastModified).hasStrongValidator
        } ?: false

        // Pre-flight disk check before creating any target or temp segment files
        if (knownTotal > 0L) {
            checkDiskSpace(initialTargetPathOrUri, knownTotal, needTempCopy = false)
        }

        val policy = DownloadEnginePolicy.recommendPolicy(
            fileSizeBytes = knownTotal,
            acceptsRange = probe?.acceptsRange ?: false,
            hasValidator = hasStrongValidator,
            networkTier = tier,
            lowRamMode = lowRam
        )

        val canUseSegmented = !forceSingleConnection &&
            probe != null &&
            policy.useMultiConnection &&
            probe.acceptsRange &&
            hasStrongValidator &&
            probe.totalBytes >= DownloadEnginePolicy.SMALL_FILE_THRESHOLD_BYTES

        if (canUseSegmented && probe != null) {
            try {
                // Ensure both temp segment directory and final destination can hold the file.
                val tempFree = metadataStore.availableTempBytes()
                if (tempFree in 1L until (probe.totalBytes + DownloadEnginePolicy.DISK_HEADROOM_BYTES)) {
                    throw InsufficientStorageException("Insufficient storage space")
                }
                return executeSegmented(
                    id = id,
                    url = probe.finalUrl,
                    fileName = fileName,
                    initialTargetPathOrUri = initialTargetPathOrUri,
                    mimeType = mimeType,
                    probe = probe,
                    policy = policy,
                    priority = priority,
                    requestMeta = requestMeta,
                    storedMeta = storedMeta,
                    tier = tier,
                    startMs = startMs,
                    retryCounter = retryCounter,
                    peakSpeed = peakSpeed,
                    isMediaStorePendingProvider = isMediaStorePendingProvider
                )
            } catch (e: FallbackToSingleException) {
                metadataStore.cleanupSegmentsOnly(id)
                // Fall through cleanly to reliable single-connection transfer
            } catch (e: ValidatorChangedException) {
                metadataStore.cleanupTempAndMeta(id)
                // Fall through to fresh single-connection download from byte 0
                return executeSingleStream(
                    id = id,
                    url = url,
                    fileName = fileName,
                    initialTargetPathOrUri = initialTargetPathOrUri,
                    mimeType = mimeType,
                    resume = false,
                    policy = policy.copy(segmentsPerFile = 1, useMultiConnection = false),
                    priority = priority,
                    requestMeta = requestMeta,
                    storedMeta = null,
                    tier = tier,
                    startMs = startMs,
                    initialLatencyMs = firstByteLatencyMs,
                    retryCounter = retryCounter,
                    peakSpeed = peakSpeed,
                    existingSizeProvider = existingSizeProvider,
                    isMediaStorePendingProvider = isMediaStorePendingProvider,
                    sha256FromTarget = sha256FromTarget
                )
            } catch (e: InsufficientStorageException) {
                throw e
            }
        }

        val resumingSegmented = storedMeta?.isSegmented == true
        if (resumingSegmented && !canUseSegmented) {
            metadataStore.cleanupSegmentsOnly(id)
        }

        return executeSingleStream(
            id = id,
            url = probe?.finalUrl ?: url,
            fileName = fileName,
            initialTargetPathOrUri = initialTargetPathOrUri,
            mimeType = mimeType,
            resume = resume && !resumingSegmented,
            policy = policy.copy(segmentsPerFile = 1, useMultiConnection = false),
            priority = priority,
            requestMeta = requestMeta,
            storedMeta = if (resumingSegmented) null else storedMeta,
            tier = tier,
            startMs = startMs,
            initialLatencyMs = firstByteLatencyMs,
            retryCounter = retryCounter,
            peakSpeed = peakSpeed,
            existingSizeProvider = existingSizeProvider,
            isMediaStorePendingProvider = isMediaStorePendingProvider,
            sha256FromTarget = sha256FromTarget
        )
    }

    private fun checkDiskSpace(targetPathOrUri: String, requiredBytes: Long, needTempCopy: Boolean) {
        if (requiredBytes <= 0L) return
        val usable = availableSpaceProvider(targetPathOrUri)
        val needed = if (needTempCopy) {
            requiredBytes * 2L + DownloadEnginePolicy.DISK_HEADROOM_BYTES
        } else {
            requiredBytes + DownloadEnginePolicy.DISK_HEADROOM_BYTES
        }
        if (usable in 1L until needed) {
            throw InsufficientStorageException("Insufficient storage space")
        }
    }

    private fun probeServer(
        initialUrl: String,
        meta: AppDownloadManager.DownloadRequestMeta
    ): ProbeInfo? = runCatching {
        val t0 = System.nanoTime()
        executeWithSafeRedirects(
            initialUrl = initialUrl,
            method = "HEAD",
            rangeHeader = null,
            ifRangeHeader = null,
            meta = meta
        ).use { resp ->
            val latencyMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L)
            if (!resp.isSuccessful) return null
            val acceptRanges = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
            val contentLen = resp.header("Content-Length")?.trim()?.toLongOrNull() ?: -1L
            val etag = resp.header("ETag").orEmpty().trim()
            val lastMod = resp.header("Last-Modified").orEmpty().trim()
            val cType = resp.header("Content-Type")?.substringBefore(';')?.trim()
            ProbeInfo(
                finalUrl = resp.request.url.toString(),
                totalBytes = contentLen,
                acceptsRange = acceptRanges,
                etag = etag,
                lastModified = lastMod,
                contentType = cType,
                firstByteLatencyMs = latencyMs
            )
        }
    }.getOrNull()

    private fun executeWithSafeRedirects(
        initialUrl: String,
        method: String = "GET",
        rangeHeader: String? = null,
        ifRangeHeader: String? = null,
        meta: AppDownloadManager.DownloadRequestMeta
    ): Response {
        var currentUrl = initialUrl
        val initialHost = UrlSanitizer.extractHost(initialUrl)

        for (hop in 0..maxRedirects) {
            val parsed = currentUrl.toHttpUrlOrNull()
                ?: throw SecurityException("Invalid download URL")
            if (!isUrlAllowed(currentUrl)) {
                throw SecurityException("Non-HTTPS redirect blocked")
            }
            val currentHost = UrlSanitizer.extractHost(currentUrl)
            val sameSite = initialHost.isNotBlank() && UrlSanitizer.isSameSite(initialHost, currentHost)

            val reqBuilder = Request.Builder().url(parsed)
            if (method == "HEAD") {
                reqBuilder.head()
            } else {
                reqBuilder.get()
            }
            if (!rangeHeader.isNullOrBlank()) {
                reqBuilder.header("Range", rangeHeader)
            }
            if (!ifRangeHeader.isNullOrBlank()) {
                reqBuilder.header("If-Range", ifRangeHeader)
            }
            meta.userAgent?.let { ua -> reqBuilder.header("User-Agent", ua) }
            meta.referer?.let { ref ->
                if (sameSite) {
                    reqBuilder.header("Referer", ref)
                } else {
                    val refHttp = ref.toHttpUrlOrNull()
                    if (refHttp != null && refHttp.isHttps) {
                        reqBuilder.header("Referer", "https://${refHttp.host}/")
                    }
                }
            }
            if (!meta.isPrivate && sameSite && parsed.isHttps) {
                val cookie = runCatching { CookieManager.getInstance().getCookie(currentUrl) }.getOrNull()
                if (!cookie.isNullOrBlank()) {
                    reqBuilder.header("Cookie", cookie)
                }
            }

            val response = httpClient.newCall(reqBuilder.build()).execute()
            if (response.code in listOf(301, 302, 303, 307, 308)) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank() || hop == maxRedirects) {
                    throw IllegalStateException("Too many redirects")
                }
                val resolved = parsed.resolve(location)
                    ?: throw IllegalStateException("Invalid redirect target")
                if (!isUrlAllowed(resolved.toString())) {
                    throw SecurityException("Non-HTTPS redirect blocked")
                }
                currentUrl = resolved.toString()
                continue
            }
            return response
        }
        throw IllegalStateException("Too many redirects")
    }

    private suspend fun executeSegmented(
        id: Long,
        url: String,
        fileName: String,
        initialTargetPathOrUri: String,
        mimeType: String,
        probe: ProbeInfo,
        policy: DownloadPolicyDecision,
        priority: DownloadPriority,
        requestMeta: AppDownloadManager.DownloadRequestMeta,
        storedMeta: DownloadResumeMeta?,
        tier: DownloadNetworkTier,
        startMs: Long,
        retryCounter: AtomicInteger,
        peakSpeed: AtomicLong,
        isMediaStorePendingProvider: (String) -> Boolean
    ): TransferOutcome {
        val totalBytes = probe.totalBytes
        metadataStore.ensureTempDir()

        val canReuseSegments = storedMeta != null &&
            storedMeta.isSegmented &&
            storedMeta.totalBytes == totalBytes &&
            storedMeta.segments.isNotEmpty() &&
            DownloadEnginePolicy.isValidatorMatch(
                storedMeta.etag,
                storedMeta.lastModified,
                probe.etag,
                probe.lastModified
            )

        val segments: List<DownloadSegmentState> = if (canReuseSegments && storedMeta != null) {
            storedMeta.segments.map { seg ->
                val f = metadataStore.segmentFile(id, seg.index)
                val onDisk = if (f.exists() && f.isFile) f.length() else 0L
                val validDownloaded = if (onDisk in 0L..seg.length) {
                    onDisk
                } else {
                    f.delete()
                    0L
                }
                seg.copy(downloaded = validDownloaded)
            }
        } else {
            metadataStore.cleanupSegmentsOnly(id)
            DownloadEnginePolicy.planSegments(totalBytes, policy.segmentsPerFile)
        }

        if (segments.isEmpty()) {
            throw FallbackToSingleException("Unable to plan segments")
        }

        val validator = probe.etag.ifBlank { probe.lastModified }
        val saveMeta = {
            metadataStore.save(
                DownloadResumeMeta(
                    downloadId = id,
                    url = url,
                    etag = probe.etag,
                    lastModified = probe.lastModified,
                    totalBytes = totalBytes,
                    acceptsRange = true,
                    isSegmented = true,
                    segments = segments,
                    priority = priority,
                    retryCount = retryCounter.get()
                )
            )
        }
        saveMeta()

        val initialDownloaded = DownloadEnginePolicy.aggregateProgress(segments)
        val totalWritten = AtomicLong(initialDownloaded)
        val activeConns = AtomicInteger(0)
        val effectiveMaxConns = AtomicInteger(segments.size)
        val abortReason = AtomicReference<Throwable?>(null)
        val abortFlag = AtomicBoolean(false)
        val firstLatency = AtomicLong(probe.firstByteLatencyMs)
        val semaphore = Semaphore(segments.size)
        val startedAtMs = System.currentTimeMillis()
        val lastSmoothedSpeed = AtomicLong(0L)
        val baselineSpeed = AtomicLong(0L)
        val lastSampleBytes = AtomicLong(initialDownloaded)
        val lastSampleTime = AtomicLong(startedAtMs)
        val lastDbBytes = AtomicLong(initialDownloaded)
        val lastDbTime = AtomicLong(startedAtMs)
        val lastNotifTime = AtomicLong(startedAtMs)
        val lastMetaSaveTime = AtomicLong(startedAtMs)
        val retryingFlag = AtomicBoolean(false)

        val resolvedMime = AppDownloadManager.resolveMimeForFileName(fileName, probe.contentType ?: mimeType)

        onProgress(
            id,
            initialDownloaded,
            totalBytes,
            DownloadTransferMetrics(
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                avgSpeedBytesPerSec = 0L,
                peakSpeedBytesPerSec = 0L,
                activeConnections = segments.size,
                connectionLabel = "${tier.label} · ${segments.size}x",
                firstByteLatencyMs = firstLatency.get(),
                retryCount = retryCounter.get(),
                isRetrying = false
            ),
            true,
            true
        )

        val workersDone = CompletableDeferred<Unit>()
        supervisorScope {
            val monitorJob = launch(Dispatchers.IO) {
                while (!workersDone.isCompleted && !abortFlag.get()) {
                    delay(uiEmitIntervalMs)
                    if (isPaused(id)) {
                        abortFlag.set(true)
                        break
                    }
                    val now = System.currentTimeMillis()
                    val dl = totalWritten.get().coerceIn(0L, totalBytes)
                    val elapsedSample = (now - lastSampleTime.getAndSet(now)).coerceAtLeast(1L)
                    val deltaBytes = (dl - lastSampleBytes.getAndSet(dl)).coerceAtLeast(0L)
                    val computed = AppDownloadManager.computeMetrics(
                        prevSpeedBps = lastSmoothedSpeed.get(),
                        deltaBytes = deltaBytes,
                        elapsedMs = elapsedSample,
                        downloadedBytes = dl,
                        totalBytes = totalBytes
                    )
                    lastSmoothedSpeed.set(computed.speedBytesPerSec)
                    if (computed.speedBytesPerSec > peakSpeed.get()) {
                        peakSpeed.set(computed.speedBytesPerSec)
                    }
                    val totalElapsedMs = (now - startedAtMs).coerceAtLeast(1L)
                    val avgSpeed = ((dl - initialDownloaded).coerceAtLeast(0L) * 1000L) / totalElapsedMs
                    if (baselineSpeed.get() == 0L && totalElapsedMs >= 1_500L && computed.speedBytesPerSec > 0L) {
                        baselineSpeed.set(computed.speedBytesPerSec)
                    } else if (baselineSpeed.get() > 0L && computed.speedBytesPerSec > 0L) {
                        val recommended = DownloadEnginePolicy.adaptConnections(
                            currentConns = effectiveMaxConns.get(),
                            baselineBps = baselineSpeed.get(),
                            currentBps = computed.speedBytesPerSec,
                            maxConns = segments.size
                        )
                        effectiveMaxConns.set(recommended)
                    }
                    val activeCount = activeConns.get().coerceAtLeast(1)
                    val metrics = DownloadTransferMetrics(
                        speedBytesPerSec = computed.speedBytesPerSec,
                        etaSeconds = computed.etaSeconds,
                        avgSpeedBytesPerSec = avgSpeed,
                        peakSpeedBytesPerSec = peakSpeed.get(),
                        activeConnections = activeCount,
                        connectionLabel = "${tier.label} · ${activeCount}x",
                        firstByteLatencyMs = firstLatency.get(),
                        retryCount = retryCounter.get(),
                        isRetrying = retryingFlag.get()
                    )
                    val persistDb = (now - lastDbTime.get() >= dbEmitIntervalMs) ||
                        (dl - lastDbBytes.get() >= dbEmitByteDelta)
                    if (persistDb) {
                        lastDbTime.set(now)
                        lastDbBytes.set(dl)
                    }
                    val notify = (now - lastNotifTime.get() >= notifEmitIntervalMs)
                    if (notify) lastNotifTime.set(now)
                    if (now - lastMetaSaveTime.get() >= 1_000L) {
                        saveMeta()
                        lastMetaSaveTime.set(now)
                    }
                    onProgress(id, dl, totalBytes, metrics, persistDb, notify)
                }
            }

            val workerJobs = ArrayList<Job>(segments.size)
            for (seg in segments) {
                if (seg.isComplete) continue
                val wJob = launch(Dispatchers.IO) {
                    semaphore.withPermit {
                        try {
                            downloadSingleSegment(
                                id = id,
                                url = url,
                                seg = seg,
                                totalBytes = totalBytes,
                                validator = validator,
                                storedEtag = probe.etag,
                                storedLastMod = probe.lastModified,
                                ioBufferBytes = policy.ioBufferBytes,
                                maxRetries = policy.maxRetries,
                                requestMeta = requestMeta,
                                totalWritten = totalWritten,
                                activeConns = activeConns,
                                retryCounter = retryCounter,
                                retryingFlag = retryingFlag,
                                abortFlag = abortFlag
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            if (abortReason.compareAndSet(null, t)) {
                                abortFlag.set(true)
                                workerJobs.forEach { if (it !== coroutineContext[Job]) it.cancel() }
                            }
                        }
                    }
                }
                workerJobs.add(wJob)
            }
            workerJobs.forEach { it.join() }
            workersDone.complete(Unit)
            monitorJob.cancel()
        }

        if (isPaused(id)) {
            withContext(NonCancellable) { saveMeta() }
            val savedBytes = totalWritten.get().coerceIn(0L, totalBytes)
            return TransferOutcome(
                finalLocalPath = initialTargetPathOrUri,
                downloadedBytes = savedBytes,
                totalBytes = totalBytes,
                mimeType = resolvedMime,
                sha256 = "",
                paused = true
            )
        }

        abortReason.get()?.let { err ->
            withContext(NonCancellable) { saveMeta() }
            throw err
        }

        if (!DownloadEnginePolicy.validateSegmentsComplete(segments, totalBytes)) {
            withContext(NonCancellable) { saveMeta() }
            throw FallbackToSingleException("Incomplete segment verification")
        }

        // Streaming sequential merge + single-pass SHA-256 directly into target storage
        val mergeResult = mergeSegmentsStreaming(
            id = id,
            fileName = fileName,
            initialTargetPathOrUri = initialTargetPathOrUri,
            resolvedMime = resolvedMime,
            segments = segments,
            totalBytes = totalBytes,
            ioBufferBytes = policy.ioBufferBytes.coerceAtLeast(64 * 1024),
            isMediaStorePendingProvider = isMediaStorePendingProvider
        )
        metadataStore.cleanupTempAndMeta(id)

        val totalElapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val avgSpeed = ((mergeResult.mergedBytes - initialDownloaded).coerceAtLeast(0L) * 1000L) / totalElapsedMs
        val finalMetrics = DownloadTransferMetrics(
            speedBytesPerSec = avgSpeed,
            etaSeconds = 0L,
            avgSpeedBytesPerSec = avgSpeed,
            peakSpeedBytesPerSec = maxOf(peakSpeed.get(), avgSpeed),
            activeConnections = segments.size,
            connectionLabel = "${tier.label} · ${segments.size}x",
            firstByteLatencyMs = firstLatency.get(),
            retryCount = retryCounter.get(),
            isRetrying = false
        )
        return TransferOutcome(
            finalLocalPath = mergeResult.finalLocalPath,
            downloadedBytes = mergeResult.mergedBytes,
            totalBytes = totalBytes,
            mimeType = resolvedMime,
            sha256 = mergeResult.sha256,
            metrics = finalMetrics
        )
    }

    private suspend fun downloadSingleSegment(
        id: Long,
        url: String,
        seg: DownloadSegmentState,
        totalBytes: Long,
        validator: String,
        storedEtag: String,
        storedLastMod: String,
        ioBufferBytes: Int,
        maxRetries: Int,
        requestMeta: AppDownloadManager.DownloadRequestMeta,
        totalWritten: AtomicLong,
        activeConns: AtomicInteger,
        retryCounter: AtomicInteger,
        retryingFlag: AtomicBoolean,
        abortFlag: AtomicBoolean
    ) {
        val segFile = metadataStore.segmentFile(id, seg.index)
        var attempt = 0
        while (!seg.isComplete) {
            if (isPaused(id) || abortFlag.get()) return
            val reqStart = seg.start + seg.downloaded
            val reqEnd = seg.end
            activeConns.incrementAndGet()
            try {
                executeWithSafeRedirects(
                    initialUrl = url,
                    method = "GET",
                    rangeHeader = "bytes=$reqStart-$reqEnd",
                    ifRangeHeader = validator.takeIf { it.isNotBlank() },
                    meta = requestMeta
                ).use { resp ->
                    when (resp.code) {
                        200 -> throw FallbackToSingleException("Server ignored Range header (200)")
                        429 -> throw FallbackToSingleException("Server limited concurrent connections (429)")
                        412, 416 -> throw ValidatorChangedException("Range precondition failed (${resp.code})")
                        206 -> {
                            val respEtag = resp.header("ETag").orEmpty().trim()
                            val respLastMod = resp.header("Last-Modified").orEmpty().trim()
                            if (!DownloadEnginePolicy.isValidatorMatch(storedEtag, storedLastMod, respEtag, respLastMod)) {
                                throw ValidatorChangedException("Source file changed mid-download")
                            }
                            if (!DownloadEnginePolicy.validateContentRange(
                                    resp.header("Content-Range"),
                                    reqStart,
                                    reqEnd,
                                    totalBytes
                                )
                            ) {
                                throw FallbackToSingleException("Invalid Content-Range header")
                            }
                            val body = resp.body ?: throw IOException("Empty segment body")
                            retryingFlag.set(false)
                            val append = seg.downloaded > 0L
                            body.byteStream().use { input ->
                                FileOutputStream(segFile, append).use { out ->
                                    val buf = ByteArray(ioBufferBytes)
                                    while (true) {
                                        if (isPaused(id) || abortFlag.get()) {
                                            out.flush()
                                            return
                                        }
                                        val read = input.read(buf)
                                        if (read == -1) break
                                        val remaining = seg.length - seg.downloaded
                                        if (remaining <= 0L) break
                                        val toWrite = read.toLong().coerceAtMost(remaining).toInt()
                                        out.write(buf, 0, toWrite)
                                        seg.downloaded += toWrite
                                        totalWritten.addAndGet(toWrite.toLong())
                                    }
                                    out.flush()
                                }
                            }
                        }
                        in 500..599 -> {
                            if (resp.code == 503 && attempt >= 1) {
                                throw FallbackToSingleException("Server throttled connections (503)")
                            }
                            throw IOException("HTTP ${resp.code}")
                        }
                        else -> throw IOException("HTTP ${resp.code}")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FallbackToSingleException) {
                throw e
            } catch (e: ValidatorChangedException) {
                throw e
            } catch (e: SecurityException) {
                throw e
            } catch (e: IOException) {
                if (isPaused(id) || abortFlag.get()) return
                if (attempt >= maxRetries) throw e
                retryingFlag.set(true)
                retryCounter.incrementAndGet()
                val backoffMs = DownloadEnginePolicy.computeRetryBackoffMs(attempt)
                attempt++
                delay(backoffMs)
            } finally {
                activeConns.decrementAndGet()
            }
        }
    }

    private data class MergeResult(
        val finalLocalPath: String,
        val mergedBytes: Long,
        val sha256: String
    )

    private suspend fun mergeSegmentsStreaming(
        id: Long,
        fileName: String,
        initialTargetPathOrUri: String,
        resolvedMime: String,
        segments: List<DownloadSegmentState>,
        totalBytes: Long,
        ioBufferBytes: Int,
        isMediaStorePendingProvider: (String) -> Boolean
    ): MergeResult {
        var activeLocalPath = initialTargetPathOrUri
        var isMediaStorePending = isMediaStorePendingProvider(activeLocalPath)
        val out: OutputStream = when {
            activeLocalPath == AppDownloadManager.PUBLIC_MEDIASTORE_DOWNLOADS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val inserted = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Cannot create file in Download folder")
                activeLocalPath = inserted.toString()
                isMediaStorePending = true
                onLocalPathChanged(id, activeLocalPath)
                context.contentResolver.openOutputStream(inserted, "w")
                    ?: error("Cannot open Download output stream")
            }
            activeLocalPath.startsWith("content://") && !isMediaStorePending -> {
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
                onLocalPathChanged(id, activeLocalPath)
                context.contentResolver.openOutputStream(createdUri, "w")
                    ?: error("Cannot open selected folder stream")
            }
            activeLocalPath.startsWith("content://") -> {
                context.contentResolver.openOutputStream(Uri.parse(activeLocalPath), "wt")
                    ?: error("Cannot open download output stream")
            }
            else -> {
                val dest = File(activeLocalPath)
                dest.parentFile?.mkdirs()
                FileOutputStream(dest, false)
            }
        }

        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(ioBufferBytes)
        var merged = 0L
        out.use { output ->
            for (seg in segments) {
                val segFile = metadataStore.segmentFile(id, seg.index)
                FileInputStream(segFile).use { input ->
                    var read = input.read(buf)
                    while (read != -1) {
                        output.write(buf, 0, read)
                        md.update(buf, 0, read)
                        merged += read
                        read = input.read(buf)
                    }
                }
            }
            output.flush()
        }
        if (merged != totalBytes) {
            throw IOException("Merged size mismatch ($merged != $totalBytes)")
        }
        if (isMediaStorePending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val finalizeValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            context.contentResolver.update(Uri.parse(activeLocalPath), finalizeValues, null, null)
        }
        val hash = md.digest().joinToString("") { "%02x".format(it) }
        return MergeResult(finalLocalPath = activeLocalPath, mergedBytes = merged, sha256 = hash)
    }

    private suspend fun executeSingleStream(
        id: Long,
        url: String,
        fileName: String,
        initialTargetPathOrUri: String,
        mimeType: String,
        resume: Boolean,
        policy: DownloadPolicyDecision,
        priority: DownloadPriority,
        requestMeta: AppDownloadManager.DownloadRequestMeta,
        storedMeta: DownloadResumeMeta?,
        tier: DownloadNetworkTier,
        startMs: Long,
        initialLatencyMs: Long,
        retryCounter: AtomicInteger,
        peakSpeed: AtomicLong,
        existingSizeProvider: (String) -> Long,
        isMediaStorePendingProvider: (String) -> Boolean,
        sha256FromTarget: (String) -> String
    ): TransferOutcome {
        var activeLocalPath = initialTargetPathOrUri
        var isMediaStorePending = resume && isMediaStorePendingProvider(activeLocalPath)
        var createdThisAttempt = false
        var existingBytes = if (resume) existingSizeProvider(activeLocalPath) else 0L
        var storedEtag = storedMeta?.etag.orEmpty()
        var storedLastMod = storedMeta?.lastModified.orEmpty()
        var knownTotal = storedMeta?.totalBytes ?: 0L
        var resolvedMime = mimeType
        var firstByteLatencyMs = initialLatencyMs
        var attempt = 0
        var downloaded = existingBytes
        var startedFreshThisCall = false
        var digest: MessageDigest? = null
        val connLabel = "${tier.label} · 1x"

        while (true) {
            if (isPaused(id)) {
                return TransferOutcome(
                    finalLocalPath = activeLocalPath,
                    downloadedBytes = downloaded,
                    totalBytes = knownTotal,
                    mimeType = resolvedMime,
                    sha256 = "",
                    paused = true
                )
            }

            val validator = storedEtag.ifBlank { storedLastMod }
            val sendRange = existingBytes > 0L
            val t0 = System.nanoTime()
            try {
                executeWithSafeRedirects(
                    initialUrl = url,
                    method = "GET",
                    rangeHeader = if (sendRange) "bytes=$existingBytes-" else null,
                    ifRangeHeader = if (sendRange && validator.isNotBlank()) validator else null,
                    meta = requestMeta
                ).use { response ->
                    if (firstByteLatencyMs < 0L) {
                        firstByteLatencyMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L)
                    }

                    if (response.code == 416 && sendRange) {
                        val rangeTotal = DownloadEnginePolicy.parseTotalFromContentRange(response.header("Content-Range"))
                        if (rangeTotal > 0L && rangeTotal == existingBytes) {
                            if (isMediaStorePending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                context.contentResolver.update(
                                    Uri.parse(activeLocalPath),
                                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                                    null,
                                    null
                                )
                            }
                            metadataStore.cleanupTempAndMeta(id)
                            val hash = sha256FromTarget(activeLocalPath)
                            return TransferOutcome(
                                finalLocalPath = activeLocalPath,
                                downloadedBytes = existingBytes,
                                totalBytes = rangeTotal,
                                mimeType = resolvedMime,
                                sha256 = hash
                            )
                        }
                        // Stale partial size; restart fresh from 0
                        existingBytes = 0L
                        downloaded = 0L
                        storedEtag = ""
                        storedLastMod = ""
                        metadataStore.cleanupTempAndMeta(id)
                        continue
                    }

                    if (!response.isSuccessful && response.code != 206) {
                        val isRetryable = response.code in listOf(429, 500, 502, 503, 504)
                        if (isRetryable && attempt < policy.maxRetries) {
                            retryCounter.incrementAndGet()
                            val backoff = DownloadEnginePolicy.computeRetryBackoffMs(attempt)
                            attempt++
                            onProgress(
                                id,
                                downloaded,
                                knownTotal,
                                DownloadTransferMetrics(
                                    activeConnections = 1,
                                    connectionLabel = connLabel,
                                    firstByteLatencyMs = firstByteLatencyMs,
                                    retryCount = retryCounter.get(),
                                    isRetrying = true
                                ),
                                false,
                                false
                            )
                            delay(backoff)
                            continue
                        }
                        throw IOException("HTTP ${response.code}")
                    }

                    val body = response.body ?: throw IOException("Empty body")
                    val respEtag = response.header("ETag").orEmpty().trim()
                    val respLastMod = response.header("Last-Modified").orEmpty().trim()
                    val contentLen = body.contentLength()
                    val validatorMatches = !sendRange ||
                        (storedEtag.isBlank() && storedLastMod.isBlank()) ||
                        DownloadEnginePolicy.isValidatorMatch(storedEtag, storedLastMod, respEtag, respLastMod)

                    val append = response.code == 206 && sendRange && validatorMatches &&
                        DownloadEnginePolicy.validateContentRangeStart(response.header("Content-Range"), existingBytes)

                    if (sendRange && response.code == 206 && !validatorMatches) {
                        // Source file changed on server while paused; restart cleanly from byte 0
                        existingBytes = 0L
                        downloaded = 0L
                        storedEtag = respEtag
                        storedLastMod = respLastMod
                        metadataStore.cleanupTempAndMeta(id)
                        continue
                    }

                    val total = when {
                        contentLen > 0 && append -> existingBytes + contentLen
                        contentLen > 0 -> contentLen
                        else -> DownloadEnginePolicy.parseTotalFromContentRange(response.header("Content-Range")).coerceAtLeast(0L)
                    }
                    knownTotal = total

                    if (total > 0L && !append) {
                        checkDiskSpace(activeLocalPath, total, needTempCopy = false)
                    }

                    storedEtag = respEtag
                    storedLastMod = respLastMod
                    resolvedMime = AppDownloadManager.resolveMimeForFileName(
                        fileName,
                        response.header("Content-Type")?.substringBefore(';')?.trim() ?: mimeType
                    )

                    metadataStore.save(
                        DownloadResumeMeta(
                            downloadId = id,
                            url = url,
                            etag = storedEtag,
                            lastModified = storedLastMod,
                            totalBytes = total,
                            acceptsRange = response.header("Accept-Ranges")?.contains("bytes", true) == true || response.code == 206,
                            isSegmented = false,
                            segments = emptyList(),
                            priority = priority,
                            retryCount = retryCounter.get()
                        )
                    )

                    val isAlreadyCreated = resume || createdThisAttempt
                    val outputStream: OutputStream = when {
                        activeLocalPath == AppDownloadManager.PUBLIC_MEDIASTORE_DOWNLOADS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                            val values = ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                                put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                                put(MediaStore.MediaColumns.IS_PENDING, 1)
                            }
                            val inserted = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                                ?: error("Cannot create file in Download folder")
                            activeLocalPath = inserted.toString()
                            isMediaStorePending = true
                            createdThisAttempt = true
                            onLocalPathChanged(id, activeLocalPath)
                            context.contentResolver.openOutputStream(inserted, "w")
                                ?: error("Cannot open Download output stream")
                        }
                        activeLocalPath.startsWith("content://") && !isAlreadyCreated -> {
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
                            createdThisAttempt = true
                            onLocalPathChanged(id, activeLocalPath)
                            context.contentResolver.openOutputStream(createdUri, "w")
                                ?: error("Cannot open selected folder stream")
                        }
                        activeLocalPath.startsWith("content://") -> {
                            context.contentResolver.openOutputStream(Uri.parse(activeLocalPath), if (append) "wa" else "wt")
                                ?: error("Cannot resume download")
                        }
                        else -> {
                            val destFile = File(activeLocalPath)
                            destFile.parentFile?.mkdirs()
                            if (!isAlreadyCreated) createdThisAttempt = true
                            FileOutputStream(destFile, append)
                        }
                    }

                    if (!append) {
                        downloaded = 0L
                        startedFreshThisCall = true
                        digest = MessageDigest.getInstance("SHA-256")
                    } else {
                        downloaded = existingBytes
                        digest = null
                    }

                    val bufSize = policy.ioBufferBytes.coerceIn(16 * 1024, 64 * 1024)
                    var lastDbEmit = System.currentTimeMillis()
                    var lastDbBytes = downloaded
                    var lastUiEmit = lastDbEmit
                    var lastNotifEmit = lastDbEmit
                    var lastMetricBytes = downloaded
                    var smoothedSpeedBps = 0L
                    val transferStartMs = System.currentTimeMillis()
                    val transferBaseBytes = downloaded

                    onProgress(
                        id,
                        downloaded,
                        total,
                        DownloadTransferMetrics(
                            activeConnections = 1,
                            connectionLabel = connLabel,
                            firstByteLatencyMs = firstByteLatencyMs,
                            retryCount = retryCounter.get(),
                            isRetrying = false
                        ),
                        true,
                        true
                    )

                    body.byteStream().use { input ->
                        outputStream.use { output ->
                            val buf = ByteArray(bufSize)
                            while (true) {
                                if (isPaused(id)) {
                                    output.flush()
                                    return TransferOutcome(
                                        finalLocalPath = activeLocalPath,
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        mimeType = resolvedMime,
                                        sha256 = "",
                                        paused = true
                                    )
                                }
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                digest?.update(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                val shouldPersistDb = (now - lastDbEmit >= dbEmitIntervalMs) ||
                                    (downloaded - lastDbBytes >= dbEmitByteDelta)
                                val shouldEmitUi = now - lastUiEmit >= uiEmitIntervalMs
                                val shouldNotify = now - lastNotifEmit >= notifEmitIntervalMs
                                if (shouldEmitUi || shouldPersistDb || shouldNotify) {
                                    val elapsedMs = (now - lastUiEmit).coerceAtLeast(1L)
                                    val deltaBytes = (downloaded - lastMetricBytes).coerceAtLeast(0L)
                                    val metrics = if (shouldEmitUi || shouldNotify) {
                                        val m = AppDownloadManager.computeMetrics(
                                            prevSpeedBps = smoothedSpeedBps,
                                            deltaBytes = deltaBytes,
                                            elapsedMs = elapsedMs,
                                            downloadedBytes = downloaded,
                                            totalBytes = total
                                        )
                                        smoothedSpeedBps = m.speedBytesPerSec
                                        if (m.speedBytesPerSec > peakSpeed.get()) {
                                            peakSpeed.set(m.speedBytesPerSec)
                                        }
                                        val avg = ((downloaded - transferBaseBytes).coerceAtLeast(0L) * 1000L) /
                                            (now - transferStartMs).coerceAtLeast(1L)
                                        lastUiEmit = now
                                        lastMetricBytes = downloaded
                                        DownloadTransferMetrics(
                                            speedBytesPerSec = m.speedBytesPerSec,
                                            etaSeconds = m.etaSeconds,
                                            avgSpeedBytesPerSec = avg,
                                            peakSpeedBytesPerSec = peakSpeed.get(),
                                            activeConnections = 1,
                                            connectionLabel = connLabel,
                                            firstByteLatencyMs = firstByteLatencyMs,
                                            retryCount = retryCounter.get(),
                                            isRetrying = false
                                        )
                                    } else {
                                        null
                                    }
                                    if (shouldPersistDb) {
                                        lastDbEmit = now
                                        lastDbBytes = downloaded
                                    }
                                    if (shouldNotify) {
                                        lastNotifEmit = now
                                    }
                                    onProgress(id, downloaded, total, metrics, shouldPersistDb, shouldNotify)
                                }
                            }
                            output.flush()
                        }
                    }

                    // Reject silent truncation if server advertised exact Content-Length
                    if (total > 0L && downloaded < total) {
                        existingBytes = downloaded
                        throw IOException("Truncated stream ($downloaded/$total)")
                    }

                    if (isMediaStorePending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        context.contentResolver.update(
                            Uri.parse(activeLocalPath),
                            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                            null,
                            null
                        )
                        isMediaStorePending = false
                    }

                    val hash = if (startedFreshThisCall && digest != null) {
                        digest!!.digest().joinToString("") { "%02x".format(it) }
                    } else {
                        sha256FromTarget(activeLocalPath)
                    }
                    metadataStore.cleanupTempAndMeta(id)

                    val totalElapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    val finalAvg = (downloaded.coerceAtLeast(0L) * 1000L) / totalElapsedMs
                    return TransferOutcome(
                        finalLocalPath = activeLocalPath,
                        downloadedBytes = downloaded,
                        totalBytes = total.coerceAtLeast(downloaded),
                        mimeType = resolvedMime,
                        sha256 = hash,
                        metrics = DownloadTransferMetrics(
                            speedBytesPerSec = finalAvg,
                            etaSeconds = 0L,
                            avgSpeedBytesPerSec = finalAvg,
                            peakSpeedBytesPerSec = maxOf(peakSpeed.get(), finalAvg),
                            activeConnections = 1,
                            connectionLabel = connLabel,
                            firstByteLatencyMs = firstByteLatencyMs,
                            retryCount = retryCounter.get(),
                            isRetrying = false
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                throw e
            } catch (e: InsufficientStorageException) {
                throw e
            } catch (e: IOException) {
                if (isPaused(id)) {
                    return TransferOutcome(
                        finalLocalPath = activeLocalPath,
                        downloadedBytes = downloaded,
                        totalBytes = knownTotal,
                        mimeType = resolvedMime,
                        sha256 = "",
                        paused = true
                    )
                }
                if (attempt >= policy.maxRetries) throw e
                retryCounter.incrementAndGet()
                // Update existingBytes to resume cleanly from partial data if server supports Range
                existingBytes = if (!activeLocalPath.startsWith("mediastore://")) {
                    existingSizeProvider(activeLocalPath)
                } else {
                    0L
                }
                // Invalidate streaming digest if we are about to resume partially
                if (existingBytes > 0L) digest = null
                onProgress(
                    id,
                    existingBytes.coerceAtLeast(downloaded),
                    knownTotal,
                    DownloadTransferMetrics(
                        activeConnections = 1,
                        connectionLabel = connLabel,
                        firstByteLatencyMs = firstByteLatencyMs,
                        retryCount = retryCounter.get(),
                        isRetrying = true
                    ),
                    true,
                    false
                )
                val backoffMs = DownloadEnginePolicy.computeRetryBackoffMs(attempt)
                attempt++
                delay(backoffMs)
            }
        }
    }
}

internal fun DownloadEnginePolicy.validateContentRangeStart(header: String?, expectedStart: Long): Boolean {
    if (header.isNullOrBlank()) return false
    val trimmed = header.trim()
    if (!trimmed.startsWith("bytes ", ignoreCase = true)) return false
    val rangePart = trimmed.substring(6).trim().substringBefore('/')
    val start = rangePart.substringBefore('-').trim().toLongOrNull() ?: return false
    return start == expectedStart
}
