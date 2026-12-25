package com.example.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class DnsCheckResult(
    val host: String,
    val blocked: Boolean,
    val resolvedIp: String,
    val fromCache: Boolean,
    val providerName: String,
    val latencyMs: Long,
    val statusNote: String
)

/**
 * Real DNS-over-HTTPS (JSON API) resolver with bounded TTL LRU cache.
 * Supports Cloudflare, Quad9, AdGuard DNS, Google DoH, or custom endpoint.
 * Note: Does NOT modify Android system Private DNS settings.
 */
class DohResolver(
    private val adBlockEngine: AdBlockEngine,
    private val maxCacheEntries: Int = 256
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private data class CacheEntry(
        val ip: String,
        val blocked: Boolean,
        val expiresAtMs: Long,
        val note: String
    )

    private val cache = object : LinkedHashMap<String, CacheEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > maxCacheEntries
    }

    val totalQueries = AtomicLong(0L)
    val totalBlocked = AtomicLong(0L)
    val cacheHits = AtomicLong(0L)

    fun cacheSize(): Int = synchronized(cache) { cache.size }

    fun clearCache() {
        synchronized(cache) { cache.clear() }
        NativeBridge.dnsCacheClear()
    }

    suspend fun resolveHost(host: String, settings: BrowserSettings): DnsCheckResult =
        withContext(Dispatchers.IO) {
            val clean = UrlSanitizer.normalizeHost(host)
            if (clean.isBlank()) {
                return@withContext DnsCheckResult("", false, "", false, settings.dohProvider.label, 0L, "Empty host")
            }

            totalQueries.incrementAndGet()

            // Local malware/tracker block prior to outbound DNS query
            if (adBlockEngine.isKnownThreatDomain(clean)) {
                totalBlocked.incrementAndGet()
                return@withContext DnsCheckResult(
                    host = clean,
                    blocked = true,
                    resolvedIp = "0.0.0.0",
                    fromCache = true,
                    providerName = "Local Threat Filter",
                    latencyMs = 0L,
                    statusNote = "Blocked known malware/miner domain"
                )
            }

            if (!settings.dohEnabled) {
                return@withContext DnsCheckResult(
                    host = clean,
                    blocked = false,
                    resolvedIp = "",
                    fromCache = false,
                    providerName = "System DNS",
                    latencyMs = 0L,
                    statusNote = "DoH disabled"
                )
            }

            val endpoint = if (settings.dohProvider == DohProvider.CUSTOM) {
                settings.customDohEndpoint.trim()
            } else {
                settings.dohProvider.endpoint
            }

            if (endpoint.isBlank() || !endpoint.startsWith("https://")) {
                return@withContext DnsCheckResult(
                    host = clean,
                    blocked = false,
                    resolvedIp = "",
                    fromCache = false,
                    providerName = settings.dohProvider.label,
                    latencyMs = 0L,
                    statusNote = "Invalid HTTPS DoH endpoint"
                )
            }

            val cacheKey = "$endpoint|$clean"
            val now = System.currentTimeMillis()
            NativeBridge.dnsCacheGet(cacheKey)?.let { rustCached ->
                cacheHits.incrementAndGet()
                val note = if (rustCached.blocked) {
                    "Blocked by ${settings.dohProvider.label}"
                } else {
                    "Verified via DoH (${rustCached.ip})"
                }
                return@withContext DnsCheckResult(
                    host = clean,
                    blocked = rustCached.blocked,
                    resolvedIp = rustCached.ip,
                    fromCache = true,
                    providerName = settings.dohProvider.label,
                    latencyMs = 0L,
                    statusNote = note
                )
            }
            synchronized(cache) {
                val cached = cache[cacheKey]
                if (cached != null && cached.expiresAtMs > now) {
                    cacheHits.incrementAndGet()
                    return@withContext DnsCheckResult(
                        host = clean,
                        blocked = cached.blocked,
                        resolvedIp = cached.ip,
                        fromCache = true,
                        providerName = settings.dohProvider.label,
                        latencyMs = 0L,
                        statusNote = cached.note
                    )
                }
            }

            val encodedHost = java.net.URLEncoder.encode(clean, "UTF-8")
            val start = System.currentTimeMillis()
            val queryUrl = if (endpoint.contains('?')) {
                "$endpoint&name=$encodedHost&type=A"
            } else {
                "$endpoint?name=$encodedHost&type=A"
            }

            return@withContext try {
                val request = Request.Builder()
                    .url(queryUrl)
                    .header("Accept", "application/dns-json")
                    .build()

                client.newCall(request).execute().use { response ->
                    val latency = System.currentTimeMillis() - start
                    if (!response.isSuccessful) {
                        return@withContext DnsCheckResult(
                            clean, false, "", false, settings.dohProvider.label, latency, "HTTP ${response.code}"
                        )
                    }
                    val body = response.body?.string().orEmpty()
                    val rustAnswer = NativeBridge.parseDohJson(body)
                    var ip: String
                    var ttlSec: Long
                    var status = 0
                    if (rustAnswer != null) {
                        ip = rustAnswer.ip
                        ttlSec = rustAnswer.ttlSecs
                    } else {
                        val json = JSONObject(body)
                        status = json.optInt("Status", 0)
                        val answers = json.optJSONArray("Answer")
                        ip = ""
                        ttlSec = 300L
                        if (answers != null) {
                            for (i in 0 until answers.length()) {
                                val obj = answers.optJSONObject(i) ?: continue
                                if (obj.optInt("type") == 1) {
                                    ip = obj.optString("data")
                                    ttlSec = obj.optLong("TTL", 300L).coerceIn(30L, 3600L)
                                    break
                                }
                            }
                        }
                    }

                    val isSinkhole = rustAnswer?.blocked
                        ?: (ip == "0.0.0.0" || ip == "::" || ip == "127.0.0.1")
                    if (isSinkhole) totalBlocked.incrementAndGet()

                    val note = when {
                        isSinkhole -> "Blocked by ${settings.dohProvider.label}"
                        status == 3 -> "Domain not found (NXDOMAIN)"
                        ip.isNotBlank() -> "Verified via DoH ($ip)"
                        else -> "Resolved (no A record)"
                    }

                    NativeBridge.dnsCachePut(cacheKey, ip, isSinkhole, ttlSec)
                    synchronized(cache) {
                        cache[cacheKey] = CacheEntry(
                            ip = ip,
                            blocked = isSinkhole,
                            expiresAtMs = System.currentTimeMillis() + ttlSec * 1000L,
                            note = note
                        )
                    }

                    val blockedByDns = isSinkhole

                    DnsCheckResult(
                        host = clean,
                        blocked = blockedByDns,
                        resolvedIp = ip,
                        fromCache = false,
                        providerName = settings.dohProvider.label,
                        latencyMs = latency,
                        statusNote = note
                    )
                }
            } catch (e: Exception) {
                DnsCheckResult(
                    host = clean,
                    blocked = false,
                    resolvedIp = "",
                    fromCache = false,
                    providerName = settings.dohProvider.label,
                    latencyMs = System.currentTimeMillis() - start,
                    statusNote = e.message?.take(48) ?: "DoH unavailable"
                )
            }
        }
}
