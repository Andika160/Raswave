package com.example

import com.example.core.AdBlockEngine
import com.example.core.AppDownloadManager
import com.example.core.AppFileOpener
import com.example.core.AppLanguage
import com.example.core.AppUpdater
import com.example.core.BrowserSettings
import com.example.core.BrowserViewModel
import com.example.core.DohWebTunnel
import com.example.core.DownloadTransferMetrics
import com.example.core.ExtensionEngine
import com.example.core.ExtensionRunAt
import com.example.core.FilterCategory
import com.example.core.FingerprintShield
import com.example.core.MemoryMode
import com.example.core.MemoryPressureLevel
import com.example.core.MemorySaverManager
import com.example.core.ReaderTheme
import com.example.core.RecoveryAction
import com.example.core.SearchEngine
import com.example.core.SearchSuggestionClient
import com.example.core.TabItem
import com.example.core.UrlSanitizer
import com.example.core.VisualCache
import com.example.core.WebViewPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RustLightCoreTest {

    @Test
    fun `adblock engine blocks ads, trackers, miners, and respects site whitelist`() {
        val engine = AdBlockEngine()
        engine.clearAllAndReload(
            """
            ! [AD]
            ||doubleclick.net^
            /pagead/js/adsbygoogle.js
            ! [TRACKER]
            ||scorecardresearch.com^
            ! [MINER]
            ||coinhive.com^
            ! [MALVERTISING]
            ||malware-check.disconnect.me^
            """.trimIndent(),
            listOf("||custom-ad.example^")
        )
        val settings = BrowserSettings()

        val ad = engine.evaluate("https://sub.doubleclick.net/banner.js", "news.example.com", settings)
        assertTrue(ad.blocked)
        assertEquals(FilterCategory.AD, ad.category)

        val tracker = engine.evaluate("https://sb.scorecardresearch.com/beacon.js", "news.example.com", settings)
        assertTrue(tracker.blocked)
        assertEquals(FilterCategory.TRACKER, tracker.category)

        val custom = engine.evaluate("https://cdn.custom-ad.example/x.js", "news.example.com", settings)
        assertTrue(custom.blocked)
        assertEquals(FilterCategory.CUSTOM, custom.category)

        assertTrue(engine.isKnownThreatDomain("coinhive.com"))
        assertTrue(engine.isKnownThreatDomain("sub.malware-check.disconnect.me"))
        assertFalse(engine.isKnownThreatDomain("rust-lang.org"))

        engine.setWhitelisted("news.example.com", true)
        val whitelisted = engine.evaluate("https://sub.doubleclick.net/banner.js", "news.example.com", settings)
        assertFalse(whitelisted.blocked)
    }

    @Test
    fun `adblock strict third-party script blocking works without blocking same-site`() {
        val engine = AdBlockEngine()
        val settings = BrowserSettings(blockThirdPartyScripts = true)

        val thirdParty = engine.evaluate("https://external-tracker.org/lib.js", "mysite.com", settings)
        assertTrue(thirdParty.blocked)
        assertEquals(FilterCategory.THIRD_PARTY, thirdParty.category)

        val firstParty = engine.evaluate("https://cdn.mysite.com/app.js", "mysite.com", settings)
        assertFalse(firstParty.blocked)
    }

    @Test
    fun `url sanitizer strips tracking params and upgrades http to https`() {
        val (cleaned, count) = UrlSanitizer.stripTrackingParams(
            "https://example.org/post?id=9&utm_source=social&fbclid=xyz&gclid=123#top"
        )
        assertEquals(3, count)
        assertEquals("https://example.org/post?id=9#top", cleaned)

        assertEquals(
            "https://example.org/login",
            UrlSanitizer.upgradeToHttps("http://example.org/login")
        )
        assertEquals(
            "http://localhost:8080/dev",
            UrlSanitizer.upgradeToHttps("http://localhost:8080/dev")
        )

        assertEquals(
            "https://duckduckgo.com/?q=rust+browser",
            UrlSanitizer.resolveUserInput("rust browser", SearchEngine.DUCKDUCKGO, true)
        )
        assertEquals(
            "https://rust-lang.org",
            UrlSanitizer.resolveUserInput("rust-lang.org", SearchEngine.DUCKDUCKGO, true)
        )
        assertFalse(UrlSanitizer.isSafeExternalScheme("javascript:alert(1)"))
        assertFalse(UrlSanitizer.isSafeExternalScheme("intent://evil"))
        assertTrue(UrlSanitizer.isSafeExternalScheme("https://rust-lang.org"))

        assertTrue(UrlSanitizer.isAllowedExternalAppScheme("fccommunity://verify/done?ok=1"))
        assertTrue(UrlSanitizer.isAllowedExternalAppScheme("intent://verify#Intent;scheme=fccommunity;package=com.fc.app;end"))
        assertTrue(UrlSanitizer.isAllowedExternalAppScheme("mailto:test@example.com"))
        assertFalse(UrlSanitizer.isAllowedExternalAppScheme("javascript:alert(1)"))
        assertFalse(UrlSanitizer.isAllowedExternalAppScheme("file:///etc/passwd"))
        assertFalse(UrlSanitizer.isAllowedExternalAppScheme("content://com.example.secret"))
        assertFalse(UrlSanitizer.isAllowedExternalAppScheme("https://example.com"))
        assertTrue(UrlSanitizer.isSafeWebUrl("https://example.com/fallback"))
        assertFalse(UrlSanitizer.isSafeWebUrl("javascript:alert(1)"))
    }

    @Test
    fun `memory saver suspends idle tabs while protecting active, pinned, and unsaved tabs`() {
        val now = 1_000_000L
        val tabs = listOf(
            TabItem(id = 1L, url = "https://active.com", lastActiveAt = now),
            TabItem(id = 2L, url = "https://pinned.com", isPinned = true, lastActiveAt = now - 500_000L),
            TabItem(id = 3L, url = "https://dirty.com", hasUnsavedForm = true, lastActiveAt = now - 500_000L),
            TabItem(id = 4L, url = "https://old.com", lastActiveAt = now - 400_000L),
            TabItem(id = 5L, url = "https://older.com", lastActiveAt = now - 600_000L)
        )

        val toSuspend = MemorySaverManager.selectTabsToSuspend(
            tabs = tabs,
            activeTabId = 1L,
            mode = MemoryMode.ULTRA_SAVER,
            forceLowRam = true,
            nowMs = now
        )

        assertEquals(listOf(5L, 4L), toSuspend)
    }

    @Test
    fun `url sanitizer handles multipart suffixes, ipv4, ports, and private LAN hosts`() {
        assertEquals("bank.co.id", UrlSanitizer.registrableDomain("m.bank.co.id"))
        assertEquals("tracker.co.id", UrlSanitizer.registrableDomain("ads.tracker.co.id"))
        assertFalse(UrlSanitizer.isSameSite("bank.co.id", "tracker.co.id"))
        assertTrue(UrlSanitizer.isSameSite("cdn.bbc.co.uk", "www.bbc.co.uk"))

        assertEquals(
            "http://192.168.1.1",
            UrlSanitizer.resolveUserInput("192.168.1.1", SearchEngine.DUCKDUCKGO, true)
        )
        assertEquals(
            "http://127.0.0.1:8080/api",
            UrlSanitizer.resolveUserInput("127.0.0.1:8080/api", SearchEngine.DUCKDUCKGO, true)
        )
        assertEquals(
            "https://example.com:8443/app",
            UrlSanitizer.resolveUserInput("example.com:8443/app", SearchEngine.DUCKDUCKGO, true)
        )
        assertEquals(
            "http://10.0.0.5/router",
            UrlSanitizer.upgradeToHttps("http://10.0.0.5/router")
        )
        assertEquals(
            "http://172.16.0.2/status",
            UrlSanitizer.upgradeToHttps("http://172.16.0.2/status")
        )
        assertEquals(
            "https://172.32.0.2/public",
            UrlSanitizer.upgradeToHttps("http://172.32.0.2/public")
        )
    }

    @Test
    fun `adblock engine handles path-anchored rules, exceptions, and active custom rules`() {
        val engine = AdBlockEngine()
        engine.clearAllAndReload(
            """
            ! [AD]
            ||example-ads.com/script.js^
            ! [MINER]
            ||coinhive.com^
            @@||safe-coin.example^
            ! [MINER]
            ||safe-coin.example^
            @@||bad.example/path
            """.trimIndent(),
            listOf("||my-custom-block.org^")
        )
        val defaultSettings = BrowserSettings()
        assertTrue(engine.evaluate("https://example-ads.com/script.js?v=1", "news.org", defaultSettings).blocked)
        assertFalse(engine.evaluate("https://example-ads.com/article.html", "news.org", defaultSettings).blocked)

        // Exception domain overrides threat block
        assertFalse(engine.isKnownThreatDomain("safe-coin.example"))
        engine.setWhitelisted("coinhive.com", true)
        assertFalse(engine.isKnownThreatDomain("coinhive.com"))

        // Custom rules stay active even when ad & tracker toggles are both disabled
        val onlyCustomSettings = BrowserSettings(
            adBlockEnabled = false,
            antiTrackingEnabled = false,
            fingerprintProtectionEnabled = false,
            blockThirdPartyScripts = false
        )
        assertTrue(engine.evaluate("https://sub.my-custom-block.org/x.js", "news.org", onlyCustomSettings).blocked)
    }

    @Test
    fun `download filename parser preserves version dots and detects real extensions`() {
        // Must NOT truncate version dots (21.0.0.28.138) into "Muse+from+Meta_21.bin"
        assertEquals(
            "Muse+from+Meta_21.0.0.28.138.apk",
            AppDownloadManager.guessFileName(
                url = "https://d.apkpure.com/b/APK/com.meta.muse?version=latest",
                contentDisposition = """attachment; filename="Muse+from+Meta_21.0.0.28.138"""",
                mimeType = "application/octet-stream"
            )
        )
        // Generic octet-stream without hint preserves full versioned name instead of .bin
        assertEquals(
            "Muse+from+Meta_21.0.0.28.138",
            AppDownloadManager.guessFileName(
                url = "https://cdn.example.com/get?id=123",
                contentDisposition = """attachment; filename="Muse+from+Meta_21.0.0.28.138"""",
                mimeType = "application/octet-stream"
            )
        )
        // RFC 5987 UTF-8 filename* support with extension
        assertEquals(
            "Muse from Meta_21.0.0.28.138_APKPure.xapk",
            AppDownloadManager.guessFileName(
                url = "https://d.apkpure.com/b/XAPK/com.meta.muse?version=latest",
                contentDisposition = """attachment; filename="fallback.bin"; filename*=UTF-8''Muse%20from%20Meta_21.0.0.28.138_APKPure.xapk""",
                mimeType = "application/octet-stream"
            )
        )
        // Android APK MIME mapping
        assertEquals(
            "app_release.apk",
            AppDownloadManager.guessFileName(
                url = "https://example.com/download",
                contentDisposition = """attachment; filename="app_release"""",
                mimeType = "application/vnd.android.package-archive"
            )
        )
        // Existing known extensions preserved untouched
        assertEquals(
            "report.pdf",
            AppDownloadManager.guessFileName(
                url = "https://example.com/files/report.pdf?token=abc",
                contentDisposition = null,
                mimeType = "application/octet-stream"
            )
        )
    }

    @Test
    fun `search suggestion parser handles OpenSearch and DuckDuckGo formats`() {
        val openSearch = """["rust", ["rust", "rust language", "rustlang book", "Rust Language"]]"""
        assertEquals(
            listOf("rust language", "rustlang book"),
            SearchSuggestionClient.parseSuggestions(openSearch, currentQuery = "rust")
        )

        val ddgObjects = """[{"phrase":"android kotlin"},{"phrase":"android compose"}]"""
        assertEquals(
            listOf("android kotlin", "android compose"),
            SearchSuggestionClient.parseSuggestions(ddgObjects, currentQuery = "android")
        )

        assertEquals(emptyList<String>(), SearchSuggestionClient.parseSuggestions("not json", "test"))
    }

    @Test
    fun `data saver estimates savings for fonts, media, and optional images`() {
        assertEquals(
            110_000L,
            WebViewPool.estimateDataSaverBlockedBytes("https://fonts.googleapis.com/css2?family=Inter")
        )
        assertEquals(
            110_000L,
            WebViewPool.estimateDataSaverBlockedBytes("https://cdn.site.com/asset?id=9", fetchDest = "font")
        )
        assertEquals(
            800_000L,
            WebViewPool.estimateDataSaverBlockedBytes("https://cdn.site.com/stream/chunk.m4s")
        )
        assertEquals(
            0L,
            WebViewPool.estimateDataSaverBlockedBytes("https://cdn.site.com/hero.jpg", blockImages = false)
        )
        assertEquals(
            85_000L,
            WebViewPool.estimateDataSaverBlockedBytes("https://cdn.site.com/hero.jpg", blockImages = true)
        )
        assertEquals(
            0L,
            WebViewPool.estimateDataSaverBlockedBytes("https://site.com/favicon.ico", blockImages = true)
        )
    }

    @Test
    fun `cross-site interaction opens external domain in new tab while keeping same-site and oauth in tab`() {
        // User interacts on safelinku.com and moves to mediafire.com -> opens in new tab
        assertTrue(
            WebViewPool.shouldOpenCrossSiteInNewTab(
                sourceHost = "safelinku.com",
                targetUrl = "https://www.mediafire.com/file/abc123/app.apk/file",
                pageReadyForInteraction = true,
                hasUserGestureOrRecentTouch = true,
                isForMainFrame = true,
                isRedirect = false,
                featureEnabled = true
            )
        )
        // Same site subdomain (www.mediafire.com -> download123.mediafire.com) stays in same tab
        assertFalse(
            WebViewPool.shouldOpenCrossSiteInNewTab(
                sourceHost = "www.mediafire.com",
                targetUrl = "https://download123.mediafire.com/xyz/app.apk",
                pageReadyForInteraction = true,
                hasUserGestureOrRecentTouch = true,
                isForMainFrame = true,
                isRedirect = false,
                featureEnabled = true
            )
        )
        // OAuth / Google Sign-In stays in same tab
        assertFalse(
            WebViewPool.shouldOpenCrossSiteInNewTab(
                sourceHost = "app.example.com",
                targetUrl = "https://accounts.google.com/o/oauth2/v2/auth",
                pageReadyForInteraction = true,
                hasUserGestureOrRecentTouch = true,
                isForMainFrame = true,
                isRedirect = false,
                featureEnabled = true
            )
        )
        // Initial load without user interaction does not open new tab
        assertFalse(
            WebViewPool.shouldOpenCrossSiteInNewTab(
                sourceHost = "safelinku.com",
                targetUrl = "https://www.mediafire.com/file/abc",
                pageReadyForInteraction = false,
                hasUserGestureOrRecentTouch = false,
                isForMainFrame = true,
                isRedirect = false,
                featureEnabled = true
            )
        )
    }

    @Test
    fun `extension userscript parser extracts metadata and matches target URLs`() {
        val rawScript = """
            // ==UserScript==
            // @name         MediaFire Auto Helper
            // @version      2.1
            // @description  Highlights primary download button
            // @match        *://*.mediafire.com/*
            // @match        https://example.org/files/*
            // @run-at       document-start
            // ==/UserScript==
            console.log('ready');
        """.trimIndent()

        val ext = ExtensionEngine.parseUserScript(rawScript)
        assertEquals("MediaFire Auto Helper", ext.name)
        assertEquals("2.1", ext.version)
        assertEquals("Highlights primary download button", ext.descriptionEn)
        assertEquals(ExtensionRunAt.DOCUMENT_START, ext.runAt)
        assertEquals(listOf("*://*.mediafire.com/*", "https://example.org/files/*"), ext.matchPatterns)

        assertTrue(ExtensionEngine.matchesUrl(ext.matchPatterns, "https://www.mediafire.com/file/123/test.zip"))
        assertTrue(ExtensionEngine.matchesUrl(ext.matchPatterns, "https://mediafire.com/folder/abc"))
        assertTrue(ExtensionEngine.matchesUrl(ext.matchPatterns, "https://example.org/files/app.apk"))
        assertFalse(ExtensionEngine.matchesUrl(ext.matchPatterns, "https://other-site.com/file"))
    }

    @Test
    fun `app language exposes Indonesian and English codes and accept-language headers`() {
        assertEquals("en", AppLanguage.ENGLISH.code)
        assertEquals("id", AppLanguage.INDONESIAN.code)
        assertTrue(AppLanguage.INDONESIAN.acceptLanguageHeader.startsWith("id-ID"))
        assertTrue(AppLanguage.ENGLISH.acceptLanguageHeader.startsWith("en-US"))
    }

    @Test
    fun `visual cache extracts and prioritizes real website icon urls from html head`() {
        val html = """
            <html><head>
                <link rel="icon" href="/logo.svg" type="image/svg+xml">
                <link rel="shortcut icon" href="/favicon.ico">
                <link rel="icon" href="//cdn.example.org/assets/icon-64.png" sizes="64x64">
                <link rel="apple-touch-icon" href="https://example.org/apple-icon.png">
            </head></html>
        """.trimIndent()

        val candidates = VisualCache.extractIconCandidates(html, "https://example.org")
        assertEquals(
            listOf(
                "https://example.org/apple-icon.png",
                "https://cdn.example.org/assets/icon-64.png",
                "https://example.org/favicon.ico"
            ),
            candidates
        )
    }

    @Test
    fun `app updater compares semver, checks newer version, and maps apk mime`() {
        assertTrue(AppUpdater.compareSemver("1.3.0", "1.2.1") > 0)
        assertTrue(AppUpdater.compareSemver("2.0.0", "1.9.99") > 0)
        assertEquals(0, AppUpdater.compareSemver("1.3.0", "v1.3.0"))
        assertTrue(
            AppUpdater.isNewerVersion(
                remoteCode = 1_003_000,
                remoteTagOrName = "v1.3.0",
                currentCode = 1_002_001,
                currentName = "1.2.1"
            )
        )
        assertFalse(
            AppUpdater.isNewerVersion(
                remoteCode = 1_002_001,
                remoteTagOrName = "v1.2.1",
                currentCode = 1_003_000,
                currentName = "1.3.0"
            )
        )

        assertEquals(
            "application/vnd.android.package-archive",
            AppDownloadManager.resolveMimeForFileName("Raswave-1.3.0.apk", "application/octet-stream")
        )
    }

    @Test
    fun `github latest release parser computes version code and picks apk asset even when assets precede name`() {
        assertEquals(1_002_000, AppUpdater.parseTagToVersionCode("v1.2.0"))
        assertEquals(1_002_001, AppUpdater.parseTagToVersionCode("v1.2.1"))
        assertEquals(2_000_000, AppUpdater.parseTagToVersionCode("v2.0.0"))
        assertTrue(AppUpdater.parseTagToVersionCode("v1.2.1") > 1_002_000)

        val ghJson = """
            {
              "tag_name": "v1.2.1",
              "assets": [
                {
                  "name": "checksums.txt",
                  "content_type": "text/plain",
                  "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v1.2.1/checksums.txt"
                },
                {
                  "name": "Raswave-1.2.1.apk",
                  "content_type": "application/vnd.android.package-archive",
                  "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v1.2.1/Raswave-1.2.1.apk"
                }
              ],
              "name": "Raswave v1.2.1",
              "body": "Perbaikan link\r\n- Tambah cek rilis GitHub"
            }
        """.trimIndent()
        val release = AppUpdater.parseGithubLatestRelease(ghJson)!!
        assertEquals("v1.2.1", release.tagName)
        assertEquals("Raswave v1.2.1", release.name)
        assertEquals(1_002_001, release.versionCode)
        assertEquals("Perbaikan link\r\n- Tambah cek rilis GitHub", release.body)
        assertEquals(
            "https://github.com/Andika160/Raswave/releases/download/v1.2.1/Raswave-1.2.1.apk",
            release.apkDownloadUrl
        )
    }

    @Test
    fun `file opener detects apk and builds smart mime fallback chains for xapk and general files`() {
        assertTrue(AppFileOpener.isApkFile("Muse+from+Meta_21.0.0.28.138_APKPure.apk"))
        assertTrue(AppFileOpener.isApkFile("app.APK"))
        assertFalse(AppFileOpener.isApkFile("Grok_1.2.67-release.01_APKPure.xapk"))

        assertEquals(
            listOf("application/vnd.android.package-archive"),
            AppFileOpener.buildMimeCandidates("app.apk", "application/octet-stream")
        )
        assertEquals(
            listOf("application/vnd.apkpure.xapk", "application/zip", "application/octet-stream", "*/*"),
            AppFileOpener.buildMimeCandidates("Grok_1.2.67-release.01_APKPure.xapk", "application/octet-stream")
        )
        assertEquals(
            listOf("application/pdf", "*/*"),
            AppFileOpener.buildMimeCandidates("dokumen.pdf", "application/octet-stream")
        )
    }

    @Test
    fun `doh web tunnel pins bootstrap ips, parses doh answers, and respects cooldown`() {
        val cfIps = DohWebTunnel.bootstrapAddressesFor("cloudflare-dns.com").map { it.hostAddress }
        assertTrue("1.1.1.1" in cfIps)
        val googleIps = DohWebTunnel.bootstrapAddressesFor("dns.google").map { it.hostAddress }
        assertTrue("8.8.8.8" in googleIps)

        val dohJson = """
            {"Status":0,"Answer":[{"name":"duckduckgo.com","type":1,"TTL":180,"data":"52.142.124.215"},{"data":"40.89.244.232","TTL":240,"type":1,"name":"duckduckgo.com"}]}
        """.trimIndent()
        val parsed = DohWebTunnel.parseDohARecords(dohJson)
        assertFalse(parsed.blocked)
        assertEquals(listOf("52.142.124.215", "40.89.244.232"), parsed.ips)

        val sinkholeJson = """{"Status":0,"Answer":[{"name":"ads.example","type":1,"TTL":60,"data":"0.0.0.0"}]}"""
        val sinkholed = DohWebTunnel.parseDohARecords(sinkholeJson)
        assertTrue(sinkholed.blocked)
        assertTrue(sinkholed.ips.isEmpty())

        assertTrue(DohWebTunnel.shouldTunnelHost("duckduckgo.com", dohEnabled = true, nowMs = 1_000L))
        assertTrue(DohWebTunnel.shouldTunnelHost("links.duckduckgo.com", dohEnabled = true, nowMs = 1_000L))
        assertFalse(DohWebTunnel.shouldTunnelHost("duckduckgo.com", dohEnabled = false, nowMs = 1_000L))
        assertFalse(DohWebTunnel.shouldTunnelHost("1.1.1.1", dohEnabled = true, nowMs = 1_000L))

        DohWebTunnel.markCooldown("duckduckgo.com", durationMs = 60_000L, nowMs = 10_000L)
        assertFalse(DohWebTunnel.shouldTunnelHost("duckduckgo.com", dohEnabled = true, nowMs = 20_000L))
        assertTrue(DohWebTunnel.shouldTunnelHost("duckduckgo.com", dohEnabled = true, nowMs = 80_000L))
        DohWebTunnel.clearCooldown("duckduckgo.com")
    }

    @Test
    fun `doh web tunnel sanitizes headers, extracts search query, and verifies recovery action token`() {
        assertEquals("OK", DohWebTunnel.defaultReasonPhrase(200))
        assertEquals("Not Found", DohWebTunnel.defaultReasonPhrase(404))
        assertTrue(DohWebTunnel.defaultReasonPhrase(418).isNotBlank())

        val (mime, charset) = DohWebTunnel.parseContentType("text/html; charset=utf-8")
        assertEquals("text/html", mime)
        assertEquals("utf-8", charset)

        val sanitized = DohWebTunnel.sanitizeResponseHeaders(
            mapOf(
                "Content-Type" to listOf("text/html; charset=utf-8"),
                "Content-Encoding" to listOf("gzip"),
                "Content-Length" to listOf("1234"),
                "Transfer-Encoding" to listOf("chunked"),
                "Set-Cookie" to listOf("session=abc"),
                "Cache-Control" to listOf("no-cache")
            ),
            isPrivate = true
        )
        assertEquals("text/html; charset=utf-8", sanitized["Content-Type"])
        assertEquals("no-cache", sanitized["Cache-Control"])
        assertFalse(sanitized.containsKey("Content-Encoding"))
        assertFalse(sanitized.containsKey("Content-Length"))
        assertFalse(sanitized.containsKey("Transfer-Encoding"))
        assertFalse(sanitized.containsKey("Set-Cookie"))

        assertEquals(
            "youtube tutorial",
            DohWebTunnel.extractSearchQuery("https://duckduckgo.com/?q=youtube+tutorial&ia=web")
        )

        val token = DohWebTunnel.recoveryActionToken
        val retryAction = DohWebTunnel.parseRecoveryAction(
            "raswave-action://retry?token=$token&url=https%3A%2F%2Fduckduckgo.com%2F%3Fq%3Dyoutube",
            expectedToken = token
        )
        assertEquals(RecoveryAction.Retry("https://duckduckgo.com/?q=youtube"), retryAction)

        val searchAction = DohWebTunnel.parseRecoveryAction(
            "raswave-action://search?token=$token&engine=BING&q=youtube&default=1",
            expectedToken = token
        )
        assertEquals(RecoveryAction.SwitchAndSearch(SearchEngine.BING, "youtube", true), searchAction)

        // Forged link from untrusted web content must be rejected
        assertNull(
            DohWebTunnel.parseRecoveryAction(
                "raswave-action://search?token=forged123&engine=BING&q=youtube&default=1",
                expectedToken = token
            )
        )

        val html = DohWebTunnel.buildRecoveryHtml(
            failedUrl = "https://duckduckgo.com/?q=%3Cscript%3Ealert(1)%3C%2Fscript%3E",
            host = "duckduckgo.com",
            errorDetail = "ERR_SSL_VERSION_OR_CIPHER_MISMATCH",
            isIndonesian = true,
            isDarkTheme = true,
            actionToken = token
        )
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("Cari &quot;&lt;script&gt;alert(1)&lt;/script&gt;&quot; di Bing"))
    }

    @Test
    fun `adaptive memory plan scales budgets across 2gb and 8gb devices while protecting active pinned and dirty tabs`() {
        val now = 2_000_000L
        val tabs = listOf(
            TabItem(id = 1L, url = "https://active.com", lastActiveAt = now),
            TabItem(id = 2L, url = "https://pinned.com", isPinned = true, lastActiveAt = now - 900_000L),
            TabItem(id = 3L, url = "https://form.com", hasUnsavedForm = true, lastActiveAt = now - 900_000L),
            TabItem(id = 4L, url = "https://newer.com", lastActiveAt = now - 5_000L),
            TabItem(id = 5L, url = "https://older.com", lastActiveAt = now - 500_000L)
        )

        val lowPlan = MemorySaverManager.computeMemoryPlan(
            tabs = tabs,
            activeTabId = 1L,
            mode = MemoryMode.PERFORMANCE,
            totalRamMb = 2048L,
            availableRamMb = 150L,
            isLowMemory = true,
            heapUsedMb = 96L,
            heapMaxMb = 128L,
            trimLevel = 15,
            forceLowRam = false,
            nowMs = now
        )
        assertEquals(MemoryPressureLevel.CRITICAL, lowPlan.pressureLevel)
        assertEquals("2GB_TIER", lowPlan.deviceTier)
        assertEquals(1, lowPlan.maxLiveTabs)
        assertTrue(lowPlan.shouldTrimCaches)
        assertTrue(lowPlan.shouldPauseTimers)
        assertEquals(listOf(5L, 4L), lowPlan.suspendTabIds)

        val highPlan = MemorySaverManager.computeMemoryPlan(
            tabs = tabs,
            activeTabId = 1L,
            mode = MemoryMode.PERFORMANCE,
            totalRamMb = 8192L,
            availableRamMb = 4200L,
            isLowMemory = false,
            heapUsedMb = 64L,
            heapMaxMb = 512L,
            trimLevel = 0,
            forceLowRam = false,
            nowMs = now
        )
        assertEquals(MemoryPressureLevel.NORMAL, highPlan.pressureLevel)
        assertEquals("8GB_PLUS_TIER", highPlan.deviceTier)
        assertEquals(6, highPlan.maxLiveTabs)
        assertFalse(highPlan.shouldTrimCaches)
        assertEquals(emptyList<Long>(), highPlan.suspendTabIds)
    }

    @Test
    fun `shared http pool unifies dns cache entries across resolver and tunnel`() {
        com.example.core.SharedHttpPool.clearDnsCache()
        val key = com.example.core.SharedHttpPool.dnsCacheKey(
            "https://security.cloudflare-dns.com/dns-query",
            "https://WWW.Example.org."
        )
        assertEquals("https://security.cloudflare-dns.com/dns-query|example.org", key)

        val now = System.currentTimeMillis()
        com.example.core.SharedHttpPool.putCachedDns(
            cacheKey = key,
            entry = com.example.core.SharedHttpPool.SharedDnsEntry(
                addresses = emptyList(),
                ipString = "93.184.216.34",
                blocked = false,
                expiresAtMs = now + 60_000L,
                note = "Verified via DoH (93.184.216.34)"
            ),
            persistNative = false,
            ttlSecs = 60L
        )
        assertEquals(1, com.example.core.SharedHttpPool.dnsCacheSize())
        val cached = com.example.core.SharedHttpPool.getCachedDns(key, now)
        assertEquals("93.184.216.34", cached?.ipString)
        assertFalse(cached?.blocked ?: true)

        com.example.core.SharedHttpPool.clearDnsCache()
        assertEquals(0, com.example.core.SharedHttpPool.dnsCacheSize())
    }

    @Test
    fun `visual cache evicts oldest and expired favicons and tab state store cleans orphan tmp files`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("raswave_phase5_test").toFile()
        try {
            val faviconDir = java.io.File(tempRoot, "favicons").apply { mkdirs() }
            val oldFav = java.io.File(faviconDir, "old.png").apply {
                writeBytes(ByteArray(1200))
                setLastModified(100_000L)
            }
            val midFav = java.io.File(faviconDir, "mid.png").apply {
                writeBytes(ByteArray(1200))
                setLastModified(500_000L)
            }
            val freshFav = java.io.File(faviconDir, "fresh.png").apply {
                writeBytes(ByteArray(1200))
                setLastModified(990_000L)
            }

            val deletedFavs = VisualCache.pruneFaviconDir(
                dir = faviconDir,
                targetMaxBytes = 1500L,
                maxFiles = 10,
                maxAgeSecs = 600L,
                nowEpochSecs = 1_000L
            )
            assertEquals(2, deletedFavs)
            assertFalse(oldFav.exists())
            assertFalse(midFav.exists())
            assertTrue(freshFav.exists())

            val tabDir = java.io.File(tempRoot, "tab_states").apply { mkdirs() }
            val orphanTmp = java.io.File(tabDir, "tab_11.state.tmp").apply {
                writeBytes(ByteArray(32))
                setLastModified(100_000L)
            }
            val closedTab = java.io.File(tabDir, "tab_99.state").apply {
                writeBytes(ByteArray(64))
                setLastModified(990_000L)
            }
            val activeTab = java.io.File(tabDir, "tab_11.state").apply {
                writeBytes(ByteArray(64))
                setLastModified(990_000L)
            }

            val cleaned = com.example.core.TabStateStore.cleanupOrphanTempAndExpiredInDir(
                dir = tabDir,
                activeTabIds = setOf(11L),
                maxAgeSecs = 86_400L,
                nowMs = 1_000_000L
            )
            assertEquals(2, cleaned)
            assertFalse(orphanTmp.exists())
            assertFalse(closedTab.exists())
            assertTrue(activeTab.exists())

            val thermalPlan = com.example.core.DevicePowerTelemetry.evaluateMaintenancePlan(
                power = com.example.core.DevicePowerSnapshot(
                    batteryLevelPct = 60,
                    isCharging = false,
                    powerSaveMode = false,
                    thermalStatus = 4,
                    tempTenthsC = 460,
                    freeStorageMb = 2000L
                ),
                pressureCode = "NORMAL",
                cacheUsedBytes = 50L * 1024L * 1024L,
                faviconDirBytes = 20L * 1024L * 1024L,
                budgetMb = 64L,
                isForeground = false
            )
            assertEquals("CRITICAL_THERMAL", thermalPlan.batteryProfile)
            assertFalse(thermalPlan.runCacheEviction)
            assertFalse(thermalPlan.runFilterSync)
            assertTrue(thermalPlan.throttleBackgroundTimers)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `shared http pool shares single connection pool and dispatcher and expires stale dns entries`() {
        val c1 = com.example.core.SharedHttpPool.client(connectTimeoutSecs = 4L, readTimeoutSecs = 5L)
        val c2 = com.example.core.SharedHttpPool.client(connectTimeoutSecs = 12L, readTimeoutSecs = 30L, followRedirects = false)
        assertTrue(c1.connectionPool === c2.connectionPool)
        assertTrue(c1.dispatcher === c2.dispatcher)

        com.example.core.SharedHttpPool.clearDnsCache()
        val key = com.example.core.SharedHttpPool.dnsCacheKey("https://dns.google/resolve", "https://sub.example.com/path")
        assertEquals("https://dns.google/resolve|sub.example.com", key)

        com.example.core.SharedHttpPool.putCachedDns(
            cacheKey = key,
            entry = com.example.core.SharedHttpPool.SharedDnsEntry(
                addresses = emptyList(),
                ipString = "1.2.3.4",
                blocked = false,
                expiresAtMs = 5_000L,
                note = "OK"
            ),
            persistNative = false,
            ttlSecs = 30L
        )
        assertEquals("1.2.3.4", com.example.core.SharedHttpPool.getCachedDns(key, 4_999L)?.ipString)
        assertNull(com.example.core.SharedHttpPool.getCachedDns(key, 5_001L))
        assertEquals(0, com.example.core.SharedHttpPool.dnsCacheSize())
    }

    @Test
    fun `memory plan scales 3gb tier, trim levels, and filter flags bitmask accurately`() {
        val now = 5_000_000L
        val tabs = listOf(
            TabItem(id = 1L, url = "https://active.com", lastActiveAt = now),
            TabItem(id = 2L, url = "https://pinned.com", isPinned = true, lastActiveAt = now - 800_000L),
            TabItem(id = 3L, url = "https://form.com", hasUnsavedForm = true, lastActiveAt = now - 800_000L),
            TabItem(id = 4L, url = "https://bg1.com", lastActiveAt = now - 60_000L),
            TabItem(id = 5L, url = "https://bg2.com", lastActiveAt = now - 200_000L),
            TabItem(id = 6L, url = "https://bg3.com", lastActiveAt = now - 400_000L)
        )

        val elevated3Gb = MemorySaverManager.computeMemoryPlan(
            tabs = tabs,
            activeTabId = 1L,
            mode = MemoryMode.BALANCED,
            totalRamMb = 3072L,
            availableRamMb = 400L,
            isLowMemory = false,
            heapUsedMb = 128L,
            heapMaxMb = 256L,
            trimLevel = 10, // TRIM_MEMORY_RUNNING_LOW
            forceLowRam = false,
            nowMs = now
        )
        assertEquals("3GB_TIER", elevated3Gb.deviceTier)
        assertEquals(MemoryPressureLevel.ELEVATED, elevated3Gb.pressureLevel)
        assertTrue(elevated3Gb.shouldTrimCaches)
        assertTrue(elevated3Gb.shouldPauseTimers)
        assertFalse(1L in elevated3Gb.suspendTabIds)
        assertFalse(2L in elevated3Gb.suspendTabIds)
        assertFalse(3L in elevated3Gb.suspendTabIds)
        assertTrue(6L in elevated3Gb.suspendTabIds)

        val settings = BrowserSettings(
            adBlockEnabled = true,
            antiTrackingEnabled = false,
            fingerprintProtectionEnabled = true,
            blockThirdPartyScripts = true
        )
        val mask = com.example.core.NativeBridge.buildFilterFlags(settings)
        assertEquals(
            com.example.core.NativeBridge.FLAG_AD_BLOCK or
                com.example.core.NativeBridge.FLAG_FINGERPRINT or
                com.example.core.NativeBridge.FLAG_STRICT_THIRD_PARTY,
            mask
        )
    }

    @Test
    fun `storage and battery planner enforces low disk 4mb ceiling and file count limit`() {
        val lowDiskPlan = com.example.core.DevicePowerTelemetry.evaluateMaintenancePlan(
            power = com.example.core.DevicePowerSnapshot(
                batteryLevelPct = 15,
                isCharging = false,
                powerSaveMode = true,
                thermalStatus = 1,
                tempTenthsC = 310,
                freeStorageMb = 250L
            ),
            pressureCode = "MODERATE",
            cacheUsedBytes = 32L * 1024L * 1024L,
            faviconDirBytes = 5L * 1024L * 1024L,
            budgetMb = 64L,
            isForeground = true
        )
        assertEquals("POWER_SAVER", lowDiskPlan.batteryProfile)
        assertEquals("LOW_DISK", lowDiskPlan.storageHealth)
        assertEquals(4L * 1024L * 1024L, lowDiskPlan.faviconTargetBytes)
        assertEquals(3L * 24L * 3600L, lowDiskPlan.tabStateMaxAgeSecs)
        assertTrue(lowDiskPlan.runCacheEviction)
        assertFalse(lowDiskPlan.runFilterSync)
        assertTrue(lowDiskPlan.throttleBackgroundTimers)

        val tempDir = java.nio.file.Files.createTempDirectory("raswave_maxfiles_test").toFile()
        try {
            val f1 = java.io.File(tempDir, "1.png").apply { writeBytes(ByteArray(64)); setLastModified(100_000L) }
            val f2 = java.io.File(tempDir, "2.png").apply { writeBytes(ByteArray(64)); setLastModified(200_000L) }
            val f3 = java.io.File(tempDir, "3.png").apply { writeBytes(ByteArray(64)); setLastModified(300_000L) }
            val evicted = VisualCache.pruneFaviconDir(
                dir = tempDir,
                targetMaxBytes = 10_000L,
                maxFiles = 2,
                maxAgeSecs = 0L,
                nowEpochSecs = 1_000L
            )
            assertEquals(1, evicted)
            assertFalse(f1.exists())
            assertTrue(f2.exists())
            assertTrue(f3.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `4gb tier caps live tabs at 3 and shared dns cache evicts selectively without full wipe`() {
        val midPlan = MemorySaverManager.computeMemoryPlan(
            tabs = listOf(TabItem(id = 1L, url = "https://a.test")),
            activeTabId = 1L,
            mode = MemoryMode.PERFORMANCE,
            totalRamMb = 4096L,
            availableRamMb = 1800L,
            isLowMemory = false,
            heapUsedMb = 64L,
            heapMaxMb = 256L,
            trimLevel = 0,
            forceLowRam = false,
            nowMs = 1_000_000L
        )
        assertEquals("4GB_TIER", midPlan.deviceTier)
        assertEquals(3, midPlan.maxLiveTabs)

        com.example.core.SharedHttpPool.clearDnsCache()
        val now = System.currentTimeMillis()
        for (i in 0 until 260) {
            val key = com.example.core.SharedHttpPool.dnsCacheKey("https://dns.google/resolve", "host$i.example")
            com.example.core.SharedHttpPool.putCachedDns(
                cacheKey = key,
                entry = com.example.core.SharedHttpPool.SharedDnsEntry(
                    addresses = emptyList(),
                    ipString = "1.1.1.1",
                    blocked = false,
                    expiresAtMs = now + 10_000L + i * 100L,
                    note = "OK"
                ),
                persistNative = false,
                ttlSecs = 60L
            )
        }
        assertTrue(com.example.core.SharedHttpPool.dnsCacheSize() in 200..256)
        val newestKey = com.example.core.SharedHttpPool.dnsCacheKey("https://dns.google/resolve", "host259.example")
        assertEquals("1.1.1.1", com.example.core.SharedHttpPool.getCachedDns(newestKey, now)?.ipString)
        com.example.core.SharedHttpPool.clearDnsCache()
    }

    @Test
    fun `page translator parses gtx json, normalizes language codes, and builds safe js`() {
        val gtx = """[[["Halo \"dunia\"!\n","Hello \"world\"!\n",null,null,10],["Apa kabar \ud83d\ude00?","How are you \ud83d\ude00?",null,null,10]],null,"en",null,null,null,1.0]"""
        val parsed = com.example.core.PageTranslator.parseGtxJsonResponse(gtx)
        assertTrue(parsed != null)
        assertEquals("en", parsed?.first)
        assertEquals("Halo \"dunia\"!\nApa kabar 😀?", parsed?.second)

        assertEquals("id", com.example.core.PageTranslator.normalizeLangCode("in_ID"))
        assertEquals("en", com.example.core.PageTranslator.normalizeLangCode("en-US"))
        assertEquals("zh-TW", com.example.core.PageTranslator.normalizeLangCode("zh-Hant-TW"))
        assertEquals("id", com.example.core.PageTranslator.defaultTargetLang(AppLanguage.INDONESIAN))
        assertEquals("en", com.example.core.PageTranslator.defaultTargetLang(AppLanguage.ENGLISH))
        assertEquals("Indonesia", com.example.core.PageTranslator.languageDisplayName("id", AppLanguage.INDONESIAN))
        assertEquals("Indonesian", com.example.core.PageTranslator.languageDisplayName("id", AppLanguage.ENGLISH))

        val decoded = com.example.core.PageTranslator.decodeExtractedJsonStrings(""""[\"Hello\",\"World\"]"""")
        assertEquals(listOf("Hello", "World"), decoded)

        val applyJs = com.example.core.PageTranslator.buildApplyTranslationsJs(listOf("Halo 'Raswave'", " Baris\n2 "))
        assertTrue(applyJs.contains("window.__rwTrStore"))
        assertTrue(applyJs.contains("Halo 'Raswave'"))
    }

    @Test
    fun `wallpaper store downsampling caps huge photos to memory-safe dimensions`() {
        assertEquals(1, com.example.core.WallpaperStore.calculateInSampleSize(1080, 1920, 1920))
        assertEquals(4, com.example.core.WallpaperStore.calculateInSampleSize(4000, 3000, 1280))
        assertEquals(8, com.example.core.WallpaperStore.calculateInSampleSize(8000, 6000, 1280))
        assertEquals(1, com.example.core.WallpaperStore.calculateInSampleSize(0, 0, 1280))

        assertEquals(800 to 600, com.example.core.WallpaperStore.calculateTargetDimensions(800, 600, 1280))
        val (scaledW, scaledH) = com.example.core.WallpaperStore.calculateTargetDimensions(4000, 2000, 1280)
        assertEquals(1280, scaledW)
        assertEquals(640, scaledH)

        assertEquals(6, com.example.core.StartPageBackground.entries.size)
        assertTrue(com.example.core.StartPageBackground.entries.contains(com.example.core.StartPageBackground.OCEAN))
        assertEquals("", BrowserSettings().customWallpaperPath)
    }

    @Test
    fun `file chooser normalizeAcceptTypes handles extensions, comma lists, deduplication, and blanks`() {
        assertEquals(
            listOf("image/jpeg", "image/png", "application/pdf"),
            WebViewPool.normalizeAcceptTypes(listOf(".JPG, image/png", "image/jpeg", "  ", ".pdf"))
        )
        assertEquals(
            listOf("image/*"),
            WebViewPool.normalizeAcceptTypes(listOf("IMAGE/*", "image/*"))
        )
        assertEquals(
            emptyList<String>(),
            WebViewPool.normalizeAcceptTypes(listOf("", "   ", "not-a-mime"))
        )
    }

    @Test
    fun `tls popup filter shows only for main frame including redirects and ignores subresources`() {
        // Direct main-frame load fails TLS -> MUST show popup
        assertTrue(
            WebViewPool.isMainFrameSslError(
                errorUrl = "https://expired.badssl.com/",
                viewUrl = "https://example.com/",
                lastMainFrameUrl = "https://expired.badssl.com",
                pendingMainFrameUrls = setOf("https://expired.badssl.com"),
                recentSubresourceUrls = emptySet()
            )
        )

        // Main-frame HTTP redirect chain fails TLS before onPageStarted -> MUST show popup
        assertTrue(
            WebViewPool.isMainFrameSslError(
                errorUrl = "https://self-signed.badssl.com:443/#top",
                viewUrl = "https://start.example.com/",
                lastMainFrameUrl = "https://self-signed.badssl.com/",
                pendingMainFrameUrls = setOf("https://start.example.com/", "https://self-signed.badssl.com/"),
                recentSubresourceUrls = setOf("https://start.example.com/logo.png")
            )
        )

        // Subresource image/script/tracker on third-party host -> MUST NOT show popup
        assertFalse(
            WebViewPool.isMainFrameSslError(
                errorUrl = "https://tracker.badssl.com/pixel.gif",
                viewUrl = "https://news.example.com/article",
                lastMainFrameUrl = "https://news.example.com/article",
                pendingMainFrameUrls = setOf("https://news.example.com/article"),
                recentSubresourceUrls = setOf("https://tracker.badssl.com/pixel.gif")
            )
        )

        // Subresource on SAME host as main frame -> MUST NOT show popup
        assertFalse(
            WebViewPool.isMainFrameSslError(
                errorUrl = "https://bad.example.com/assets/app.js",
                viewUrl = "https://bad.example.com/home",
                lastMainFrameUrl = "https://bad.example.com/home",
                pendingMainFrameUrls = setOf("https://bad.example.com/home"),
                recentSubresourceUrls = setOf("https://bad.example.com/assets/app.js")
            )
        )

        // Blank error URL or unknown non-main-frame URL -> MUST NOT show popup
        assertFalse(
            WebViewPool.isMainFrameSslError(
                errorUrl = "",
                viewUrl = "https://news.example.com/",
                lastMainFrameUrl = "https://news.example.com/",
                pendingMainFrameUrls = setOf("https://news.example.com/"),
                recentSubresourceUrls = emptySet()
            )
        )
        assertFalse(
            WebViewPool.isMainFrameSslError(
                errorUrl = "https://cdn-unknown.example.org/font.woff2",
                viewUrl = "https://news.example.com/",
                lastMainFrameUrl = "https://news.example.com/",
                pendingMainFrameUrls = setOf("https://news.example.com/"),
                recentSubresourceUrls = emptySet()
            )
        )
    }

    @Test
    fun `pull to refresh gesture guards allow top pull only and reject mid-page, horizontal, and scrolling down`() {
        assertTrue(com.example.core.PullRefreshGesture.shouldAllowAtDown(enabled = true, isRefreshing = false, scrollY = 0, canScrollUp = false))
        assertFalse(com.example.core.PullRefreshGesture.shouldAllowAtDown(enabled = true, isRefreshing = false, scrollY = 12, canScrollUp = false))
        assertFalse(com.example.core.PullRefreshGesture.shouldAllowAtDown(enabled = true, isRefreshing = false, scrollY = 0, canScrollUp = true))
        assertFalse(com.example.core.PullRefreshGesture.shouldAllowAtDown(enabled = true, isRefreshing = true, scrollY = 0, canScrollUp = false))
        assertFalse(com.example.core.PullRefreshGesture.shouldAllowAtDown(enabled = false, isRefreshing = false, scrollY = 0, canScrollUp = false))

        assertTrue(com.example.core.PullRefreshGesture.isHorizontalSwipe(dx = 40f, dy = 12f, touchSlop = 24f))
        assertFalse(com.example.core.PullRefreshGesture.isHorizontalSwipe(dx = 10f, dy = 48f, touchSlop = 24f))

        assertTrue(com.example.core.PullRefreshGesture.isScrollingDownPage(dy = -30f, touchSlop = 24f))
        assertFalse(com.example.core.PullRefreshGesture.isScrollingDownPage(dy = 30f, touchSlop = 24f))

        assertEquals(0f, com.example.core.PullRefreshGesture.computeDampedPullPx(-20f, 0.55f, 96f), 0.001f)
        assertEquals(55f, com.example.core.PullRefreshGesture.computeDampedPullPx(100f, 0.55f, 96f), 0.001f)
        assertEquals(96f, com.example.core.PullRefreshGesture.computeDampedPullPx(500f, 0.55f, 96f), 0.001f)

        val js = com.example.core.PullRefreshGesture.buildTopElementBlockProbeJs(normX = 0.5f, normY = 0.2f)
        assertTrue(js.contains("visualViewport"))
        assertTrue(js.contains("overscrollBehaviorY"))
        assertTrue(js.contains("overflowY"))
        assertTrue(js.contains("touchAction"))
    }

    @Test
    fun `long press hit test classifier handles link, image, linked image, preserves privacy, and ignores text or unsafe urls`() {
        // SRC_ANCHOR_TYPE = 7
        val link = WebViewPool.classifyHitTestResult(
            tabId = 10L,
            isPrivateTab = true,
            type = 7,
            extra = "https://example.com/article"
        )
        assertEquals(10L, link?.tabId)
        assertTrue(link?.isPrivateTab == true)
        assertEquals("https://example.com/article", link?.linkUrl)
        assertNull(link?.imageUrl)

        // IMAGE_TYPE = 5
        val image = WebViewPool.classifyHitTestResult(
            tabId = 11L,
            isPrivateTab = false,
            type = 5,
            extra = "https://cdn.example.com/photo.jpg"
        )
        assertNull(image?.linkUrl)
        assertEquals("https://cdn.example.com/photo.jpg", image?.imageUrl)
        assertFalse(image?.isPrivateTab ?: true)

        // SRC_IMAGE_ANCHOR_TYPE = 8 with both href and src
        val linkedImage = WebViewPool.classifyHitTestResult(
            tabId = 12L,
            isPrivateTab = true,
            type = 8,
            extra = "https://cdn.example.com/fallback.png",
            focusHrefUrl = "https://example.com/target",
            focusSrcUrl = "https://cdn.example.com/banner.png"
        )
        assertTrue(linkedImage?.isPrivateTab == true)
        assertEquals("https://example.com/target", linkedImage?.linkUrl)
        assertEquals("https://cdn.example.com/banner.png", linkedImage?.imageUrl)

        // Linked image falls back to HitTestResult.extra when focusSrcUrl is blank
        val linkedFallback = WebViewPool.classifyHitTestResult(
            tabId = 13L,
            isPrivateTab = false,
            type = 8,
            extra = "https://cdn.example.com/thumb.webp",
            focusHrefUrl = "https://example.com/post",
            focusSrcUrl = "  "
        )
        assertEquals("https://example.com/post", linkedFallback?.linkUrl)
        assertEquals("https://cdn.example.com/thumb.webp", linkedFallback?.imageUrl)

        // Plain text / unknown (0), edit text (9), and unsafe schemes return null
        assertNull(WebViewPool.classifyHitTestResult(1L, false, 0, "https://example.com"))
        assertNull(WebViewPool.classifyHitTestResult(1L, false, 9, null))
        assertNull(WebViewPool.classifyHitTestResult(1L, false, 7, "javascript:alert(1)"))
        assertNull(WebViewPool.classifyHitTestResult(1L, false, 5, "file:///etc/passwd"))
        assertNull(
            WebViewPool.classifyHitTestResult(
                tabId = 1L,
                isPrivateTab = false,
                type = 8,
                extra = "javascript:void(0)",
                focusHrefUrl = "data:text/html,hi",
                focusSrcUrl = "content://secret"
            )
        )
    }

    @Test
    fun `home shortcut helper normalizes titles, truncates cleanly, and builds deterministic ids`() {
        assertEquals(
            "example.com",
            com.example.core.HomeShortcutHelper.normalizeShortcutTitle("   ", "https://example.com/path")
        )
        assertEquals(
            "docs.rs",
            com.example.core.HomeShortcutHelper.normalizeShortcutTitle("New Tab", "https://docs.rs/tokio")
        )
        assertEquals(
            "Rust Guide",
            com.example.core.HomeShortcutHelper.normalizeShortcutTitle("  Rust   Guide  ", "https://rust-lang.org")
        )

        val longTitle = "A Very Long Website Title Exceeding Thirty Two Characters Easily"
        val normalizedLong = com.example.core.HomeShortcutHelper.normalizeShortcutTitle(longTitle, "https://example.com")
        assertEquals(32, normalizedLong.length)
        assertTrue(normalizedLong.endsWith("…"))

        val id1 = com.example.core.HomeShortcutHelper.buildShortcutId("https://Example.COM/page")
        val id2 = com.example.core.HomeShortcutHelper.buildShortcutId("  https://example.com/page  ")
        val id3 = com.example.core.HomeShortcutHelper.buildShortcutId("https://example.com/other")
        assertTrue(id1.startsWith("site_"))
        assertEquals(id1, id2)
        assertTrue(id1 != id3)
    }

    @Test
    fun `app updater parses prerelease channel label and formats version independently of beta toggle`() {
        assertEquals(
            "https://api.github.com/repos/Andika160/Raswave/releases/tags/v1.10.0",
            AppUpdater.githubReleaseByTagUrl("1.10.0")
        )
        assertEquals(
            "https://api.github.com/repos/Andika160/Raswave/releases/tags/v1.10.0",
            AppUpdater.githubReleaseByTagUrl("v1.10.0")
        )
        assertEquals(
            com.example.core.ReleaseChannel.BETA,
            AppUpdater.parseGithubReleaseChannel("""{"tag_name":"v1.10.0","prerelease":true,"body":"prerelease: false"}""")
        )
        assertEquals(
            com.example.core.ReleaseChannel.STABLE,
            AppUpdater.parseGithubReleaseChannel("""{"tag_name":"v1.10.0","prerelease":false,"body":"\"prerelease\": true"}""")
        )
        assertNull(AppUpdater.parseGithubReleaseChannel("""{"tag_name":"v1.10.0","body":"no flag"}"""))
        assertNull(AppUpdater.parseGithubReleaseChannel("""{"nested":{"prerelease":true}}"""))

        assertEquals("1.10.0 (Stable)", AppUpdater.formatVersionWithChannel("1.10.0", com.example.core.ReleaseChannel.STABLE))
        assertEquals("1.10.0 (Beta)", AppUpdater.formatVersionWithChannel("1.10.0", com.example.core.ReleaseChannel.BETA))
        assertEquals("1.10.0", AppUpdater.formatVersionWithChannel("1.10.0", null))
        assertFalse(BrowserSettings().betaUpdatesEnabled)
    }

    @Test
    fun `beta release picker skips drafts and non-apk releases and picks highest version`() {
        val payload = """
            [
              {
                "tag_name": "v2.0.0",
                "name": "Draft Release",
                "draft": true,
                "prerelease": true,
                "body": "should be ignored",
                "assets": [
                  { "name": "Raswave-2.0.0.apk", "content_type": "application/vnd.android.package-archive", "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v2.0.0/draft.apk" }
                ]
              },
              {
                "tag_name": "v1.12.0",
                "name": "No APK Release",
                "draft": false,
                "prerelease": true,
                "body": "only checksum",
                "assets": [
                  { "name": "checksums.txt", "content_type": "text/plain", "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v1.12.0/checksums.txt" }
                ]
              },
              {
                "tag_name": "v1.9.0",
                "name": "Stable 1.9.0",
                "draft": false,
                "prerelease": false,
                "body": "stable notes {with braces}",
                "assets": [
                  { "name": "Raswave-1.9.0.apk", "content_type": "application/vnd.android.package-archive", "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v1.9.0/1.9.0.apk" }
                ]
              },
              {
                "tag_name": "v1.10.0",
                "name": "Beta 1.10.0",
                "draft": false,
                "prerelease": true,
                "body": "beta notes",
                "assets": [
                  { "name": "checksums.txt", "content_type": "text/plain", "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v1.10.0/c.txt" },
                  { "name": "Raswave-1.10.0.apk", "content_type": "application/vnd.android.package-archive", "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v1.10.0/1.10.0.apk" }
                ]
              }
            ]
        """.trimIndent()

        val picked = AppUpdater.parseHighestReleaseWithApk(payload)!!
        assertEquals("v1.10.0", picked.tagName)
        assertEquals(1_010_000, picked.versionCode)
        assertTrue(picked.isPrerelease)
        assertEquals("https://github.com/Andika160/Raswave/releases/download/v1.10.0/1.10.0.apk", picked.apkDownloadUrl)
    }

    @Test
    fun `auth hosts and oauth redirects bypass url rewrite and fingerprint spoofing`() {
        assertTrue(WebViewPool.isAuthHost("accounts.google.com"))
        assertTrue(WebViewPool.isAuthHost("oauth2.googleapis.com"))
        assertTrue(WebViewPool.isAuthHost("my-app.firebaseapp.com"))
        assertTrue(WebViewPool.isAuthHost("auth.example.com"))
        assertFalse(WebViewPool.isAuthHost("news.example.com"))

        assertTrue(WebViewPool.shouldBypassUrlRewrite("https://accounts.google.com/o/oauth2/v2/auth?si=keep", isRedirect = false))
        assertTrue(WebViewPool.shouldBypassUrlRewrite("https://example.com/gsi/transform", isRedirect = false))
        assertTrue(WebViewPool.shouldBypassUrlRewrite("https://example.com/callback?code=123", isRedirect = true))
        assertFalse(WebViewPool.shouldBypassUrlRewrite("https://news.example.com/article?utm_source=x", isRedirect = false))
    }

    @Test
    fun `stage 1 security guards enforce github apk hosts strict assets escaping and doh privacy`() {
        assertTrue(AppUpdater.isAllowedGithubDownloadUrl("https://github.com/Andika160/Raswave/releases/download/v1.11.0/Raswave.apk"))
        assertTrue(AppUpdater.isAllowedGithubDownloadUrl("https://objects.githubusercontent.com/some/path/Raswave.apk"))
        assertFalse(AppUpdater.isAllowedGithubDownloadUrl("http://github.com/Andika160/Raswave/releases/download/v1.11.0/Raswave.apk"))
        assertFalse(AppUpdater.isAllowedGithubDownloadUrl("https://github.com.evil.example/Raswave.apk"))
        assertFalse(AppUpdater.isAllowedGithubDownloadUrl("https://example.com/Raswave.apk"))

        val nonApkStableJson = """
            {
              "tag_name": "v1.11.0",
              "name": "Only Checksum",
              "body": "notes",
              "assets": [
                { "name": "checksums.txt", "content_type": "text/plain", "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v1.11.0/checksums.txt" }
              ]
            }
        """.trimIndent()
        val parsedStable = AppUpdater.parseGithubLatestRelease(nonApkStableJson)!!
        assertEquals("", parsedStable.apkDownloadUrl)

        val evilExt = com.example.core.BrowserExtension(
            id = "ext_test",
            name = "Test",
            version = "1.0'; alert(1);//",
            script = "console.log('ok');",
            enabled = true
        )
        val wrapped = ExtensionEngine.wrapForWebView(evilExt)
        assertTrue(wrapped.contains("1.0\\'; alert(1);//"))
        assertFalse(wrapped.contains("window['__rw_ext_ext_test'] = '1.0'; alert(1);//'"))

        assertTrue(com.example.core.DohResolver.isValidPublicHttpsDohEndpoint("https://dns.quad9.net:5053/dns-query"))
        assertFalse(com.example.core.DohResolver.isValidPublicHttpsDohEndpoint("http://cloudflare-dns.com/dns-query"))
        assertFalse(com.example.core.DohResolver.isValidPublicHttpsDohEndpoint("https://127.0.0.1/dns-query"))
        assertFalse(com.example.core.DohResolver.isValidPublicHttpsDohEndpoint("https://192.168.1.1/dns-query"))
        assertFalse(com.example.core.DohResolver.isValidPublicHttpsDohEndpoint("https://10.0.0.1/dns-query"))
        assertFalse(com.example.core.DohResolver.isValidPublicHttpsDohEndpoint("https://172.16.0.1/dns-query"))
        assertFalse(com.example.core.DohResolver.isValidPublicHttpsDohEndpoint("https://localhost/dns-query"))
        assertFalse(com.example.core.DohResolver.isValidPublicHttpsDohEndpoint("https://[::1]/dns-query"))

        val customChain = DohWebTunnel.buildEndpointFallbackChain(
            DohWebTunnel.DohConfig(
                enabled = true,
                provider = com.example.core.DohProvider.CUSTOM,
                customEndpoint = "https://dns.example.org/dns-query"
            )
        )
        assertEquals(listOf("https://dns.example.org/dns-query"), customChain)

        val adguardChain = DohWebTunnel.buildEndpointFallbackChain(
            DohWebTunnel.DohConfig(
                enabled = true,
                provider = com.example.core.DohProvider.ADGUARD
            )
        )
        assertEquals(listOf(com.example.core.DohProvider.ADGUARD.endpoint), adguardChain)

        val readerJs = com.example.core.FingerprintShield.READER_MODE_JS
        assertTrue(readerJs.contains("function escHtml(s)"))
        assertTrue(readerJs.contains(".replace(/&/g, '&amp;')"))
        assertTrue(readerJs.contains(".replace(/\"/g, '&quot;')"))
        assertTrue(readerJs.contains(".replace(/'/g, '&#39;')"))
    }

    @Test
    fun `stage 2 download manager enforces https url policy and full 64-char sha256`() {
        assertTrue(AppDownloadManager.isAllowedDownloadUrl("https://github.com/Andika160/Raswave/releases/download/v1.12.0/Raswave.apk"))
        assertFalse(AppDownloadManager.isAllowedDownloadUrl("http://example.com/file.zip"))
        assertFalse(AppDownloadManager.isAllowedDownloadUrl("file:///etc/passwd"))
        assertFalse(AppDownloadManager.isAllowedDownloadUrl("javascript:alert(1)"))
        assertFalse(AppDownloadManager.isAllowedDownloadUrl("https://"))

        val digest = AppDownloadManager.computeSha256Hex("abc".byteInputStream())
        assertEquals(64, digest.length)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", digest)
        assertEquals(3, AppDownloadManager.MAX_CONCURRENT_DOWNLOADS)
    }

    @Test
    fun `stage 3 adblock aho-corasick matches overlapping patterns and respects 6gb ram tier`() {
        val engine = AdBlockEngine()
        val rules = """
            ! [TRACKER]
            /track/pixel
            ! [AD]
            /ads/banner
            ! [FINGERPRINT]
            /pixel
            @@||trusted.example^
        """.trimIndent()
        engine.clearAllAndReload(rules, listOf("/custom_block"))
        val trackersOffAdsOn = BrowserSettings(
            adBlockEnabled = true,
            antiTrackingEnabled = false,
            fingerprintProtectionEnabled = true
        )
        // Overlapping /track/pixel (disabled TRACKER) should still match /pixel (enabled FINGERPRINT)
        val overlapDecision = engine.evaluate(
            "https://news.example.com/track/pixel.gif",
            "news.example.com",
            trackersOffAdsOn
        )
        assertTrue(overlapDecision.blocked)
        assertEquals(com.example.core.FilterCategory.FINGERPRINT, overlapDecision.category)

        val customDecision = engine.evaluate(
            "https://site.example.com/assets/custom_block.js",
            "site.example.com",
            BrowserSettings(adBlockEnabled = false, antiTrackingEnabled = false, fingerprintProtectionEnabled = false)
        )
        assertTrue(customDecision.blocked)
        assertEquals(com.example.core.FilterCategory.CUSTOM, customDecision.category)

        val exempt = engine.evaluate("https://trusted.example/ads/banner.js", "news.example.com", trackersOffAdsOn)
        assertFalse(exempt.blocked)

        val tabs = listOf(TabItem(id = 1L, url = "https://example.com", lastActiveAt = 1_000_000L))
        val sixGbPlan = MemorySaverManager.computeMemoryPlan(
            tabs = tabs,
            activeTabId = 1L,
            mode = MemoryMode.PERFORMANCE,
            totalRamMb = 6144L,
            availableRamMb = 3000L,
            isLowMemory = false,
            heapUsedMb = 64L,
            heapMaxMb = 512L,
            nowMs = 1_010_000L
        )
        assertEquals("6GB_TIER", sixGbPlan.deviceTier)
        assertEquals(4, sixGbPlan.maxLiveTabs)
        assertEquals(128L, sixGbPlan.maxCacheMb)
    }

    @Test
    fun `stage 4 url sanitizer recognizes expanded multipart suffixes and private ipv6 hosts`() {
        assertEquals("tni.mil.id", UrlSanitizer.registrableDomain("portal.tni.mil.id"))
        assertEquals("nus.edu.sg", UrlSanitizer.registrableDomain("www.nus.edu.sg"))
        assertEquals("shop.com.ph", UrlSanitizer.registrableDomain("m.shop.com.ph"))
        assertEquals("news.com.cn", UrlSanitizer.registrableDomain("img.news.com.cn"))
        assertEquals("site.co.za", UrlSanitizer.registrableDomain("cdn.site.co.za"))

        assertTrue(UrlSanitizer.isPrivateOrLocalHost("localhost"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("printer.local"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("0.0.0.0"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("127.0.0.2"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("169.254.1.1"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("192.168.10.2"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("172.16.5.4"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("::1"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("[::1]"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("::"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("fc00::1"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("fd12:3456::1"))
        assertTrue(UrlSanitizer.isPrivateOrLocalHost("fe80::1"))

        assertFalse(UrlSanitizer.isPrivateOrLocalHost("172.32.0.1"))
        assertFalse(UrlSanitizer.isPrivateOrLocalHost("rust-lang.org"))
        assertFalse(UrlSanitizer.isPrivateOrLocalHost("example.com"))
    }

    @Test
    fun `stage 5 fingerprint webgl2 canvas readback, download categories, and localization fixes`() {
        val shieldJs = com.example.core.FingerprintShield.buildMitigationScript(strict = false, dnt = true)
        assertTrue(shieldJs.contains("WebGL2RenderingContext"))
        assertTrue(shieldJs.contains("HTMLCanvasElement.prototype.toBlob"))
        assertTrue(shieldJs.contains("CanvasRenderingContext2D.prototype.getImageData"))
        assertTrue(shieldJs.contains("function patchWebGl(ctor)"))

        assertEquals(
            AppDownloadManager.Companion.DownloadCategory.APPS,
            AppDownloadManager.categorizeFile("Raswave-1.15.0.apk", "application/octet-stream")
        )
        assertEquals(
            AppDownloadManager.Companion.DownloadCategory.DOCUMENTS,
            AppDownloadManager.categorizeFile("laporan.pdf", "application/pdf")
        )
        assertEquals(
            AppDownloadManager.Companion.DownloadCategory.MEDIA,
            AppDownloadManager.categorizeFile("video.mp4", "video/mp4")
        )
        assertEquals(
            AppDownloadManager.Companion.DownloadCategory.ARCHIVES,
            AppDownloadManager.categorizeFile("backup.zip", "application/zip")
        )
        assertEquals(
            AppDownloadManager.Companion.DownloadCategory.OTHER,
            AppDownloadManager.categorizeFile("data.bin", "application/octet-stream")
        )

        val idHtml = DohWebTunnel.buildRecoveryHtml(
            failedUrl = "https://duckduckgo.com/?q=test",
            host = "duckduckgo.com",
            errorDetail = "ERR_TEST",
            isIndonesian = true,
            isDarkTheme = true
        )
        val enHtml = DohWebTunnel.buildRecoveryHtml(
            failedUrl = "https://duckduckgo.com/?q=test",
            host = "duckduckgo.com",
            errorDetail = "ERR_TEST",
            isIndonesian = false,
            isDarkTheme = true
        )
        assertTrue(idHtml.contains("Perisai Jaringan Raswave"))
        assertTrue(enHtml.contains("Raswave Network Shield"))

        assertEquals("Continue", com.example.ui.theme.EnglishStrings.continueLabel)
        assertEquals("Lanjutkan", com.example.ui.theme.IndonesianStrings.continueLabel)
    }

    @Test
    fun `v1_16_0 download speed ema, eta formatting, reader mode scripts, and tab group normalization`() {
        // 1. Download speed EMA & ETA calculation (Kotlin fallback & shared contract)
        val first = AppDownloadManager.computeMetrics(
            prevSpeedBps = 0L,
            deltaBytes = 500_000L,
            elapsedMs = 1000L,
            downloadedBytes = 1_000_000L,
            totalBytes = 3_000_000L
        )
        assertEquals(500_000L, first.speedBytesPerSec)
        assertEquals(4L, first.etaSeconds)

        val smoothed = AppDownloadManager.computeMetrics(
            prevSpeedBps = 500_000L,
            deltaBytes = 1_000_000L,
            elapsedMs = 1000L,
            downloadedBytes = 2_000_000L,
            totalBytes = 3_000_000L
        )
        // EMA 0.35 * 1_000_000 + 0.65 * 500_000 = 675_000
        assertEquals(675_000L, smoothed.speedBytesPerSec)
        assertEquals(2L, smoothed.etaSeconds) // ceil(1_000_000 / 675_000) = 2s

        val unknownTotal = AppDownloadManager.computeMetrics(
            prevSpeedBps = 250_000L,
            deltaBytes = 250_000L,
            elapsedMs = 1000L,
            downloadedBytes = 500_000L,
            totalBytes = 0L
        )
        assertEquals(-1L, unknownTotal.etaSeconds)

        assertEquals("45s", AppDownloadManager.formatEta(45L, isIndonesian = false))
        assertEquals("45d", AppDownloadManager.formatEta(45L, isIndonesian = true))
        assertEquals("2m 5s", AppDownloadManager.formatEta(125L, isIndonesian = false))
        assertEquals("2m 5d", AppDownloadManager.formatEta(125L, isIndonesian = true))
        assertEquals("1j 1m", AppDownloadManager.formatEta(3660L, isIndonesian = true))
        assertTrue(AppDownloadManager.formatSpeedAndEta(first, isIndonesian = true).contains("sisa 4d"))
        assertTrue(AppDownloadManager.formatSpeedAndEta(first, isIndonesian = false).contains("4s left"))
        assertEquals("", AppDownloadManager.formatSpeedAndEta(DownloadTransferMetrics(0L, 10L), isIndonesian = false))

        // 2. Enhanced Reader Mode scripts (themes, clamped font sizes, non-reload exit)
        val sepiaSmall = FingerprintShield.buildReaderModeEnterJs(ReaderTheme.SEPIA, 8)
        assertTrue(sepiaSmall.contains("#F4ECD8"))
        assertTrue(sepiaSmall.contains("'14px'"))
        assertTrue(sepiaSmall.contains("function escHtml(s)"))
        assertTrue(sepiaSmall.contains("__rw_reader_root"))

        val lightLarge = FingerprintShield.buildReaderModeUpdateJs(ReaderTheme.LIGHT, 42)
        assertTrue(lightLarge.contains("#FBFBFD"))
        assertTrue(lightLarge.contains("'28px'"))

        val darkMid = FingerprintShield.buildReaderModeUpdateJs(ReaderTheme.DARK, 20)
        assertTrue(darkMid.contains("#111419"))
        assertTrue(darkMid.contains("'20px'"))

        val exitJs = FingerprintShield.buildReaderModeExitJs()
        assertTrue(exitJs.contains("__rustlightReaderActive = false"))
        assertTrue(exitJs.contains("removeChild"))
        assertFalse(exitJs.contains("location.reload"))

        // 3. Tab group normalization
        assertEquals("General", BrowserViewModel.normalizeGroupName("   "))
        assertEquals("General", BrowserViewModel.normalizeGroupName("Private"))
        assertEquals("General", BrowserViewModel.normalizeGroupName("all"))
        assertEquals("Riset Rust", BrowserViewModel.normalizeGroupName("  Riset   Rust  "))
        assertEquals(28, BrowserViewModel.normalizeGroupName("ABCDEFGHIJKLMNOPQRSTUVWXYZ123456").length)
    }
}


