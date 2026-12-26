package com.example.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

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

data class TabTranslationState(
    val barVisible: Boolean = false,
    val status: TranslateStatus = TranslateStatus.IDLE,
    val sourceLangCode: String = "auto",
    val targetLangCode: String = "id",
    val detectedSourceCode: String? = null,
    val errorMessage: String? = null,
    val translatedNodeCount: Int = 0
)

/**
 * Lightweight, Chrome-style in-place DOM webpage translator backed by SharedHttpPool
 * and rust_core's zero-allocation GTX JSON parser (with pure-Kotlin fallback).
 */
object PageTranslator {

    private const val MAX_BATCH_ITEMS = 24
    private const val MAX_BATCH_CHARS = 2000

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
            "auto" -> "auto"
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
     * Extracts translatable text nodes from the live DOM without mutating page state.
     * Reuses stored original strings when re-translating to a different language.
     * Returns JSON array of original strings (trimmed).
     */
    const val EXTRACT_TEXT_NODES_JS: String = """
        (function() {
            try {
                if (!document.body) return "[]";
                var skipTags = {
                    "SCRIPT": 1, "STYLE": 1, "NOSCRIPT": 1, "TEXTAREA": 1,
                    "INPUT": 1, "SELECT": 1, "OPTION": 1, "CODE": 1,
                    "PRE": 1, "SVG": 1, "CANVAS": 1, "VIDEO": 1, "AUDIO": 1
                };
                var letterRe = /[A-Za-z\u00C0-\u024F\u0400-\u04FF\u0600-\u06FF\u0900-\u097F\u0E00-\u0E7F\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF]/;
                if (!Array.isArray(window.__rwTrStore)) {
                    window.__rwTrStore = [];
                }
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
                    if (payload.length >= 450 || totalChars >= 40000) break;
                    var parent = node.parentElement;
                    if (!parent) continue;
                    var blocked = false;
                    var cur = parent;
                    var hops = 0;
                    while (cur && hops < 5) {
                        if (skipTags[cur.tagName] || cur.isContentEditable) {
                            blocked = true;
                            break;
                        }
                        if (cur.getAttribute && (cur.getAttribute("translate") === "no" || (cur.className && typeof cur.className === "string" && cur.className.indexOf("notranslate") !== -1))) {
                            blocked = true;
                            break;
                        }
                        cur = cur.parentElement;
                        hops++;
                    }
                    if (blocked) continue;

                    var prev = existingMap ? existingMap.get(node) : null;
                    var rawVal = prev ? prev.orig : node.nodeValue;
                    if (!rawVal) continue;
                    var trimmed = rawVal.trim();
                    if (trimmed.length < 2 || trimmed.length > 1800) continue;
                    if (!letterRe.test(trimmed)) continue;
                    if (/^https?:\/\/\S+$/i.test(trimmed)) continue;

                    var leadMatch = rawVal.match(/^\s*/);
                    var trailMatch = rawVal.match(/\s*$/);
                    freshStore.push({
                        node: node,
                        orig: rawVal,
                        lead: leadMatch ? leadMatch[0] : "",
                        trail: trailMatch ? trailMatch[0] : ""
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

    fun buildApplyTranslationsJs(translations: List<String>): String {
        val jsonArray = translations.joinToString(prefix = "[", postfix = "]", separator = ",") {
            encodeJsonString(it)
        }
        return """
            (function() {
                try {
                    var list = $jsonArray;
                    var store = window.__rwTrStore;
                    if (!Array.isArray(store) || !Array.isArray(list)) return 0;
                    var count = Math.min(store.length, list.length);
                    var applied = 0;
                    for (var i = 0; i < count; i++) {
                        var entry = store[i];
                        var text = list[i];
                        if (entry && entry.node && typeof text === "string" && text.length > 0) {
                            entry.node.nodeValue = (entry.lead || "") + text + (entry.trail || "");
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

    const val RESTORE_ORIGINALS_JS: String = """
        (function() {
            try {
                var store = window.__rwTrStore;
                if (!Array.isArray(store)) return 0;
                var restored = 0;
                for (var i = 0; i < store.length; i++) {
                    var entry = store[i];
                    if (entry && entry.node && typeof entry.orig === "string") {
                        entry.node.nodeValue = entry.orig;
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
        val cur = JsonCursor(arrayText)
        cur.skipWs()
        if (cur.pos >= arrayText.length || arrayText[cur.pos] != '[') return emptyList()
        cur.pos++
        val items = mutableListOf<String>()
        while (cur.pos < arrayText.length) {
            cur.skipWs()
            if (cur.pos >= arrayText.length) break
            if (arrayText[cur.pos] == ']') break
            if (arrayText[cur.pos] == '"') {
                items.add(cur.parseString() ?: break)
            } else if (!cur.skipValue()) {
                break
            }
            cur.skipWs()
            if (cur.pos < arrayText.length && arrayText[cur.pos] == ',') {
                cur.pos++
            }
        }
        return items
    }

    data class BatchTranslateResult(
        val detectedSourceLang: String,
        val translatedItems: List<String>
    )

    suspend fun translateStrings(
        texts: List<String>,
        sourceLang: String,
        targetLang: String
    ): Result<BatchTranslateResult> = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) {
            return@withContext Result.success(BatchTranslateResult(sourceLang, emptyList()))
        }
        val cleanSl = normalizeLangCode(sourceLang)
        val cleanTl = normalizeLangCode(targetLang).let { if (it == "auto") "en" else it }
        val sanitizedInputs = texts.map { it.replace('\r', ' ').replace('\n', ' ').trim() }

        val client = SharedHttpPool.client(
            connectTimeoutSecs = 8L,
            readTimeoutSecs = 12L,
            writeTimeoutSecs = 8L,
            retryOnFailure = true
        )

        val chunks = buildBatches(sanitizedInputs)
        val out = ArrayList<String>(sanitizedInputs.size)
        var detectedSource: String? = null

        for (chunk in chunks) {
            val res = translateChunkWithBisect(client, chunk, cleanSl, cleanTl)
            if (res.isFailure) {
                return@withContext Result.failure(res.exceptionOrNull() ?: IllegalStateException("Translation failed"))
            }
            val pair = res.getOrThrow()
            if (detectedSource == null && pair.first != "auto") {
                detectedSource = pair.first
            }
            out.addAll(pair.second)
        }

        Result.success(
            BatchTranslateResult(
                detectedSourceLang = detectedSource ?: if (cleanSl == "auto") "en" else cleanSl,
                translatedItems = out
            )
        )
    }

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
        if (current.isNotEmpty()) {
            batches.add(current)
        }
        return batches
    }

    private fun translateChunkWithBisect(
        client: okhttp3.OkHttpClient,
        chunk: List<String>,
        sourceLang: String,
        targetLang: String
    ): Result<Pair<String, List<String>>> {
        if (chunk.isEmpty()) return Result.success(sourceLang to emptyList())
        if (chunk.all { it.isEmpty() }) return Result.success(sourceLang to chunk)

        val payload = chunk.joinToString("\n")
        val url = "https://translate.googleapis.com/translate_a/single".toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", sourceLang)
            .addQueryParameter("tl", targetLang)
            .addQueryParameter("dt", "t")
            .build()

        val form = FormBody.Builder()
            .add("q", payload)
            .build()

        val request = Request.Builder()
            .url(url)
            .post(form)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .build()

        val bodyString = try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException("Translate HTTP ${resp.code}"))
                }
                resp.body?.string().orEmpty()
            }
        } catch (t: Throwable) {
            return Result.failure(t)
        }

        val parsed = parseGtxJsonResponse(bodyString)
            ?: return Result.failure(IllegalStateException("Invalid translation response"))

        if (chunk.size == 1) {
            return Result.success(parsed.first to listOf(parsed.second.replace('\n', ' ').trim().ifEmpty { chunk[0] }))
        }

        val splitLines = parsed.second.trimEnd('\n').split('\n')
        if (splitLines.size == chunk.size) {
            val cleaned = splitLines.mapIndexed { idx, line -> line.trim().ifEmpty { chunk[idx] } }
            return Result.success(parsed.first to cleaned)
        }

        // Line count shifted by translator: bisect to preserve exact 1:1 DOM node mapping
        val mid = chunk.size / 2
        val left = translateChunkWithBisect(client, chunk.subList(0, mid), sourceLang, targetLang)
            .getOrElse { return Result.failure(it) }
        val right = translateChunkWithBisect(client, chunk.subList(mid, chunk.size), sourceLang, targetLang)
            .getOrElse { return Result.failure(it) }

        val detected = if (left.first != "auto") left.first else right.first
        return Result.success(detected to (left.second + right.second))
    }
}
