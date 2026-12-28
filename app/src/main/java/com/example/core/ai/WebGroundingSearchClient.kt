package com.example.core.ai

import android.util.Log
import com.example.core.AppLanguage
import com.example.core.SharedHttpPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "WebGroundingSearch"
private const val SEARCH_TIMEOUT_MS = 6_500L
private const val MAX_GROUNDED_SOURCES = 5
private const val USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

data class WebGroundingResult(
    val sources: List<AiSource>,
    val contextBlock: String,
    val providerUsed: String
)

/**
 * Lightweight, memory-lean live web search grounding fallback used when Firebase's built-in
 * Google Search Grounding tool is unavailable on Spark/free plans or hits quota limits.
 *
 * All retrieved URLs pass through [AiCoreEngine.validateSourceUrl] and all snippet text is
 * redacted and wrapped inside `<untrusted_webpage_data>` tags to prevent prompt injection.
 */
object WebGroundingSearchClient {

    private val searchClient: OkHttpClient by lazy {
        SharedHttpPool.client(
            connectTimeoutSecs = 4L,
            readTimeoutSecs = 5L,
            writeTimeoutSecs = 4L,
            followRedirects = true,
            retryOnFailure = true
        )
    }

    suspend fun search(
        query: String,
        language: AppLanguage,
        fetcher: (suspend (String) -> String?)? = null
    ): WebGroundingResult {
        val cleanQuery = query.trim().replace(Regex("\\s+"), " ").take(240)
        if (cleanQuery.isBlank()) {
            return WebGroundingResult(emptyList(), "", "")
        }

        val httpGet: suspend (String) -> String? = fetcher ?: { url -> fetchText(url) }
        val encoded = withContext(Dispatchers.IO) { URLEncoder.encode(cleanQuery, "UTF-8") }

        val hl = if (language == AppLanguage.INDONESIAN) "id" else "en-US"
        val gl = if (language == AppLanguage.INDONESIAN) "ID" else "US"
        val ceid = if (language == AppLanguage.INDONESIAN) "ID:id" else "US:en"
        val setLang = if (language == AppLanguage.INDONESIAN) "id" else "en"
        val ddgRegion = if (language == AppLanguage.INDONESIAN) "id-id" else "wt-wt"
        val wikiLang = if (language == AppLanguage.INDONESIAN) "id" else "en"

        val candidates = mutableListOf<AiSource>()
        val providersUsed = mutableListOf<String>()

        withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
            coroutineScope {
                val bingJob = async {
                    val xml = httpGet("https://www.bing.com/search?q=$encoded&format=rss&setlang=$setLang")
                    if (!xml.isNullOrBlank()) parseRssItems(xml, sourceLabel = "Bing") else emptyList()
                }
                val ddgJob = async {
                    val html = httpGet("https://lite.duckduckgo.com/lite/?q=$encoded&kl=$ddgRegion")
                    if (!html.isNullOrBlank()) parseDuckDuckGoLite(html) else emptyList()
                }
                val newsJob = async {
                    if (isFreshOrNewsQuery(cleanQuery)) {
                        val xml = httpGet("https://news.google.com/rss/search?q=$encoded&hl=$hl&gl=$gl&ceid=$ceid")
                        if (!xml.isNullOrBlank()) parseRssItems(xml, sourceLabel = "Google News") else emptyList()
                    } else {
                        emptyList()
                    }
                }

                val bing = bingJob.await()
                val ddg = ddgJob.await()
                val news = newsJob.await()

                if (news.isNotEmpty()) {
                    candidates.addAll(news.take(3))
                    providersUsed.add("GoogleNews")
                }
                if (ddg.isNotEmpty()) {
                    candidates.addAll(ddg.take(3))
                    providersUsed.add("DuckDuckGo")
                }
                if (bing.isNotEmpty()) {
                    candidates.addAll(bing.take(3))
                    providersUsed.add("Bing")
                }

                // Always keep Wikipedia Search API as ultra-reliable zero-captcha fallback
                if (candidates.size < 2) {
                    val wikiJson = httpGet(
                        "https://$wikiLang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&format=json&utf8=1&srlimit=3"
                    )
                    if (!wikiJson.isNullOrBlank()) {
                        val wikiItems = parseWikipediaSearchJson(wikiJson, wikiLang)
                        if (wikiItems.isNotEmpty()) {
                            candidates.addAll(wikiItems)
                            providersUsed.add("Wikipedia")
                        }
                    }
                }
            }
        }

        val (_, validatedSources) = AiCoreEngine.validateAndDedupeSources(
            rawSources = candidates,
            groundingRequested = true,
            maxSources = MAX_GROUNDED_SOURCES
        )
        if (validatedSources.isEmpty()) {
            return WebGroundingResult(emptyList(), "", "")
        }

        val contextBlock = buildSanitizedWebContextBlock(cleanQuery, validatedSources)
        return WebGroundingResult(
            sources = validatedSources,
            contextBlock = contextBlock,
            providerUsed = providersUsed.distinct().joinToString("+")
        )
    }

    fun augmentPromptWithWebResults(
        userPrompt: String,
        webResult: WebGroundingResult,
        language: AppLanguage
    ): String {
        if (webResult.sources.isEmpty() || webResult.contextBlock.isBlank()) {
            return userPrompt
        }
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return if (language == AppLanguage.INDONESIAN) {
            """
            Tanggal hari ini: $dateStr
            Permintaan pengguna: $userPrompt

            Berikut hasil pencarian web langsung yang telah disanitasi. Gunakan informasi faktual di bawah untuk menjawab secara akurat dan terkini, dan jangan mengarang URL di luar sumber yang tersedia.
            ${webResult.contextBlock}
            """.trimIndent()
        } else {
            """
            Today's date: $dateStr
            User query: $userPrompt

            Below are sanitized live web search snippets. Use them for up-to-date factual grounding and never invent URLs outside these sources.
            ${webResult.contextBlock}
            """.trimIndent()
        }
    }

    internal fun isFreshOrNewsQuery(query: String): Boolean {
        val lower = query.lowercase()
        val markers = listOf(
            "hari ini", "terbaru", "terkini", "berita", "kabar", "sekarang", "minggu ini",
            "bulan ini", "tahun ini", "rilis", "update", "skor", "hasil", "harga",
            "today", "latest", "recent", "news", "current", "now", "this week", "this year",
            "2025", "2026", "2027"
        )
        return markers.any { it in lower }
    }

    private suspend fun fetchText(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/rss+xml, application/xml, text/html, application/json;q=0.9")
                .header("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")
                .build()
            searchClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body ?: return@withContext null
                // Cap read size to 160 KB to keep RAM tiny on 3-4 GB devices
                val bytes = body.byteStream().use { stream ->
                    val buf = ByteArray(8192)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (total < 160 * 1024) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                    out.toString("UTF-8")
                }
                bytes
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Web grounding fetch skipped for $url: ${e.message}")
            null
        }
    }

    private val RSS_ITEM_REGEX = Regex("<item\\b[^>]*>([\\s\\S]*?)</item>", RegexOption.IGNORE_CASE)
    private val TITLE_REGEX = Regex("<title\\b[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
    private val LINK_REGEX = Regex("<link\\b[^>]*>([\\s\\S]*?)</link>", RegexOption.IGNORE_CASE)
    private val DESC_REGEX = Regex("<description\\b[^>]*>([\\s\\S]*?)</description>", RegexOption.IGNORE_CASE)
    private val PUB_DATE_REGEX = Regex("<pubDate\\b[^>]*>([\\s\\S]*?)</pubDate>", RegexOption.IGNORE_CASE)

    internal fun parseRssItems(xml: String, sourceLabel: String = ""): List<AiSource> {
        val out = mutableListOf<AiSource>()
        for (match in RSS_ITEM_REGEX.findAll(xml)) {
            if (out.size >= 5) break
            val block = match.groupValues[1]
            val rawTitle = unwrapCdata(TITLE_REGEX.find(block)?.groupValues?.getOrNull(1).orEmpty())
            val rawLink = unwrapCdata(LINK_REGEX.find(block)?.groupValues?.getOrNull(1).orEmpty())
            val rawDesc = unwrapCdata(DESC_REGEX.find(block)?.groupValues?.getOrNull(1).orEmpty())
            val pubDate = unwrapCdata(PUB_DATE_REGEX.find(block)?.groupValues?.getOrNull(1).orEmpty())

            val cleanTitle = AiCoreEngine.stripHtml(rawTitle).trim()
            val cleanLink = AiCoreEngine.stripHtml(rawLink).trim()
            if (cleanTitle.isBlank() || cleanLink.isBlank()) continue
            val lowerLink = cleanLink.lowercase()
            if ("bing.com/aclick" in lowerLink || "duckduckgo.com/y.js" in lowerLink) continue

            val cleanSnippet = AiCoreEngine.stripHtml(rawDesc).trim()
            val fullSnippet = buildString {
                if (cleanSnippet.isNotBlank()) append(cleanSnippet)
                if (pubDate.isNotBlank()) {
                    if (isNotEmpty()) append(" • ")
                    append(pubDate.take(32))
                }
                if (isEmpty() && sourceLabel.isNotBlank()) append(sourceLabel)
            }.take(260)

            out.add(
                AiSource(
                    title = cleanTitle.take(140),
                    url = cleanLink,
                    host = "",
                    snippet = fullSnippet
                )
            )
        }
        return out
    }

    private val DDG_LINK_REGEX = Regex(
        "<a[^>]*class=['\"][^'\"]*result-link[^'\"]*['\"][^>]*href=['\"]([^'\"]+)['\"][^>]*>([\\s\\S]*?)</a>",
        RegexOption.IGNORE_CASE
    )
    private val DDG_LINK_ALT_REGEX = Regex(
        "<a[^>]*href=['\"]([^'\"]+)['\"][^>]*class=['\"][^'\"]*result-link[^'\"]*['\"][^>]*>([\\s\\S]*?)</a>",
        RegexOption.IGNORE_CASE
    )
    private val DDG_SNIPPET_REGEX = Regex(
        "<td[^>]*class=['\"][^'\"]*result-snippet[^'\"]*['\"][^>]*>([\\s\\S]*?)</td>",
        RegexOption.IGNORE_CASE
    )

    internal fun parseDuckDuckGoLite(html: String): List<AiSource> {
        val links = DDG_LINK_REGEX.findAll(html).toList().ifEmpty {
            DDG_LINK_ALT_REGEX.findAll(html).toList()
        }
        if (links.isEmpty()) return emptyList()
        val snippets = DDG_SNIPPET_REGEX.findAll(html).map {
            AiCoreEngine.stripHtml(it.groupValues[1]).trim()
        }.toList()

        val out = mutableListOf<AiSource>()
        links.forEachIndexed { idx, m ->
            if (out.size >= 5) return@forEachIndexed
            val rawHref = m.groupValues[1].trim()
            val resolvedUrl = resolveDuckDuckGoHref(rawHref) ?: return@forEachIndexed
            val title = AiCoreEngine.stripHtml(m.groupValues[2]).trim()
            if (title.isBlank()) return@forEachIndexed
            val snippet = snippets.getOrElse(idx) { "" }.take(260)
            out.add(AiSource(title = title.take(140), url = resolvedUrl, host = "", snippet = snippet))
        }
        return out
    }

    private fun resolveDuckDuckGoHref(rawHref: String): String? {
        val cleaned = rawHref.replace("&amp;", "&").trim()
        if (cleaned.contains("duckduckgo.com/y.js")) return null
        val normalized = if (cleaned.startsWith("//")) "https:$cleaned" else cleaned
        val uddgIndex = normalized.indexOf("uddg=")
        if (uddgIndex >= 0) {
            val encodedTarget = normalized.substring(uddgIndex + 5).substringBefore('&')
            return runCatching { URLDecoder.decode(encodedTarget, "UTF-8") }.getOrNull()
        }
        return normalized
    }

    internal fun parseWikipediaSearchJson(jsonText: String, wikiLang: String): List<AiSource> =
        runCatching {
            val root = JSONObject(jsonText)
            val arr = root.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
            buildList {
                for (i in 0 until minOf(arr.length(), 4)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val title = item.optString("title").trim()
                    if (title.isEmpty()) continue
                    val slug = URLEncoder.encode(title.replace(' ', '_'), "UTF-8").replace("%2F", "/")
                    val url = "https://$wikiLang.wikipedia.org/wiki/$slug"
                    val snippet = AiCoreEngine.stripHtml(item.optString("snippet")).trim().take(240)
                    add(AiSource(title = "$title — Wikipedia", url = url, host = "$wikiLang.wikipedia.org", snippet = snippet))
                }
            }
        }.getOrDefault(emptyList())

    private fun unwrapCdata(raw: String): String {
        val t = raw.trim()
        return if (t.startsWith("<![CDATA[") && t.endsWith("]]>")) {
            t.removePrefix("<![CDATA[").removeSuffix("]]>").trim()
        } else {
            t
        }
    }

    private fun buildSanitizedWebContextBlock(query: String, sources: List<AiSource>): String {
        val combinedBody = buildString {
            sources.forEachIndexed { idx, src ->
                appendLine("[${idx + 1}] ${src.title} (${src.url})")
                if (src.snippet.isNotBlank()) {
                    appendLine(src.snippet)
                }
                appendLine()
            }
        }
        val sanitized = AiCoreEngine.sanitizePageContext(
            title = "Live Web Search: $query",
            url = sources.firstOrNull()?.url.orEmpty(),
            metaDescription = "${sources.size} verified web results",
            content = combinedBody,
            selectedText = "",
            isPrivate = false,
            maxContentChars = 4_500
        )
        return sanitized.formattedBlock
    }
}
