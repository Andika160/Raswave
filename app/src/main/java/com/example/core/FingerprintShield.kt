package com.example.core

/**
 * Provides safe JS fingerprinting mitigations, Reader Mode DOM extraction,
 * and a transparent Web API exposure audit for Android WebView.
 */
object FingerprintShield {

    fun buildMitigationScript(strict: Boolean, dnt: Boolean): String = """
        (function() {
            if (window.__rustlightShieldApplied) return;
            window.__rustlightShieldApplied = true;
            try {
                ${if (dnt) """
                Object.defineProperty(navigator, 'doNotTrack', { get: function() { return '1'; } });
                Object.defineProperty(window, 'doNotTrack', { get: function() { return '1'; } });
                """ else ""}
                Object.defineProperty(navigator, 'webdriver', { get: function() { return false; } });
                if (typeof navigator.hardwareConcurrency === 'number' && navigator.hardwareConcurrency > 4) {
                    Object.defineProperty(navigator, 'hardwareConcurrency', { get: function() { return 4; } });
                }
                if (typeof navigator.deviceMemory === 'number') {
                    Object.defineProperty(navigator, 'deviceMemory', { get: function() { return 4; } });
                }
                // Non-destructive Canvas readback perturbation on small canvases only
                var origToDataURL = HTMLCanvasElement.prototype.toDataURL;
                HTMLCanvasElement.prototype.toDataURL = function() {
                    try {
                        if (this.width > 0 && this.height > 0 && this.width <= 320 && this.height <= 320) {
                            var copy = document.createElement('canvas');
                            copy.width = this.width;
                            copy.height = this.height;
                            var cctx = copy.getContext('2d', { willReadFrequently: true });
                            if (cctx) {
                                cctx.drawImage(this, 0, 0);
                                var img = cctx.getImageData(0, 0, 1, 1);
                                img.data[0] = (img.data[0] ^ 1);
                                cctx.putImageData(img, 0, 0);
                                return origToDataURL.apply(copy, arguments);
                            }
                        }
                    } catch(e) {}
                    return origToDataURL.apply(this, arguments);
                };
                // WebGL renderer/vendor normalization
                if (window.WebGLRenderingContext) {
                    var origGetParam = WebGLRenderingContext.prototype.getParameter;
                    WebGLRenderingContext.prototype.getParameter = function(p) {
                        if (p === 37445) return 'Generic Privacy Vendor';
                        if (p === 37446) return 'Generic Privacy Renderer';
                        return origGetParam.apply(this, arguments);
                    };
                }
                ${if (strict) """
                // AudioContext minimal jitter in Strict Mode
                if (window.AudioBuffer && AudioBuffer.prototype.getChannelData) {
                    var origChannel = AudioBuffer.prototype.getChannelData;
                    AudioBuffer.prototype.getChannelData = function() {
                        var data = origChannel.apply(this, arguments);
                        if (data && data.length > 0) {
                            data[0] = data[0] + 0.0000001;
                        }
                        return data;
                    };
                }
                if (navigator.getBattery) {
                    navigator.getBattery = function() { return Promise.reject(new Error('Blocked by Raswave')); };
                }
                """ else ""}
            } catch(e) {}
        })();
    """.trimIndent()

    val READER_MODE_JS: String = """
        (function() {
            if (window.__rustlightReaderActive) {
                location.reload();
                return;
            }
            window.__rustlightReaderActive = true;
            var article = document.querySelector('article') || document.querySelector('main') || document.body;
            var title = document.title || location.hostname;
            var nodes = article.querySelectorAll('h1, h2, h3, p, li, blockquote, pre');
            var html = '';
            for (var i = 0; i < nodes.length; i++) {
                var n = nodes[i];
                var txt = (n.innerText || '').trim();
                if (txt.length < 2) continue;
                var tag = n.tagName.toLowerCase();
                html += '<' + tag + '>' + txt.replace(/</g,'&lt;').replace(/>/g,'&gt;') + '</' + tag + '>';
            }
            if (!html) {
                html = '<p>' + (article.innerText || 'No readable text found.').slice(0, 12000).replace(/</g,'&lt;') + '</p>';
            }
            document.head.innerHTML = '<meta name="viewport" content="width=device-width,initial-scale=1">' +
                '<style>body{background:#111419;color:#eaeef4;font-family:Georgia,serif;line-height:1.7;padding:24px 20px;max-width:680px;margin:0 auto;}' +
                'h1,h2,h3{font-family:sans-serif;color:#f4a26b;line-height:1.3;}p{margin:0 0 16px;}blockquote{border-left:3px solid #f08a4b;padding-left:14px;color:#b8c0cf;}' +
                '.rl-bar{font-family:sans-serif;font-size:12px;color:#8a94a6;margin-bottom:20px;border-bottom:1px solid #262b36;padding-bottom:10px;}</style>';
            document.body.innerHTML = '<div class="rl-bar">RASWAVE READER MODE &middot; Tap again to exit</div><h1>' +
                title.replace(/</g,'&lt;') + '</h1>' + html;
        })();
    """.trimIndent()

    fun buildExposureAudit(): List<WebApiAuditItem> = listOf(
        WebApiAuditItem("Ad & Tracker Request Blocking", AuditStatus.ENFORCED, "Intercepted at WebViewClient.shouldInterceptRequest() using EasyList/EasyPrivacy rules."),
        WebApiAuditItem("URL Tracking Parameter Stripping", AuditStatus.ENFORCED, "Strips utm_*, fbclid, gclid, msclkid, igshid, and 20+ parameters before navigation."),
        WebApiAuditItem("TLS Certificate Validation", AuditStatus.ENFORCED, "Strict validation enforced. Invalid certificates are never bypassed silently."),
        WebApiAuditItem("Mixed Content Protection", AuditStatus.ENFORCED, "Blocks insecure HTTP subresources on HTTPS pages (MIXED_CONTENT_NEVER_ALLOW)."),
        WebApiAuditItem("Canvas / WebGL / Audio Mitigation", AuditStatus.PARTIAL, "Injected via JavaScript on page load; determined scripts inside sandboxed iframes may read raw values before injection."),
        WebApiAuditItem("Third-Party Cookie Blocking", AuditStatus.ENFORCED, "Configured per WebView via CookieManager.setAcceptThirdPartyCookies(false)."),
        WebApiAuditItem("In-App DNS-over-HTTPS (DoH)", AuditStatus.PARTIAL, "Actively checks hosts via OkHttp DoH with caching, while WebView resolves page subresources via OS DNS."),
        WebApiAuditItem("Full Chromium Fingerprint Isolation", AuditStatus.UNSUPPORTED, "Requires custom native Blink/Gecko rendering engine; not exposed by Android WebView."),
        WebApiAuditItem("Isolated CookieJar per Private Tab", AuditStatus.UNSUPPORTED, "Android WebView shares a single CookieManager singleton across instances.")
    )
}
