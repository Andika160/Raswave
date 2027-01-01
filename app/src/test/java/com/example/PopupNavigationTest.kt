package com.example

import android.app.Application
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.example.core.BrowserViewModel
import com.example.core.UrlSanitizer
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PopupNavigationTest {

    @Test
    fun `extractHost returns empty for opaque non-host schemes including about blank`() {
        assertEquals("", UrlSanitizer.extractHost("about:blank"))
        assertEquals("", UrlSanitizer.extractHost("ABOUT:BLANK"))
        assertEquals("", UrlSanitizer.extractHost("data:text/html,<h1>hi</h1>"))
        assertEquals("", UrlSanitizer.extractHost("blob:https://you.com/1234"))
        assertEquals("", UrlSanitizer.extractHost("javascript:void(0)"))
        assertEquals("", UrlSanitizer.extractHost("mailto:user@example.com"))
        assertEquals("", UrlSanitizer.extractHost("tel:+628123456789"))
        assertEquals("you.com", UrlSanitizer.extractHost("https://you.com/search?q=ai"))
        assertEquals("you.com", UrlSanitizer.extractHost("https://www.you.com/"))
    }

    @Test
    fun `shouldHandleWindowOpenAsNewTab handles normal user anchor taps directly`() {
        val direct = WebViewPool.shouldHandleWindowOpenAsNewTab(
            isDialog = false,
            isUserGesture = true,
            hitTestType = WebView.HitTestResult.SRC_ANCHOR_TYPE,
            hitTestExtra = "https://you.com/search?q=raswave"
        )
        assertEquals("https://you.com/search?q=raswave", direct)
    }

    @Test
    fun `shouldHandleWindowOpenAsNewTab preserves WebViewTransport for auth dialogs and non-anchor hits`() {
        // OAuth / SSO hosts must keep window.opener and postMessage intact
        assertNull(
            WebViewPool.shouldHandleWindowOpenAsNewTab(
                isDialog = false,
                isUserGesture = true,
                hitTestType = WebView.HitTestResult.SRC_ANCHOR_TYPE,
                hitTestExtra = "https://accounts.google.com/o/oauth2/v2/auth"
            )
        )
        assertNull(
            WebViewPool.shouldHandleWindowOpenAsNewTab(
                isDialog = false,
                isUserGesture = true,
                hitTestType = WebView.HitTestResult.SRC_ANCHOR_TYPE,
                hitTestExtra = "https://you.com/signin?next=/"
            )
        )
        // Dialogs and non-gesture script opens must keep transport path
        assertNull(
            WebViewPool.shouldHandleWindowOpenAsNewTab(
                isDialog = true,
                isUserGesture = true,
                hitTestType = WebView.HitTestResult.SRC_ANCHOR_TYPE,
                hitTestExtra = "https://you.com/"
            )
        )
        assertNull(
            WebViewPool.shouldHandleWindowOpenAsNewTab(
                isDialog = false,
                isUserGesture = false,
                hitTestType = WebView.HitTestResult.SRC_ANCHOR_TYPE,
                hitTestExtra = "https://you.com/"
            )
        )
        // Image anchors return the image src in hitTestExtra, not the link destination
        assertNull(
            WebViewPool.shouldHandleWindowOpenAsNewTab(
                isDialog = false,
                isUserGesture = true,
                hitTestType = WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE,
                hitTestExtra = "https://you.com/logo.png"
            )
        )
        // Unsafe or opaque schemes are ignored
        assertNull(
            WebViewPool.shouldHandleWindowOpenAsNewTab(
                isDialog = false,
                isUserGesture = true,
                hitTestType = WebView.HitTestResult.SRC_ANCHOR_TYPE,
                hitTestExtra = "about:blank"
            )
        )
        assertNull(
            WebViewPool.shouldHandleWindowOpenAsNewTab(
                isDialog = false,
                isUserGesture = true,
                hitTestType = WebView.HitTestResult.SRC_ANCHOR_TYPE,
                hitTestExtra = "javascript:window.open()"
            )
        )
    }

    @Test
    fun `onCreatePopupTab and onAbortPopupTab restore parent cleanly without polluting closedTabStack`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        val initialTabId = vm.uiState.value.activeTabId
        val initialClosedCount = vm.uiState.value.closedTabStack.size

        val popup = vm.onCreatePopupTab(initialTabId)
        assertNotNull(popup)
        val popupId = popup!!.id
        assertEquals(popupId, vm.uiState.value.activeTabId)
        assertEquals("", popup.host)
        assertFalse(popup.isHttps)

        vm.onAbortPopupTab(popupId)

        assertEquals(initialTabId, vm.uiState.value.activeTabId)
        assertTrue(vm.uiState.value.tabs.none { it.id == popupId })
        assertEquals(initialClosedCount, vm.uiState.value.closedTabStack.size)
    }

    @Test
    fun `version metadata is bumped to 1_25_11`() {
        assertEquals("1.25.16", BuildConfig.VERSION_NAME)
        assertEquals(1_025_016, BuildConfig.VERSION_CODE)
    }
}
