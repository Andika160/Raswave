package com.example.core

import java.net.URLEncoder

object UrlSanitizer {

    private val TRACKING_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id",
        "fbclid", "gclid", "gbraid", "wbraid", "dclid", "msclkid", "yclid",
        "mc_cid", "mc_eid", "igshid", "si", "_hsenc", "_hsmi", "mkt_tok",
        "spm", "ref_src", "ref_url", "oly_anon_id", "oly_enc_id"
    )

    private val OPAQUE_NON_HOST_SCHEMES = listOf(
        "about:", "data:", "blob:", "javascript:", "vbscript:", "file:", "content:", "mailto:", "tel:"
    )

    fun extractHost(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        val lower = trimmed.lowercase()
        if (OPAQUE_NON_HOST_SCHEMES.any { lower.startsWith(it) }) return ""
        NativeBridge.extractHost(trimmed)?.let { return it }
        return try {
            val normalized = if (trimmed.contains("://")) trimmed else "https://$trimmed"
            val uriHost = java.net.URI(normalized).host
            if (!uriHost.isNullOrBlank()) {
                normalizeHost(uriHost)
            } else {
                // Fallback for URLs containing unescaped query characters
                val afterScheme = normalized.substringAfter("://")
                val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
                val hostPort = authority.substringAfterLast('@').substringBefore(':')
                normalizeHost(hostPort)
            }
        } catch (_: Throwable) {
            val afterScheme = trimmed.substringAfter("://")
            val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            normalizeHost(authority.substringAfterLast('@').substringBefore(':'))
        }
    }

    fun normalizeHost(host: String): String =
        host.trim().lowercase().removePrefix("www.").trimEnd('.')

    private val MULTIPART_SUFFIXES = setOf(
        "co.id", "or.id", "ac.id", "go.id", "net.id", "web.id", "sch.id", "my.id", "mil.id",
        "co.uk", "org.uk", "gov.uk", "ac.uk", "me.uk",
        "com.au", "net.au", "org.au", "edu.au", "gov.au",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "com.br", "org.br", "net.br", "gov.br",
        "co.nz", "co.kr", "com.sg", "org.sg", "edu.sg", "gov.sg", "ac.sg",
        "com.my", "co.in", "com.mx", "com.tw", "com.hk",
        "com.ph", "com.vn", "co.th", "com.tr", "com.ar",
        "co.za", "org.za", "co.il", "com.cn", "net.cn", "org.cn", "gov.cn"
    )

    private val IPV4_REGEX = Regex("^(\\d{1,3}\\.){3}\\d{1,3}(:\\d{1,5})?(/.*)?$")
    private val DOMAIN_OR_HOST_PORT_REGEX = Regex("^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)*(:\\d{1,5})?(/.*)?$")

    fun registrableDomain(host: String): String {
        val clean = normalizeHost(host)
        val parts = clean.split('.').filter { it.isNotBlank() }
        if (parts.size <= 2) return clean
        val lastTwo = "${parts[parts.size - 2]}.${parts.last()}"
        return if (lastTwo in MULTIPART_SUFFIXES && parts.size >= 3) {
            "${parts[parts.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    fun isSameSite(hostA: String, hostB: String): Boolean {
        if (hostA.isBlank() || hostB.isBlank()) return true
        NativeBridge.isSameSite(hostA, hostB)?.let { return it }
        return registrableDomain(hostA) == registrableDomain(hostB)
    }

    fun stripTrackingParams(rawUrl: String): Pair<String, Int> {
        if (rawUrl.isBlank() || !rawUrl.contains('?')) return rawUrl to 0
        if (NativeBridge.isRustNativeLoaded) {
            val cleaned = NativeBridge.stripTrackingParams(rawUrl)
            if (cleaned != null) {
                val rawQuery = rawUrl.substringAfter('?').substringBefore('#')
                val cleanedQuery = if (cleaned.contains('?')) cleaned.substringAfter('?').substringBefore('#') else ""
                val rawPairs = rawQuery.split('&').count { it.isNotEmpty() }
                val cleanedPairs = if (cleanedQuery.isEmpty()) 0 else cleanedQuery.split('&').count { it.isNotEmpty() }
                return cleaned to (rawPairs - cleanedPairs).coerceAtLeast(0)
            }
        }
        val hashIndex = rawUrl.indexOf('#')
        val fragment = if (hashIndex >= 0) rawUrl.substring(hashIndex) else ""
        val withoutFragment = if (hashIndex >= 0) rawUrl.substring(0, hashIndex) else rawUrl
        val qIndex = withoutFragment.indexOf('?')
        if (qIndex < 0) return rawUrl to 0

        val base = withoutFragment.substring(0, qIndex)
        val query = withoutFragment.substring(qIndex + 1)
        if (query.isBlank()) return rawUrl to 0

        val pairs = query.split('&')
        val kept = mutableListOf<String>()
        var removed = 0

        for (pair in pairs) {
            if (pair.isBlank()) continue
            val eq = pair.indexOf('=')
            val key = (if (eq >= 0) pair.substring(0, eq) else pair).lowercase()
            if (key in TRACKING_PARAMS) {
                removed++
            } else {
                kept.add(pair)
            }
        }
        if (removed == 0) return rawUrl to 0
        val newUrl = if (kept.isEmpty()) base + fragment else "$base?${kept.joinToString("&")}$fragment"
        return newUrl to removed
    }

    val BLOCKED_APP_SCHEMES = setOf(
        "javascript", "vbscript", "file", "content", "data", "blob", "about"
    )
    private val VALID_SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]*$")

    fun isSafeExternalScheme(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("about:blank")
    }

    fun isSafeWebUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://")
    }

    fun isAllowedExternalAppScheme(url: String): Boolean {
        val trimmed = url.trim()
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return false
        val scheme = trimmed.substring(0, colon).lowercase()
        if (!VALID_SCHEME_REGEX.matches(scheme)) return false
        if (scheme == "http" || scheme == "https") return false
        return scheme !in BLOCKED_APP_SCHEMES
    }

    fun resolveUserInput(input: String, searchEngine: SearchEngine, httpsFirst: Boolean): String {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return ""
        NativeBridge.resolveUserInput(trimmed, searchEngine.searchUrlTemplate, httpsFirst)?.let {
            if (it.isNotBlank()) return it
        }
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            return if (httpsFirst && trimmed.startsWith("http://", true)) {
                upgradeToHttps(trimmed)
            } else trimmed
        }
        val hasNoSpaces = !trimmed.contains(' ')
        val isLocalOrIp = hasNoSpaces && (
            trimmed.startsWith("localhost", ignoreCase = true) ||
                trimmed.matches(IPV4_REGEX)
            )
        val looksLikeDomain = hasNoSpaces &&
            trimmed.contains('.') &&
            trimmed.matches(DOMAIN_OR_HOST_PORT_REGEX) &&
            trimmed.substringBefore('/').substringBefore(':').substringAfterLast('.').length >= 2

        return when {
            isLocalOrIp -> "http://$trimmed"
            looksLikeDomain -> {
                val candidate = if (httpsFirst) "https://$trimmed" else "http://$trimmed"
                if (httpsFirst) upgradeToHttps(candidate) else candidate
            }
            else -> {
                val encoded = URLEncoder.encode(trimmed, "UTF-8")
                searchEngine.searchUrlTemplate.replace("%s", encoded)
            }
        }
    }

    fun upgradeToHttps(rawUrl: String): String {
        if (!rawUrl.startsWith("http://", ignoreCase = true)) return rawUrl
        NativeBridge.upgradeToHttps(rawUrl)?.let { return it }
        val rest = rawUrl.substring(7)
        val hostOnly = extractHost(rawUrl)
        if (isPrivateOrLocalHost(hostOnly)) return rawUrl
        return "https://$rest"
    }

    internal fun isPrivateOrLocalHost(host: String): Boolean {
        val clean = host.trim().lowercase().trim('[', ']')
        if (clean.isBlank()) return false
        if (clean == "localhost" || clean.endsWith(".local") ||
            clean == "0.0.0.0" || clean == "::1" || clean == "::" ||
            clean.startsWith("fc") || clean.startsWith("fd") || clean.startsWith("fe80:")
        ) {
            return true
        }
        val octets = clean.split('.')
        if (octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }) {
            val a = octets[0].toInt()
            val b = octets[1].toInt()
            if (a == 10 || a == 127 || a == 0) return true
            if (a == 169 && b == 254) return true
            if (a == 192 && b == 168) return true
            if (a == 172 && b in 16..31) return true
        }
        return false
    }
}
