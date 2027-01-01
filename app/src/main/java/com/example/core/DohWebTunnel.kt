package com.example.core

import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import okhttp3.Dns
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

sealed class TunnelFetchResult {
    data class Success(val response: WebResourceResponse) : TunnelFetchResult()
    data class Failure(
        val host: String,
        val url: String,
        val reason: String
    ) : TunnelFetchResult()
}

sealed class RecoveryAction {
    data class Retry(val url: String) : RecoveryAction()
    data class SwitchAndSearch(
        val engine: SearchEngine,
        val query: String,
        val setAsDefault: Boolean
    ) : RecoveryAction()
}

/**
 * DoH-backed HTTP/TLS tunnel for search suggestions and WebView fallback/bypass.
 *
 * Uses bootstrap IPs for major DoH providers (1.1.1.1, 8.8.8.8, 9.9.9.9, 94.140.14.14)
 * so ISP DNS poisoning cannot hijack DoH lookups, while preserving strict TLS certificate
 * verification (never bypasses SSL hostname or certificate checks).
 */
object DohWebTunnel {

    data class DohConfig(
        val enabled: Boolean = true,
        val provider: DohProvider = DohProvider.CLOUDFLARE_SECURITY,
        val customEndpoint: String = ""
    )

    data class DohAnswer(
        val ips: List<String>,
        val blocked: Boolean,
        val ttlSecs: Long
    )

    private val BOOTSTRAP_HOST_IPS: Map<String, List<String>> = mapOf(
        "cloudflare-dns.com" to listOf("1.1.1.1", "1.0.0.1"),
        "security.cloudflare-dns.com" to listOf("1.1.1.2", "1.0.0.2", "1.1.1.1"),
        "one.one.one.one" to listOf("1.1.1.1", "1.0.0.1"),
        "dns.google" to listOf("8.8.8.8", "8.8.4.4"),
        "dns.google.com" to listOf("8.8.8.8", "8.8.4.4"),
        "dns.quad9.net" to listOf("9.9.9.9", "149.112.112.112"),
        "dns.adguard-dns.com" to listOf("94.140.14.14", "94.140.15.15")
    )

    private val SINKHOLE_IPS = setOf("0.0.0.0", "::", "127.0.0.1", "::1")
    private val IPV4_LITERAL_REGEX = Regex("^(\\d{1,3}\\.){3}\\d{1,3}$")
    private val ANSWER_BLOCK_REGEX = Regex("""\{[^{}]*"type"\s*:\s*1[^{}]*\}|\{[^{}]*"data"\s*:\s*"[^"]+"[^{}]*"type"\s*:\s*1[^{}]*\}""")
    private val TYPE_ONE_REGEX = Regex(""""type"\s*:\s*1\b""")
    private val DATA_IP_REGEX = Regex(""""data"\s*:\s*"([0-9]{1,3}(?:\.[0-9]{1,3}){3})"""")
    private val TTL_REGEX = Regex(""""TTL"\s*:\s*(\d+)""")
    private val ANSWER_ARRAY_REGEX = Regex(""""Answer"\s*:\s*\[(.*?)]""", setOf(RegexOption.DOT_MATCHES_ALL))

    private val HOP_BY_HOP_OR_TRANSFORMED_HEADERS = setOf(
        "content-encoding",
        "transfer-encoding",
        "content-length",
        "connection",
        "keep-alive",
        "proxy-authenticate",
        "proxy-authorization",
        "te",
        "trailer",
        "upgrade",
        "set-cookie"
    )

    private val SAFE_FORWARD_REQUEST_HEADERS = setOf(
        "accept",
        "accept-language",
        "user-agent",
        "upgrade-insecure-requests",
        "referer",
        "origin",
        "sec-fetch-dest",
        "sec-fetch-mode",
        "sec-fetch-site",
        "sec-fetch-user",
        "cache-control",
        "pragma",
        "dnt",
        "sec-gpc",
        "save-data"
    )

    @Volatile
    private var activeConfig = DohConfig()

    val forceTunnelHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val cooldownHosts = ConcurrentHashMap<String, Long>()

    private const val MAX_DOH_JSON_BYTES = 64 * 1024
    private const val RECOVERY_TOKEN_TTL_MS = 5 * 60 * 1000L
    private const val MAX_ISSUED_RECOVERY_TOKENS = 64
    private val secureRandom = SecureRandom()
    private val issuedRecoveryTokens = ConcurrentHashMap<String, Long>()

    private fun generateRandomHexToken(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun issueRecoveryToken(nowMs: Long = System.currentTimeMillis()): String {
        if (issuedRecoveryTokens.size >= MAX_ISSUED_RECOVERY_TOKENS) {
            issuedRecoveryTokens.entries.removeIf { it.value <= nowMs }
            if (issuedRecoveryTokens.size >= MAX_ISSUED_RECOVERY_TOKENS) {
                val iter = issuedRecoveryTokens.entries.iterator()
                repeat(16) {
                    if (iter.hasNext()) {
                        iter.next()
                        iter.remove()
                    }
                }
            }
        }
        val token = generateRandomHexToken()
        issuedRecoveryTokens[token] = nowMs + RECOVERY_TOKEN_TTL_MS
        return token
    }

    private fun consumeIssuedRecoveryToken(token: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (token.isBlank()) return false
        var matchedKey: String? = null
        val targetBytes = token.toByteArray(Charsets.UTF_8)
        for ((k, exp) in issuedRecoveryTokens.entries) {
            if (exp <= nowMs) {
                issuedRecoveryTokens.remove(k, exp)
                continue
            }
            if (MessageDigest.isEqual(k.toByteArray(Charsets.UTF_8), targetBytes)) {
                matchedKey = k
            }
        }
        return if (matchedKey != null) issuedRecoveryTokens.remove(matchedKey) != null else false
    }

    val recoveryActionToken: String = generateRandomHexToken()

    private val bootstrapDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val clean = UrlSanitizer.normalizeHost(hostname)
            val pinned = bootstrapAddressesFor(clean)
            if (pinned.isNotEmpty()) return pinned
            return Dns.SYSTEM.lookup(hostname)
        }
    }

    private val bootstrapHttpClient: OkHttpClient by lazy {
        SharedHttpPool.client(
            connectTimeoutSecs = 4L,
            readTimeoutSecs = 4L,
            retryOnFailure = true,
            dns = bootstrapDns
        )
    }

    private val dohDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val trimmed = hostname.trim()
            if (trimmed.isEmpty()) throw UnknownHostException("Empty host")
            val candidates = if (isIpLiteral(trimmed)) {
                Dns.SYSTEM.lookup(trimmed)
            } else {
                val clean = UrlSanitizer.normalizeHost(trimmed)
                val pinned = bootstrapAddressesFor(clean)
                if (pinned.isNotEmpty()) {
                    pinned
                } else {
                    val cfg = activeConfig
                    if (!cfg.enabled) {
                        Dns.SYSTEM.lookup(trimmed)
                    } else {
                        val resolved = resolveHostAddressesViaDoh(clean, cfg)
                        if (resolved.isNotEmpty()) resolved else Dns.SYSTEM.lookup(trimmed)
                    }
                }
            }
            val publicOnly = candidates.filterNot { DohResolver.isBlockedPrivateAddress(it) }
            if (publicOnly.isEmpty()) {
                throw UnknownHostException("Blocked private or loopback destination")
            }
            return publicOnly
        }
    }

    private val suggestionClient: OkHttpClient by lazy {
        SharedHttpPool.client(
            connectTimeoutSecs = 5L,
            readTimeoutSecs = 5L,
            retryOnFailure = true,
            dns = dohDns
        )
    }

    private val systemSuggestionClient: OkHttpClient by lazy {
        SharedHttpPool.client(
            connectTimeoutSecs = 4L,
            readTimeoutSecs = 4L,
            retryOnFailure = true
        )
    }

    private val webTunnelClient: OkHttpClient by lazy {
        SharedHttpPool.client(
            connectTimeoutSecs = 6L,
            readTimeoutSecs = 12L,
            writeTimeoutSecs = 8L,
            followRedirects = false,
            followSslRedirects = false,
            retryOnFailure = true,
            dns = dohDns
        )
    }

    fun configure(settings: BrowserSettings) {
        configure(
            dohEnabled = settings.dohEnabled,
            dohProvider = settings.dohProvider,
            customDohEndpoint = settings.customDohEndpoint
        )
    }

    fun configure(
        dohEnabled: Boolean,
        dohProvider: DohProvider,
        customDohEndpoint: String
    ) {
        activeConfig = DohConfig(
            enabled = dohEnabled,
            provider = dohProvider,
            customEndpoint = customDohEndpoint.trim()
        )
    }

    fun clientForSuggestions(
        dohEnabled: Boolean,
        dohProvider: DohProvider,
        customDohEndpoint: String
    ): OkHttpClient {
        configure(dohEnabled, dohProvider, customDohEndpoint)
        return if (dohEnabled) suggestionClient else systemSuggestionClient
    }

    fun bootstrapAddressesFor(host: String): List<InetAddress> {
        val clean = host.trim().lowercase().trimEnd('.')
        val ips = BOOTSTRAP_HOST_IPS[clean] ?: return emptyList()
        return ips.mapNotNull { ip -> runCatching { InetAddress.getByName(ip) }.getOrNull() }
    }

    fun isIpLiteral(host: String): Boolean {
        val trimmed = host.trim().removePrefix("[").removeSuffix("]")
        return IPV4_LITERAL_REGEX.matches(trimmed) || trimmed.contains(':')
    }

    fun markForceTunnel(host: String) {
        val clean = UrlSanitizer.normalizeHost(host)
        if (clean.isNotBlank() && !isIpLiteral(clean)) {
            if (forceTunnelHosts.size >= 256) {
                val iter = forceTunnelHosts.iterator()
                repeat(32) {
                    if (iter.hasNext()) {
                        iter.next()
                        iter.remove()
                    }
                }
            }
            forceTunnelHosts.add(clean)
        }
    }

    fun markCooldown(host: String, durationMs: Long = 60_000L, nowMs: Long = System.currentTimeMillis()) {
        val clean = UrlSanitizer.normalizeHost(host)
        if (clean.isNotBlank()) {
            if (cooldownHosts.size >= 64) {
                cooldownHosts.entries.removeIf { it.value <= nowMs }
            }
            cooldownHosts[clean] = nowMs + durationMs
        }
    }

    fun clearCooldown(host: String) {
        val clean = UrlSanitizer.normalizeHost(host)
        if (clean.isNotBlank()) {
            cooldownHosts.remove(clean)
        }
    }

    fun isInCooldown(host: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = UrlSanitizer.normalizeHost(host)
        if (clean.isBlank()) return false
        val expires = cooldownHosts[clean] ?: return false
        if (expires <= nowMs) {
            cooldownHosts.remove(clean, expires)
            return false
        }
        return true
    }

    fun shouldTunnelHost(
        host: String,
        dohEnabled: Boolean,
        extraForcedHosts: Set<String> = forceTunnelHosts,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!dohEnabled) return false
        val clean = UrlSanitizer.normalizeHost(host)
        if (clean.isBlank() || isIpLiteral(clean)) return false
        if (isInCooldown(clean, nowMs)) return false
        if (clean == "duckduckgo.com" || clean.endsWith(".duckduckgo.com")) return true
        return extraForcedHosts.any { forced ->
            val f = UrlSanitizer.normalizeHost(forced)
            f.isNotBlank() && (clean == f || clean.endsWith(".$f"))
        }
    }

    fun resolveHostAddressesViaDoh(host: String, cfg: DohConfig = activeConfig): List<InetAddress> {
        val clean = UrlSanitizer.normalizeHost(host)
        if (clean.isBlank()) return emptyList()

        val now = System.currentTimeMillis()
        val primaryEndpoint = if (cfg.provider == DohProvider.CUSTOM) {
            cfg.customEndpoint.trim()
        } else {
            cfg.provider.endpoint
        }
        val cacheKey = SharedHttpPool.dnsCacheKey(primaryEndpoint, clean)
        SharedHttpPool.getCachedDns(cacheKey, now)?.let { entry ->
            if (!entry.blocked && entry.addresses.isNotEmpty()) {
                return entry.addresses
            }
        }

        val endpoints = buildEndpointFallbackChain(cfg)
        val encodedHost = runCatching { URLEncoder.encode(clean, "UTF-8") }.getOrNull() ?: return emptyList()

        for (endpoint in endpoints) {
            val queryUrl = if (endpoint.contains('?')) {
                "$endpoint&name=$encodedHost&type=A"
            } else {
                "$endpoint?name=$encodedHost&type=A"
            }
            val parsed = runCatching {
                val req = Request.Builder()
                    .url(queryUrl)
                    .header("Accept", "application/dns-json")
                    .build()
                bootstrapHttpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@runCatching null
                    val bodyStream = res.body?.byteStream() ?: return@runCatching null
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    var total = 0
                    bodyStream.use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            total += n
                            if (total > MAX_DOH_JSON_BYTES) return@runCatching null
                            out.write(buf, 0, n)
                        }
                    }
                    parseDohARecords(out.toString(Charsets.UTF_8.name()))
                }
            }.getOrNull()

            if (parsed != null && !parsed.blocked && parsed.ips.isNotEmpty()) {
                val addresses = parsed.ips.mapNotNull { ip ->
                    runCatching { InetAddress.getByName(ip) }.getOrNull()
                }.filterNot { DohResolver.isBlockedPrivateAddress(it) }
                if (addresses.isNotEmpty()) {
                    SharedHttpPool.putCachedDns(
                        cacheKey = cacheKey,
                        entry = SharedHttpPool.SharedDnsEntry(
                            addresses = addresses,
                            ipString = parsed.ips.first(),
                            blocked = false,
                            expiresAtMs = now + parsed.ttlSecs * 1000L,
                            note = "Verified via DoH (${parsed.ips.first()})"
                        ),
                        persistNative = true,
                        ttlSecs = parsed.ttlSecs
                    )
                    return addresses
                }
            }
        }
        return emptyList()
    }

    internal fun buildEndpointFallbackChain(cfg: DohConfig): List<String> {
        val list = ArrayList<String>(2)
        val primary = if (cfg.provider == DohProvider.CUSTOM) {
            cfg.customEndpoint.trim()
        } else {
            cfg.provider.endpoint
        }
        if (DohResolver.isValidPublicHttpsDohEndpoint(primary)) {
            list.add(primary)
        }
        // Respect explicit privacy/custom choices: do NOT silently leak DNS queries
        // to Google or Cloudflare when user picked CUSTOM, ADGUARD, or QUAD9.
        when (cfg.provider) {
            DohProvider.CLOUDFLARE_SECURITY -> {
                val fallback = DohProvider.CLOUDFLARE.endpoint
                if (fallback !in list) list.add(fallback)
            }
            DohProvider.CLOUDFLARE -> {
                val fallback = DohProvider.CLOUDFLARE_SECURITY.endpoint
                if (fallback !in list) list.add(fallback)
            }
            DohProvider.GOOGLE,
            DohProvider.QUAD9,
            DohProvider.ADGUARD,
            DohProvider.CUSTOM -> Unit
        }
        return list
    }

    fun parseDohARecords(rawJson: String): DohAnswer {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return DohAnswer(emptyList(), false, 300L)

        val ips = ArrayList<String>(4)
        var minTtl = 300L
        var blocked = false

        val answerSection = ANSWER_ARRAY_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
        if (!answerSection.isNullOrBlank()) {
            val objects = answerSection.split('}')
            for (chunk in objects) {
                if (!TYPE_ONE_REGEX.containsMatchIn(chunk)) continue
                val ip = DATA_IP_REGEX.find(chunk)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (ip.isBlank()) continue
                if (ip in SINKHOLE_IPS) {
                    blocked = true
                    continue
                }
                if (ip !in ips) ips.add(ip)
                val ttl = TTL_REGEX.find(chunk)?.groupValues?.getOrNull(1)?.toLongOrNull()
                if (ttl != null) {
                    minTtl = ttl.coerceIn(30L, 3600L)
                }
            }
        }

        if (ips.isEmpty() && !blocked) {
            NativeBridge.parseDohJson(trimmed)?.let { rustAns ->
                if (rustAns.blocked || rustAns.ip in SINKHOLE_IPS) {
                    blocked = true
                } else if (rustAns.ip.isNotBlank()) {
                    ips.add(rustAns.ip)
                    minTtl = rustAns.ttlSecs.coerceIn(30L, 3600L)
                }
            }
        }

        if (ips.isEmpty() && !blocked) {
            for (match in ANSWER_BLOCK_REGEX.findAll(trimmed)) {
                val ip = DATA_IP_REGEX.find(match.value)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (ip in SINKHOLE_IPS) {
                    blocked = true
                } else if (ip.isNotBlank() && ip !in ips) {
                    ips.add(ip)
                }
            }
        }

        return DohAnswer(ips = ips, blocked = blocked, ttlSecs = minTtl)
    }

    fun fetchForWebView(
        request: WebResourceRequest,
        settings: BrowserSettings,
        isPrivate: Boolean
    ): TunnelFetchResult {
        configure(settings)
        val initialUrl = request.url?.toString().orEmpty()
        val method = request.method.uppercase()
        if (method != "GET" && method != "HEAD") {
            return TunnelFetchResult.Failure(
                host = UrlSanitizer.extractHost(initialUrl),
                url = initialUrl,
                reason = "Unsupported tunnel method"
            )
        }
        val initialHost = UrlSanitizer.extractHost(initialUrl)

        var currentUrl = initialUrl
        val maxRedirects = 4

        val callStartMs = System.currentTimeMillis()
        try {
            for (hop in 0..maxRedirects) {
                val httpUrl = currentUrl.toHttpUrlOrNull()
                    ?: return TunnelFetchResult.Failure(initialHost, currentUrl, "Invalid URL")

                val reqBuilder = Request.Builder().url(httpUrl)
                if (method == "HEAD") {
                    reqBuilder.head()
                } else {
                    reqBuilder.get()
                }

                request.requestHeaders?.forEach { (k, v) ->
                    if (k.lowercase() in SAFE_FORWARD_REQUEST_HEADERS && v.isNotBlank()) {
                        reqBuilder.header(k, v)
                    }
                }
                if (!request.requestHeaders.orEmpty().keys.any { it.equals("Accept-Language", ignoreCase = true) }) {
                    reqBuilder.header("Accept-Language", settings.language.acceptLanguageHeader)
                }

                if (!isPrivate) {
                    val cookies = runCatching { CookieManager.getInstance().getCookie(currentUrl) }.getOrNull()
                    if (!cookies.isNullOrBlank()) {
                        reqBuilder.header("Cookie", cookies)
                    }
                }

                val response = webTunnelClient.newCall(reqBuilder.build()).execute()
                syncResponseCookies(currentUrl, response.headers, isPrivate)

                if (response.code in listOf(301, 302, 303, 307, 308)) {
                    val location = response.header("Location")
                    val resolvedNext = if (!location.isNullOrBlank()) {
                        response.request.url.resolve(location)?.toString()
                    } else {
                        null
                    }
                    response.close()

                    if (resolvedNext.isNullOrBlank() || !UrlSanitizer.isSafeWebUrl(resolvedNext)) {
                        return TunnelFetchResult.Failure(
                            host = UrlSanitizer.extractHost(currentUrl),
                            url = currentUrl,
                            reason = "Unsafe or missing redirect target"
                        )
                    }

                    val redirectCheck = NativeBridge.analyzeRedirect(currentUrl, resolvedNext, hop + 1)
                    if (redirectCheck?.verdict == "BLOCK_LOOP" || redirectCheck?.verdict == "BLOCK_UNSAFE") {
                        NativeBridge.recordSecurityEvent("DOWNGRADE", "redirect_${redirectCheck.verdict} host=${UrlSanitizer.extractHost(resolvedNext)}")
                        return TunnelFetchResult.Failure(
                            host = UrlSanitizer.extractHost(resolvedNext),
                            url = resolvedNext,
                            reason = redirectCheck.reason
                        )
                    }
                    if (redirectCheck?.verdict == "WARN_DOWNGRADE") {
                        NativeBridge.recordSecurityEvent("DOWNGRADE", "https_to_http host=${UrlSanitizer.extractHost(resolvedNext)}")
                    }

                    val nextHost = UrlSanitizer.extractHost(resolvedNext)
                    val stayInTunnel = UrlSanitizer.isSameSite(initialHost, nextHost) ||
                        shouldTunnelHost(nextHost, settings.dohEnabled)

                    if (stayInTunnel && hop < maxRedirects) {
                        currentUrl = resolvedNext
                        continue
                    }

                    if (request.isForMainFrame) {
                        return TunnelFetchResult.Success(buildClientRedirectResponse(resolvedNext))
                    }
                    if (hop < maxRedirects && resolvedNext.startsWith("https://", true)) {
                        currentUrl = resolvedNext
                        continue
                    }
                    return TunnelFetchResult.Failure(nextHost, resolvedNext, "Redirect hop limit")
                }

                NativeBridge.recordNetworkSample(
                    latencyMs = System.currentTimeMillis() - callStartMs,
                    success = response.isSuccessful,
                    statusCode = response.code
                )
                val webResp = toWebResourceResponse(
                    response = response,
                    isForMainFrame = request.isForMainFrame,
                    isPrivate = isPrivate
                )
                return TunnelFetchResult.Success(webResp)
            }
            return TunnelFetchResult.Failure(initialHost, currentUrl, "Too many redirects")
        } catch (e: IOException) {
            markCooldown(initialHost)
            NativeBridge.recordNetworkSample(
                latencyMs = System.currentTimeMillis() - callStartMs,
                success = false,
                statusCode = -6,
                errorDesc = e.javaClass.simpleName
            )
            return TunnelFetchResult.Failure(
                host = initialHost,
                url = currentUrl,
                reason = "Network connection failed"
            )
        } catch (t: Throwable) {
            markCooldown(initialHost)
            NativeBridge.recordNetworkSample(
                latencyMs = System.currentTimeMillis() - callStartMs,
                success = false,
                statusCode = -1,
                errorDesc = t.javaClass.simpleName
            )
            return TunnelFetchResult.Failure(
                host = initialHost,
                url = currentUrl,
                reason = "Secure tunnel unavailable"
            )
        }
    }

    private val lastCookieFlushMs = AtomicLong(0L)

    private fun syncResponseCookies(url: String, headers: Headers, isPrivate: Boolean) {
        if (isPrivate) return
        val setCookies = headers.values("Set-Cookie")
        if (setCookies.isEmpty()) return
        runCatching {
            val cm = CookieManager.getInstance()
            setCookies.forEach { cookie ->
                cm.setCookie(url, cookie)
            }
            val now = System.currentTimeMillis()
            val prev = lastCookieFlushMs.get()
            if (now - prev >= 5_000L && lastCookieFlushMs.compareAndSet(prev, now)) {
                cm.flush()
            }
        }
    }

    private fun toWebResourceResponse(
        response: Response,
        isForMainFrame: Boolean,
        isPrivate: Boolean
    ): WebResourceResponse {
        val (mimeType, charset) = parseContentType(
            contentType = response.header("Content-Type"),
            fallbackMime = if (isForMainFrame) "text/html" else "application/octet-stream"
        )
        val statusCode = response.code.coerceIn(100, 599)
        val reasonPhrase = response.message.trim().ifBlank { defaultReasonPhrase(statusCode) }
        val sanitizedHeaders = sanitizeResponseHeaders(response.headers.toMultimap(), isPrivate)
        val rawStream = response.body?.byteStream()
        val wrappedStream: InputStream = object : FilterInputStream(rawStream ?: "".byteInputStream()) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    runCatching { response.close() }
                }
            }
        }
        return WebResourceResponse(
            mimeType,
            charset,
            statusCode,
            reasonPhrase,
            sanitizedHeaders,
            wrappedStream
        )
    }

    fun parseContentType(
        contentType: String?,
        fallbackMime: String = "text/html"
    ): Pair<String, String> {
        if (contentType.isNullOrBlank()) return fallbackMime to "UTF-8"
        val parts = contentType.split(';')
        val mime = parts.firstOrNull()?.trim()?.lowercase()?.ifBlank { fallbackMime } ?: fallbackMime
        var charset = "UTF-8"
        for (i in 1 until parts.size) {
            val param = parts[i].trim()
            if (param.startsWith("charset=", ignoreCase = true)) {
                val parsed = param.substringAfter('=').trim().trim('"').trim('\'')
                if (parsed.isNotBlank()) charset = parsed
                break
            }
        }
        return mime to charset
    }

    fun defaultReasonPhrase(code: Int): String = when (code) {
        200 -> "OK"
        201 -> "Created"
        202 -> "Accepted"
        204 -> "No Content"
        206 -> "Partial Content"
        301 -> "Moved Permanently"
        302 -> "Found"
        303 -> "See Other"
        304 -> "Not Modified"
        307 -> "Temporary Redirect"
        308 -> "Permanent Redirect"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        504 -> "Gateway Timeout"
        else -> "OK"
    }

    fun sanitizeResponseHeaders(
        multimap: Map<String, List<String>>,
        isPrivate: Boolean
    ): Map<String, String> {
        val result = LinkedHashMap<String, String>(multimap.size)
        for ((name, values) in multimap) {
            val lower = name.lowercase()
            if (lower in HOP_BY_HOP_OR_TRANSFORMED_HEADERS) continue
            if (isPrivate && lower == "set-cookie2") continue
            val joined = values.filter { it.isNotBlank() }.joinToString(", ")
            if (joined.isNotBlank()) {
                result[name] = joined
            }
        }
        return result
    }

    private fun buildClientRedirectResponse(targetUrl: String): WebResourceResponse {
        val safeTarget = if (UrlSanitizer.isSafeWebUrl(targetUrl)) targetUrl else "about:blank"
        val htmlUrl = escapeHtml(safeTarget)
        val html = """
            <!doctype html>
            <html><head>
            <meta charset="utf-8">
            <meta http-equiv="refresh" content="0;url=$htmlUrl">
            <title>Redirecting...</title>
            </head><body>
            <p><a href="$htmlUrl">Continue</a></p>
            </body></html>
        """.trimIndent()
        return WebResourceResponse(
            "text/html",
            "UTF-8",
            200,
            "OK",
            mapOf(
                "Cache-Control" to "no-store",
                "X-Content-Type-Options" to "nosniff",
                "Content-Security-Policy" to "default-src 'none'; base-uri 'none'; form-action 'none'"
            ),
            html.byteInputStream(Charsets.UTF_8)
        )
    }

    fun extractSearchQuery(url: String): String? {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return null
        val queryPart = url.substring(qIdx + 1).substringBefore('#')
        if (queryPart.isBlank()) return null
        val pairs = queryPart.split('&')
        val candidateKeys = listOf("q", "query", "p", "text")
        for (targetKey in candidateKeys) {
            for (pair in pairs) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = pair.substring(0, eq).lowercase()
                if (key == targetKey) {
                    val rawVal = pair.substring(eq + 1)
                    val decoded = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrNull()?.trim()
                    if (!decoded.isNullOrBlank()) return decoded
                }
            }
        }
        return null
    }

    fun isNetworkOrBlockError(errorCode: Int, description: String): Boolean {
        val desc = description.uppercase()
        if (desc.contains("ERR_ABORTED") || desc.contains("ERR_CACHE_MISS")) return false
        if (desc.contains("ERR_SSL") ||
            desc.contains("ERR_NAME_NOT_RESOLVED") ||
            desc.contains("ERR_CONNECTION_RESET") ||
            desc.contains("ERR_CONNECTION_CLOSED") ||
            desc.contains("ERR_CONNECTION_REFUSED") ||
            desc.contains("ERR_CONNECTION_TIMED_OUT") ||
            desc.contains("ERR_TIMED_OUT") ||
            desc.contains("ERR_ADDRESS_UNREACHABLE") ||
            desc.contains("ERR_QUIC_PROTOCOL_ERROR") ||
            desc.contains("ERR_TUNNEL_CONNECTION_FAILED")
        ) {
            return true
        }
        return errorCode in setOf(
            -2,   // ERROR_HOST_LOOKUP
            -6,   // ERROR_CONNECT
            -7,   // ERROR_IO
            -8,   // ERROR_TIMEOUT
            -11,  // ERROR_FAILED_SSL_HANDSHAKE
            -12,  // ERROR_BAD_URL
            -15   // ERROR_TOO_MANY_REQUESTS
        )
    }

    fun parseRecoveryAction(
        rawUrl: String,
        expectedToken: String? = null
    ): RecoveryAction? {
        if (!rawUrl.startsWith("raswave-action://", ignoreCase = true)) return null
        val afterScheme = rawUrl.substring("raswave-action://".length)
        val actionHost = afterScheme.substringBefore('?').substringBefore('/').lowercase()
        val queryString = afterScheme.substringAfter('?', "").substringBefore('#')
        val params = parseQueryParams(queryString)
        val token = params["token"].orEmpty()
        if (token.isBlank()) return null
        val tokenValid = if (expectedToken != null) {
            MessageDigest.isEqual(token.toByteArray(Charsets.UTF_8), expectedToken.toByteArray(Charsets.UTF_8))
        } else {
            consumeIssuedRecoveryToken(token)
        }
        if (!tokenValid) return null

        return when (actionHost) {
            "retry" -> {
                val targetUrl = params["url"].orEmpty()
                if (UrlSanitizer.isSafeWebUrl(targetUrl)) RecoveryAction.Retry(targetUrl) else null
            }
            "search" -> {
                val engineName = params["engine"].orEmpty().uppercase()
                val engine = SearchEngine.entries.firstOrNull { it.name == engineName } ?: return null
                val query = params["q"].orEmpty().trim()
                if (query.isBlank()) return null
                val setDefault = params["default"] == "1" || params["default"].equals("true", true)
                RecoveryAction.SwitchAndSearch(engine = engine, query = query, setAsDefault = setDefault)
            }
            else -> null
        }
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = pair.substring(0, eq).lowercase()
            val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault("")
            map[k] = v
        }
        return map
    }

    fun buildRecoveryHtml(
        failedUrl: String,
        host: String,
        errorDetail: String,
        isIndonesian: Boolean,
        isDarkTheme: Boolean,
        actionToken: String = recoveryActionToken
    ): String {
        val cleanHost = host.ifBlank { UrlSanitizer.extractHost(failedUrl) }.ifBlank { "situs" }
        val isDdg = cleanHost == "duckduckgo.com" || cleanHost.endsWith(".duckduckgo.com")
        val extractedQuery = extractSearchQuery(failedUrl)
        val safeHost = escapeHtml(cleanHost)
        val safeError = escapeHtml(errorDetail.ifBlank { "ERR_SSL_VERSION_OR_CIPHER_MISMATCH" })
        val encodedRetryUrl = URLEncoder.encode(failedUrl, "UTF-8")
        val retryHref = "raswave-action://retry?token=$actionToken&url=$encodedRetryUrl"

        val bg = if (isDarkTheme) "#0F1218" else "#F6F8FC"
        val cardBg = if (isDarkTheme) "#181D26" else "#FFFFFF"
        val border = if (isDarkTheme) "#273041" else "#E2E8F0"
        val textPrimary = if (isDarkTheme) "#F1F5F9" else "#0F172A"
        val textSecondary = if (isDarkTheme) "#94A3B8" else "#475569"
        val accent = "#3B82F6"
        val accentSoft = if (isDarkTheme) "#1E293B" else "#EFF6FF"
        val accentText = if (isDarkTheme) "#93C5FD" else "#1D4ED8"

        val titleText = when {
            isDdg && isIndonesian -> "DuckDuckGo diblokir oleh jaringan Anda"
            isDdg -> "DuckDuckGo is blocked on this network"
            isIndonesian -> "Koneksi ke $safeHost terganggu"
            else -> "Unable to reach $safeHost"
        }

        val bodyText = when {
            isDdg && isIndonesian ->
                "Operator seluler / ISP Anda memblokir koneksi TLS/SNI ke DuckDuckGo meskipun DNS Terenkripsi (DoH) aktif. Untuk mencari dengan lancar tanpa VPN, lanjutkan pencarian langsung lewat Bing, Google, atau Brave."
            isDdg ->
                "Your mobile carrier or ISP is blocking TLS/SNI traffic to DuckDuckGo even with Encrypted DNS (DoH) active. Switch to Bing, Google, or Brave to search immediately without a VPN."
            isIndonesian ->
                "Server atau jaringan memutus jabat tangan TLS ($safeError). Coba muat ulang melalui jalur DoH atau gunakan mesin pencari lain."
            else ->
                "The network or server closed the TLS handshake ($safeError). You can retry via DoH or continue with another search engine."
        }

        val searchActionsHtml = if (!extractedQuery.isNullOrBlank()) {
            val safeQ = escapeHtml(extractedQuery)
            val encQ = URLEncoder.encode(extractedQuery, "UTF-8")
            val bingDefaultHref = "raswave-action://search?token=$actionToken&engine=BING&q=$encQ&default=1"
            val bingOnceHref = "raswave-action://search?token=$actionToken&engine=BING&q=$encQ&default=0"
            val googleHref = "raswave-action://search?token=$actionToken&engine=GOOGLE&q=$encQ&default=0"
            val braveHref = "raswave-action://search?token=$actionToken&engine=BRAVE&q=$encQ&default=0"

            val primaryBtnLabel = if (isIndonesian) {
                "Cari &quot;$safeQ&quot; di Bing &amp; Jadikan Default"
            } else {
                "Search &quot;$safeQ&quot; on Bing &amp; Set Default"
            }
            val bingOnceLabel = if (isIndonesian) "Cari sekali di Bing" else "Search once on Bing"
            val googleLabel = if (isIndonesian) "Cari di Google" else "Search on Google"
            val braveLabel = if (isIndonesian) "Cari di Brave" else "Search on Brave"

            """
            <a class="btn primary" href="$bingDefaultHref">$primaryBtnLabel</a>
            <div class="row">
                <a class="btn secondary" href="$bingOnceHref">$bingOnceLabel</a>
                <a class="btn secondary" href="$googleHref">$googleLabel</a>
                <a class="btn secondary" href="$braveHref">$braveLabel</a>
            </div>
            """.trimIndent()
        } else {
            ""
        }

        val retryLabel = if (isIndonesian) "Coba Lagi via DoH" else "Retry via DoH"
        val badgeLabel = if (isIndonesian) "Perisai Jaringan Raswave" else "Raswave Network Shield"

        return """
            <!doctype html>
            <html lang="${if (isIndonesian) "id" else "en"}">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
              <title>$titleText</title>
              <style>
                * { box-sizing: border-box; }
                body {
                  margin: 0;
                  min-height: 100vh;
                  display: flex;
                  align-items: center;
                  justify-content: center;
                  padding: 20px;
                  background: $bg;
                  color: $textPrimary;
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                }
                .card {
                  width: 100%;
                  max-width: 440px;
                  background: $cardBg;
                  border: 1px solid $border;
                  border-radius: 20px;
                  padding: 24px;
                  box-shadow: 0 10px 30px rgba(0, 0, 0, 0.12);
                }
                .badge {
                  display: inline-block;
                  padding: 6px 12px;
                  border-radius: 999px;
                  background: $accentSoft;
                  color: $accentText;
                  font-size: 12px;
                  font-weight: 600;
                  margin-bottom: 14px;
                }
                h1 {
                  margin: 0 0 10px 0;
                  font-size: 20px;
                  line-height: 1.3;
                }
                p {
                  margin: 0 0 16px 0;
                  font-size: 14px;
                  line-height: 1.55;
                  color: $textSecondary;
                }
                .code {
                  font-family: monospace;
                  font-size: 12px;
                  padding: 10px 12px;
                  border-radius: 10px;
                  background: $bg;
                  border: 1px solid $border;
                  color: $textSecondary;
                  word-break: break-all;
                  margin-bottom: 18px;
                }
                .btn {
                  display: block;
                  width: 100%;
                  text-align: center;
                  text-decoration: none;
                  padding: 13px 16px;
                  border-radius: 12px;
                  font-size: 14px;
                  font-weight: 600;
                  margin-bottom: 10px;
                }
                .btn.primary {
                  background: $accent;
                  color: #FFFFFF;
                }
                .btn.secondary {
                  background: $accentSoft;
                  color: $accentText;
                  border: 1px solid $border;
                }
                .row {
                  display: grid;
                  grid-template-columns: 1fr;
                  gap: 8px;
                  margin-bottom: 8px;
                }
                .row .btn {
                  margin-bottom: 0;
                }
                .btn.ghost {
                  background: transparent;
                  color: $textSecondary;
                  border: 1px solid $border;
                  margin-top: 4px;
                }
              </style>
            </head>
            <body>
              <main class="card">
                <span class="badge">$badgeLabel</span>
                <h1>$titleText</h1>
                <p>$bodyText</p>
                <div class="code">$safeHost · $safeError</div>
                $searchActionsHtml
                <a class="btn ghost" href="$retryHref">$retryLabel</a>
              </main>
            </body>
            </html>
        """.trimIndent()
    }

    fun buildRecoveryWebResponse(
        failedUrl: String,
        host: String,
        errorDetail: String,
        isIndonesian: Boolean,
        isDarkTheme: Boolean
    ): WebResourceResponse {
        val pageToken = issueRecoveryToken()
        val html = buildRecoveryHtml(
            failedUrl = failedUrl,
            host = host,
            errorDetail = errorDetail,
            isIndonesian = isIndonesian,
            isDarkTheme = isDarkTheme,
            actionToken = pageToken
        )
        return WebResourceResponse(
            "text/html",
            "UTF-8",
            200,
            "OK",
            mapOf(
                "Cache-Control" to "no-store",
                "X-Content-Type-Options" to "nosniff",
                "Content-Security-Policy" to "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'"
            ),
            html.byteInputStream(Charsets.UTF_8)
        )
    }

    private fun escapeHtml(input: String): String = buildString(input.length + 12) {
        for (c in input) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    private fun escapeJsString(input: String): String = buildString(input.length + 12) {
        for (c in input) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\'' -> append("\\'")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '<' -> append("\\u003C")
                '>' -> append("\\u003E")
                '&' -> append("\\u0026")
                else -> append(c)
            }
        }
    }
}
