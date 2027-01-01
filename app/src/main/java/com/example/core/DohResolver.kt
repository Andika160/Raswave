package com.example.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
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
        private val DECIMAL_OR_HEX_IPV4_REGEX = Regex("^(0x[0-9a-f]+|\\d+)$", RegexOption.IGNORE_CASE)

        fun isBlockedPrivateAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
            ) {
                return true
            }
            val bytes = addr.address
            if (bytes.size == 4) {
                return isBlockedPrivateIpv4(bytes[0], bytes[1])
            }
            if (bytes.size == 16) {
                val first = bytes[0].toInt() and 0xFF
                // fc00::/7 Unique Local Address
                if ((first and 0xFE) == 0xFC) return true
                // ::ffff:0:0/96 IPv4-mapped IPv6
                val isV4Mapped = (0..9).all { bytes[it] == 0.toByte() } &&
                    bytes[10] == 0xFF.toByte() &&
                    bytes[11] == 0xFF.toByte()
                if (isV4Mapped) return isBlockedPrivateIpv4(bytes[12], bytes[13])
            }
            return false
        }

        private fun isBlockedPrivateIpv4(aByte: Byte, bByte: Byte): Boolean {
            val a = aByte.toInt() and 0xFF
            val b = bByte.toInt() and 0xFF
            return a == 0 ||
                a == 10 ||
                a == 127 ||
                (a == 100 && b in 64..127) || // CGNAT 100.64.0.0/10
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                a >= 224
        }

        fun isValidPublicHttpsDohEndpoint(rawEndpoint: String): Boolean {
            val trimmed = rawEndpoint.trim()
            if (!trimmed.startsWith("https://", ignoreCase = true)) return false
            val host = UrlSanitizer.extractHost(trimmed)
                .removePrefix("[")
                .removeSuffix("]")
                .lowercase()
            if (host.isBlank()) return false
            if (host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost") || host == "0.0.0.0") {
                return false
            }
            if (DECIMAL_OR_HEX_IPV4_REGEX.matches(host)) return false
            if (host.contains(':')) {
                val parsedV6 = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
                if (isBlockedPrivateAddress(parsedV6)) return false
                return true
            }
            val octets = host.split('.')
            if (octets.size == 4) {
                val parsedOctets = octets.map { seg ->
                    when {
                        seg.startsWith("0x", true) -> seg.drop(2).toIntOrNull(16)
                        seg.length > 1 && seg.startsWith("0") -> seg.toIntOrNull(8)
                        else -> seg.toIntOrNull(10)
                    }
                }
                if (parsedOctets.all { it != null && it in 0..255 }) {
                    val a = parsedOctets[0]!!
                    val b = parsedOctets[1]!!
                    if (isBlockedPrivateIpv4(a.toByte(), b.toByte())) return false
                    return true
                }
            }
            return true
        }
    }
}
