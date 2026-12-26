package com.example.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Thread-safe, low-memory EasyList / EasyPrivacy filter engine.
 * Performs O(label-count) domain suffix lookups before checking compact URL patterns.
 * Mirrors rust_core/src/adblock.rs and delegates to NativeBridge when librustlight_core.so is loaded.
 */
class AdBlockEngine {

    private val domainRules = ConcurrentHashMap<String, FilterCategory>()
    private val urlPatterns = CopyOnWriteArrayList<Pair<String, FilterCategory>>()
    private val exceptionDomains = ConcurrentHashMap.newKeySet<String>()
    private val whitelistedHosts = ConcurrentHashMap.newKeySet<String>()
    private val customDomainRules = ConcurrentHashMap<String, FilterCategory>()
    private val customUrlPatterns = CopyOnWriteArrayList<Pair<String, FilterCategory>>()

    @Volatile
    var loadedRuleCount: Int = 0
        private set

    @Volatile
    private var hasCustomRules: Boolean = false

    fun clearAllAndReload(baseRules: String, customRules: List<String>) {
        domainRules.clear()
        urlPatterns.clear()
        exceptionDomains.clear()
        customDomainRules.clear()
        customUrlPatterns.clear()
        hasCustomRules = customRules.any { it.isNotBlank() }

        if (NativeBridge.isRustNativeLoaded) {
            val rulesPayload = if (!hasCustomRules) {
                baseRules
            } else {
                buildString(baseRules.length + 256) {
                    append(baseRules)
                    append('\n')
                    customRules.forEach { if (it.isNotBlank()) append(it).append('\n') }
                }
            }
            val nativeCount = NativeBridge.loadRules(rulesPayload)
            if (nativeCount > 0) {
                loadedRuleCount = nativeCount
                return
            }
        }

        var count = parseRules(baseRules, isCustom = false)
        customRules.forEach { rule ->
            count += parseRules(rule, isCustom = true)
        }
        loadedRuleCount = count
    }

    fun addCustomRules(rules: List<String>): Int {
        customDomainRules.clear()
        customUrlPatterns.clear()
        hasCustomRules = rules.any { it.isNotBlank() }
        if (NativeBridge.isRustNativeLoaded) {
            val addedNative = NativeBridge.replaceCustomRules(rules.joinToString("\n"))
            if (addedNative >= 0) {
                return addedNative
            }
        }
        var added = 0
        rules.forEach { line ->
            added += parseRules(line, isCustom = true)
        }
        loadedRuleCount = domainRules.size + urlPatterns.size + customDomainRules.size + customUrlPatterns.size
        return added
    }

    private fun parseRules(rawText: String, isCustom: Boolean): Int {
        var currentCategory = if (isCustom) FilterCategory.CUSTOM else FilterCategory.AD
        var loaded = 0

        for (raw in rawText.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith('!') || line.startsWith('#')) {
                if (!isCustom) {
                    currentCategory = when {
                        line.contains("[TRACKER]") -> FilterCategory.TRACKER
                        line.contains("[ANALYTICS]") -> FilterCategory.ANALYTICS
                        line.contains("[SOCIAL]") -> FilterCategory.SOCIAL
                        line.contains("[MINER]") -> FilterCategory.MINER
                        line.contains("[FINGERPRINT]") -> FilterCategory.FINGERPRINT
                        line.contains("[MALVERTISING]") -> FilterCategory.MALVERTISING
                        line.contains("[AD]") -> FilterCategory.AD
                        else -> currentCategory
                    }
                }
                continue
            }

            if (line.startsWith("@@||")) {
                val dom = line.removePrefix("@@||").substringBefore('$').trimEnd('^').lowercase()
                if (dom.isNotBlank() && !dom.contains('/')) exceptionDomains.add(dom)
                continue
            }

            if (line.startsWith("||")) {
                val cleaned = line.removePrefix("||").substringBefore('$').trimEnd('^').lowercase()
                if (cleaned.isNotBlank() && !cleaned.contains('/')) {
                    if (isCustom) customDomainRules[cleaned] = FilterCategory.CUSTOM
                    else domainRules[cleaned] = currentCategory
                    loaded++
                    continue
                }
            }

            val pattern = line
                .removePrefix("||")
                .substringBefore('$')
                .trimEnd('^')
                .lowercase()
            if (pattern.length >= 3) {
                if (isCustom) customUrlPatterns.add(pattern to FilterCategory.CUSTOM)
                else urlPatterns.add(pattern to currentCategory)
                loaded++
            }
        }
        return loaded
    }

    fun setWhitelisted(host: String, whitelisted: Boolean) {
        val norm = UrlSanitizer.normalizeHost(host)
        if (norm.isBlank()) return
        if (whitelisted) whitelistedHosts.add(norm) else whitelistedHosts.remove(norm)
        NativeBridge.setSiteWhitelisted(norm, whitelisted)
    }

    fun isWhitelisted(host: String): Boolean {
        val norm = UrlSanitizer.normalizeHost(host)
        return norm.isNotBlank() && matchesHostSet(norm, whitelistedHosts)
    }

    fun evaluate(
        requestUrl: String,
        pageHost: String,
        settings: BrowserSettings
    ): FilterDecision {
        val hasAnyActiveFilter = settings.adBlockEnabled ||
            settings.antiTrackingEnabled ||
            settings.fingerprintProtectionEnabled ||
            settings.blockThirdPartyScripts ||
            hasCustomRules ||
            customDomainRules.isNotEmpty() ||
            customUrlPatterns.isNotEmpty()
        if (!hasAnyActiveFilter) {
            return allow()
        }
        val normPage = UrlSanitizer.normalizeHost(pageHost)
        if (normPage.isNotBlank() && matchesHostSet(normPage, whitelistedHosts)) {
            return allow()
        }

        // Delegate to real Rust .so if bundled (passing full category flag bitmask)
        if (NativeBridge.isRustNativeLoaded) {
            val mask = NativeBridge.buildFilterFlags(settings)
            NativeBridge.evaluateRequestWithFlags(requestUrl, normPage, mask)?.let {
                return it
            }
        }

        val lowerUrl = requestUrl.lowercase()
        val reqHost = UrlSanitizer.extractHost(lowerUrl)

        if (reqHost.isNotBlank() && matchesHostSet(reqHost, exceptionDomains)) {
            return allow()
        }

        // 1. Check domain suffix rules (custom first, then bundled EasyList/EasyPrivacy)
        if (reqHost.isNotBlank()) {
            var candidate = reqHost
            while (candidate.isNotEmpty()) {
                val customCat = customDomainRules[candidate]
                if (customCat != null) {
                    return FilterDecision(true, customCat, "||$candidate^", estimateBytes(lowerUrl))
                }
                val baseCat = domainRules[candidate]
                if (baseCat != null && isCategoryEnabled(baseCat, settings)) {
                    return FilterDecision(true, baseCat, "||$candidate^", estimateBytes(lowerUrl))
                }
                val dot = candidate.indexOf('.')
                candidate = if (dot >= 0) candidate.substring(dot + 1) else ""
            }
        }

        // 2. Check URL substring patterns
        for ((pattern, cat) in customUrlPatterns) {
            if (lowerUrl.contains(pattern)) {
                return FilterDecision(true, cat, pattern, estimateBytes(lowerUrl))
            }
        }
        for ((pattern, cat) in urlPatterns) {
            if (isCategoryEnabled(cat, settings) && lowerUrl.contains(pattern)) {
                return FilterDecision(true, cat, pattern, estimateBytes(lowerUrl))
            }
        }

        // 3. Strict third-party script/pixel blocking
        if (settings.blockThirdPartyScripts &&
            normPage.isNotBlank() &&
            reqHost.isNotBlank() &&
            !UrlSanitizer.isSameSite(normPage, reqHost)
        ) {
            val looksScriptOrBeacon = lowerUrl.contains(".js") ||
                lowerUrl.contains("/pixel") ||
                lowerUrl.contains("/beacon") ||
                lowerUrl.contains("/telemetry")
            if (looksScriptOrBeacon) {
                return FilterDecision(
                    blocked = true,
                    category = FilterCategory.THIRD_PARTY,
                    matchedRule = "strict:third-party",
                    estimatedBytesSaved = estimateBytes(lowerUrl)
                )
            }
        }

        return allow()
    }

    fun isKnownThreatDomain(host: String): Boolean {
        val norm = UrlSanitizer.normalizeHost(host)
        if (norm.isBlank()) return false
        if (NativeBridge.isRustNativeLoaded) {
            NativeBridge.isKnownThreatDomain(norm)?.let { return it }
        }
        if (matchesHostSet(norm, whitelistedHosts) || matchesHostSet(norm, exceptionDomains)) {
            return false
        }
        var candidate = norm
        while (candidate.isNotEmpty()) {
            val cat = domainRules[candidate]
            if (cat == FilterCategory.MALVERTISING || cat == FilterCategory.MINER) return true
            val dot = candidate.indexOf('.')
            candidate = if (dot >= 0) candidate.substring(dot + 1) else ""
        }
        return false
    }

    private fun isCategoryEnabled(cat: FilterCategory, settings: BrowserSettings): Boolean = when (cat) {
        FilterCategory.AD, FilterCategory.MALVERTISING -> settings.adBlockEnabled
        FilterCategory.TRACKER, FilterCategory.ANALYTICS, FilterCategory.SOCIAL -> settings.antiTrackingEnabled
        FilterCategory.MINER -> settings.adBlockEnabled || settings.antiTrackingEnabled
        FilterCategory.FINGERPRINT -> settings.fingerprintProtectionEnabled
        FilterCategory.THIRD_PARTY -> settings.blockThirdPartyScripts
        FilterCategory.CUSTOM -> true
        FilterCategory.ALLOWED -> false
    }

    private fun matchesHostSet(host: String, set: Set<String>): Boolean {
        var cur = host
        while (cur.isNotEmpty()) {
            if (cur in set) return true
            val dot = cur.indexOf('.')
            cur = if (dot >= 0) cur.substring(dot + 1) else ""
        }
        return false
    }

    private fun estimateBytes(url: String): Long = when {
        url.contains(".js") -> 45_000L
        url.contains(".css") -> 22_000L
        url.contains(".png") || url.contains(".jpg") || url.contains(".webp") -> 60_000L
        url.contains(".gif") || url.contains("pixel") || url.contains("beacon") -> 8_000L
        else -> 16_000L
    }

    private fun allow() = FilterDecision(false, FilterCategory.ALLOWED, "", 0L)
}
