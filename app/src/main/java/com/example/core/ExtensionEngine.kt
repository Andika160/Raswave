package com.example.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class ExtensionRunAt(val code: String) {
    DOCUMENT_START("document-start"),
    DOCUMENT_END("document-end")
}

data class BrowserExtension(
    val id: String,
    val name: String,
    val version: String = "1.0",
    val author: String = "Raswave",
    val descriptionEn: String = "",
    val descriptionId: String = "",
    val matchPatterns: List<String> = listOf("*://*/*"),
    val runAt: ExtensionRunAt = ExtensionRunAt.DOCUMENT_END,
    val script: String,
    val enabled: Boolean = false,
    val isBuiltIn: Boolean = false
) {
    fun localizedDescription(language: AppLanguage): String = when (language) {
        AppLanguage.INDONESIAN -> descriptionId.ifBlank { descriptionEn }
        AppLanguage.ENGLISH -> descriptionEn.ifBlank { descriptionId }
    }
}

object ExtensionEngine {

    private const val CUSTOM_DIR = "extensions"
    private const val CUSTOM_INDEX_FILE = "custom_extensions.dat"
    private const val ENABLED_STATE_FILE = "enabled_states.dat"
    private const val RECORD_SEP = "\n<<<RASWAVE_EXT_REC>>>\n"
    private const val FIELD_SEP = "\n<<<RASWAVE_EXT_FLD>>>\n"

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    val builtInExtensions: List<BrowserExtension> = listOf(
        BrowserExtension(
            id = "builtin_dark_web",
            name = "Dark Web Reader",
            version = "1.2",
            author = "Raswave Labs",
            descriptionEn = "Applies a comfortable dark theme to bright websites while keeping photos and videos natural.",
            descriptionId = "Menerapkan tema gelap nyaman pada situs terang tanpa merusak warna foto dan video.",
            matchPatterns = listOf("*://*/*"),
            runAt = ExtensionRunAt.DOCUMENT_END,
            enabled = false,
            isBuiltIn = true,
            script = """
                (function() {
                    if (document.getElementById('__rw_dark_css')) return;
                    var style = document.createElement('style');
                    style.id = '__rw_dark_css';
                    style.textContent = 'html{filter:invert(0.9) hue-rotate(180deg);background:#121212!important;} img,video,picture,canvas,iframe{filter:invert(1) hue-rotate(180deg)!important;}';
                    (document.head || document.documentElement).appendChild(style);
                })();
            """.trimIndent()
        ),
        BrowserExtension(
            id = "builtin_cookie_autoclean",
            name = "Cookie Banner Cleaner",
            version = "1.1",
            author = "Raswave Labs",
            descriptionEn = "Automatically hides intrusive cookie consent popups and restores page scrolling.",
            descriptionId = "Otomatis menyembunyikan popup cookie yang mengganggu dan memulihkan scroll halaman.",
            matchPatterns = listOf("*://*/*"),
            runAt = ExtensionRunAt.DOCUMENT_END,
            enabled = false,
            isBuiltIn = true,
            script = """
                (function() {
                    var style = document.getElementById('__rw_cookie_css') || document.createElement('style');
                    style.id = '__rw_cookie_css';
                    style.textContent = '[id*="cookie" i][class*="banner" i],[id*="cookie" i][class*="consent" i],[class*="cookie-banner" i],[class*="cookie-consent" i],#onetrust-banner-sdk,.qc-cmp2-container,.fc-consent-root{display:none!important;} html,body{overflow:auto!important;}';
                    (document.head || document.documentElement).appendChild(style);
                })();
            """.trimIndent()
        ),
        BrowserExtension(
            id = "builtin_force_copy",
            name = "Enable Copy & Pinch Zoom",
            version = "1.0",
            author = "Raswave Labs",
            descriptionEn = "Unlocks text selection, copy/paste, context menu, and pinch-to-zoom on restricted pages.",
            descriptionId = "Membuka blokir pilih teks, salin-tempel, klik tahan, dan zoom cubit di situs yang membatasinya.",
            matchPatterns = listOf("*://*/*"),
            runAt = ExtensionRunAt.DOCUMENT_END,
            enabled = false,
            isBuiltIn = true,
            script = """
                (function() {
                    var style = document.getElementById('__rw_copy_css') || document.createElement('style');
                    style.id = '__rw_copy_css';
                    style.textContent = '*{user-select:text!important;-webkit-user-select:text!important;}';
                    (document.head || document.documentElement).appendChild(style);
                    ['copy','cut','paste','selectstart','contextmenu'].forEach(function(ev){
                        document.addEventListener(ev, function(e){ e.stopPropagation(); }, true);
                    });
                    var vp = document.querySelector('meta[name="viewport"]');
                    if (vp) vp.setAttribute('content', 'width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes');
                })();
            """.trimIndent()
        ),
        BrowserExtension(
            id = "builtin_yt_clean",
            name = "YouTube Clean & Background",
            version = "1.3",
            author = "Raswave Labs",
            descriptionEn = "Hides YouTube Shorts shelves and keeps playback uninterrupted when switching views.",
            descriptionId = "Menyembunyikan rak YouTube Shorts dan menjaga pemutaran video tetap lancar.",
            matchPatterns = listOf("*://*.youtube.com/*", "*://youtube.com/*"),
            runAt = ExtensionRunAt.DOCUMENT_END,
            enabled = false,
            isBuiltIn = true,
            script = """
                (function() {
                    var style = document.getElementById('__rw_yt_css') || document.createElement('style');
                    style.id = '__rw_yt_css';
                    style.textContent = 'ytm-reel-shelf-renderer,ytd-reel-shelf-renderer,ytm-pivot-bar-item-renderer:nth-child(2){display:none!important;}';
                    (document.head || document.documentElement).appendChild(style);
                    try {
                        Object.defineProperty(document, 'hidden', { get: function(){ return false; }, configurable: true });
                        Object.defineProperty(document, 'visibilityState', { get: function(){ return 'visible'; }, configurable: true });
                    } catch(e) {}
                })();
            """.trimIndent()
        ),
        BrowserExtension(
            id = "builtin_video_speed",
            name = "HTML5 Video Speed Control",
            version = "1.0",
            author = "Raswave Labs",
            descriptionEn = "Adds a quick 1x / 1.5x / 2x playback speed badge on web video players.",
            descriptionId = "Menambahkan tombol cepat pengatur kecepatan putar 1x / 1.5x / 2x pada pemutar video web.",
            matchPatterns = listOf("*://*/*"),
            runAt = ExtensionRunAt.DOCUMENT_END,
            enabled = false,
            isBuiltIn = true,
            script = """
                (function() {
                    if (document.getElementById('__rw_vspeed_btn')) return;
                    var attach = function() {
                        var v = document.querySelector('video');
                        if (!v || document.getElementById('__rw_vspeed_btn')) return;
                        var rates = [1, 1.25, 1.5, 2];
                        var idx = 0;
                        var btn = document.createElement('button');
                        btn.id = '__rw_vspeed_btn';
                        btn.textContent = '1x';
                        btn.style.cssText = 'position:fixed;right:12px;top:72px;z-index:2147483647;background:rgba(20,24,36,0.82);color:#fff;border:1px solid rgba(255,255,255,0.28);border-radius:14px;padding:5px 10px;font:600 12px sans-serif;';
                        btn.onclick = function(e) {
                            e.stopPropagation();
                            idx = (idx + 1) % rates.length;
                            var r = rates[idx];
                            document.querySelectorAll('video').forEach(function(el){ el.playbackRate = r; });
                            btn.textContent = r + 'x';
                        };
                        document.body.appendChild(btn);
                    };
                    attach();
                    setTimeout(attach, 1800);
                })();
            """.trimIndent()
        ),
        BrowserExtension(
            id = "builtin_fast_download",
            name = "Link & Download Helper",
            version = "1.0",
            author = "Raswave Labs",
            descriptionEn = "Removes invisible clickjacking overlays and highlights primary download buttons.",
            descriptionId = "Menghapus lapisan iklan tak terlihat dan menyorot tombol unduh utama pada halaman download.",
            matchPatterns = listOf("*://*/*"),
            runAt = ExtensionRunAt.DOCUMENT_END,
            enabled = false,
            isBuiltIn = true,
            script = """
                (function() {
                    document.querySelectorAll('div,a').forEach(function(el){
                        var cs = getComputedStyle(el);
                        if (cs.position === 'fixed' && parseFloat(cs.opacity) === 0 && parseInt(cs.zIndex || '0') > 100) {
                            el.remove();
                        }
                    });
                    document.querySelectorAll('a[href*="download" i],a[href*="mediafire.com" i],button#downloadButton').forEach(function(a){
                        a.style.outline = '2px solid #22c55e';
                    });
                })();
            """.trimIndent()
        )
    )

    fun loadAll(context: Context): List<BrowserExtension> {
        val enabledMap = loadEnabledMap(context)
        val builtIns = builtInExtensions.map { ext ->
            ext.copy(enabled = enabledMap[ext.id] ?: ext.enabled)
        }
        val customs = loadCustomExtensions(context).map { ext ->
            ext.copy(enabled = enabledMap[ext.id] ?: ext.enabled)
        }
        return builtIns + customs
    }

    fun saveEnabledStates(context: Context, extensions: List<BrowserExtension>) {
        runCatching {
            val dir = File(context.filesDir, CUSTOM_DIR).apply { if (!exists()) mkdirs() }
            val text = extensions.joinToString("\n") { "${it.id}=${it.enabled}" }
            File(dir, ENABLED_STATE_FILE).writeText(text)
        }
    }

    fun saveCustomExtensions(context: Context, extensions: List<BrowserExtension>) {
        runCatching {
            val dir = File(context.filesDir, CUSTOM_DIR).apply { if (!exists()) mkdirs() }
            val customOnly = extensions.filter { !it.isBuiltIn }
            val encoded = customOnly.joinToString(RECORD_SEP) { ext ->
                listOf(
                    ext.id,
                    ext.name.replace(FIELD_SEP, " ").replace(RECORD_SEP, " "),
                    ext.version.replace(FIELD_SEP, " ").replace(RECORD_SEP, " "),
                    ext.author.replace(FIELD_SEP, " ").replace(RECORD_SEP, " "),
                    ext.descriptionEn.replace(FIELD_SEP, " ").replace(RECORD_SEP, " "),
                    ext.matchPatterns.joinToString(","),
                    ext.runAt.code,
                    ext.enabled.toString(),
                    ext.script.replace(FIELD_SEP, " ").replace(RECORD_SEP, " ")
                ).joinToString(FIELD_SEP)
            }
            File(dir, CUSTOM_INDEX_FILE).writeText(encoded)
        }
    }

    suspend fun fetchScriptFromUrl(rawUrl: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawUrl.trim()
            require(trimmed.startsWith("https://", true) || trimmed.startsWith("http://", true)) {
                "URL must start with https:// or http://"
            }
            val req = Request.Builder()
                .url(trimmed)
                .header("User-Agent", "Raswave-ExtensionFetcher/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                require(body.isNotBlank()) { "Empty script response" }
                require(body.length <= 512_000) { "Script too large (max 512 KB)" }
                body
            }
        }
    }

    fun parseUserScript(
        rawScript: String,
        fallbackName: String = "Custom Extension",
        id: String = "ext_${UUID.randomUUID().toString().take(8)}"
    ): BrowserExtension {
        NativeBridge.parseUserScript(rawScript, fallbackName)?.let { parsed ->
            return BrowserExtension(
                id = id,
                name = parsed.name,
                version = parsed.version,
                author = "User",
                descriptionEn = parsed.description.ifBlank { "Custom user extension" },
                descriptionId = parsed.description.ifBlank { "Ekstensi skrip kustom pengguna" },
                matchPatterns = parsed.matchPatterns,
                runAt = parsed.runAt,
                script = rawScript.trim(),
                enabled = true,
                isBuiltIn = false
            )
        }
        val lines = rawScript.lines()
        var inHeader = false
        var name = fallbackName.trim().ifBlank { "Custom Extension" }
        var version = "1.0"
        var author = "User"
        var description = ""
        val matches = mutableListOf<String>()
        var runAt = ExtensionRunAt.DOCUMENT_END

        for (line in lines.take(120)) {
            val trimmed = line.trim()
            if (trimmed.contains("==UserScript==")) {
                inHeader = true
                continue
            }
            if (trimmed.contains("==/UserScript==")) {
                break
            }
            if (inHeader && trimmed.startsWith("//")) {
                val meta = trimmed.removePrefix("//").trim()
                when {
                    meta.startsWith("@name") -> {
                        val v = meta.removePrefix("@name").trim()
                        if (v.isNotBlank()) name = v
                    }
                    meta.startsWith("@version") -> {
                        val v = meta.removePrefix("@version").trim()
                        if (v.isNotBlank()) version = v
                    }
                    meta.startsWith("@author") -> {
                        val v = meta.removePrefix("@author").trim()
                        if (v.isNotBlank()) author = v
                    }
                    meta.startsWith("@description") -> {
                        val v = meta.removePrefix("@description").trim()
                        if (v.isNotBlank() && description.isBlank()) description = v
                    }
                    meta.startsWith("@match") -> {
                        val v = meta.removePrefix("@match").trim()
                        if (v.isNotBlank()) matches += v
                    }
                    meta.startsWith("@include") -> {
                        val v = meta.removePrefix("@include").trim()
                        if (v.isNotBlank()) matches += v
                    }
                    meta.startsWith("@run-at") -> {
                        val v = meta.removePrefix("@run-at").trim().lowercase()
                        if (v == "document-start") runAt = ExtensionRunAt.DOCUMENT_START
                    }
                }
            }
        }

        val finalMatches = matches.ifEmpty { listOf("*://*/*") }.distinct()
        return BrowserExtension(
            id = id,
            name = name,
            version = version,
            author = author,
            descriptionEn = description.ifBlank { "Custom user extension" },
            descriptionId = description.ifBlank { "Ekstensi skrip kustom pengguna" },
            matchPatterns = finalMatches,
            runAt = runAt,
            script = rawScript.trim(),
            enabled = true,
            isBuiltIn = false
        )
    }

    fun matchesUrl(patterns: List<String>, url: String): Boolean {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
        if (patterns.isEmpty()) return true
        NativeBridge.matchesUrlPatterns(patterns, url)?.let { return it }
        val lowerUrl = url.lowercase()
        val host = UrlSanitizer.extractHost(lowerUrl)
        return patterns.any { rawPattern ->
            val p = rawPattern.trim().lowercase()
            when {
                p.isEmpty() || p == "*" || p == "*://*/*" || p == "http://*/*" || p == "https://*/*" -> true
                p.contains("://") -> {
                    val scheme = p.substringBefore("://")
                    if (scheme != "*" && !lowerUrl.startsWith("$scheme://")) {
                        false
                    } else {
                        val rest = p.substringAfter("://")
                        val patHost = rest.substringBefore('/')
                        val hostMatched = when {
                            patHost == "*" -> true
                            patHost.startsWith("*.") -> {
                                val base = patHost.removePrefix("*.")
                                host == base || host.endsWith(".$base")
                            }
                            else -> host == patHost
                        }
                        val patPath = rest.substringAfter('/', "*")
                        val urlPath = lowerUrl.substringAfter("://").substringAfter('/', "")
                        hostMatched && (patPath == "*" || patPath.isEmpty() || wildcardMatch(patPath, urlPath))
                    }
                }
                else -> wildcardMatch(p, lowerUrl)
            }
        }
    }

    fun wrapForWebView(ext: BrowserExtension): String {
        val guardKey = "__rw_ext_${ext.id.replace(Regex("[^A-Za-z0-9_]"), "_")}"
        return """
            (function(){
                try {
                    if (window['$guardKey'] === '${ext.version}') return;
                    window['$guardKey'] = '${ext.version}';
                    ${ext.script}
                } catch (_rwErr) {}
            })();
        """.trimIndent()
    }

    private fun wildcardMatch(pattern: String, text: String): Boolean {
        val regexStr = pattern.split('*').joinToString(".*") { Regex.escape(it) }
        return runCatching { Regex("^$regexStr$").matches(text) }.getOrDefault(false)
    }

    private fun loadEnabledMap(context: Context): Map<String, Boolean> {
        val file = File(File(context.filesDir, CUSTOM_DIR), ENABLED_STATE_FILE)
        if (!file.exists()) return emptyMap()
        return runCatching {
            file.readLines()
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) null
                    else line.substring(0, idx) to (line.substring(idx + 1).toBooleanStrictOrNull() ?: false)
                }
                .toMap()
        }.getOrDefault(emptyMap())
    }

    private fun loadCustomExtensions(context: Context): List<BrowserExtension> {
        val file = File(File(context.filesDir, CUSTOM_DIR), CUSTOM_INDEX_FILE)
        if (!file.exists()) return emptyList()
        return runCatching {
            val raw = file.readText()
            if (raw.isBlank()) return emptyList()
            raw.split(RECORD_SEP).mapNotNull { rec ->
                val f = rec.split(FIELD_SEP)
                if (f.size < 9) null
                else BrowserExtension(
                    id = f[0],
                    name = f[1],
                    version = f[2],
                    author = f[3],
                    descriptionEn = f[4],
                    descriptionId = f[4],
                    matchPatterns = f[5].split(',').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("*://*/*") },
                    runAt = if (f[6] == ExtensionRunAt.DOCUMENT_START.code) ExtensionRunAt.DOCUMENT_START else ExtensionRunAt.DOCUMENT_END,
                    enabled = f[7].toBooleanStrictOrNull() ?: true,
                    script = f[8],
                    isBuiltIn = false
                )
            }
        }.getOrDefault(emptyList())
    }
}
