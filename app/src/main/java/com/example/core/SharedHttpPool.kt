package com.example.core

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Single shared OkHttp connection pool, dispatcher, and bounded DNS cache
 * shared across DoH resolver, web tunnel, download manager, search suggestions,
 * updater, extensions, repository, and favicon cache.
 */
object SharedHttpPool {

    data class SharedDnsEntry(
        val addresses: List<InetAddress>,
        val ipString: String,
        val blocked: Boolean,
        val expiresAtMs: Long,
        val note: String
    )

    private val sharedConnectionPool = ConnectionPool(8, 5, TimeUnit.MINUTES)
    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 6
    }

    val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(sharedConnectionPool)
            .dispatcher(sharedDispatcher)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    fun client(
        connectTimeoutSecs: Long = 6L,
        readTimeoutSecs: Long = 10L,
        writeTimeoutSecs: Long = 10L,
        followRedirects: Boolean = true,
        followSslRedirects: Boolean = followRedirects,
        retryOnFailure: Boolean = true,
        pingIntervalSecs: Long = 0L,
        dns: Dns? = null
    ): OkHttpClient = baseClient.newBuilder().apply {
        connectTimeout(connectTimeoutSecs, TimeUnit.SECONDS)
        readTimeout(readTimeoutSecs, TimeUnit.SECONDS)
        writeTimeout(writeTimeoutSecs, TimeUnit.SECONDS)
        followRedirects(followRedirects)
        followSslRedirects(followSslRedirects)
        retryOnConnectionFailure(retryOnFailure)
        if (pingIntervalSecs > 0L) pingInterval(pingIntervalSecs, TimeUnit.SECONDS)
        if (dns != null) dns(dns)
    }.build()

    /**
     * Download-tuned client sharing the global ConnectionPool, HTTP/2 multiplexing, TLS defaults,
     * and DNS cache, with longer read timeout and HTTP/2 ping keepalive for large transfers.
     */
    fun downloadClient(
        connectTimeoutSecs: Long = 15L,
        readTimeoutSecs: Long = 45L,
        writeTimeoutSecs: Long = 30L,
        pingIntervalSecs: Long = 20L
    ): OkHttpClient = client(
        connectTimeoutSecs = connectTimeoutSecs,
        readTimeoutSecs = readTimeoutSecs,
        writeTimeoutSecs = writeTimeoutSecs,
        followRedirects = false,
        followSslRedirects = false,
        retryOnFailure = true,
        pingIntervalSecs = pingIntervalSecs
    )

    // Unified bounded DNS cache shared between DohResolver and DohWebTunnel.
    private const val MAX_DNS_ENTRIES = 256
    private val unifiedDnsCache = ConcurrentHashMap<String, SharedDnsEntry>()

    fun dnsCacheKey(providerKey: String, host: String): String {
        val extracted = if (host.contains("://")) UrlSanitizer.extractHost(host) else host
        val cleanHost = UrlSanitizer.normalizeHost(extracted)
        val cleanProv = providerKey.trim().lowercase()
        return if (cleanProv.isEmpty()) cleanHost else "$cleanProv|$cleanHost"
    }

    fun getCachedDns(cacheKey: String, nowMs: Long = System.currentTimeMillis()): SharedDnsEntry? {
        val local = unifiedDnsCache[cacheKey]
        if (local != null) {
            if (local.expiresAtMs > nowMs) {
                return local
            }
            unifiedDnsCache.remove(cacheKey, local)
        }
        val rustCached = NativeBridge.dnsCacheGet(cacheKey) ?: return null
        val addrs = if (!rustCached.blocked && rustCached.ip.isNotBlank()) {
            listOfNotNull(runCatching { InetAddress.getByName(rustCached.ip) }.getOrNull())
        } else {
            emptyList()
        }
        val hydrated = SharedDnsEntry(
            addresses = addrs,
            ipString = rustCached.ip,
            blocked = rustCached.blocked,
            expiresAtMs = nowMs + 120_000L,
            note = if (rustCached.blocked) "Blocked by DoH" else "Verified via DoH (${rustCached.ip})"
        )
        putCachedDns(cacheKey, hydrated, persistNative = false)
        return hydrated
    }

    fun putCachedDns(
        cacheKey: String,
        entry: SharedDnsEntry,
        persistNative: Boolean = true,
        ttlSecs: Long = 300L
    ) {
        if (unifiedDnsCache.size >= MAX_DNS_ENTRIES) {
            val now = System.currentTimeMillis()
            unifiedDnsCache.entries.removeIf { it.value.expiresAtMs <= now }
            if (unifiedDnsCache.size >= MAX_DNS_ENTRIES) {
                unifiedDnsCache.entries
                    .sortedBy { it.value.expiresAtMs }
                    .take(32)
                    .forEach { unifiedDnsCache.remove(it.key, it.value) }
            }
        }
        unifiedDnsCache[cacheKey] = entry
        if (persistNative) {
            NativeBridge.dnsCachePut(cacheKey, entry.ipString, entry.blocked, ttlSecs)
        }
    }

    fun clearDnsCache() {
        unifiedDnsCache.clear()
        NativeBridge.dnsCacheClear()
    }

    fun dnsCacheSize(): Int = unifiedDnsCache.size
}
