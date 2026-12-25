package com.example

import com.example.core.AdBlockEngine
import com.example.core.AppDownloadManager
import com.example.core.AppFileOpener
import com.example.core.AppLanguage
import com.example.core.AppUpdater
import com.example.core.BrowserSettings
import com.example.core.ExtensionEngine
import com.example.core.ExtensionRunAt
import com.example.core.FilterCategory
import com.example.core.MemoryMode
import com.example.core.MemorySaverManager
import com.example.core.SearchEngine
import com.example.core.SearchSuggestionClient
import com.example.core.TabItem
import com.example.core.UrlSanitizer
import com.example.core.VisualCache
import com.example.core.WebViewPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
