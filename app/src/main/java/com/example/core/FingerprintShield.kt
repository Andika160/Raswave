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
                function perturbSmallCanvas(src) {
                    if (!src || src.width <= 0 || src.height <= 0 || src.width > 320 || src.height > 320) return null;
                    var copy = document.createElement('canvas');
                    copy.width = src.width;
                    copy.height = src.height;
                    var cctx = copy.getContext('2d', { willReadFrequently: true });
                    if (!cctx) return null;
                    cctx.drawImage(src, 0, 0);
                    var img = origGetImageData.call(cctx, 0, 0, 1, 1);
                    img.data[0] = (img.data[0] ^ 1);
                    cctx.putImageData(img, 0, 0);
                    return copy;
                }
                var origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
                CanvasRenderingContext2D.prototype.getImageData = function(sx, sy, sw, sh) {
                    var res = origGetImageData.apply(this, arguments);
                    try {
                        if (this.canvas && this.canvas.width <= 320 && this.canvas.height <= 320 && res && res.data && res.data.length >= 4) {
                            res.data[0] = (res.data[0] ^ 1);
                        }
                    } catch(e) {}
                    return res;
                };
                var origToDataURL = HTMLCanvasElement.prototype.toDataURL;
                HTMLCanvasElement.prototype.toDataURL = function() {
                    try {
                        var copy = perturbSmallCanvas(this);
                        if (copy) return origToDataURL.apply(copy, arguments);
                    } catch(e) {}
                    return origToDataURL.apply(this, arguments);
                };
                if (HTMLCanvasElement.prototype.toBlob) {
                    var origToBlob = HTMLCanvasElement.prototype.toBlob;
                    HTMLCanvasElement.prototype.toBlob = function() {
                        try {
                            var copy = perturbSmallCanvas(this);
                            if (copy) return origToBlob.apply(copy, arguments);
                        } catch(e) {}
                        return origToBlob.apply(this, arguments);
                    };
                }
                // WebGL & WebGL2 renderer/vendor normalization
                function patchWebGl(ctor) {
                    if (!ctor || !ctor.prototype || !ctor.prototype.getParameter) return;
                    var origGetParam = ctor.prototype.getParameter;
                    ctor.prototype.getParameter = function(p) {
                        if (p === 37445) return 'Generic Privacy Vendor';
                        if (p === 37446) return 'Generic Privacy Renderer';
                        return origGetParam.apply(this, arguments);
                    };
                }
                patchWebGl(window.WebGLRenderingContext);
                patchWebGl(window.WebGL2RenderingContext);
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

    fun buildClipboardGuardScript(): String = """
        (function() {
            try {
                if (window.__rwClipboardGuardApplied) return;
                window.__rwClipboardGuardApplied = true;
                var deny = function() {
                    return Promise.reject(new DOMException('Clipboard access blocked by Raswave Site Settings', 'NotAllowedError'));
                };
                if (navigator.clipboard) {
                    try {
                        Object.defineProperty(navigator, 'clipboard', {
                            configurable: true,
                            get: function() {
                                return {
                                    read: deny,
                                    readText: deny,
                                    write: deny,
                                    writeText: deny,
                                    addEventListener: function() {},
                                    removeEventListener: function() {},
                                    dispatchEvent: function() { return false; }
                                };
                            }
                        });
                    } catch(e) {
                        try {
                            navigator.clipboard.read = deny;
                            navigator.clipboard.readText = deny;
                            navigator.clipboard.write = deny;
                            navigator.clipboard.writeText = deny;
                        } catch(_) {}
                    }
                }
            } catch(e) {}
        })();
    """.trimIndent()

    fun buildNotificationBridgeScript(initialPermission: String): String {
        val safePerm = when (initialPermission) {
            "granted", "denied" -> initialPermission
            else -> "default"
        }
        return """
            (function() {
                try {
                    window.__rwNotifPermState = '$safePerm';
                    window.__rwNotifCallbacks = window.__rwNotifCallbacks || {};
                    window.__rwNotifSeq = window.__rwNotifSeq || 0;
                    window.__rwSetNotifPermission = function(perm) {
                        if (perm === 'granted' || perm === 'denied' || perm === 'default') {
                            window.__rwNotifPermState = perm;
                        }
                    };
                    window.__rwResolveNotifPerm = function(key, perm) {
                        window.__rwSetNotifPermission(perm);
                        var cb = window.__rwNotifCallbacks && window.__rwNotifCallbacks[key];
                        if (cb) {
                            delete window.__rwNotifCallbacks[key];
                            cb(window.__rwNotifPermState);
                        }
                    };
                    if (window.__rwNotifBridgeApplied) return;
                    window.__rwNotifBridgeApplied = true;
                    var RwNotification = function(title, options) {
                        if (arguments.length < 1) {
                            throw new TypeError("Failed to construct 'Notification': 1 argument required.");
                        }
                        var opts = (options && typeof options === 'object') ? options : {};
                        this.title = String(title);
                        this.body = opts.body !== undefined && opts.body !== null ? String(opts.body) : '';
                        this.tag = opts.tag !== undefined && opts.tag !== null ? String(opts.tag) : '';
                        this.icon = opts.icon !== undefined && opts.icon !== null ? String(opts.icon) : '';
                        this.dir = opts.dir || 'auto';
                        this.lang = opts.lang || '';
                        this.silent = !!opts.silent;
                        this.data = opts.data !== undefined ? opts.data : null;
                        this.onclick = null;
                        this.onshow = null;
                        this.onerror = null;
                        this.onclose = null;
                        this._listeners = {};
                        var self = this;
                        var emit = function(name) {
                            var ev = { type: name, target: self, currentTarget: self };
                            var prop = self['on' + name];
                            if (typeof prop === 'function') {
                                try { prop.call(self, ev); } catch(_) {}
                            }
                            var list = self._listeners[name];
                            if (Array.isArray(list)) {
                                list.slice().forEach(function(fn) {
                                    try { fn.call(self, ev); } catch(_) {}
                                });
                            }
                        };
                        var delivered = false;
                        if (window.__rwNotifPermState === 'granted' &&
                            window.__rwNotifBridge &&
                            typeof window.__rwNotifBridge.showNotification === 'function') {
                            try {
                                delivered = !!window.__rwNotifBridge.showNotification(self.title, self.body, self.tag);
                            } catch(_) {
                                delivered = false;
                            }
                        }
                        setTimeout(function() {
                            emit(delivered ? 'show' : 'error');
                        }, 0);
                    };
                    RwNotification.prototype.close = function() {
                        try {
                            if (window.__rwNotifBridge && typeof window.__rwNotifBridge.closeNotification === 'function') {
                                window.__rwNotifBridge.closeNotification(this.tag || '');
                            }
                        } catch(_) {}
                        if (typeof this.onclose === 'function') {
                            try { this.onclose.call(this, { type: 'close', target: this }); } catch(_) {}
                        }
                    };
                    RwNotification.prototype.addEventListener = function(type, fn) {
                        if (typeof fn !== 'function') return;
                        this._listeners[type] = this._listeners[type] || [];
                        if (this._listeners[type].indexOf(fn) === -1) this._listeners[type].push(fn);
                    };
                    RwNotification.prototype.removeEventListener = function(type, fn) {
                        var list = this._listeners[type];
                        if (!Array.isArray(list)) return;
                        this._listeners[type] = list.filter(function(item) { return item !== fn; });
                    };
                    RwNotification.prototype.dispatchEvent = function(ev) {
                        if (!ev || !ev.type) return false;
                        var list = this._listeners[ev.type] || [];
                        var self = this;
                        list.slice().forEach(function(fn) { try { fn.call(self, ev); } catch(_) {} });
                        return true;
                    };
                    Object.defineProperty(RwNotification, 'permission', {
                        configurable: true,
                        enumerable: true,
                        get: function() { return window.__rwNotifPermState || 'default'; }
                    });
                    Object.defineProperty(RwNotification, 'maxActions', {
                        configurable: true,
                        get: function() { return 0; }
                    });
                    RwNotification.requestPermission = function(legacyCallback) {
                        return new Promise(function(resolve) {
                            var finish = function(result) {
                                window.__rwSetNotifPermission(result);
                                if (typeof legacyCallback === 'function') {
                                    try { legacyCallback(result); } catch(_) {}
                                }
                                resolve(result);
                            };
                            if (window.__rwNotifBridge && typeof window.__rwNotifBridge.requestPermission === 'function') {
                                var key = 'rw_' + (++window.__rwNotifSeq);
                                window.__rwNotifCallbacks[key] = finish;
                                try {
                                    window.__rwNotifBridge.requestPermission(key);
                                } catch(_) {
                                    delete window.__rwNotifCallbacks[key];
                                    finish('denied');
                                }
                            } else {
                                finish(window.__rwNotifPermState || 'default');
                            }
                        });
                    };
                    try {
                        Object.defineProperty(window, 'Notification', {
                            configurable: true,
                            writable: true,
                            value: RwNotification
                        });
                    } catch(_) {
                        window.Notification = RwNotification;
                    }
                } catch(e) {}
            })();
        """.trimIndent()
    }

    fun buildPermissionsBridgeScript(): String = """
        (function() {
            try {
                if (!/^https?:$/i.test(location.protocol || '')) return;
                if (window.__rwPermApiBridgeApplied) return;
                window.__rwPermApiBridgeApplied = true;

                var permMap = {
                    'microphone': 'MICROPHONE',
                    'camera': 'CAMERA',
                    'geolocation': 'GEOLOCATION',
                    'notifications': 'NOTIFICATIONS',
                    'clipboard-read': 'CLIPBOARD',
                    'clipboard-write': 'CLIPBOARD'
                };
                var tracked = [];

                var queryNativeState = function(permCode) {
                    try {
                        if (window.__rwPermBridge && typeof window.__rwPermBridge.getPermissionState === 'function') {
                            var st = window.__rwPermBridge.getPermissionState(permCode, location.origin || '');
                            if (st === 'granted' || st === 'denied' || st === 'prompt') {
                                return st;
                            }
                        }
                    } catch(_) {}
                    return 'prompt';
                };

                var makeStatus = function(descName, permCode) {
                    var currentState = queryNativeState(permCode);
                    var listeners = {};
                    var statusObj = {
                        name: descName,
                        onchange: null,
                        addEventListener: function(type, fn) {
                            if (typeof fn !== 'function') return;
                            listeners[type] = listeners[type] || [];
                            if (listeners[type].indexOf(fn) === -1) listeners[type].push(fn);
                        },
                        removeEventListener: function(type, fn) {
                            var list = listeners[type];
                            if (!Array.isArray(list)) return;
                            listeners[type] = list.filter(function(item) { return item !== fn; });
                        },
                        dispatchEvent: function(ev) {
                            if (!ev || !ev.type) return false;
                            if (ev.type === 'change' && typeof statusObj.onchange === 'function') {
                                try { statusObj.onchange.call(statusObj, ev); } catch(_) {}
                            }
                            var list = listeners[ev.type];
                            if (Array.isArray(list)) {
                                list.slice().forEach(function(fn) {
                                    try { fn.call(statusObj, ev); } catch(_) {}
                                });
                            }
                            return true;
                        }
                    };
                    Object.defineProperty(statusObj, 'state', {
                        configurable: true,
                        enumerable: true,
                        get: function() {
                            currentState = queryNativeState(permCode);
                            return currentState;
                        }
                    });
                    tracked.push({ obj: statusObj, code: permCode, lastState: currentState });
                    return statusObj;
                };

                window.__rwRefreshPermStatuses = function() {
                    for (var i = 0; i < tracked.length; i++) {
                        var item = tracked[i];
                        var next = queryNativeState(item.code);
                        if (next !== item.lastState) {
                            item.lastState = next;
                            item.obj.dispatchEvent({ type: 'change', target: item.obj, currentTarget: item.obj });
                        }
                    }
                };

                var existingPerms = navigator.permissions;
                var origQuery = existingPerms && typeof existingPerms.query === 'function'
                    ? existingPerms.query.bind(existingPerms)
                    : null;

                var bridgedQuery = function(descriptor) {
                    try {
                        var rawName = descriptor && descriptor.name ? String(descriptor.name).toLowerCase() : '';
                        var permCode = permMap[rawName];
                        if (permCode && window.__rwPermBridge && typeof window.__rwPermBridge.getPermissionState === 'function') {
                            return Promise.resolve(makeStatus(rawName, permCode));
                        }
                    } catch(_) {}
                    if (origQuery) {
                        return origQuery(descriptor);
                    }
                    return Promise.reject(new TypeError("Permission descriptor is not supported."));
                };

                if (existingPerms) {
                    try {
                        Object.defineProperty(existingPerms, 'query', {
                            configurable: true,
                            writable: true,
                            value: bridgedQuery
                        });
                    } catch(_) {
                        try { existingPerms.query = bridgedQuery; } catch(__) {}
                    }
                } else {
                    try {
                        Object.defineProperty(navigator, 'permissions', {
                            configurable: true,
                            value: { query: bridgedQuery }
                        });
                    } catch(_) {}
                }
            } catch(e) {}
        })();
    """.trimIndent()

    private data class ReaderPalette(
        val bg: String,
        val fg: String,
        val accent: String,
        val muted: String,
        val border: String,
        val quoteBg: String
    )

    private fun paletteFor(theme: ReaderTheme): ReaderPalette = when (theme) {
        ReaderTheme.LIGHT -> ReaderPalette(
            bg = "#FBFBFD",
            fg = "#1D232A",
            accent = "#0F52BA",
            muted = "#5B6573",
            border = "#E2E6EC",
            quoteBg = "#F1F4F9"
        )
        ReaderTheme.SEPIA -> ReaderPalette(
            bg = "#F4ECD8",
            fg = "#433422",
            accent = "#8C5327",
            muted = "#736049",
            border = "#DFD2B5",
            quoteBg = "#ECE1C6"
        )
        ReaderTheme.DARK -> ReaderPalette(
            bg = "#111419",
            fg = "#EAEEF4",
            accent = "#F4A26B",
            muted = "#8A94A6",
            border = "#262B36",
            quoteBg = "#181D25"
        )
    }

    fun buildReaderModeEnterJs(theme: ReaderTheme, fontSizeSp: Int): String {
        val p = paletteFor(theme)
        val clampedSize = fontSizeSp.coerceIn(14, 28)
        return """
        (function() {
            function escHtml(s) {
                return String(s || '')
                    .replace(/&/g, '&amp;')
                    .replace(/</g, '&lt;')
                    .replace(/>/g, '&gt;')
                    .replace(/"/g, '&quot;')
                    .replace(/'/g, '&#39;');
            }
            var existingRoot = document.getElementById('__rw_reader_root');
            if (existingRoot) {
                existingRoot.style.setProperty('--rw-bg', '${p.bg}');
                existingRoot.style.setProperty('--rw-fg', '${p.fg}');
                existingRoot.style.setProperty('--rw-accent', '${p.accent}');
                existingRoot.style.setProperty('--rw-muted', '${p.muted}');
                existingRoot.style.setProperty('--rw-border', '${p.border}');
                existingRoot.style.setProperty('--rw-quote-bg', '${p.quoteBg}');
                existingRoot.style.setProperty('--rw-font-size', '${clampedSize}px');
                window.__rustlightReaderActive = true;
                return;
            }
            window.__rwReaderSavedScrollY = window.scrollY || document.documentElement.scrollTop || 0;
            window.__rustlightReaderActive = true;
            var article = document.querySelector('article') || document.querySelector('main') || document.body;
            var title = document.title || location.hostname;
            var nodes = article ? article.querySelectorAll('h1, h2, h3, h4, p, li, blockquote, pre, img') : [];
            var html = '';
            var seenText = Object.create(null);
            for (var i = 0; i < nodes.length; i++) {
                var n = nodes[i];
                if (n.closest && n.closest('nav, header, footer, aside')) continue;
                var tag = (n.tagName || '').toLowerCase();
                if (tag === 'img') {
                    var src = (n.currentSrc || n.src || '').trim();
                    if (!/^https?:\/\//i.test(src)) continue;
                    var w = n.naturalWidth || n.width || 0;
                    var h = n.naturalHeight || n.height || 0;
                    if ((w > 0 && w < 120) || (h > 0 && h < 80)) continue;
                    var alt = (n.alt || '').trim();
                    html += '<figure class="rl-fig"><img src="' + escHtml(src) + '" alt="' + escHtml(alt) + '" loading="lazy"/>';
                    if (alt.length >= 3 && alt.length <= 160) {
                        html += '<figcaption>' + escHtml(alt) + '</figcaption>';
                    }
                    html += '</figure>';
                    continue;
                }
                var txt = (n.innerText || '').trim();
                if (txt.length < 2) continue;
                if (tag === 'p' || tag === 'li') {
                    var key = txt.slice(0, 80);
                    if (seenText[key]) continue;
                    seenText[key] = true;
                }
                html += '<' + tag + '>' + escHtml(txt) + '</' + tag + '>';
            }
            if (!html) {
                var fallbackText = article ? (article.innerText || '') : '';
                html = '<p>' + escHtml((fallbackText || 'No readable text found.').slice(0, 14000)) + '</p>';
            }
            var style = document.getElementById('__rw_reader_style');
            if (!style) {
                style = document.createElement('style');
                style.id = '__rw_reader_style';
                (document.head || document.documentElement).appendChild(style);
            }
            style.textContent =
                '#__rw_reader_root{position:fixed;inset:0;z-index:2147483646;overflow-y:auto;-webkit-overflow-scrolling:touch;' +
                'background:var(--rw-bg);color:var(--rw-fg);font-family:Georgia,serif;line-height:1.72;' +
                'font-size:var(--rw-font-size);padding:24px 20px 144px 20px;box-sizing:border-box;}' +
                '#__rw_reader_inner{max-width:680px;margin:0 auto;}' +
                '#__rw_reader_root h1,#__rw_reader_root h2,#__rw_reader_root h3,#__rw_reader_root h4{font-family:sans-serif;color:var(--rw-accent);line-height:1.3;margin:20px 0 12px;}' +
                '#__rw_reader_root p{margin:0 0 16px;}' +
                '#__rw_reader_root ul,#__rw_reader_root ol{padding-left:22px;margin:0 0 16px;}' +
                '#__rw_reader_root li{margin:0 0 8px;}' +
                '#__rw_reader_root blockquote{border-left:3px solid var(--rw-accent);background:var(--rw-quote-bg);padding:10px 14px;margin:14px 0;border-radius:0 8px 8px 0;color:var(--rw-fg);opacity:0.9;}' +
                '#__rw_reader_root pre{background:var(--rw-quote-bg);padding:12px;border-radius:8px;overflow-x:auto;font-size:0.85em;}' +
                '#__rw_reader_root .rl-fig{margin:16px 0;text-align:center;}' +
                '#__rw_reader_root .rl-fig img{max-width:100%;height:auto;border-radius:10px;}' +
                '#__rw_reader_root .rl-fig figcaption{font-family:sans-serif;font-size:12px;color:var(--rw-muted);margin-top:6px;}' +
                '#__rw_reader_root .rl-bar{font-family:sans-serif;font-size:12px;letter-spacing:0.4px;color:var(--rw-muted);margin-bottom:18px;border-bottom:1px solid var(--rw-border);padding-bottom:10px;}';
            if (document.body) {
                document.body.dataset.rwPrevDisplay = document.body.style.display || '';
                document.body.style.display = 'none';
            }
            var root = document.createElement('div');
            root.id = '__rw_reader_root';
            root.style.setProperty('--rw-bg', '${p.bg}');
            root.style.setProperty('--rw-fg', '${p.fg}');
            root.style.setProperty('--rw-accent', '${p.accent}');
            root.style.setProperty('--rw-muted', '${p.muted}');
            root.style.setProperty('--rw-border', '${p.border}');
            root.style.setProperty('--rw-quote-bg', '${p.quoteBg}');
            root.style.setProperty('--rw-font-size', '${clampedSize}px');
            root.innerHTML = '<div id="__rw_reader_inner"><div class="rl-bar">RASWAVE READER MODE &middot; ' +
                escHtml(location.hostname || '') + '</div><h1>' + escHtml(title) + '</h1>' + html + '</div>';
            document.documentElement.appendChild(root);
            root.scrollTop = 0;
        })();
        """.trimIndent()
    }

    fun buildReaderModeUpdateJs(theme: ReaderTheme, fontSizeSp: Int): String {
        val p = paletteFor(theme)
        val clampedSize = fontSizeSp.coerceIn(14, 28)
        return """
        (function() {
            var root = document.getElementById('__rw_reader_root');
            if (!root) return;
            root.style.setProperty('--rw-bg', '${p.bg}');
            root.style.setProperty('--rw-fg', '${p.fg}');
            root.style.setProperty('--rw-accent', '${p.accent}');
            root.style.setProperty('--rw-muted', '${p.muted}');
            root.style.setProperty('--rw-border', '${p.border}');
            root.style.setProperty('--rw-quote-bg', '${p.quoteBg}');
            root.style.setProperty('--rw-font-size', '${clampedSize}px');
        })();
        """.trimIndent()
    }

    fun buildReaderModeExitJs(): String = """
        (function() {
            window.__rustlightReaderActive = false;
            var root = document.getElementById('__rw_reader_root');
            if (root && root.parentNode) root.parentNode.removeChild(root);
            var style = document.getElementById('__rw_reader_style');
            if (style && style.parentNode) style.parentNode.removeChild(style);
            if (document.body) {
                if (typeof document.body.dataset.rwPrevDisplay !== 'undefined') {
                    document.body.style.display = document.body.dataset.rwPrevDisplay;
                    delete document.body.dataset.rwPrevDisplay;
                } else {
                    document.body.style.display = '';
                }
            }
            if (typeof window.__rwReaderSavedScrollY === 'number') {
                window.scrollTo(0, window.__rwReaderSavedScrollY);
            }
        })();
    """.trimIndent()

    val READER_MODE_JS: String = buildReaderModeEnterJs(ReaderTheme.DARK, 18)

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
