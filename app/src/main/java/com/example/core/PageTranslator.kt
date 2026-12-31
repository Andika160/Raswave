package com.example.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.LinkedHashMap
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class TranslateLanguageOption(
    val code: String,
    val nameEn: String,
    val nameId: String,
    val nativeName: String
) {
    fun displayName(appLanguage: AppLanguage): String =
        if (appLanguage == AppLanguage.INDONESIAN) nameId else nameEn
}

enum class TranslateStatus {
    IDLE,
    TRANSLATING,
    TRANSLATED,
    ERROR
}

enum class TranslateStage {
    IDLE,
    PREPARING,
    DETECTING_LANGUAGE,
    TRANSLATING,
    APPLYING,
    TRANSLATED,
    ERROR,
    CANCELLED
}

enum class TranslateEngineSource {
    NONE,
    ONLINE_GOOGLE,
    ONLINE_BACKUP,
    CACHE_ONLY
}

enum class TranslationErrorReason {
    NONE,
    NO_TEXT,
    SAME_LANGUAGE,
    UNSUPPORTED_LANGUAGE,
    NETWORK_UNAVAILABLE,
    RATE_LIMITED,
    HTTP_ERROR,
    TIMEOUT,
    INVALID_RESPONSE,
    PAGE_CHANGED,
    CANCELLED,
    WEBVIEW_UNAVAILABLE,
    ENGINE_ERROR
}

data class DomTextNodeBatch(
    val items: List<String>,
    val htmlLangHint: String,
    val inaccessibleIframeCount: Int,
    val sameOriginIframeCount: Int,
    val truncated: Boolean,
    val hasDynamicPending: Boolean
)

data class TabTranslationState(
    val barVisible: Boolean = false,
    val status: TranslateStatus = TranslateStatus.IDLE,
    val stage: TranslateStage = TranslateStage.IDLE,
    val sourceLangCode: String = "auto",
    val targetLangCode: String = "id",
    val detectedSourceCode: String? = null,
    val engineSource: TranslateEngineSource = TranslateEngineSource.NONE,
    val progressPct: Int = 0,
    val completedItems: Int = 0,
    val totalItems: Int = 0,
    val translatedNodeCount: Int = 0,
    val inaccessibleIframeCount: Int = 0,
    val truncated: Boolean = false,
    val errorReason: TranslationErrorReason = TranslationErrorReason.NONE,
    val errorMessage: String? = null,
    val canRetry: Boolean = false,
    val lastUpdatedAtMs: Long = 0L
) {
    val isActiveWork: Boolean
        get() = stage == TranslateStage.PREPARING ||
            stage == TranslateStage.DETECTING_LANGUAGE ||
            stage == TranslateStage.TRANSLATING ||
            stage == TranslateStage.APPLYING

    val isPartial: Boolean
        get() = status == TranslateStatus.TRANSLATED && (inaccessibleIframeCount > 0 || truncated)
}

/**
 * Lightweight, DOM-safe online webpage translator (zero model downloads),
 * bounded LRU cache & text chunker/deduplicator (Rust-backed with Kotlin fallback),
 * and multi-provider HTTP failover inspired by Chrome's translate flow.
 */
object PageTranslator {

    private const val MAX_BATCH_ITEMS = 15
    private const val MAX_BATCH_CHARS = 1400
    private const val MAX_CHUNK_CHARS = 450
    private const val MAX_MYMEMORY_ITEMS_PER_BATCH = 6
    private const val FALLBACK_CACHE_MAX_ENTRIES = 1024
    private const val FALLBACK_CACHE_MAX_BYTES = 256 * 1024
    private const val TRANSLATE_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"

    val supportedTargetLanguages: List<TranslateLanguageOption> = listOf(
        TranslateLanguageOption("id", "Indonesian", "Indonesia", "Bahasa Indonesia"),
        TranslateLanguageOption("en", "English", "Inggris", "English"),
        TranslateLanguageOption("ja", "Japanese", "Jepang", "日本語"),
        TranslateLanguageOption("ko", "Korean", "Korea", "한국어"),
        TranslateLanguageOption("zh-CN", "Chinese (Simplified)", "Mandarin (Sederhana)", "简体中文"),
        TranslateLanguageOption("zh-TW", "Chinese (Traditional)", "Mandarin (Tradisional)", "繁體中文"),
        TranslateLanguageOption("ar", "Arabic", "Arab", "العربية"),
        TranslateLanguageOption("ms", "Malay", "Melayu", "Bahasa Melayu"),
        TranslateLanguageOption("es", "Spanish", "Spanyol", "Español"),
        TranslateLanguageOption("fr", "French", "Prancis", "Français"),
        TranslateLanguageOption("de", "German", "Jerman", "Deutsch"),
        TranslateLanguageOption("pt", "Portuguese", "Portugis", "Português"),
        TranslateLanguageOption("ru", "Russian", "Rusia", "Русский"),
        TranslateLanguageOption("hi", "Hindi", "Hindi", "हिन्दी"),
        TranslateLanguageOption("th", "Thai", "Thailand", "ไทย"),
        TranslateLanguageOption("vi", "Vietnamese", "Vietnam", "Tiếng Việt")
    )

    // Bounded pure-Kotlin LRU cache mirroring Rust TRANSLATION_CACHE (used in JVM tests or if .so absent).
    private val fallbackCacheLock = Any()
    private var fallbackCacheBytes = 0
    private val fallbackCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = false
    }

    fun cacheGet(sourceLang: String, targetLang: String, text: String): String? {
        if (text.isEmpty()) return null
        val sl = normalizeLangCode(sourceLang)
        val tl = normalizeLangCode(targetLang)
        NativeBridge.translationCacheGet(sl, tl, text)?.let { return it }
        val key = "$sl>$tl\u001f$text"
        return synchronized(fallbackCacheLock) { fallbackCache[key] }
    }

    fun cachePut(sourceLang: String, targetLang: String, text: String, translated: String) {
        if (text.isEmpty() || translated.isEmpty()) return
        val sl = normalizeLangCode(sourceLang)
        val tl = normalizeLangCode(targetLang)
        NativeBridge.translationCachePut(sl, tl, text, translated)
        val key = "$sl>$tl\u001f$text"
        val entryBytes = key.length + translated.length
        if (entryBytes > FALLBACK_CACHE_MAX_BYTES / 4) return
        synchronized(fallbackCacheLock) {
            fallbackCache.remove(key)?.let { old -> fallbackCacheBytes = (fallbackCacheBytes - (key.length + old.length)).coerceAtLeast(0) }
            val iter = fallbackCache.entries.iterator()
            while (iter.hasNext() && (fallbackCache.size >= FALLBACK_CACHE_MAX_ENTRIES || fallbackCacheBytes + entryBytes > FALLBACK_CACHE_MAX_BYTES)) {
                val eldest = iter.next()
                fallbackCacheBytes = (fallbackCacheBytes - (eldest.key.length + eldest.value.length)).coerceAtLeast(0)
                iter.remove()
            }
            fallbackCache[key] = translated
            fallbackCacheBytes += entryBytes
        }
    }

    fun cacheClear() {
        NativeBridge.translationCacheClear()
        synchronized(fallbackCacheLock) {
            fallbackCache.clear()
            fallbackCacheBytes = 0
        }
    }

    fun cacheSize(): Int {
        NativeBridge.translationCacheSize()?.let { return it }
        return synchronized(fallbackCacheLock) { fallbackCache.size }
    }

    fun chunkText(text: String, maxChars: Int = MAX_CHUNK_CHARS): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        NativeBridge.chunkTextForTranslation(trimmed, maxChars)?.let { return it }
        val limit = maxChars.coerceAtLeast(32)
        if (trimmed.length <= limit) return listOf(trimmed)
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < trimmed.length) {
            val remaining = trimmed.length - start
            if (remaining <= limit) {
                val tail = trimmed.substring(start).trim()
                if (tail.isNotEmpty()) chunks.add(tail)
                break
            }
            val end = start + limit
            val minSplit = start + (limit / 2)
            var splitAt = -1
            for (i in (end - 1) downTo minSplit) {
                val c = trimmed[i]
                if (c == '.' || c == '!' || c == '?' || c == '。' || c == '！' || c == '？' || c == '\n') {
                    splitAt = i + 1
                    break
                }
            }
            if (splitAt == -1) {
                for (i in (end - 1) downTo minSplit) {
                    val c = trimmed[i]
                    if (c.isWhitespace() || c == ',' || c == ';' || c == ':' || c == '、' || c == '，') {
                        splitAt = i + 1
                        break
                    }
                }
            }
            val cut = if (splitAt > start) splitAt else end
            val piece = trimmed.substring(start, cut).trim()
            if (piece.isNotEmpty()) chunks.add(piece)
            start = cut
            while (start < trimmed.length && trimmed[start].isWhitespace()) start++
        }
        return chunks
    }

    fun deduplicate(items: List<String>): Pair<List<String>, IntArray> {
        if (items.isEmpty()) return emptyList<String>() to IntArray(0)
        NativeBridge.deduplicateTranslateTexts(items)?.let { return it }
        val unique = ArrayList<String>(items.size)
        val seen = HashMap<String, Int>(items.size)
        val mapping = IntArray(items.size)
        for (i in items.indices) {
            val item = items[i]
            val existing = seen[item]
            if (existing != null) {
                mapping[i] = existing
            } else {
                val idx = unique.size
                seen[item] = idx
                unique.add(item)
                mapping[i] = idx
            }
        }
        return unique to mapping
    }

    fun defaultTargetLang(appLanguage: AppLanguage): String = when (appLanguage) {
        AppLanguage.INDONESIAN -> "id"
        AppLanguage.ENGLISH -> "en"
    }

    fun normalizeLangCode(raw: String): String {
        NativeBridge.normalizeTranslateLang(raw)?.let { return it }
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "auto"
        val lower = trimmed.replace('_', '-').lowercase()
        return when (lower) {
            "auto", "und" -> "auto"
            "in", "in-id", "id-id", "id" -> "id"
            "iw", "iw-il", "he", "he-il" -> "he"
            "jw", "jv" -> "jv"
            "zh", "zh-cn", "zh-sg", "zh-hans", "zh-hans-cn" -> "zh-CN"
            "zh-tw", "zh-hk", "zh-mo", "zh-hant", "zh-hant-tw" -> "zh-TW"
            else -> lower.substringBefore('-').ifEmpty { lower }
        }
    }

    fun languageDisplayName(code: String, appLanguage: AppLanguage): String {
        val normalized = normalizeLangCode(code)
        if (normalized == "auto") {
            return if (appLanguage == AppLanguage.INDONESIAN) "Deteksi otomatis" else "Auto-detect"
        }
        supportedTargetLanguages.firstOrNull { it.code.equals(normalized, ignoreCase = true) }?.let {
            return it.displayName(appLanguage)
        }
        return when (normalized) {
            "it" -> if (appLanguage == AppLanguage.INDONESIAN) "Italia" else "Italian"
            "nl" -> if (appLanguage == AppLanguage.INDONESIAN) "Belanda" else "Dutch"
            "tr" -> if (appLanguage == AppLanguage.INDONESIAN) "Turki" else "Turkish"
            "pl" -> if (appLanguage == AppLanguage.INDONESIAN) "Polandia" else "Polish"
            "uk" -> if (appLanguage == AppLanguage.INDONESIAN) "Ukraina" else "Ukrainian"
            "tl", "fil" -> "Filipino"
            "jv" -> if (appLanguage == AppLanguage.INDONESIAN) "Jawa" else "Javanese"
            "su" -> if (appLanguage == AppLanguage.INDONESIAN) "Sunda" else "Sundanese"
            else -> normalized.uppercase()
        }
    }

    /**
     * Legacy-compatible DOM extraction script returning a JSON array of strings.
     * Kept for backward compatibility; prefer [EXTRACT_PAGE_V2_JS] for full pipeline.
     */
    const val EXTRACT_TEXT_NODES_JS: String = """
        (function() {
            try {
                if (!document.body) return "[]";
                var skipTags = {
                    "SCRIPT": 1, "STYLE": 1, "NOSCRIPT": 1, "TEXTAREA": 1,
                    "INPUT": 1, "SELECT": 1, "OPTION": 1, "CODE": 1,
                    "PRE": 1, "KBD": 1, "SAMP": 1, "VAR": 1,
                    "SVG": 1, "CANVAS": 1, "VIDEO": 1, "AUDIO": 1,
                    "MATH": 1, "TEMPLATE": 1, "IFRAME": 1, "OBJECT": 1, "EMBED": 1
                };
                var letterRe = /[A-Za-z\u00C0-\u024F\u0400-\u04FF\u0600-\u06FF\u0900-\u097F\u0E00-\u0E7F\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF]/;
                if (!Array.isArray(window.__rwTrStore)) window.__rwTrStore = [];
                var existingMap = typeof WeakMap !== "undefined" ? new WeakMap() : null;
                if (existingMap) {
                    for (var s = 0; s < window.__rwTrStore.length; s++) {
                        var item = window.__rwTrStore[s];
                        if (item && item.node) existingMap.set(item.node, item);
                    }
                }
                var freshStore = [];
                var payload = [];
                var totalChars = 0;
                var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null, false);
                var node;
                while ((node = walker.nextNode())) {
                    if (payload.length >= 1200 || totalChars >= 120000) break;
                    var parent = node.parentElement;
                    if (!parent) continue;
                    var blocked = false;
                    var cur = parent;
                    while (cur) {
                        if (skipTags[cur.tagName] || cur.isContentEditable) { blocked = true; break; }
                        if (cur.hasAttribute && (cur.hasAttribute("hidden") || cur.getAttribute("aria-hidden") === "true" || cur.getAttribute("translate") === "no")) {
                            blocked = true; break;
                        }
                        if (cur.classList && cur.classList.contains("notranslate")) { blocked = true; break; }
                        cur = cur.parentElement;
                    }
                    if (blocked) continue;
                    var prev = existingMap ? existingMap.get(node) : null;
                    var rawVal = prev ? prev.orig : node.nodeValue;
                    if (!rawVal) continue;
                    var trimmed = rawVal.trim();
                    if (trimmed.length < 2 || trimmed.length > 4000) continue;
                    if (!letterRe.test(trimmed)) continue;
                    if (/^https?:\/\/\S+$/i.test(trimmed)) continue;
                    var leadMatch = rawVal.match(/^\s*/);
                    var trailMatch = rawVal.match(/\s*$/);
                    freshStore.push({
                        node: node,
                        orig: rawVal,
                        lead: leadMatch ? leadMatch[0] : "",
                        trail: trailMatch ? trailMatch[0] : "",
                        lastApplied: null
                    });
                    payload.push(trimmed);
                    totalChars += trimmed.length;
                }
                window.__rwTrStore = freshStore;
                return JSON.stringify(payload);
            } catch (e) {
                return "[]";
            }
        })();
    """

    /**
     * Full-featured, non-destructive DOM extraction script:
     * - Full ancestor traversal (no 5-hop limit)
     * - Skips scripts, styles, code/pre/kbd/samp/var, forms, contenteditable, hidden/aria-hidden, translate=no, .notranslate
     * - Skips CSS hidden elements (`display:none`, `visibility:hidden`, `opacity:0`)
     * - Prioritizes visible viewport text nodes first, then below-the-fold nodes
     * - Walks accessible same-origin iframes and accurately counts cross-origin/inaccessible iframes
     * - Preserves original text map using WeakMap so re-translation always translates from source
     * - Never touches innerHTML
     */
    const val EXTRACT_PAGE_V2_JS: String = """
        (function() {
            try {
                if (!document.body) {
                    return JSON.stringify({ items: [], htmlLang: "", crossOriginIframes: 0, sameOriginIframes: 0, truncated: false, hasDynamicPending: false });
                }
                var MAX_NODES = 1800;
                var MAX_CHARS = 140000;
                var skipTags = {
                    "SCRIPT": 1, "STYLE": 1, "NOSCRIPT": 1, "TEXTAREA": 1,
                    "INPUT": 1, "SELECT": 1, "OPTION": 1, "CODE": 1,
                    "PRE": 1, "KBD": 1, "SAMP": 1, "VAR": 1,
                    "SVG": 1, "CANVAS": 1, "VIDEO": 1, "AUDIO": 1,
                    "MATH": 1, "TEMPLATE": 1, "IFRAME": 1, "OBJECT": 1, "EMBED": 1
                };
                var letterRe = /[A-Za-z\u00C0-\u024F\u0400-\u04FF\u0600-\u06FF\u0900-\u097F\u0E00-\u0E7F\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF]/;
                if (!window.__rwTrMeta && typeof WeakMap !== "undefined") {
                    window.__rwTrMeta = new WeakMap();
                }
                var metaMap = window.__rwTrMeta || null;
                var styleCache = typeof WeakMap !== "undefined" ? new WeakMap() : null;

                function isElementBlocked(el, win) {
                    var cur = el;
                    while (cur && cur.nodeType === 1) {
                        if (skipTags[cur.tagName] || cur.isContentEditable) return true;
                        if (cur.hasAttribute) {
                            if (cur.hasAttribute("hidden")) return true;
                            if (cur.getAttribute("aria-hidden") === "true") return true;
                            var trAttr = cur.getAttribute("translate");
                            if (trAttr && trAttr.toLowerCase() === "no") return true;
                        }
                        if (cur.classList && cur.classList.contains("notranslate")) return true;
                        if (styleCache) {
                            var cached = styleCache.get(cur);
                            if (cached === true) return true;
                            if (cached === undefined && win && win.getComputedStyle) {
                                var st = win.getComputedStyle(cur);
                                var hidden = st && (st.display === "none" || st.visibility === "hidden" || st.opacity === "0");
                                styleCache.set(cur, !!hidden);
                                if (hidden) return true;
                            }
                        }
                        cur = cur.parentElement;
                    }
                    return false;
                }

                var visibleEntries = [];
                var belowEntries = [];
                var truncated = false;
                var totalChars = 0;
                var vh = window.innerHeight || 800;

                function scanRoot(rootDoc, win) {
                    if (!rootDoc || !rootDoc.body) return;
                    var walker = rootDoc.createTreeWalker(rootDoc.body, NodeFilter.SHOW_TEXT, null, false);
                    var node;
                    while ((node = walker.nextNode())) {
                        if (visibleEntries.length + belowEntries.length >= MAX_NODES || totalChars >= MAX_CHARS) {
                            truncated = true;
                            return;
                        }
                        var parent = node.parentElement;
                        if (!parent) continue;
                        if (isElementBlocked(parent, win)) continue;
                        var prev = metaMap ? metaMap.get(node) : null;
                        var rawVal = prev ? prev.orig : node.nodeValue;
                        if (!rawVal) continue;
                        var trimmed = rawVal.trim();
                        if (trimmed.length < 2 || trimmed.length > 4000) continue;
                        if (!letterRe.test(trimmed)) continue;
                        if (/^https?:\/\/\S+$/i.test(trimmed)) continue;
                        if (/^[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}$/.test(trimmed)) continue;
                        var leadMatch = rawVal.match(/^\s*/);
                        var trailMatch = rawVal.match(/\s*$/);
                        var entry = {
                            node: node,
                            orig: rawVal,
                            lead: leadMatch ? leadMatch[0] : "",
                            trail: trailMatch ? trailMatch[0] : "",
                            lastApplied: prev ? prev.lastApplied : null
                        };
                        var rect = parent.getBoundingClientRect ? parent.getBoundingClientRect() : null;
                        if (rect && rect.bottom >= 0 && rect.top <= vh + 240 && rect.width > 0 && rect.height > 0) {
                            visibleEntries.push(entry);
                        } else {
                            belowEntries.push(entry);
                        }
                        totalChars += trimmed.length;
                    }
                }

                scanRoot(document, window);

                var sameOriginIframes = 0;
                var crossOriginIframes = 0;
                var iframes = document.querySelectorAll ? document.querySelectorAll("iframe") : [];
                for (var f = 0; f < iframes.length; f++) {
                    var frame = iframes[f];
                    try {
                        var fDoc = frame.contentDocument || (frame.contentWindow && frame.contentWindow.document);
                        if (fDoc && fDoc.body) {
                            sameOriginIframes++;
                            if (!truncated) scanRoot(fDoc, frame.contentWindow);
                        } else {
                            crossOriginIframes++;
                        }
                    } catch (err) {
                        crossOriginIframes++;
                    }
                }

                var ordered = visibleEntries.concat(belowEntries);
                var payload = [];
                for (var i = 0; i < ordered.length; i++) {
                    var e = ordered[i];
                    if (metaMap) metaMap.set(e.node, e);
                    payload.push(e.orig.trim());
                }
                window.__rwTrStore = ordered;
                window.__rwTrPendingDynamic = [];
                var htmlLang = (document.documentElement && document.documentElement.getAttribute("lang")) || "";
                return JSON.stringify({
                    items: payload,
                    htmlLang: htmlLang,
                    crossOriginIframes: crossOriginIframes,
                    sameOriginIframes: sameOriginIframes,
                    truncated: truncated,
                    hasDynamicPending: false
                });
            } catch (e) {
                return JSON.stringify({ items: [], htmlLang: "", crossOriginIframes: 0, sameOriginIframes: 0, truncated: false, hasDynamicPending: false });
            }
        })();
    """

    /**
     * Installs a lightweight MutationObserver to queue newly added text nodes
     * (SPAs, infinite scrolling, lazy-loaded comments) without mutating DOM.
     */
    const val START_DYNAMIC_OBSERVER_JS: String = """
        (function() {
            try {
                if (window.__rwTrObserver) {
                    window.__rwTrObserver.disconnect();
                    window.__rwTrObserver = null;
                }
                if (!document.body || typeof MutationObserver === "undefined") return 0;
                window.__rwTrPendingNodes = [];
                var seenPending = typeof WeakSet !== "undefined" ? new WeakSet() : null;
                var skipTags = {
                    "SCRIPT": 1, "STYLE": 1, "NOSCRIPT": 1, "TEXTAREA": 1,
                    "INPUT": 1, "SELECT": 1, "OPTION": 1, "CODE": 1,
                    "PRE": 1, "KBD": 1, "SAMP": 1, "VAR": 1,
                    "SVG": 1, "CANVAS": 1, "VIDEO": 1, "AUDIO": 1,
                    "MATH": 1, "TEMPLATE": 1, "IFRAME": 1
                };
                function queueTextNodes(root) {
                    if (!root || window.__rwTrPendingNodes.length > 400) return;
                    if (root.nodeType === 3) {
                        if (seenPending && seenPending.has(root)) return;
                        if (window.__rwTrMeta && window.__rwTrMeta.has(root)) return;
                        if (seenPending) seenPending.add(root);
                        window.__rwTrPendingNodes.push(root);
                        return;
                    }
                    if (root.nodeType !== 1 || skipTags[root.tagName]) return;
                    var w = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null, false);
                    var n;
                    while ((n = w.nextNode())) {
                        if (window.__rwTrPendingNodes.length > 400) break;
                        if (seenPending && seenPending.has(n)) continue;
                        if (window.__rwTrMeta && window.__rwTrMeta.has(n)) continue;
                        if (seenPending) seenPending.add(n);
                        window.__rwTrPendingNodes.push(n);
                    }
                }
                window.__rwTrObserver = new MutationObserver(function(mutations) {
                    if (document.documentElement && document.documentElement.getAttribute("data-rw-translated") !== "1") return;
                    for (var i = 0; i < mutations.length; i++) {
                        var added = mutations[i].addedNodes;
                        for (var j = 0; j < added.length; j++) {
                            queueTextNodes(added[j]);
                        }
                    }
                });
                window.__rwTrObserver.observe(document.body, { childList: true, subtree: true });
                return 1;
            } catch (e) {
                return 0;
            }
        })();
    """

    const val STOP_DYNAMIC_OBSERVER_JS: String = """
        (function() {
            try {
                if (window.__rwTrObserver) {
                    window.__rwTrObserver.disconnect();
                    window.__rwTrObserver = null;
                }
                window.__rwTrPendingNodes = [];
                return 1;
            } catch (e) {
                return 0;
            }
        })();
    """

    /**
     * Drains newly added dynamic text nodes into `window.__rwTrStore` offset range
     * and returns `{ startIndex, items }` for incremental translation.
     */
    const val DRAIN_DYNAMIC_NODES_JS: String = """
        (function() {
            try {
                var pending = window.__rwTrPendingNodes;
                if (!Array.isArray(pending) || pending.length === 0) return JSON.stringify({ startIndex: 0, items: [] });
                window.__rwTrPendingNodes = [];
                if (!Array.isArray(window.__rwTrStore)) window.__rwTrStore = [];
                var metaMap = window.__rwTrMeta || null;
                var skipTags = {
                    "SCRIPT": 1, "STYLE": 1, "NOSCRIPT": 1, "TEXTAREA": 1,
                    "INPUT": 1, "SELECT": 1, "OPTION": 1, "CODE": 1,
                    "PRE": 1, "KBD": 1, "SAMP": 1, "VAR": 1,
                    "SVG": 1, "CANVAS": 1, "VIDEO": 1, "AUDIO": 1,
                    "MATH": 1, "TEMPLATE": 1, "IFRAME": 1
                };
                var letterRe = /[A-Za-z\u00C0-\u024F\u0400-\u04FF\u0600-\u06FF\u0900-\u097F\u0E00-\u0E7F\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF]/;
                var startIndex = window.__rwTrStore.length;
                var items = [];
                for (var i = 0; i < pending.length && items.length < 250; i++) {
                    var node = pending[i];
                    if (!node || node.isConnected === false) continue;
                    var cur = node.parentElement;
                    if (!cur) continue;
                    var blocked = false;
                    while (cur) {
                        if (skipTags[cur.tagName] || cur.isContentEditable) { blocked = true; break; }
                        if (cur.hasAttribute && (cur.hasAttribute("hidden") || cur.getAttribute("aria-hidden") === "true" || cur.getAttribute("translate") === "no")) { blocked = true; break; }
                        if (cur.classList && cur.classList.contains("notranslate")) { blocked = true; break; }
                        cur = cur.parentElement;
                    }
                    if (blocked) continue;
                    var rawVal = node.nodeValue;
                    if (!rawVal) continue;
                    var trimmed = rawVal.trim();
                    if (trimmed.length < 2 || trimmed.length > 2000) continue;
                    if (!letterRe.test(trimmed)) continue;
                    if (/^https?:\/\/\S+$/i.test(trimmed)) continue;
                    var leadMatch = rawVal.match(/^\s*/);
                    var trailMatch = rawVal.match(/\s*$/);
                    var entry = {
                        node: node,
                        orig: rawVal,
                        lead: leadMatch ? leadMatch[0] : "",
                        trail: trailMatch ? trailMatch[0] : "",
                        lastApplied: null
                    };
                    window.__rwTrStore.push(entry);
                    if (metaMap) metaMap.set(node, entry);
                    items.push(trimmed);
                }
                return JSON.stringify({ startIndex: startIndex, items: items });
            } catch (e) {
                return JSON.stringify({ startIndex: 0, items: [] });
            }
        })();
    """

    private fun encodeJsonString(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '<' -> append("\\u003C")
                '>' -> append("\\u003E")
                else -> {
                    if (ch.code < 0x20 || ch == '\u2028' || ch == '\u2029') {
                        append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
        }
        append('"')
    }

    fun buildApplyTranslationsJs(translations: List<String>, startIndex: Int = 0): String {
        val jsonArray = translations.joinToString(prefix = "[", postfix = "]", separator = ",") {
            encodeJsonString(it)
        }
        val safeStart = startIndex.coerceAtLeast(0)
        return """
            (function() {
                try {
                    var list = $jsonArray;
                    var store = window.__rwTrStore;
                    if (!Array.isArray(store) || !Array.isArray(list)) return 0;
                    var applied = 0;
                    var offset = $safeStart;
                    for (var i = 0; i < list.length; i++) {
                        var entry = store[offset + i];
                        var text = list[i];
                        if (!entry || !entry.node || entry.node.isConnected === false) continue;
                        if (typeof text === "string" && text.length > 0) {
                            var nextVal = (entry.lead || "") + text + (entry.trail || "");
                            entry.node.nodeValue = nextVal;
                            entry.lastApplied = nextVal;
                            if (window.__rwTrMeta) window.__rwTrMeta.set(entry.node, entry);
                            applied++;
                        }
                    }
                    if (document.documentElement) {
                        document.documentElement.setAttribute("data-rw-translated", "1");
                    }
                    return applied;
                } catch (e) {
                    return 0;
                }
            })();
        """.trimIndent()
    }

    /**
     * Safely restores original text without reloading the page and without clobbering
     * nodes that the website itself updated after translation.
     */
    const val RESTORE_ORIGINALS_JS: String = """
        (function() {
            try {
                if (window.__rwTrObserver) {
                    window.__rwTrObserver.disconnect();
                    window.__rwTrObserver = null;
                }
                window.__rwTrPendingNodes = [];
                var store = window.__rwTrStore;
                if (!Array.isArray(store)) return 0;
                var restored = 0;
                for (var i = 0; i < store.length; i++) {
                    var entry = store[i];
                    if (!entry || !entry.node || entry.node.isConnected === false) continue;
                    if (typeof entry.orig !== "string") continue;
                    // Only restore if the site has not overwritten this node since we translated it.
                    if (entry.lastApplied === null || entry.node.nodeValue === entry.lastApplied) {
                        entry.node.nodeValue = entry.orig;
                        entry.lastApplied = null;
                        if (window.__rwTrMeta) window.__rwTrMeta.delete(entry.node);
                        restored++;
                    }
                }
                window.__rwTrStore = [];
                if (document.documentElement) {
                    document.documentElement.removeAttribute("data-rw-translated");
                }
                return restored;
            } catch (e) {
                return 0;
            }
        })();
    """

    private class JsonCursor(val src: String) {
        var pos: Int = 0

        fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        fun parseString(): String? {
            skipWs()
            if (pos >= src.length || src[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) return null
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) return null
                                val code = src.substring(pos, pos + 4).toIntOrNull(16) ?: return null
                                pos += 4
                                sb.append(code.toChar())
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return null
        }

        fun parseIntOrDefault(default: Int = 0): Int {
            skipWs()
            val start = pos
            if (pos < src.length && src[pos] == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            return if (pos > start) src.substring(start, pos).toIntOrNull() ?: default else default
        }

        fun parseBooleanOrDefault(default: Boolean = false): Boolean {
            skipWs()
            return when {
                src.startsWith("true", pos) -> { pos += 4; true }
                src.startsWith("false", pos) -> { pos += 5; false }
                else -> default
            }
        }

        fun skipValue(): Boolean {
            skipWs()
            if (pos >= src.length) return false
            return when (src[pos]) {
                '"' -> parseString() != null
                '[', '{' -> {
                    var depth = 0
                    while (pos < src.length) {
                        when (src[pos]) {
                            '"' -> if (parseString() == null) return false else continue
                            '[', '{' -> { depth++; pos++ }
                            ']', '}' -> {
                                depth--
                                pos++
                                if (depth <= 0) return true
                            }
                            else -> pos++
                        }
                    }
                    false
                }
                else -> {
                    val start = pos
                    while (pos < src.length && src[pos] !in charArrayOf(',', ']', '}', ' ', '\t', '\r', '\n')) {
                        pos++
                    }
                    pos > start
                }
            }
        }

        fun parseStringArray(): List<String> {
            skipWs()
            if (pos >= src.length || src[pos] != '[') return emptyList()
            pos++
            val items = mutableListOf<String>()
            while (pos < src.length) {
                skipWs()
                if (pos >= src.length || src[pos] == ']') {
                    if (pos < src.length && src[pos] == ']') pos++
                    break
                }
                if (src[pos] == '"') {
                    items.add(parseString() ?: break)
                } else if (!skipValue()) {
                    break
                }
                skipWs()
                if (pos < src.length && src[pos] == ',') pos++
            }
            return items
        }
    }

    fun decodePageExtractionPayload(rawEvalResult: String?): DomTextNodeBatch {
        val empty = DomTextNodeBatch(emptyList(), "", 0, 0, truncated = false, hasDynamicPending = false)
        if (rawEvalResult.isNullOrBlank() || rawEvalResult == "null") return empty
        val trimmed = rawEvalResult.trim()
        val json = if (trimmed.startsWith("\"")) {
            JsonCursor(trimmed).parseString() ?: return empty
        } else trimmed
        val cur = JsonCursor(json)
        cur.skipWs()
        if (cur.pos >= json.length || json[cur.pos] != '{') {
            return empty.copy(items = decodeExtractedJsonStrings(rawEvalResult))
        }
        cur.pos++
        var items: List<String> = emptyList()
        var htmlLang = ""
        var crossOriginIframes = 0
        var sameOriginIframes = 0
        var truncated = false
        var hasDynamicPending = false
        while (cur.pos < json.length) {
            cur.skipWs()
            if (cur.pos >= json.length || json[cur.pos] == '}') break
            val key = cur.parseString() ?: break
            cur.skipWs()
            if (cur.pos < json.length && json[cur.pos] == ':') cur.pos++
            when (key) {
                "items" -> items = cur.parseStringArray()
                "htmlLang" -> htmlLang = cur.parseString().orEmpty()
                "crossOriginIframes" -> crossOriginIframes = cur.parseIntOrDefault(0).coerceAtLeast(0)
                "sameOriginIframes" -> sameOriginIframes = cur.parseIntOrDefault(0).coerceAtLeast(0)
                "truncated" -> truncated = cur.parseBooleanOrDefault(false)
                "hasDynamicPending" -> hasDynamicPending = cur.parseBooleanOrDefault(false)
                else -> if (!cur.skipValue()) break
            }
            cur.skipWs()
            if (cur.pos < json.length && json[cur.pos] == ',') cur.pos++
        }
        return DomTextNodeBatch(
            items = items,
            htmlLangHint = htmlLang,
            inaccessibleIframeCount = crossOriginIframes,
            sameOriginIframeCount = sameOriginIframes,
            truncated = truncated,
            hasDynamicPending = hasDynamicPending
        )
    }

    fun decodeDynamicNodesPayload(rawEvalResult: String?): Pair<Int, List<String>> {
        if (rawEvalResult.isNullOrBlank() || rawEvalResult == "null") return 0 to emptyList()
        val trimmed = rawEvalResult.trim()
        val json = if (trimmed.startsWith("\"")) {
            JsonCursor(trimmed).parseString() ?: return 0 to emptyList()
        } else trimmed
        val cur = JsonCursor(json)
        cur.skipWs()
        if (cur.pos >= json.length || json[cur.pos] != '{') return 0 to emptyList()
        cur.pos++
        var startIndex = 0
        var items: List<String> = emptyList()
        while (cur.pos < json.length) {
            cur.skipWs()
            if (cur.pos >= json.length || json[cur.pos] == '}') break
            val key = cur.parseString() ?: break
            cur.skipWs()
            if (cur.pos < json.length && json[cur.pos] == ':') cur.pos++
            when (key) {
                "startIndex" -> startIndex = cur.parseIntOrDefault(0).coerceAtLeast(0)
                "items" -> items = cur.parseStringArray()
                else -> if (!cur.skipValue()) break
            }
            cur.skipWs()
            if (cur.pos < json.length && json[cur.pos] == ',') cur.pos++
        }
        return startIndex to items
    }

    fun parseGtxJsonResponse(json: String): Pair<String, String>? {
        if (json.isBlank()) return null
        NativeBridge.parseTranslateResponse(json)?.let { return it }
        val cur = JsonCursor(json)
        cur.skipWs()
        if (cur.pos >= json.length || json[cur.pos] != '[') return null
        cur.pos++

        val sb = StringBuilder()
        var detected = ""
        var rootIdx = 0

        while (cur.pos < json.length) {
            cur.skipWs()
            if (cur.pos >= json.length || json[cur.pos] == ']') break
            when (rootIdx) {
                0 -> {
                    if (json[cur.pos] == '[') {
                        cur.pos++
                        while (cur.pos < json.length) {
                            cur.skipWs()
                            if (cur.pos >= json.length) break
                            if (json[cur.pos] == ']') { cur.pos++; break }
                            if (json[cur.pos] == '[') {
                                cur.pos++
                                cur.skipWs()
                                if (cur.pos < json.length && json[cur.pos] == '"') {
                                    cur.parseString()?.let { sb.append(it) }
                                }
                                while (cur.pos < json.length) {
                                    cur.skipWs()
                                    if (cur.pos >= json.length) break
                                    if (json[cur.pos] == ']') { cur.pos++; break }
                                    if (json[cur.pos] == ',') { cur.pos++; continue }
                                    if (!cur.skipValue()) break
                                }
                            } else if (!cur.skipValue()) break
                            cur.skipWs()
                            if (cur.pos < json.length && json[cur.pos] == ',') cur.pos++
                        }
                    } else if (!cur.skipValue()) return null
                }
                2 -> {
                    if (json[cur.pos] == '"') {
                        cur.parseString()?.let { detected = normalizeLangCode(it) }
                    } else if (!cur.skipValue()) return null
                }
                else -> if (!cur.skipValue()) return null
            }
            cur.skipWs()
            if (cur.pos < json.length && json[cur.pos] == ',') {
                cur.pos++
                rootIdx++
            }
        }

        val text = sb.toString()
        if (text.isEmpty()) return null
        return (detected.ifEmpty { "auto" }) to text
    }

    fun decodeExtractedJsonStrings(rawEvalResult: String?): List<String> {
        if (rawEvalResult.isNullOrBlank() || rawEvalResult == "null") return emptyList()
        val trimmed = rawEvalResult.trim()
        val arrayText = if (trimmed.startsWith("\"")) {
            JsonCursor(trimmed).parseString() ?: return emptyList()
        } else {
            trimmed
        }
        return JsonCursor(arrayText).parseStringArray()
    }

    /**
     * Lightweight, zero-dependency language hint detector using dominant Unicode scripts,
     * the page's `<html lang>` attribute, and a small Indonesian/English stopword check.
     * Returns `"auto"` when confidence is low so online endpoints perform full detection.
     */
    fun detectSourceLangHint(sampleText: String, htmlLangHint: String = ""): String {
        val sample = sampleText.take(1200)
        var hiraganaKatakana = 0
        var hangul = 0
        var cjk = 0
        var arabic = 0
        var cyrillic = 0
        var devanagari = 0
        var thai = 0
        var latin = 0

        for (ch in sample) {
            when (ch.code) {
                in 0x3040..0x30FF -> hiraganaKatakana++
                in 0xAC00..0xD7AF, in 0x1100..0x11FF -> hangul++
                in 0x4E00..0x9FFF -> cjk++
                in 0x0600..0x06FF -> arabic++
                in 0x0400..0x04FF -> cyrillic++
                in 0x0900..0x097F -> devanagari++
                in 0x0E00..0x0E7F -> thai++
                in 0x0041..0x005A, in 0x0061..0x007A, in 0x00C0..0x024F -> latin++
            }
        }

        val totalLetters = hiraganaKatakana + hangul + cjk + arabic + cyrillic + devanagari + thai + latin
        if (totalLetters >= 4) {
            if (hiraganaKatakana >= 2 && (hiraganaKatakana + cjk) * 3 >= totalLetters) return "ja"
            if (hangul >= 2 && hangul * 3 >= totalLetters) return "ko"
            if (cjk >= 2 && cjk * 3 >= totalLetters) return "zh-CN"
            if (arabic >= 3 && arabic * 2 >= totalLetters) return "ar"
            if (cyrillic >= 3 && cyrillic * 2 >= totalLetters) return "ru"
            if (devanagari >= 3 && devanagari * 2 >= totalLetters) return "hi"
            if (thai >= 3 && thai * 2 >= totalLetters) return "th"
        }

        val normalizedHint = normalizeLangCode(htmlLangHint)
        if (normalizedHint != "auto" && normalizedHint.length in 2..5) {
            return normalizedHint
        }

        if (latin >= 12) {
            val tokens = sample.lowercase().split(Regex("[^a-z]+")).filter { it.length >= 2 }
            if (tokens.size >= 4) {
                val idWords = setOf(
                    "yang", "dan", "di", "ke", "dari", "ini", "itu", "untuk", "dengan", "tidak",
                    "adalah", "pada", "juga", "bisa", "akan", "sudah", "atau", "kami", "anda", "saya",
                    "bahasa", "halaman", "berita", "selamat", "terima", "kasih"
                )
                val enWords = setOf(
                    "the", "and", "of", "to", "in", "is", "that", "for", "with", "on",
                    "are", "as", "by", "this", "from", "have", "not", "be", "or", "your",
                    "you", "can", "will", "page", "more", "about"
                )
                var idHits = 0
                var enHits = 0
                for (t in tokens) {
                    if (t in idWords) idHits++
                    if (t in enWords) enHits++
                }
                if (idHits >= 2 && idHits >= enHits + 2) return "id"
                if (enHits >= 2 && enHits >= idHits + 2) return "en"
            }
        }
        return "auto"
    }

    /**
     * Parses responses from `clients5.google.com/translate_a/t?client=dict-chrome-ex`.
     * Supports both:
     * - Auto-detect mode: `[["Halo","en"],["Dunia","en"]]`
     * - Explicit source mode: `["Halo","Dunia"]`
     */
    fun parseClients5JsonResponse(json: String, expectedCount: Int = -1): Pair<String, List<String>>? {
        if (json.isBlank()) return null
        val cur = JsonCursor(json)
        cur.skipWs()
        if (cur.pos >= json.length || json[cur.pos] != '[') return null
        cur.pos++

        val results = mutableListOf<String>()
        var detected = ""
        while (cur.pos < json.length) {
            cur.skipWs()
            if (cur.pos >= json.length) return null
            if (json[cur.pos] == ']') {
                cur.pos++
                break
            }
            when (json[cur.pos]) {
                '[' -> {
                    cur.pos++
                    cur.skipWs()
                    val text = if (cur.pos < json.length && json[cur.pos] == '"') {
                        cur.parseString() ?: return null
                    } else {
                        return null
                    }
                    cur.skipWs()
                    if (cur.pos < json.length && json[cur.pos] == ',') {
                        cur.pos++
                        cur.skipWs()
                        if (cur.pos < json.length && json[cur.pos] == '"') {
                            val lang = cur.parseString().orEmpty()
                            if (detected.isEmpty() && lang.isNotBlank()) {
                                detected = normalizeLangCode(lang)
                            }
                        } else if (!cur.skipValue()) {
                            return null
                        }
                    }
                    while (cur.pos < json.length) {
                        cur.skipWs()
                        if (cur.pos >= json.length) return null
                        if (json[cur.pos] == ']') { cur.pos++; break }
                        if (json[cur.pos] == ',') { cur.pos++; continue }
                        if (!cur.skipValue()) return null
                    }
                    results.add(text)
                }
                '"' -> {
                    results.add(cur.parseString() ?: return null)
                }
                else -> return null
            }
            cur.skipWs()
            if (cur.pos < json.length && json[cur.pos] == ',') cur.pos++
        }

        if (results.isEmpty()) return null
        if (expectedCount >= 0 && results.size != expectedCount) return null
        return (detected.ifEmpty { "auto" }) to results
    }

    /**
     * Parses responses from MyMemory (`https://api.mymemory.translated.net/get`).
     */
    fun parseMyMemoryJsonResponse(json: String): String? {
        if (json.isBlank()) return null
        val cur = JsonCursor(json)
        cur.skipWs()
        if (cur.pos >= json.length || json[cur.pos] != '{') return null
        cur.pos++

        var translated: String? = null
        var status = 200
        while (cur.pos < json.length) {
            cur.skipWs()
            if (cur.pos >= json.length || json[cur.pos] == '}') break
            val key = cur.parseString() ?: break
            cur.skipWs()
            if (cur.pos < json.length && json[cur.pos] == ':') cur.pos++
            when (key) {
                "responseStatus" -> status = cur.parseIntOrDefault(200)
                "responseData" -> {
                    cur.skipWs()
                    if (cur.pos < json.length && json[cur.pos] == '{') {
                        cur.pos++
                        while (cur.pos < json.length) {
                            cur.skipWs()
                            if (cur.pos >= json.length || json[cur.pos] == '}') {
                                if (cur.pos < json.length && json[cur.pos] == '}') cur.pos++
                                break
                            }
                            val innerKey = cur.parseString() ?: break
                            cur.skipWs()
                            if (cur.pos < json.length && json[cur.pos] == ':') cur.pos++
                            if (innerKey == "translatedText") {
                                translated = cur.parseString()
                            } else if (!cur.skipValue()) {
                                break
                            }
                            cur.skipWs()
                            if (cur.pos < json.length && json[cur.pos] == ',') cur.pos++
                        }
                    } else if (!cur.skipValue()) {
                        break
                    }
                }
                else -> if (!cur.skipValue()) break
            }
            cur.skipWs()
            if (cur.pos < json.length && json[cur.pos] == ',') cur.pos++
        }

        if (status != 200) return null
        val value = translated?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value.startsWith("MYMEMORY WARNING:", ignoreCase = true)) return null
        return unescapeBasicHtmlEntities(value)
    }

    private fun unescapeBasicHtmlEntities(input: String): String =
        input.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&#x27;", "'")

    class TranslationException(
        val reason: TranslationErrorReason,
        override val message: String,
        cause: Throwable? = null
    ) : Exception(message, cause)

    data class BatchTranslateResult(
        val detectedSourceLang: String,
        val translatedItems: List<String>,
        val engineSource: TranslateEngineSource = TranslateEngineSource.ONLINE_GOOGLE
    )

    private enum class OnlineProvider {
        GOOGLE_CLIENTS5,
        GOOGLE_GTX,
        GOOGLE_DICT_SINGLE,
        MYMEMORY
    }

    /**
     * Lightweight online translation engine (zero model downloads, zero API keys).
     * Uses 4-tier failover:
     * 1. `clients5.google.com/translate_a/t` (strict 1:1 JSON array, no newline drift)
     * 2. `translate.googleapis.com/translate_a/single?client=gtx`
     * 3. `translate.googleapis.com/translate_a/single?client=dict-chrome-ex`
     * 4. `api.mymemory.translated.net/get` (independent host backup)
     *
     * Supports coroutine cancellation (aborts active OkHttp calls), bounded LRU cache,
     * deduplication, and provider stickiness within a page translation run.
     */
    suspend fun translateOnline(
        texts: List<String>,
        sourceLang: String,
        targetLang: String,
        htmlLangHint: String = "",
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<BatchTranslateResult> = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) {
            return@withContext Result.success(
                BatchTranslateResult(sourceLang, emptyList(), TranslateEngineSource.CACHE_ONLY)
            )
        }
        val cleanSl = normalizeLangCode(sourceLang)
        val cleanTl = normalizeLangCode(targetLang).let { if (it == "auto") "en" else it }
        val sanitized = texts.map { it.replace('\r', ' ').replace('\n', ' ').trim() }
        val (uniqueItems, mapping) = deduplicate(sanitized)
        val resolvedUnique = Array<String?>(uniqueItems.size) { null }
        val missingIndices = ArrayList<Int>()
        for (i in uniqueItems.indices) {
            val cached = cacheGet(cleanSl, cleanTl, uniqueItems[i])
            if (cached != null) {
                resolvedUnique[i] = cached
            } else {
                missingIndices.add(i)
            }
        }
        if (missingIndices.isEmpty()) {
            val restored = mapping.map { idx -> resolvedUnique[idx] ?: uniqueItems[idx] }
            val hint = if (cleanSl == "auto") {
                detectSourceLangHint(uniqueItems.take(10).joinToString(" "), htmlLangHint)
            } else cleanSl
            return@withContext Result.success(
                BatchTranslateResult(
                    detectedSourceLang = hint.ifEmpty { "auto" },
                    translatedItems = restored,
                    engineSource = TranslateEngineSource.CACHE_ONLY
                )
            )
        }

        val client = SharedHttpPool.client(
            connectTimeoutSecs = 8L,
            readTimeoutSecs = 12L,
            writeTimeoutSecs = 8L,
            retryOnFailure = false
        )

        val missingTexts = missingIndices.map { uniqueItems[it] }
        val batches = buildBatches(missingTexts)
        var detectedSource: String? = if (cleanSl != "auto") cleanSl else null
        var usedBackupHost = false
        var usedGoogleHost = false
        var preferredProviderIdx = 0
        val providers = OnlineProvider.entries
        val fallbackHintLang = if (cleanSl == "auto") {
            detectSourceLangHint(missingTexts.take(12).joinToString(" "), htmlLangHint)
        } else cleanSl

        var doneCount = uniqueItems.size - missingIndices.size
        var cursor = 0
        onProgress(doneCount, uniqueItems.size)

        for (batch in batches) {
            coroutineContext.ensureActive()
            var batchResult: Pair<String, List<String>>? = null
            var batchEngine = TranslateEngineSource.ONLINE_GOOGLE
            var lastError: Throwable? = null

            for (offset in providers.indices) {
                coroutineContext.ensureActive()
                val idx = (preferredProviderIdx + offset) % providers.size
                val provider = providers[idx]
                val res = when (provider) {
                    OnlineProvider.GOOGLE_CLIENTS5 ->
                        translateViaClients5(client, batch, cleanSl, cleanTl)
                    OnlineProvider.GOOGLE_GTX ->
                        translateViaSingleEndpoint(client, "gtx", batch, cleanSl, cleanTl, depth = 0)
                    OnlineProvider.GOOGLE_DICT_SINGLE ->
                        translateViaSingleEndpoint(client, "dict-chrome-ex", batch, cleanSl, cleanTl, depth = 0)
                    OnlineProvider.MYMEMORY -> {
                        val src = (detectedSource ?: fallbackHintLang).takeIf { it != "auto" }
                        if (src == null || src.equals(cleanTl, ignoreCase = true)) {
                            Result.failure(TranslationException(TranslationErrorReason.UNSUPPORTED_LANGUAGE, "Concrete source language required"))
                        } else {
                            translateViaMyMemory(client, batch, src, cleanTl)
                        }
                    }
                }

                if (res.isSuccess) {
                    batchResult = res.getOrThrow()
                    preferredProviderIdx = idx
                    batchEngine = if (provider == OnlineProvider.MYMEMORY) {
                        TranslateEngineSource.ONLINE_BACKUP
                    } else {
                        TranslateEngineSource.ONLINE_GOOGLE
                    }
                    break
                } else {
                    lastError = res.exceptionOrNull()
                }
            }

            if (batchResult == null) {
                return@withContext Result.failure(
                    lastError ?: TranslationException(TranslationErrorReason.NETWORK_UNAVAILABLE, "All translation endpoints failed")
                )
            }

            val (det, translatedBatch) = batchResult
            if (detectedSource == null && det != "auto") {
                detectedSource = det
            }
            if (batchEngine == TranslateEngineSource.ONLINE_BACKUP) usedBackupHost = true
            else usedGoogleHost = true

            for (j in batch.indices) {
                val uniqueIdx = missingIndices[cursor + j]
                val outVal = translatedBatch.getOrElse(j) { uniqueItems[uniqueIdx] }
                resolvedUnique[uniqueIdx] = outVal
                cachePut(cleanSl, cleanTl, uniqueItems[uniqueIdx], outVal)
                if (detectedSource != null && detectedSource != cleanSl) {
                    cachePut(detectedSource, cleanTl, uniqueItems[uniqueIdx], outVal)
                }
            }
            cursor += batch.size
            doneCount += batch.size
            onProgress(doneCount, uniqueItems.size)
        }

        val restored = mapping.map { idx -> resolvedUnique[idx] ?: uniqueItems[idx] }
        val finalEngine = when {
            usedGoogleHost -> TranslateEngineSource.ONLINE_GOOGLE
            usedBackupHost -> TranslateEngineSource.ONLINE_BACKUP
            else -> TranslateEngineSource.CACHE_ONLY
        }
        Result.success(
            BatchTranslateResult(
                detectedSourceLang = detectedSource ?: fallbackHintLang.ifEmpty { "auto" },
                translatedItems = restored,
                engineSource = finalEngine
            )
        )
    }

    suspend fun translateStrings(
        texts: List<String>,
        sourceLang: String,
        targetLang: String
    ): Result<BatchTranslateResult> = translateOnline(texts, sourceLang, targetLang)

    private fun buildBatches(items: List<String>): List<List<String>> {
        val batches = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var currentChars = 0
        for (item in items) {
            if (current.isNotEmpty() &&
                (current.size >= MAX_BATCH_ITEMS || currentChars + item.length + 1 > MAX_BATCH_CHARS)
            ) {
                batches.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(item)
            currentChars += item.length + 1
        }
        if (current.isNotEmpty()) batches.add(current)
        return batches
    }

    private suspend fun executeCancellable(client: okhttp3.OkHttpClient, request: Request): String =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (!cont.isActive) return
                        when {
                            resp.code == 429 -> cont.resumeWithException(
                                TranslationException(TranslationErrorReason.RATE_LIMITED, "HTTP 429 rate limited")
                            )
                            !resp.isSuccessful -> cont.resumeWithException(
                                TranslationException(TranslationErrorReason.HTTP_ERROR, "HTTP ${resp.code}")
                            )
                            else -> {
                                val body = resp.body?.string().orEmpty()
                                cont.resume(body)
                            }
                        }
                    }
                }
            })
        }

    private suspend fun executeMapped(client: okhttp3.OkHttpClient, request: Request): Result<String> {
        return try {
            Result.success(executeCancellable(client, request))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (te: TranslationException) {
            Result.failure(te)
        } catch (t: Throwable) {
            val reason = if (t is java.net.SocketTimeoutException) {
                TranslationErrorReason.TIMEOUT
            } else {
                TranslationErrorReason.NETWORK_UNAVAILABLE
            }
            Result.failure(TranslationException(reason, t.message ?: "Network error", t))
        }
    }

    private suspend fun translateViaClients5(
        client: okhttp3.OkHttpClient,
        batch: List<String>,
        sourceLang: String,
        targetLang: String
    ): Result<Pair<String, List<String>>> {
        coroutineContext.ensureActive()
        if (batch.isEmpty()) return Result.success(sourceLang to emptyList())

        val url = "https://clients5.google.com/translate_a/t".toHttpUrl().newBuilder()
            .addQueryParameter("client", "dict-chrome-ex")
            .addQueryParameter("sl", sourceLang)
            .addQueryParameter("tl", targetLang)
            .build()

        val form = FormBody.Builder()
        for (item in batch) {
            form.add("q", item)
        }
        val request = Request.Builder()
            .url(url)
            .post(form.build())
            .header("User-Agent", TRANSLATE_UA)
            .build()

        val bodyString = executeMapped(client, request).getOrElse { return Result.failure(it) }
        val parsed = parseClients5JsonResponse(bodyString, expectedCount = batch.size)
            ?: return Result.failure(
                TranslationException(TranslationErrorReason.INVALID_RESPONSE, "Invalid clients5 response")
            )
        val cleaned = parsed.second.mapIndexed { idx, value ->
            value.replace('\n', ' ').trim().ifEmpty { batch[idx] }
        }
        return Result.success(parsed.first to cleaned)
    }

    private suspend fun translateViaSingleEndpoint(
        client: okhttp3.OkHttpClient,
        clientParam: String,
        chunk: List<String>,
        sourceLang: String,
        targetLang: String,
        depth: Int
    ): Result<Pair<String, List<String>>> {
        coroutineContext.ensureActive()
        if (chunk.isEmpty()) return Result.success(sourceLang to emptyList())
        if (chunk.all { it.isEmpty() }) return Result.success(sourceLang to chunk)

        val payload = chunk.joinToString("\n")
        val url = "https://translate.googleapis.com/translate_a/single".toHttpUrl().newBuilder()
            .addQueryParameter("client", clientParam)
            .addQueryParameter("sl", sourceLang)
            .addQueryParameter("tl", targetLang)
            .addQueryParameter("dt", "t")
            .build()

        val request = Request.Builder()
            .url(url)
            .post(FormBody.Builder().add("q", payload).build())
            .header("User-Agent", TRANSLATE_UA)
            .build()

        val bodyString = executeMapped(client, request).getOrElse { return Result.failure(it) }
        val parsed = parseGtxJsonResponse(bodyString)
            ?: return Result.failure(
                TranslationException(TranslationErrorReason.INVALID_RESPONSE, "Invalid translation response")
            )

        if (chunk.size == 1) {
            return Result.success(parsed.first to listOf(parsed.second.replace('\n', ' ').trim().ifEmpty { chunk[0] }))
        }

        val splitLines = parsed.second.trimEnd('\n').split('\n')
        if (splitLines.size == chunk.size) {
            val cleaned = splitLines.mapIndexed { idx, line -> line.trim().ifEmpty { chunk[idx] } }
            return Result.success(parsed.first to cleaned)
        }

        // Strict bisect cap (max depth 2) to prevent request explosions and HTTP 429 rate-limits.
        if (depth >= 2) {
            return Result.failure(
                TranslationException(TranslationErrorReason.INVALID_RESPONSE, "Line count mismatch")
            )
        }

        val mid = chunk.size / 2
        val left = translateViaSingleEndpoint(client, clientParam, chunk.subList(0, mid), sourceLang, targetLang, depth + 1)
            .getOrElse { return Result.failure(it) }
        val right = translateViaSingleEndpoint(client, clientParam, chunk.subList(mid, chunk.size), sourceLang, targetLang, depth + 1)
            .getOrElse { return Result.failure(it) }

        val detected = if (left.first != "auto") left.first else right.first
        return Result.success(detected to (left.second + right.second))
    }

    private suspend fun translateViaMyMemory(
        client: okhttp3.OkHttpClient,
        batch: List<String>,
        sourceLang: String,
        targetLang: String
    ): Result<Pair<String, List<String>>> {
        coroutineContext.ensureActive()
        if (batch.isEmpty()) return Result.success(sourceLang to emptyList())
        if (batch.size > MAX_MYMEMORY_ITEMS_PER_BATCH) {
            // Avoid hammering public MyMemory quota on oversized batches; split sequentially into tiny calls.
            val combined = ArrayList<String>(batch.size)
            var idx = 0
            while (idx < batch.size) {
                val end = minOf(idx + MAX_MYMEMORY_ITEMS_PER_BATCH, batch.size)
                val part = translateViaMyMemory(client, batch.subList(idx, end), sourceLang, targetLang)
                    .getOrElse { return Result.failure(it) }
                combined.addAll(part.second)
                idx = end
            }
            return Result.success(sourceLang to combined)
        }

        val out = ArrayList<String>(batch.size)
        for (item in batch) {
            coroutineContext.ensureActive()
            if (item.isBlank()) {
                out.add(item)
                continue
            }
            val truncated = if (item.length > 480) item.take(480) else item
            val url = "https://api.mymemory.translated.net/get".toHttpUrl().newBuilder()
                .addQueryParameter("q", truncated)
                .addQueryParameter("langpair", "$sourceLang|$targetLang")
                .build()
            val request = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", TRANSLATE_UA)
                .build()
            val bodyString = executeMapped(client, request).getOrElse { return Result.failure(it) }
            val translated = parseMyMemoryJsonResponse(bodyString)
                ?: return Result.failure(
                    TranslationException(TranslationErrorReason.RATE_LIMITED, "MyMemory quota or invalid response")
                )
            out.add(translated)
        }
        return Result.success(sourceLang to out)
    }
}
