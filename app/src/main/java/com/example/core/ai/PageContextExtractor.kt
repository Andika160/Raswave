package com.example.core.ai

import android.webkit.WebView
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Extracts safe, read-only page context from Raswave's existing WebView using evaluateJavascript.
 * Never reads cookies, passwords, form values, authentication headers, or Private Browsing tabs.
 */
object PageContextExtractor {

    const val EXTRACT_PAGE_CONTEXT_JS: String = """
        (function() {
            try {
                var title = (document.title || "").trim();
                var url = (window.location && window.location.href ? window.location.href : "").trim();
                var metaEl = document.querySelector('meta[name="description"], meta[property="og:description"]');
                var meta = metaEl && metaEl.getAttribute ? (metaEl.getAttribute("content") || "").trim() : "";
                var sel = "";
                try {
                    if (window.getSelection) sel = String(window.getSelection().toString() || "").trim();
                } catch (e) {}
                var root = document.querySelector("article, main, [role='main']") || document.body;
                var text = "";
                if (root) {
                    var clone = root.cloneNode(true);
                    var blocked = clone.querySelectorAll(
                        "script, style, noscript, svg, iframe, object, form, input, textarea, select, option, button, nav, footer, aside, [type='password'], [autocomplete*='cc-'], [contenteditable='true']"
                    );
                    for (var i = 0; i < blocked.length; i++) {
                        if (blocked[i] && blocked[i].parentNode) {
                            blocked[i].parentNode.removeChild(blocked[i]);
                        }
                    }
                    text = (clone.innerText || clone.textContent || "").trim();
                }
                if (text.length > 14000) text = text.substring(0, 14000);
                if (sel.length > 3000) sel = sel.substring(0, 3000);
                return JSON.stringify({
                    title: title,
                    url: url,
                    meta: meta,
                    content: text,
                    selected: sel
                });
            } catch (e) {
                return JSON.stringify({ title: "", url: "", meta: "", content: "", selected: "" });
            }
        })();
    """

    /**
     * Parses raw JSON returned from `WebView.evaluateJavascript(...)` (which is JSON-quoted on Android)
     * and passes every field through [AiCoreEngine.sanitizePageContext].
     */
    fun parseAndSanitizeRawJsResult(
        rawEvalResult: String?,
        fallbackTitle: String,
        fallbackUrl: String,
        isPrivate: Boolean
    ): ExtractedPageContext {
        if (isPrivate) {
            return AiCoreEngine.sanitizePageContext("", "", "", "", "", isPrivate = true)
        }
        val unwrapped = unwrapJsJsonString(rawEvalResult)
        val obj = unwrapped?.let { runCatching { JSONObject(it) }.getOrNull() }
        return AiCoreEngine.sanitizePageContext(
            title = obj?.optString("title").takeUnless { it.isNullOrBlank() } ?: fallbackTitle,
            url = obj?.optString("url").takeUnless { it.isNullOrBlank() } ?: fallbackUrl,
            metaDescription = obj?.optString("meta").orEmpty(),
            content = obj?.optString("content").orEmpty(),
            selectedText = obj?.optString("selected").orEmpty(),
            isPrivate = false
        )
    }

    internal fun unwrapJsJsonString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        val trimmed = raw.trim()
        return if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            runCatching { JSONObject("{\"v\":$trimmed}").getString("v") }.getOrNull()
        } else {
            trimmed
        }
    }

    /**
     * Asynchronously evaluates [EXTRACT_PAGE_CONTEXT_JS] on the main thread WebView instance.
     * Immediately returns a blocked empty private context if [isPrivate] is true.
     */
    suspend fun extractFromWebView(
        webView: WebView?,
        fallbackTitle: String,
        fallbackUrl: String,
        isPrivate: Boolean,
        timeoutMs: Long = 3_000L
    ): ExtractedPageContext {
        if (isPrivate) {
            return AiCoreEngine.sanitizePageContext("", "", "", "", "", isPrivate = true)
        }
        if (webView == null) {
            return AiCoreEngine.sanitizePageContext(
                title = fallbackTitle,
                url = fallbackUrl,
                metaDescription = "",
                content = "",
                selectedText = "",
                isPrivate = false
            )
        }
        val raw = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<String?> { cont ->
                webView.post {
                    if (!cont.isActive) return@post
                    runCatching {
                        webView.evaluateJavascript(EXTRACT_PAGE_CONTEXT_JS) { value ->
                            if (cont.isActive) cont.resume(value)
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }
        return parseAndSanitizeRawJsResult(raw, fallbackTitle, fallbackUrl, isPrivate = false)
    }
}
