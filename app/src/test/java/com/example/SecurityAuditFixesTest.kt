package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppFileOpener
import com.example.core.AppUpdater
import com.example.core.DohResolver
import com.example.core.DohWebTunnel
import com.example.core.ExtensionEngine
import com.example.core.FingerprintShield
import com.example.core.ReaderTheme
import com.example.core.SiteNotificationDispatcher
import com.example.core.WebViewPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityAuditFixesTest {

    @Test
    fun `H1 - bridge scripts prefer authenticated web message listener`() {
        val notifJs = FingerprintShield.buildNotificationBridgeScript("default")
        assertTrue(notifJs.contains("window.__rwNotifMsg"))
        assertTrue(notifJs.contains("postMessage"))

        val permJs = FingerprintShield.buildPermissionsBridgeScript()
        assertTrue(permJs.contains("window.__rwPermMsg"))
        assertTrue(permJs.contains("window.__rwApplyPermStates"))
        // Legacy fallback retained for older WebViews
        assertTrue(permJs.contains("__rwPermBridge.getPermissionState"))
    }

    @Test
    fun `H2 - userscript requires explicit match header and starts disabled`() {
        val noMatch = """
            // ==UserScript==
            // @name No Match Script
            // ==/UserScript==
            console.log("hi");
        """.trimIndent()
        val threw = runCatching {
            ExtensionEngine.parseUserScript(noMatch, fallbackName = "Bad")
        }.isFailure
        assertTrue("Userscript without @match/@include must be rejected", threw)

        val valid = """
            // ==UserScript==
            // @name Safe Script
            // @match https://example.com/*
            // ==/UserScript==
            console.log("ok");
        """.trimIndent()
        val parsed = ExtensionEngine.parseUserScript(valid, fallbackName = "Safe")
        assertFalse("Newly parsed userscript must start disabled", parsed.enabled)
        assertEquals(ExtensionEngine.computeSha256(parsed.script), parsed.sha256)

        val encoded = ExtensionEngine.encodeCustomExtensionsJson(listOf(parsed.copy(enabled = true)))
        val arr = org.json.JSONArray(encoded)
        arr.getJSONObject(0).put("script", parsed.script + "\nconsole.log('tampered');")
        val decoded = ExtensionEngine.decodeCustomExtensionsJson(arr.toString())
        assertEquals(1, decoded.size)
        assertFalse("Extension with tampered sha256 must be disabled", decoded.first().enabled)
    }

    @Test
    fun `H3 - AppFileOpener restricts FileProvider paths to allowed download dirs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val allowedDownload = File(File(context.filesDir, "downloads"), "report.pdf").apply {
            parentFile?.mkdirs()
            writeText("ok")
        }
        val allowedCache = File(File(context.cacheDir, "shared"), "share.txt").apply {
            parentFile?.mkdirs()
            writeText("ok")
        }
        val forbiddenDb = File(File(context.filesDir, "databases"), "secret.db").apply {
            parentFile?.mkdirs()
            writeText("nope")
        }
        val traversal = File(File(context.filesDir, "downloads"), "../databases/secret.db")

        assertTrue(AppFileOpener.isAllowedDownloadFile(context, allowedDownload))
        assertTrue(AppFileOpener.isAllowedDownloadFile(context, allowedCache))
        assertFalse(AppFileOpener.isAllowedDownloadFile(context, forbiddenDb))
        assertFalse(AppFileOpener.isAllowedDownloadFile(context, traversal))
    }

    @Test
    fun `M2 - DohResolver blocks private, loopback, CGNAT, ULA, and obfuscated endpoints`() {
        val blockedIps = listOf(
            "127.0.0.1",
            "10.0.0.1",
            "172.16.0.1",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "0.0.0.0",
            "::1",
            "fc00::1",
            "fd12:3456::1",
            "fe80::1",
            "::ffff:127.0.0.1"
        )
        blockedIps.forEach { ip ->
            assertTrue(
                "Expected $ip to be blocked as private/internal",
                DohResolver.isBlockedPrivateAddress(InetAddress.getByName(ip))
            )
        }
        assertFalse(DohResolver.isBlockedPrivateAddress(InetAddress.getByName("1.1.1.1")))
        assertFalse(DohResolver.isBlockedPrivateAddress(InetAddress.getByName("8.8.8.8")))

        assertFalse(DohResolver.isValidPublicHttpsDohEndpoint("http://1.1.1.1/dns-query"))
        assertFalse(DohResolver.isValidPublicHttpsDohEndpoint("https://localhost/dns-query"))
        assertFalse(DohResolver.isValidPublicHttpsDohEndpoint("https://foo.localhost/dns-query"))
        assertFalse(DohResolver.isValidPublicHttpsDohEndpoint("https://2130706433/dns-query"))
        assertFalse(DohResolver.isValidPublicHttpsDohEndpoint("https://0x7f000001/dns-query"))
        assertFalse(DohResolver.isValidPublicHttpsDohEndpoint("https://[::ffff:127.0.0.1]/dns-query"))
        assertFalse(DohResolver.isValidPublicHttpsDohEndpoint("https://100.64.0.1/dns-query"))
        assertTrue(DohResolver.isValidPublicHttpsDohEndpoint("https://1.1.1.1/dns-query"))
        assertTrue(DohResolver.isValidPublicHttpsDohEndpoint("https://dns.quad9.net/dns-query"))
    }

    @Test
    fun `M3 - SiteNotificationDispatcher rate limits repeated notifications per origin`() {
        SiteNotificationDispatcher.resetRateLimitsForTest()
        val origin = "https://noisy.example"
        assertTrue(SiteNotificationDispatcher.checkAndRecordRateLimit(origin, 1_000L))
        assertTrue(SiteNotificationDispatcher.checkAndRecordRateLimit(origin, 2_000L))
        assertTrue(SiteNotificationDispatcher.checkAndRecordRateLimit(origin, 3_000L))
        assertFalse("4th notification inside 10s window must be blocked",
            SiteNotificationDispatcher.checkAndRecordRateLimit(origin, 4_000L)
        )
        assertTrue("Other origin must not be affected",
            SiteNotificationDispatcher.checkAndRecordRateLimit("https://quiet.example", 4_000L)
        )
        assertTrue("Window expiry must allow notifications again",
            SiteNotificationDispatcher.checkAndRecordRateLimit(origin, 12_000L)
        )
    }

    @Test
    fun `M5 - AppUpdater restricts GitHub download hosts and release paths`() {
        assertTrue(
            AppUpdater.isAllowedGithubDownloadUrl(
                "https://github.com/Andika160/Raswave/releases/download/v1.25.16/Raswave-v1.25.16.apk"
            )
        )
        assertTrue(
            AppUpdater.isAllowedGithubDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset-123/asset"
            )
        )
        assertFalse(
            AppUpdater.isAllowedGithubDownloadUrl(
                "https://github.com/EvilOrg/Malware/releases/download/v1.0/app.apk"
            )
        )
        assertFalse(
            AppUpdater.isAllowedGithubDownloadUrl(
                "https://raw.githubusercontent.com/evil/repo/main/app.apk"
            )
        )
        assertFalse(
            AppUpdater.isAllowedGithubDownloadUrl(
                "https://evil.githubusercontent.com/app.apk"
            )
        )
        assertFalse(
            AppUpdater.isAllowedGithubDownloadUrl(
                "http://github.com/Andika160/Raswave/releases/download/v1.25.16/Raswave.apk"
            )
        )
    }

    @Test
    fun `L1 and L2 - DohWebTunnel sets security headers and enforces single-use recovery tokens`() {
        val response = DohWebTunnel.buildRecoveryWebResponse(
            failedUrl = "https://example.com",
            host = "example.com",
            errorDetail = "Network connection failed",
            isIndonesian = true,
            isDarkTheme = true
        )
        assertEquals("nosniff", response.responseHeaders["X-Content-Type-Options"])
        val csp = response.responseHeaders["Content-Security-Policy"].orEmpty()
        assertTrue("Recovery CSP must restrict default-src", csp.contains("default-src 'none'"))
        assertFalse("Recovery CSP must not allow script-src", csp.contains("script-src"))

        val token = DohWebTunnel.issueRecoveryToken()
        val actionUrl = "raswave-action://retry?url=https%3A%2F%2Fexample.com&token=$token"
        assertNotNull("First token use must succeed", DohWebTunnel.parseRecoveryAction(actionUrl))
        assertNull("Replayed single-use token must be rejected", DohWebTunnel.parseRecoveryAction(actionUrl))
        assertNull(
            "Invalid token must be rejected",
            DohWebTunnel.parseRecoveryAction("raswave-action://retry?url=https%3A%2F%2Fexample.com&token=bad")
        )
    }

    @Test
    fun `L3 - ExtensionEngine wildcardMatch avoids catastrophic backtracking`() {
        val pattern = "*a*a*a*a*a*a*a*a*a*a*a*a*a*b"
        val input = "a".repeat(80)
        val startMs = System.currentTimeMillis()
        assertFalse(ExtensionEngine.wildcardMatch(pattern, input))
        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue("wildcardMatch took too long: ${elapsedMs}ms", elapsedMs < 200L)
        assertTrue(ExtensionEngine.wildcardMatch("https://*.example.com/*", "https://app.example.com/chat"))
        assertFalse(ExtensionEngine.wildcardMatch("https://*.example.com/*", "https://evil.org/chat"))
    }

    @Test
    fun `L4 - blob download helpers enforce per-tab nonce and clear on cross-origin nav`() {
        val nonce = "test_nonce_abc123"
        val hookJs = WebViewPool.buildBlobDownloadHookJs(nonce)
        assertTrue(hookJs.contains("HELPER_NONCE"))
        assertTrue(hookJs.contains(nonce))
        assertTrue(hookJs.contains("__rwClearCapturedBlobs"))

        val fetchJs = WebViewPool.buildBlobFetchScript(
            blobUrl = "blob:https://chatgpt.com/1234",
            token = "tok1",
            maxBytes = 1024L,
            helperNonce = nonce
        )
        assertTrue(fetchJs.contains(nonce))
        assertTrue(fetchJs.contains("__rwGetCapturedBlob"))
        assertTrue(fetchJs.contains("__rwReleaseBlob"))
    }

    @Test
    fun `L5 - Reader Mode JS uses safe DOM APIs without innerHTML`() {
        val js = FingerprintShield.buildReaderModeEnterJs(ReaderTheme.DARK, 18)
        assertFalse("Reader Mode JS must not assign innerHTML", js.contains("innerHTML"))
        assertTrue(js.contains("createElement"))
        assertTrue(js.contains("textContent"))
    }
}
