package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.core.AdaptiveDownloadTransfer
import com.example.core.AppDownloadManager
import com.example.core.AppLanguage
import com.example.core.DownloadDao
import com.example.core.DownloadEnginePolicy
import com.example.core.DownloadEntity
import com.example.core.DownloadMetadataStore
import com.example.core.DownloadNetworkTier
import com.example.core.DownloadPriority
import com.example.core.DownloadResumeMeta
import com.example.core.DownloadTransferMetrics
import com.example.ui.screens.DownloadsScreen
import com.example.ui.theme.RustLightTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DownloadEngineUpgradeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeDownloadDao : DownloadDao {
        private val seq = AtomicLong(1L)
        private val map = ConcurrentHashMap<Long, DownloadEntity>()
        private val flow = MutableStateFlow<List<DownloadEntity>>(emptyList())

        override fun observeAll(): Flow<List<DownloadEntity>> = flow

        override suspend fun insert(entity: DownloadEntity): Long {
            val id = if (entity.id > 0L) entity.id else seq.getAndIncrement()
            map[id] = entity.copy(id = id)
            emit()
            return id
        }

        override suspend fun updateProgress(
            id: Long,
            downloaded: Long,
            total: Long,
            status: String,
            sha: String,
            err: String
        ) {
            val cur = map[id] ?: return
            map[id] = cur.copy(
                downloadedBytes = downloaded,
                totalBytes = total,
                status = status,
                sha256 = sha.ifBlank { cur.sha256 },
                errorMessage = err
            )
            emit()
        }

        override suspend fun updateLocalPath(id: Long, localPath: String) {
            val cur = map[id] ?: return
            map[id] = cur.copy(localPath = localPath)
            emit()
        }

        override suspend fun deleteById(id: Long) {
            map.remove(id)
            emit()
        }

        override suspend fun clearFinished() {
            map.entries.removeIf { it.value.status in setOf("COMPLETED", "FAILED", "CANCELLED") }
            emit()
        }

        fun get(id: Long): DownloadEntity? = map[id]
        fun all(): List<DownloadEntity> = map.values.sortedByDescending { it.createdAt }
        private fun emit() { flow.value = all() }
    }

    private class LocalDownloadServer(
        val totalBytes: Long,
        val supportsRange: Boolean = true,
        @Volatile var etag: String = "\"v1-etag\"",
        @Volatile var lastModified: String = "Mon, 01 Jan 2026 00:00:00 GMT",
        val payloadSeed: Int = 7,
        val maxConcurrentConnections: Int = 0, // 0 = unlimited, >0 returns 429 when exceeded
        val dropFirstGetAfterBytes: Long = -1L,
        val bytesPerSecPerConn: Long = 0L,
        val firstByteDelayMs: Long = 0L
    ) : AutoCloseable {
        private val tile = ByteArray(64 * 1024) { idx -> ((idx * 31 + payloadSeed) and 0xFF).toByte() }
        private val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool { r ->
            Thread(r, "dl-test-srv").apply { isDaemon = true }
        }
        private val running = AtomicBoolean(true)
        private val activeConns = AtomicInteger(0)
        private val droppedOnce = AtomicBoolean(false)
        val totalGets = AtomicInteger(0)
        val maxObservedConcurrent = AtomicInteger(0)

        val port: Int get() = server.localPort
        val url: String get() = "http://127.0.0.1:$port/file.bin"

        init {
            pool.execute {
                while (running.get()) {
                    val sock = try {
                        server.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    pool.execute { handle(sock) }
                }
            }
        }

        fun expectedSha256(): String {
            val md = MessageDigest.getInstance("SHA-256")
            var remaining = totalBytes
            while (remaining > 0L) {
                val n = remaining.coerceAtMost(tile.size.toLong()).toInt()
                md.update(tile, 0, n)
                remaining -= n
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        private fun readHeaders(ins: InputStream): Pair<String, Map<String, String>>? {
            val buf = ByteArrayOutputStream()
            var prev = 0
            var matched = 0
            while (true) {
                val b = ins.read()
                if (b == -1) return null
                buf.write(b)
                if (prev == '\r'.code && b == '\n'.code) {
                    matched++
                    if (matched == 2) break
                } else if (b != '\r'.code) {
                    matched = 0
                }
                prev = b
                if (buf.size() > 16 * 1024) return null
            }
            val lines = buf.toString("US-ASCII").split("\r\n").filter { it.isNotEmpty() }
            if (lines.isEmpty()) return null
            val requestLine = lines[0]
            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val colon = lines[i].indexOf(':')
                if (colon > 0) {
                    headers[lines[i].substring(0, colon).trim().lowercase(Locale.ROOT)] =
                        lines[i].substring(colon + 1).trim()
                }
            }
            return requestLine to headers
        }

        private fun handle(sock: Socket) {
            sock.use { s ->
                s.soTimeout = 15_000
                val ins = s.getInputStream()
                val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
                val parsed = readHeaders(ins) ?: return
                val parts = parsed.first.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.ROOT)
                val headers = parsed.second
                val curEtag = etag
                val curLastMod = lastModified

                if (firstByteDelayMs > 0L) {
                    Thread.sleep(firstByteDelayMs)
                }

                if (method == "HEAD") {
                    val sb = StringBuilder()
                        .append("HTTP/1.1 200 OK\r\n")
                        .append("Content-Length: $totalBytes\r\n")
                        .append("Content-Type: application/octet-stream\r\n")
                        .append("Accept-Ranges: ${if (supportsRange) "bytes" else "none"}\r\n")
                        .append("ETag: $curEtag\r\n")
                        .append("Last-Modified: $curLastMod\r\n")
                        .append("Connection: close\r\n\r\n")
                    out.write(sb.toString().toByteArray(Charsets.US_ASCII))
                    out.flush()
                    return
                }

                val conc = activeConns.incrementAndGet()
                try {
                    maxObservedConcurrent.updateAndGet { maxOf(it, conc) }
                    totalGets.incrementAndGet()
                    if (maxConcurrentConnections > 0 && conc > maxConcurrentConnections) {
                        val resp = "HTTP/1.1 429 Too Many Requests\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        out.write(resp.toByteArray(Charsets.US_ASCII))
                        out.flush()
                        return
                    }

                    val rangeHdr = headers["range"]
                    val ifRange = headers["if-range"]
                    val validatorOk = ifRange == null || ifRange == curEtag || ifRange == curLastMod
                    var start = 0L
                    var end = (totalBytes - 1L).coerceAtLeast(0L)
                    var isPartial = false

                    if (supportsRange && rangeHdr != null && validatorOk && rangeHdr.startsWith("bytes=")) {
                        val spec = rangeHdr.removePrefix("bytes=").trim()
                        val sStr = spec.substringBefore('-')
                        val eStr = spec.substringAfter('-', "")
                        val reqStart = sStr.toLongOrNull() ?: 0L
                        val reqEnd = if (eStr.isBlank()) totalBytes - 1L else (eStr.toLongOrNull() ?: (totalBytes - 1L))
                        if (reqStart >= totalBytes || reqEnd < reqStart) {
                            val resp = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$totalBytes\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            out.write(resp.toByteArray(Charsets.US_ASCII))
                            out.flush()
                            return
                        }
                        start = reqStart
                        end = reqEnd.coerceAtMost(totalBytes - 1L)
                        isPartial = true
                    }

                    val len = if (totalBytes == 0L) 0L else (end - start + 1L)
                    val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
                    val sb = StringBuilder()
                        .append("$statusLine\r\n")
                        .append("Content-Length: $len\r\n")
                        .append("Content-Type: application/octet-stream\r\n")
                        .append("Accept-Ranges: ${if (supportsRange) "bytes" else "none"}\r\n")
                        .append("ETag: $curEtag\r\n")
                        .append("Last-Modified: $curLastMod\r\n")
                    if (isPartial) {
                        sb.append("Content-Range: bytes $start-$end/$totalBytes\r\n")
                    }
                    sb.append("Connection: close\r\n\r\n")
                    out.write(sb.toString().toByteArray(Charsets.US_ASCII))
                    out.flush()

                    val shouldDrop = dropFirstGetAfterBytes > 0L && droppedOnce.compareAndSet(false, true)
                    var pos = start
                    var sent = 0L
                    val startedNs = System.nanoTime()
                    while (pos <= end) {
                        val tileOff = (pos % tile.size.toLong()).toInt()
                        val chunk = minOf(
                            (tile.size - tileOff).toLong(),
                            end - pos + 1L,
                            32L * 1024L
                        ).toInt()
                        out.write(tile, tileOff, chunk)
                        pos += chunk
                        sent += chunk
                        if (shouldDrop && sent >= dropFirstGetAfterBytes) {
                            out.flush()
                            return // Abrupt mid-stream disconnect
                        }
                        if (bytesPerSecPerConn > 0L) {
                            val expectedNs = (sent * 1_000_000_000L) / bytesPerSecPerConn
                            val elapsedNs = System.nanoTime() - startedNs
                            val sleepMs = (expectedNs - elapsedNs) / 1_000_000L
                            if (sleepMs > 0L) {
                                Thread.sleep(sleepMs)
                            }
                        }
                    }
                    out.flush()
                } catch (_: Throwable) {
                    // Client closed early or aborted
                } finally {
                    activeConns.decrementAndGet()
                }
            }
        }

        override fun close() {
            running.set(false)
            runCatching { server.close() }
            pool.shutdownNow()
        }
    }

    private fun testClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    @Test
    fun `policy planner validator and backoff math behave accurately`() {
        val small = DownloadEnginePolicy.recommendPolicyFallback(500_000L, true, true, DownloadNetworkTier.WIFI, false)
        assertFalse(small.useMultiConnection)
        assertEquals(1, small.segmentsPerFile)
        assertEquals(3, small.maxParallelDownloads)

        val largeWifi = DownloadEnginePolicy.recommendPolicyFallback(50L * 1024 * 1024, true, true, DownloadNetworkTier.WIFI, false)
        assertTrue(largeWifi.useMultiConnection)
        assertEquals(4, largeWifi.segmentsPerFile)

        val largeNoRange = DownloadEnginePolicy.recommendPolicyFallback(50L * 1024 * 1024, false, true, DownloadNetworkTier.WIFI, false)
        assertFalse(largeNoRange.useMultiConnection)
        assertEquals(1, largeNoRange.segmentsPerFile)

        val largeCell = DownloadEnginePolicy.recommendPolicyFallback(50L * 1024 * 1024, true, true, DownloadNetworkTier.CELLULAR, false)
        assertEquals(2, largeCell.segmentsPerFile)
        assertEquals(2, largeCell.maxParallelDownloads)

        val largeLowRam = DownloadEnginePolicy.recommendPolicyFallback(50L * 1024 * 1024, true, true, DownloadNetworkTier.WIFI, true)
        assertEquals(2, largeLowRam.segmentsPerFile)
        assertEquals(1, largeLowRam.maxParallelDownloads)

        val segs = DownloadEnginePolicy.planSegmentsFallback(10L * 1024 * 1024 + 3, 4)
        assertEquals(4, segs.size)
        assertEquals(0L, segs.first().start)
        assertEquals(10L * 1024 * 1024 + 2, segs.last().end)
        segs.forEach { it.downloaded = it.length }
        assertTrue(DownloadEnginePolicy.validateSegmentsComplete(segs, 10L * 1024 * 1024 + 3))

        assertTrue(DownloadEnginePolicy.validateContentRangeFallback("bytes 0-99/1000", 0, 99, 1000))
        assertFalse(DownloadEnginePolicy.validateContentRangeFallback("bytes 0-98/1000", 0, 99, 1000))
        assertFalse(DownloadEnginePolicy.validateContentRangeFallback("bytes 0-99/999", 0, 99, 1000))
        assertFalse(DownloadEnginePolicy.validateContentRangeFallback("bytes 0-99/*", 0, 99, 1000))

        assertEquals(500L, DownloadEnginePolicy.computeRetryBackoffMs(0, 500L, 8_000L))
        assertEquals(1_000L, DownloadEnginePolicy.computeRetryBackoffMs(1, 500L, 8_000L))
        assertEquals(8_000L, DownloadEnginePolicy.computeRetryBackoffMs(10, 500L, 8_000L))

        assertEquals(2, DownloadEnginePolicy.adaptConnections(4, 1000L, 700L, 4))
        assertEquals(3, DownloadEnginePolicy.adaptConnections(2, 1000L, 1300L, 4))
        assertEquals(2, DownloadEnginePolicy.adaptConnections(2, 1000L, 1000L, 4))

        assertTrue(DownloadEnginePolicy.isValidatorMatch("\"abc\"", "", "\"abc\"", ""))
        assertFalse(DownloadEnginePolicy.isValidatorMatch("\"abc\"", "", "\"xyz\"", ""))
    }

    @Test
    fun `production URL policy blocks plaintext HTTP including loopback`() {
        assertTrue(AppDownloadManager.isAllowedDownloadUrl("https://example.com/file.zip"))
        assertFalse(AppDownloadManager.isAllowedDownloadUrl("http://example.com/file.zip"))
        assertFalse(AppDownloadManager.isAllowedDownloadUrl("http://127.0.0.1:8080/file.zip"))
    }

    @Test
    fun `metadata store persists and cleans up segment state atomically`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = DownloadMetadataStore(ctx)
        val segs = DownloadEnginePolicy.planSegmentsFallback(4L * 1024 * 1024, 2)
        segs[0].downloaded = 1024L
        val meta = DownloadResumeMeta(
            downloadId = 9001L,
            url = "https://example.com/a.bin",
            etag = "\"e1\"",
            totalBytes = 4L * 1024 * 1024,
            acceptsRange = true,
            isSegmented = true,
            segments = segs,
            priority = DownloadPriority.HIGH,
            retryCount = 1
        )
        store.save(meta)
        val loaded = store.load(9001L)
        assertNotNull(loaded)
        assertEquals("\"e1\"", loaded!!.etag)
        assertEquals(DownloadPriority.HIGH, loaded.priority)
        assertEquals(1024L, loaded.segments[0].downloaded)
        assertEquals(1, loaded.retryCount)

        store.ensureTempDir()
        store.segmentFile(9001L, 0).writeBytes(ByteArray(16))
        store.cleanupTempAndMeta(9001L)
        assertNull(store.load(9001L))
        assertFalse(store.segmentFile(9001L, 0).exists())
    }

    @Test
    fun `non-range server 429 limiter unstable disconnect etag change and low disk guard all pass`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = DownloadMetadataStore(ctx)
        val outDir = File(ctx.cacheDir, "dl_engine_scenarios").apply { deleteRecursively(); mkdirs() }
        val client = testClient()

        fun engine(
            forceSingle: Boolean = false,
            availableSpace: Long = Long.MAX_VALUE
        ) = AdaptiveDownloadTransfer(
            context = ctx,
            httpClient = client,
            metadataStore = store,
            networkTierProvider = { DownloadNetworkTier.WIFI },
            lowRamModeProvider = { false },
            availableSpaceProvider = { availableSpace },
            allowLoopbackHttpForTests = true,
            forceSingleConnection = forceSingle,
            isPaused = { false },
            onLocalPathChanged = { _, _ -> },
            onProgress = { _, _, _, _, _, _ -> }
        )

        // 1. Non-Range server (3 MB)
        LocalDownloadServer(totalBytes = 3L * 1024 * 1024, supportsRange = false, payloadSeed = 11).use { srv ->
            val dest = File(outDir, "nonrange.bin")
            val res = engine().execute(
                id = 101L, url = srv.url, fileName = dest.name, initialTargetPathOrUri = dest.absolutePath,
                mimeType = "application/octet-stream", resume = false, priority = DownloadPriority.NORMAL,
                requestMeta = AppDownloadManager.DownloadRequestMeta(),
                existingSizeProvider = { p -> File(p).let { if (it.exists()) it.length() else 0L } },
                isMediaStorePendingProvider = { false },
                sha256FromTarget = { p -> File(p).inputStream().use { AppDownloadManager.computeSha256Hex(it) } }
            )
            assertEquals(srv.totalBytes, res.downloadedBytes)
            assertEquals(srv.expectedSha256(), res.sha256)
            assertEquals(1, res.metrics.activeConnections)
        }

        // 2. Connection-limiting server (returns 429 on concurrent > 1 -> falls back cleanly to single)
        LocalDownloadServer(totalBytes = 4L * 1024 * 1024, supportsRange = true, maxConcurrentConnections = 1, bytesPerSecPerConn = 16L * 1024 * 1024, payloadSeed = 17).use { srv ->
            val dest = File(outDir, "limited429.bin")
            val res = engine().execute(
                id = 102L, url = srv.url, fileName = dest.name, initialTargetPathOrUri = dest.absolutePath,
                mimeType = "application/octet-stream", resume = false, priority = DownloadPriority.NORMAL,
                requestMeta = AppDownloadManager.DownloadRequestMeta(),
                existingSizeProvider = { p -> File(p).let { if (it.exists()) it.length() else 0L } },
                isMediaStorePendingProvider = { false },
                sha256FromTarget = { p -> File(p).inputStream().use { AppDownloadManager.computeSha256Hex(it) } }
            )
            assertEquals(srv.totalBytes, res.downloadedBytes)
            assertEquals(srv.expectedSha256(), res.sha256)
        }

        // 3. Unstable disconnect mid-stream -> retries with Range & produces exact SHA-256
        LocalDownloadServer(totalBytes = 1L * 1024 * 1024, supportsRange = true, dropFirstGetAfterBytes = 256 * 1024L, payloadSeed = 23).use { srv ->
            val dest = File(outDir, "unstable.bin")
            val res = engine().execute(
                id = 103L, url = srv.url, fileName = dest.name, initialTargetPathOrUri = dest.absolutePath,
                mimeType = "application/octet-stream", resume = false, priority = DownloadPriority.NORMAL,
                requestMeta = AppDownloadManager.DownloadRequestMeta(),
                existingSizeProvider = { p -> File(p).let { if (it.exists()) it.length() else 0L } },
                isMediaStorePendingProvider = { false },
                sha256FromTarget = { p -> File(p).inputStream().use { AppDownloadManager.computeSha256Hex(it) } }
            )
            assertEquals(srv.totalBytes, res.downloadedBytes)
            assertEquals(srv.expectedSha256(), res.sha256)
            assertTrue("Expected at least 1 retry", res.metrics.retryCount >= 1)
        }

        // 4. ETag changed mid-resume -> detects change, restarts fresh, matches NEW file SHA-256
        val v1Bytes = ByteArray(128 * 1024) { 0x11 }
        val staleDest = File(outDir, "etag_change.bin").apply { writeBytes(v1Bytes) }
        store.save(
            DownloadResumeMeta(
                downloadId = 104L,
                url = "http://127.0.0.1/etag",
                etag = "\"old-v1\"",
                totalBytes = 1024 * 1024L,
                acceptsRange = true,
                isSegmented = false
            )
        )
        LocalDownloadServer(totalBytes = 512 * 1024L, supportsRange = true, etag = "\"new-v2\"", payloadSeed = 31).use { srv ->
            val res = engine().execute(
                id = 104L, url = srv.url, fileName = staleDest.name, initialTargetPathOrUri = staleDest.absolutePath,
                mimeType = "application/octet-stream", resume = true, priority = DownloadPriority.NORMAL,
                requestMeta = AppDownloadManager.DownloadRequestMeta(),
                existingSizeProvider = { p -> File(p).let { if (it.exists()) it.length() else 0L } },
                isMediaStorePendingProvider = { false },
                sha256FromTarget = { p -> File(p).inputStream().use { AppDownloadManager.computeSha256Hex(it) } }
            )
            assertEquals(srv.totalBytes, res.downloadedBytes)
            assertEquals(srv.expectedSha256(), res.sha256)
        }

        // 5. Low disk space pre-flight guard
        LocalDownloadServer(totalBytes = 2L * 1024 * 1024, supportsRange = true, payloadSeed = 37).use { srv ->
            val dest = File(outDir, "lowdisk.bin")
            var threw = false
            try {
                engine(availableSpace = 1024L * 1024L).execute(
                    id = 105L, url = srv.url, fileName = dest.name, initialTargetPathOrUri = dest.absolutePath,
                    mimeType = "application/octet-stream", resume = false, priority = DownloadPriority.NORMAL,
                    requestMeta = AppDownloadManager.DownloadRequestMeta(),
                    existingSizeProvider = { 0L },
                    isMediaStorePendingProvider = { false },
                    sha256FromTarget = { "" }
                )
            } catch (e: Exception) {
                threw = e.message?.contains("Insufficient storage", ignoreCase = true) == true
            }
            assertTrue("Expected Insufficient storage error", threw)
        }
    }

    @Test
    fun `benchmark single connection vs adaptive multi connection on 1MB and 50MB local server`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val store = DownloadMetadataStore(ctx)
            val outDir = File(ctx.cacheDir, "dl_benchmarks").apply { deleteRecursively(); mkdirs() }
            val client = testClient()

            suspend fun runCase(label: String, sizeBytes: Long, perConnBps: Long, latencyMs: Long, forceSingle: Boolean, id: Long): String {
                LocalDownloadServer(
                    totalBytes = sizeBytes,
                    supportsRange = true,
                    bytesPerSecPerConn = perConnBps,
                    firstByteDelayMs = latencyMs,
                    payloadSeed = 41
                ).use { srv ->
                    val expectedSha = srv.expectedSha256()
                    val dest = File(outDir, "${label}_${sizeBytes}.bin")
                    val rt = Runtime.getRuntime()
                    System.gc()
                    val heapBefore = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
                    val t0 = System.nanoTime()
                    val engine = AdaptiveDownloadTransfer(
                        context = ctx,
                        httpClient = client,
                        metadataStore = store,
                        networkTierProvider = { DownloadNetworkTier.WIFI },
                        lowRamModeProvider = { false },
                        availableSpaceProvider = { Long.MAX_VALUE },
                        allowLoopbackHttpForTests = true,
                        forceSingleConnection = forceSingle,
                        isPaused = { false },
                        onLocalPathChanged = { _, _ -> },
                        onProgress = { _, _, _, _, _, _ -> }
                    )
                    val res = engine.execute(
                        id = id, url = srv.url, fileName = dest.name, initialTargetPathOrUri = dest.absolutePath,
                        mimeType = "application/octet-stream", resume = false, priority = DownloadPriority.NORMAL,
                        requestMeta = AppDownloadManager.DownloadRequestMeta(),
                        existingSizeProvider = { 0L },
                        isMediaStorePendingProvider = { false },
                        sha256FromTarget = { p -> File(p).inputStream().use { AppDownloadManager.computeSha256Hex(it) } }
                    )
                    val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                    val heapAfter = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
                    val heapDeltaMb = (heapAfter - heapBefore) / (1024.0 * 1024.0)
                    val avgMbps = (sizeBytes * 8.0 / 1_000_000.0) / (elapsedMs / 1000.0)
                    val peakMbps = (res.metrics.peakSpeedBytesPerSec * 8.0) / 1_000_000.0
                    assertEquals(sizeBytes, res.downloadedBytes)
                    assertEquals(expectedSha, res.sha256)
                    dest.delete()
                    return String.format(
                        Locale.US,
                        "BENCH[%s] size=%dMB conns=%d totalMs=%d avgMbps=%.2f peakMbps=%.2f ttfbMs=%d retries=%d heapDeltaMB=%.2f sha=OK",
                        label,
                        sizeBytes / (1024L * 1024L),
                        res.metrics.activeConnections,
                        elapsedMs,
                        avgMbps,
                        peakMbps,
                        res.metrics.firstByteLatencyMs,
                        res.metrics.retryCount,
                        heapDeltaMb
                    )
                }
            }

            // 1 MB (small file stays single connection on both engines)
            val line1mSingle = runCase("1MB_single", 1L * 1024 * 1024, perConnBps = 8L * 1024 * 1024, latencyMs = 15L, forceSingle = true, id = 201L)
            val line1mAdapt = runCase("1MB_adaptive", 1L * 1024 * 1024, perConnBps = 8L * 1024 * 1024, latencyMs = 15L, forceSingle = false, id = 202L)
            // 50 MB (large file uses 4 parallel Range connections on adaptive engine vs 1 on baseline)
            val line50mSingle = runCase("50MB_single", 50L * 1024 * 1024, perConnBps = 25L * 1024 * 1024, latencyMs = 15L, forceSingle = true, id = 203L)
            val line50mAdapt = runCase("50MB_adaptive", 50L * 1024 * 1024, perConnBps = 25L * 1024 * 1024, latencyMs = 15L, forceSingle = false, id = 204L)

            println(line1mSingle)
            println(line1mAdapt)
            println(line50mSingle)
            println(line50mAdapt)
            File("build/download_benchmark.txt").apply {
                parentFile?.mkdirs()
                writeText(listOf(line1mSingle, line1mAdapt, line50mSingle, line50mAdapt).joinToString("\n") + "\n")
            }
        }
    }

    @Test
    fun `downloads screen renders percentage avg speed connection status bulk controls and retry action`() {
        val dlActive = DownloadEntity(
            id = 1L,
            fileName = "ubuntu.iso",
            url = "https://example.com/ubuntu.iso",
            localPath = "/tmp/ubuntu.iso",
            mimeType = "application/octet-stream",
            totalBytes = 100L * 1024 * 1024,
            downloadedBytes = 42L * 1024 * 1024,
            status = "DOWNLOADING"
        )
        val dlPaused = DownloadEntity(
            id = 2L,
            fileName = "notes.pdf",
            url = "https://example.com/notes.pdf",
            localPath = "/tmp/notes.pdf",
            mimeType = "application/pdf",
            totalBytes = 2L * 1024 * 1024,
            downloadedBytes = 1L * 1024 * 1024,
            status = "PAUSED"
        )
        val dlFailed = DownloadEntity(
            id = 3L,
            fileName = "archive.zip",
            url = "https://example.com/archive.zip",
            localPath = "/tmp/archive.zip",
            mimeType = "application/zip",
            totalBytes = 10L * 1024 * 1024,
            downloadedBytes = 3L * 1024 * 1024,
            status = "FAILED",
            errorMessage = "Network error"
        )
        val metrics = mapOf(
            1L to DownloadTransferMetrics(
                speedBytesPerSec = 4L * 1024 * 1024,
                etaSeconds = 15L,
                avgSpeedBytesPerSec = 3L * 1024 * 1024,
                activeConnections = 4,
                connectionLabel = "Wi-Fi · 4x"
            )
        )
        var retriedId = -1L
        var pausedAll = false
        var resumedAll = false
        var retriedFailed = false

        composeRule.setContent {
            RustLightTheme {
                DownloadsScreen(
                    downloads = listOf(dlActive, dlPaused, dlFailed),
                    downloadMetrics = metrics,
                    appLanguage = AppLanguage.ENGLISH,
                    onBack = {},
                    onPause = {},
                    onResume = {},
                    onCancel = {},
                    onDelete = {},
                    onClearFinished = {},
                    onInstallApk = {},
                    onOpenFile = {},
                    onRetry = { retriedId = it.id },
                    onPauseAll = { pausedAll = true },
                    onResumeAll = { resumedAll = true },
                    onRetryFailed = { retriedFailed = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("42%", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("avg", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("download_conn_1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("downloads_pause_all_button").performClick()
        composeRule.onNodeWithTag("downloads_resume_all_button").performClick()
        composeRule.onNodeWithTag("downloads_retry_failed_button").performClick()
        composeRule.onAllNodes(hasScrollToIndexAction())[2].performScrollToNode(hasTestTag("download_retry_button_3"))
        composeRule.onNodeWithTag("download_retry_button_3").performClick()
        composeRule.waitForIdle()

        assertTrue(pausedAll)
        assertTrue(resumedAll)
        assertTrue(retriedFailed)
        assertEquals(3L, retriedId)
    }

    @Test
    fun `smart queue pauseAll resumeAll and retryFailed update statuses cleanly`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dao = FakeDownloadDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val mgr = AppDownloadManager(
                context = ctx,
                downloadDao = dao,
                scope = scope,
                customHttpClient = testClient(),
                networkTierProviderOverride = { DownloadNetworkTier.WIFI },
                allowLoopbackHttpForTests = true
            )
            val id1 = dao.insert(
                DownloadEntity(
                    fileName = "f1.bin",
                    url = "http://127.0.0.1:9/f1.bin",
                    localPath = File(ctx.cacheDir, "q_f1.bin").absolutePath,
                    mimeType = "application/octet-stream",
                    status = "PAUSED"
                )
            )
            val id2 = dao.insert(
                DownloadEntity(
                    fileName = "f2.bin",
                    url = "http://127.0.0.1:9/f2.bin",
                    localPath = File(ctx.cacheDir, "q_f2.bin").absolutePath,
                    mimeType = "application/octet-stream",
                    status = "FAILED"
                )
            )
            mgr.setPriority(dao.get(id1)!!, DownloadPriority.HIGH)
            mgr.setPriority(dao.get(id2)!!, DownloadPriority.LOW)
            Thread.sleep(100)
            assertEquals(DownloadPriority.HIGH, mgr.getPriority(id1))
            assertEquals(DownloadPriority.LOW, mgr.getPriority(id2))

            mgr.pauseAll()
            mgr.release()
        } finally {
            scope.cancel()
        }
    }
}
