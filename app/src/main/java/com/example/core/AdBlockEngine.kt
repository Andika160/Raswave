package com.example.core

import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe, low-memory EasyList / EasyPrivacy filter engine.
 * Performs O(label-count) domain suffix lookups followed by an O(url-length)
 * Aho-Corasick pattern scan with zero locking on the hot request path.
 * Mirrors rust_core/src/adblock.rs and delegates to NativeBridge when librustlight_core.so is loaded.
 */
class AdBlockEngine {

    private val writeLock = Any()
    private val domainRules = ConcurrentHashMap<String, FilterCategory>()
    private val exceptionDomains = ConcurrentHashMap.newKeySet<String>()
    private val whitelistedHosts = ConcurrentHashMap.newKeySet<String>()
    private val bypassedThreatHosts = ConcurrentHashMap.newKeySet<String>()
    private val customDomainRules = ConcurrentHashMap<String, FilterCategory>()

    @Volatile
    private var basePatternMatcher: PatternMatcher = PatternMatcher.EMPTY

    @Volatile
    private var customPatternMatcher: PatternMatcher = PatternMatcher.EMPTY

    @Volatile
    var loadedRuleCount: Int = 0
        private set

    @Volatile
    private var hasCustomRules: Boolean = false

    fun clearAllAndReload(baseRules: String, customRules: List<String>) {
        synchronized(writeLock) {
            domainRules.clear()
            exceptionDomains.clear()
            customDomainRules.clear()
            basePatternMatcher = PatternMatcher.EMPTY
            customPatternMatcher = PatternMatcher.EMPTY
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

            val basePatterns = mutableListOf<Pair<String, FilterCategory>>()
            val customPatterns = mutableListOf<Pair<String, FilterCategory>>()
            var count = parseRules(baseRules, isCustom = false, outPatterns = basePatterns)
            customRules.forEach { rule ->
                count += parseRules(rule, isCustom = true, outPatterns = customPatterns)
            }
            basePatternMatcher = PatternMatcher.build(basePatterns)
            customPatternMatcher = PatternMatcher.build(customPatterns)
            loadedRuleCount = count
        }
    }

    fun addCustomRules(rules: List<String>): Int {
        synchronized(writeLock) {
            customDomainRules.clear()
            customPatternMatcher = PatternMatcher.EMPTY
            hasCustomRules = rules.any { it.isNotBlank() }
            if (NativeBridge.isRustNativeLoaded) {
                val addedNative = NativeBridge.replaceCustomRules(rules.joinToString("\n"))
                if (addedNative >= 0) {
                    return addedNative
                }
            }
            val customPatterns = mutableListOf<Pair<String, FilterCategory>>()
            var added = 0
            rules.forEach { line ->
                added += parseRules(line, isCustom = true, outPatterns = customPatterns)
            }
            customPatternMatcher = PatternMatcher.build(customPatterns)
            loadedRuleCount = domainRules.size +
                basePatternMatcher.size +
                customDomainRules.size +
                customPatternMatcher.size
            return added
        }
    }

    private fun parseRules(
        rawText: String,
        isCustom: Boolean,
        outPatterns: MutableList<Pair<String, FilterCategory>>
    ): Int {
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
                outPatterns.add(pattern to currentCategory)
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
        val customMatcher = customPatternMatcher
        val hasAnyActiveFilter = settings.adBlockEnabled ||
            settings.antiTrackingEnabled ||
            settings.fingerprintProtectionEnabled ||
            settings.blockThirdPartyScripts ||
            hasCustomRules ||
            customDomainRules.isNotEmpty() ||
            customMatcher.size > 0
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

        // 2. Check URL substring patterns via O(url.length) Aho-Corasick matchers
        if (customMatcher.size > 0) {
            customMatcher.findFirstMatch(lowerUrl) { true }?.let { (pattern, cat) ->
                return FilterDecision(true, cat, pattern, estimateBytes(lowerUrl))
            }
        }
        val baseMatcher = basePatternMatcher
        if (baseMatcher.size > 0) {
            baseMatcher.findFirstMatch(lowerUrl) { cat -> isCategoryEnabled(cat, settings) }?.let { (pattern, cat) ->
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

    fun allowThreatDomainOnce(host: String) {
        val norm = UrlSanitizer.normalizeHost(host)
        if (norm.isNotBlank()) {
            bypassedThreatHosts.add(norm)
        }
    }

    fun isKnownThreatDomain(host: String): Boolean {
        val norm = UrlSanitizer.normalizeHost(host)
        if (norm.isBlank()) return false
        if (matchesHostSet(norm, bypassedThreatHosts) ||
            matchesHostSet(norm, whitelistedHosts) ||
            matchesHostSet(norm, exceptionDomains)
        ) {
            return false
        }
        if (NativeBridge.isRustNativeLoaded) {
            NativeBridge.isKnownThreatDomain(norm)?.let { return it }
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

    /**
     * Compact immutable Aho-Corasick matcher using sorted primitive edge arrays
     * for low heap footprint and O(text.length) multi-pattern matching.
     */
    private class PatternMatcher private constructor(
        private val rules: List<Pair<String, FilterCategory>>,
        private val edgeChars: Array<CharArray>,
        private val edgeTargets: Array<IntArray>,
        private val fail: IntArray,
        private val dictFail: IntArray,
        private val outputs: Array<IntArray?>,
        private val rootAscii: IntArray
    ) {
        val size: Int get() = rules.size

        fun findFirstMatch(
            text: String,
            isEnabled: (FilterCategory) -> Boolean
        ): Pair<String, FilterCategory>? {
            if (rules.isEmpty() || text.isEmpty()) return null
            var state = 0
            for (i in 0 until text.length) {
                val c = text[i]
                state = nextState(state, c)
                var outState = state
                while (outState != -1) {
                    val hits = outputs[outState]
                    if (hits != null) {
                        for (ruleIdx in hits) {
                            val rule = rules[ruleIdx]
                            if (isEnabled(rule.second)) return rule
                        }
                    }
                    outState = dictFail[outState]
                }
            }
            return null
        }

        private fun nextState(fromState: Int, c: Char): Int {
            var cur = fromState
            while (true) {
                val target = if (cur == 0 && c.code < 128) {
                    rootAscii[c.code]
                } else {
                    findEdge(cur, c)
                }
                if (target != -1) return target
                if (cur == 0) return 0
                cur = fail[cur]
            }
        }

        private fun findEdge(state: Int, c: Char): Int {
            val chars = edgeChars[state]
            if (chars.isEmpty()) return -1
            var lo = 0
            var hi = chars.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val mc = chars[mid]
                if (mc == c) return edgeTargets[state][mid]
                if (mc < c) lo = mid + 1 else hi = mid - 1
            }
            return -1
        }

        companion object {
            val EMPTY = PatternMatcher(
                rules = emptyList(),
                edgeChars = arrayOf(CharArray(0)),
                edgeTargets = arrayOf(IntArray(0)),
                fail = IntArray(1),
                dictFail = intArrayOf(-1),
                outputs = arrayOf(null),
                rootAscii = IntArray(128) { -1 }
            )

            fun build(rawRules: List<Pair<String, FilterCategory>>): PatternMatcher {
                if (rawRules.isEmpty()) return EMPTY
                val children = ArrayList<HashMap<Char, Int>>()
                val outLists = ArrayList<MutableList<Int>?>()
                children.add(HashMap())
                outLists.add(null)

                rawRules.forEachIndexed { idx, (pattern, _) ->
                    var node = 0
                    for (c in pattern) {
                        val map = children[node]
                        val existing = map[c]
                        if (existing != null) {
                            node = existing
                        } else {
                            val next = children.size
                            map[c] = next
                            children.add(HashMap())
                            outLists.add(null)
                            node = next
                        }
                    }
                    val list = outLists[node] ?: mutableListOf<Int>().also { outLists[node] = it }
                    list.add(idx)
                }

                val nodeCount = children.size
                val fail = IntArray(nodeCount)
                val dictFail = IntArray(nodeCount) { -1 }
                val queue = ArrayDeque<Int>()

                for ((_, target) in children[0]) {
                    fail[target] = 0
                    queue.add(target)
                }

                while (queue.isNotEmpty()) {
                    val u = queue.removeFirst()
                    for ((c, v) in children[u]) {
                        var f = fail[u]
                        while (f != 0 && !children[f].containsKey(c)) {
                            f = fail[f]
                        }
                        val nextFail = children[f][c] ?: 0
                        fail[v] = if (nextFail == v) 0 else nextFail
                        val fv = fail[v]
                        dictFail[v] = if (outLists[fv] != null) fv else dictFail[fv]
                        queue.add(v)
                    }
                }

                val edgeChars = Array(nodeCount) { i ->
                    val map = children[i]
                    if (map.isEmpty()) CharArray(0)
                    else map.keys.sorted().toCharArray()
                }
                val edgeTargets = Array(nodeCount) { i ->
                    val chars = edgeChars[i]
                    val map = children[i]
                    IntArray(chars.size) { j -> map[chars[j]]!! }
                }
                val outputs = Array<IntArray?>(nodeCount) { i -> outLists[i]?.toIntArray() }
                val rootAscii = IntArray(128) { code -> children[0][code.toChar()] ?: -1 }

                return PatternMatcher(
                    rules = rawRules.toList(),
                    edgeChars = edgeChars,
                    edgeTargets = edgeTargets,
                    fail = fail,
                    dictFail = dictFail,
                    outputs = outputs,
                    rootAscii = rootAscii
                )
            }
        }
    }
}
