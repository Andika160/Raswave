package com.example.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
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
    private val adBlockEngine: AdBlockEngine
) {
    private val client = SharedHttpPool.client(
        connectTimeoutSecs = 4L,
        readTimeoutSecs = 4L,
        retryOnFailure = false
    )

    val totalQueries = AtomicLong(0L)
    val totalBlocked = AtomicLong(0L)
    val cacheHits = AtomicLong(0L)

    fun cacheSize(): Int = SharedHttpPool.dnsCacheSize()

    fun clearCache() {
        SharedHttpPool.clearDnsCache()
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
                NativeBridge.recordSecurityEvent("THREAT", "host=$clean")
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

            if (!isValidPublicHttpsDohEndpoint(endpoint)) {
                return@withContext DnsCheckResult(
                    host = clean,
                    blocked = false,
                    resolvedIp = "",
                    fromCache = false,
                    providerName = settings.dohProvider.label,
                    latencyMs = 0L,
                    statusNote = "Invalid or private DoH endpoint (must be public HTTPS)"
                )
            }

            val cacheKey = SharedHttpPool.dnsCacheKey(endpoint, clean)
            val now = System.currentTimeMillis()
            SharedHttpPool.getCachedDns(cacheKey, now)?.let { cached ->
                cacheHits.incrementAndGet()
                val note = if (cached.blocked) {
                    "Blocked by ${settings.dohProvider.label}"
                } else {
                    cached.note.ifBlank { "Verified via DoH (${cached.ipString})" }
                }
                return@withContext DnsCheckResult(
                    host = clean,
                    blocked = cached.blocked,
                    resolvedIp = cached.ipString,
                    fromCache = true,
                    providerName = settings.dohProvider.label,
                    latencyMs = 0L,
                    statusNote = note
                )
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
                        NativeBridge.recordNetworkSample(latency, false, response.code, "DOH_HTTP_${response.code}")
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
                        if (ip.isBlank() && !rustAnswer.blocked) {
                            status = runCatching { JSONObject(body).optInt("Status", 0) }.getOrDefault(0)
                        }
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
                    if (isSinkhole) {
                        totalBlocked.incrementAndGet()
                        NativeBridge.recordSecurityEvent("DNS", "sinkhole host=$clean")
                    }

                    val note = when {
                        isSinkhole -> "Blocked by ${settings.dohProvider.label}"
                        status == 3 -> "Domain not found (NXDOMAIN)"
                        ip.isNotBlank() -> "Verified via DoH ($ip)"
                        else -> "Resolved (no A record)"
                    }

                    val addrs = if (!isSinkhole && ip.isNotBlank()) {
                        listOfNotNull(runCatching { java.net.InetAddress.getByName(ip) }.getOrNull())
                    } else {
                        emptyList()
                    }
                    SharedHttpPool.putCachedDns(
                        cacheKey = cacheKey,
                        entry = SharedHttpPool.SharedDnsEntry(
                            addresses = addrs,
                            ipString = ip,
                            blocked = isSinkhole,
                            expiresAtMs = System.currentTimeMillis() + ttlSec * 1000L,
                            note = note
                        ),
                        persistNative = true,
                        ttlSecs = ttlSec
                    )
                    NativeBridge.recordNetworkSample(latency, true, response.code, "")

                    DnsCheckResult(
                        host = clean,
                        blocked = isSinkhole,
                        resolvedIp = ip,
                        fromCache = false,
                        providerName = settings.dohProvider.label,
                        latencyMs = latency,
                        statusNote = note
                    )
                }
            } catch (e: Exception) {
                val latency = System.currentTimeMillis() - start
                NativeBridge.recordNetworkSample(latency, false, -2, e.message ?: "DOH_ERROR")
                DnsCheckResult(
                    host = clean,
                    blocked = false,
                    resolvedIp = "",
                    fromCache = false,
                    providerName = settings.dohProvider.label,
                    latencyMs = latency,
                    statusNote = e.message?.take(48) ?: "DoH unavailable"
                )
            }
        }

    companion object {
        fun isValidPublicHttpsDohEndpoint(rawEndpoint: String): Boolean {
            val trimmed = rawEndpoint.trim()
            if (!trimmed.startsWith("https://", ignoreCase = true)) return false
            val host = UrlSanitizer.extractHost(trimmed)
                .removePrefix("[")
                .removeSuffix("]")
                .lowercase()
            if (host.isBlank()) return false
            if (host == "localhost" || host.endsWith(".local") || host == "0.0.0.0") return false
            if (host == "::1" || host == "::" || host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:")) {
                return false
            }
            val octets = host.split('.')
            if (octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }) {
                val a = octets[0].toInt()
                val b = octets[1].toInt()
                if (a == 10 || a == 127 || a == 0) return false
                if (a == 169 && b == 254) return false
                if (a == 192 && b == 168) return false
                if (a == 172 && b in 16..31) return false
            }
            return true
        }
    }
}
