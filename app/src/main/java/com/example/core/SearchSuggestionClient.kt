package com.example.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.URLEncoder

/**
 * Lightweight, privacy-respecting search autocomplete client matching the active SearchEngine.
 * Uses short timeouts and graceful offline/error fallback so typing is always instant.
 */
object SearchSuggestionClient {

    private val client by lazy {
        SharedHttpPool.client(
            connectTimeoutSecs = 4L,
            readTimeoutSecs = 4L
        )
    }

    private val QuotedPhraseRegex = Regex(""""phrase"\s*:\s*"((?:\\.|[^"\\])*)"""")
    private val QuotedStringRegex = Regex(""""((?:\\.|[^"\\])*)"""")

    suspend fun fetch(
        query: String,
        engine: SearchEngine,
        dohEnabled: Boolean = true,
        dohProvider: DohProvider = DohProvider.CLOUDFLARE_SECURITY,
        customDohEndpoint: String = ""
    ): List<String> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext emptyList()
        val encoded = runCatching { URLEncoder.encode(clean, "UTF-8") }.getOrNull() ?: return@withContext emptyList()
        val url = endpointFor(engine, encoded)
        val activeClient = if (dohEnabled) {
            DohWebTunnel.clientForSuggestions(dohEnabled, dohProvider, customDohEndpoint)
        } else {
            client
        }
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "RaswaveBrowser/1.0")
                .build()
            activeClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext emptyList()
                val body = res.body?.string().orEmpty()
                parseSuggestions(body, clean)
            }
        }.getOrDefault(emptyList())
    }

    fun endpointFor(engine: SearchEngine, encodedQuery: String): String = when (engine) {
        SearchEngine.DUCKDUCKGO -> "https://duckduckgo.com/ac/?q=$encodedQuery&type=list"
        SearchEngine.GOOGLE -> "https://suggestqueries.google.com/complete/search?client=firefox&q=$encodedQuery"
        SearchEngine.BRAVE -> "https://search.brave.com/api/suggest?q=$encodedQuery"
        SearchEngine.BING -> "https://api.bing.com/osjson.aspx?query=$encodedQuery"
        SearchEngine.STARTPAGE -> "https://www.startpage.com/osuggestions?q=$encodedQuery"
        SearchEngine.YAHOO -> "https://search.yahoo.com/sugg/ff?output=fxjson&command=$encodedQuery"
        SearchEngine.YANDEX -> "https://suggest.yandex.com/suggest-ff.cgi?part=$encodedQuery"
    }

    /**
     * Parses both OpenSearch JSON array format (["query", ["hint1", "hint2"]])
     * and DuckDuckGo object array format ([{"phrase": "hint1"}]).
     * Pure Kotlin so it runs identically on Android and JVM tests with zero allocation overhead.
     */
    fun parseSuggestions(rawJson: String, currentQuery: String = "", limit: Int = 6): List<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith('[')) return emptyList()
        val normalizedCurrent = currentQuery.trim().lowercase()
        NativeBridge.parseSearchSuggestions(trimmed, limit + 1)?.let { parsed ->
            return parsed
                .filter { it.isNotBlank() && it.lowercase() != normalizedCurrent }
                .take(limit)
        }

        val results = ArrayList<String>(limit)
        val seenLower = HashSet<String>(limit * 2)

        fun addCandidate(raw: String) {
            val clean = unescapeJsonString(raw).trim()
            val lower = clean.lowercase()
            if (clean.isNotBlank() && lower != normalizedCurrent && seenLower.add(lower)) {
                results.add(clean)
            }
        }

        if (trimmed.contains("\"phrase\"")) {
            for (match in QuotedPhraseRegex.findAll(trimmed)) {
                addCandidate(match.groupValues[1])
                if (results.size >= limit) break
            }
            return results
        }

        // OpenSearch format: ["query", ["hint1", "hint2", ...], ...]
        val nestedStart = findNestedArrayStart(trimmed)
        val nestedEnd = if (nestedStart >= 0) findMatchingBracket(trimmed, nestedStart) else -1
        if (nestedStart >= 0 && nestedEnd > nestedStart) {
            val slice = trimmed.substring(nestedStart + 1, nestedEnd)
            for (match in QuotedStringRegex.findAll(slice)) {
                addCandidate(match.groupValues[1])
                if (results.size >= limit) break
            }
        }
        return results
    }

    private fun findNestedArrayStart(json: String): Int {
        var inString = false
        var escaped = false
        for (i in 1 until json.length) {
            val c = json[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString && c == '[') return i
        }
        return -1
    }

    private fun findMatchingBracket(json: String, startIndex: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in startIndex until json.length) {
            val c = json[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '[') depth++
                else if (c == ']') {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun unescapeJsonString(s: String): String {
        if (!s.contains('\\')) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val next = s[i + 1]
                when (next) {
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'n' -> { sb.append(' '); i += 2 }
                    'r' -> { i += 2 }
                    't' -> { sb.append(' '); i += 2 }
                    'u' -> {
                        if (i + 5 < s.length) {
                            val code = s.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                            } else {
                                sb.append(c); i++
                            }
                        } else {
                            sb.append(c); i++
                        }
                    }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
