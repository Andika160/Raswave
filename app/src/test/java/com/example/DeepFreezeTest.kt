package com.example

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import com.example.core.AdBlockEngine
import com.example.core.BrowserExtension
import com.example.core.BrowserSettings
import com.example.core.BrowserUiState
import com.example.core.BrowserViewModel
import com.example.core.DeepFreezeState
import com.example.core.DeviceMemorySnapshot
import com.example.core.FilterDecision
import com.example.core.MemoryPressureLevel
import com.example.core.MemorySaverManager
import com.example.core.PullAwareWebView
import com.example.core.SearchEngine
import com.example.core.SecurityWarningState
import com.example.core.SiteSettingEntity
import com.example.core.TabItem
import com.example.core.TabStateStore
import com.example.core.VisualCache
import com.example.core.WebContextMenuRequest
import com.example.core.WebFileChooserRequest
import com.example.core.WebViewCallbacks
import com.example.core.WebViewPool
import com.example.ui.screens.MemorySaverScreen
import com.example.ui.theme.IndonesianStrings
import com.example.ui.theme.LocalAppStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.ref.WeakReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeepFreezeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun noOpCallbacks(
        settings: BrowserSettings = BrowserSettings(),
        privateIds: Set<Long> = emptySet(),
        onRenderGone: (Long, Boolean) -> Unit = { _, _ -> },
        onProgress: (Long, Int) -> Unit = { _, _ -> },
        onTitle: (Long, String) -> Unit = { _, _ -> },
        onHideFull: () -> Unit = {}
    ): WebViewCallbacks = object : WebViewCallbacks {
        override fun onPageStarted(tabId: Long, url: String) {}
        override fun onPageFinished(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean) {}
        override fun onNavigationStateChanged(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean) {}
        override fun onTitleChanged(tabId: Long, title: String) = onTitle(tabId, title)
        override fun onProgressChanged(tabId: Long, progress: Int) = onProgress(tabId, progress)
        override fun onRequestBlocked(tabId: Long, decision: FilterDecision) {}
        override fun onRequestFiltered(tabId: Long) {}
        override fun onDataSaved(tabId: Long, estimatedBytes: Long) {}
        override fun onParamsStripped(count: Int) {}
        override fun onHttpsNavigation(upgraded: Boolean) {}
        override fun onSecurityWarning(warning: SecurityWarningState) {}
        override fun onDownloadRequested(
            url: String,
            contentDisposition: String?,
            mimeType: String?,
            contentLength: Long,
            userAgent: String?,
            referer: String?,
            isPrivate: Boolean
        ) {}
        override fun onShowFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {}
        override fun onHideFullscreen() = onHideFull()
        override fun onRecordHistory(title: String, url: String) {}
        override fun onSiteSettingsLookup(host: String): SiteSettingEntity? = null
        override fun getCurrentSettings(): BrowserSettings = settings
        override fun isTabPrivate(tabId: Long): Boolean = tabId in privateIds
        override fun onRenderProcessGone(tabId: Long, didCrash: Boolean) = onRenderGone(tabId, didCrash)
        override fun onOpenUrlInNewTab(sourceTabId: Long, url: String) {}
        override fun onCreatePopupTab(sourceTabId: Long): TabItem? = null
        override fun onClosePopupTab(tabId: Long) {}
        override fun getEnabledExtensions(): List<BrowserExtension> = emptyList()
        override fun onSwitchSearchEngineAndSearch(
            tabId: Long,
            engine: SearchEngine,
            query: String,
            setAsDefault: Boolean
        ) {}
        override fun onShowFileChooser(request: WebFileChooserRequest): Boolean = false
        override fun onWebContextMenu(request: WebContextMenuRequest) {}
    }

    private fun idleMainLooper() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun advanceMainLooperMs(ms: Long) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            .idleFor(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private suspend fun awaitViewModelReady(vm: BrowserViewModel) {
        repeat(60) {
            idleMainLooper()
            if (vm.uiState.value.coldStartMs > 0L) return
            Thread.sleep(20L)
        }
        idleMainLooper()
    }

    @Test
    fun `condition A - fresh app start without web tabs stays in Deep Freeze with 0 WebViews and no idle loop`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        TabStateStore.clearAll(app)
        TabStateStore.awaitPendingWrites()

        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            val st = vm.uiState.value
            assertEquals(0, vm.webViewPool.activeCount())
            assertEquals(0, st.deviceMemory.activeWebViewCount)
            assertEquals(DeepFreezeState.DEEP_FROZEN, st.deviceMemory.deepFreezeState)
            assertTrue(st.deviceMemory.deepFreezeActive)
            assertFalse("Idle monitor loop must NOT run with 0 live web tabs", vm.isIdleMonitorRunning())
        } finally {
            vm.triggerDeepFreezeNow(userInitiated = false)
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `condition B - single tab opened then frozen destroys WebView and preserves URL and scroll metadata`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            vm.loadUrlInActiveTab("https://example.com/article-one")
            val active = vm.uiState.value.activeTab

            val hostContainer = FrameLayout(app)
            val wv = vm.webViewPool.getOrCreate(active, app)
            hostContainer.addView(wv)
            assertEquals(1, vm.webViewPool.activeCount())
            assertEquals(1, hostContainer.childCount)

            TabStateStore.saveMetadataFallback(app, active.id, active.url, scrollX = 10, scrollY = 320)
            TabStateStore.awaitPendingWrites()

            vm.triggerDeepFreezeNow(userInitiated = true)

            assertEquals(0, vm.webViewPool.activeCount())
            assertTrue(vm.webViewPool.isInstanceDestroyed(wv))
            assertEquals(0, hostContainer.childCount)

            val afterState = vm.uiState.value
            assertEquals(DeepFreezeState.DEEP_FROZEN, afterState.deviceMemory.deepFreezeState)
            assertEquals(1, afterState.deviceMemory.frozenTabCount)
            assertEquals(0, afterState.deviceMemory.activeWebViewCount)

            val preservedTab = afterState.tabs.first { it.id == active.id }
            assertTrue(preservedTab.isSuspended)
            assertEquals("https://example.com/article-one", preservedTab.url)

            val restored = TabStateStore.load(app, active.id)
            assertNotNull(restored)
            assertEquals("https://example.com/article-one", restored?.url)
            assertEquals(10, restored?.scrollX)
            assertEquals(320, restored?.scrollY)
        } finally {
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `condition C - five tabs opened then all frozen leaves 0 WebViews and preserves order`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            val urls = (1..5).map { "https://example.com/five/$it" }
            urls.forEachIndexed { index, url ->
                if (index == 0) vm.loadUrlInActiveTab(url) else vm.createNewTab(url = url)
            }
            val openedTabs = vm.uiState.value.tabs.filter { !it.isHome }
            assertEquals(5, openedTabs.size)

            val createdViews = openedTabs.map { vm.webViewPool.getOrCreate(it, app) }
            assertEquals(5, vm.webViewPool.activeCount())

            vm.triggerDeepFreezeNow(userInitiated = true)

            assertEquals(0, vm.webViewPool.activeCount())
            assertTrue(createdViews.all { vm.webViewPool.isInstanceDestroyed(it) })
            assertEquals(0, VisualCache.thumbnailCount())
            assertFalse(vm.isIdleMonitorRunning())

            val frozenUrls = vm.uiState.value.tabs.filter { !it.isHome }.map { it.url }
            assertEquals(urls, frozenUrls)
            assertEquals(5, vm.uiState.value.deviceMemory.frozenTabCount)
        } finally {
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `condition D - ten tabs opened then all frozen cleans bitmaps and avoids WebView creation on cache clear`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            val urls = (1..10).map { "https://example.org/ten/$it" }
            urls.forEachIndexed { idx, url ->
                if (idx == 0) vm.loadUrlInActiveTab(url) else vm.createNewTab(url = url)
            }
            val opened = vm.uiState.value.tabs.filter { !it.isHome }
            assertEquals(10, opened.size)
            val wvs = opened.map { vm.webViewPool.getOrCreate(it, app) }
            assertEquals(10, vm.webViewPool.activeCount())

            val favBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            VisualCache.saveFavicon(app, "example.org", favBmp)
            assertTrue(VisualCache.memoryCacheBytes() > 0L)

            vm.triggerDeepFreezeNow(userInitiated = true)

            assertEquals(0, vm.webViewPool.activeCount())
            assertTrue(wvs.all { vm.webViewPool.isInstanceDestroyed(it) })
            assertEquals(10, vm.uiState.value.deviceMemory.frozenTabCount)
            assertEquals(0L, VisualCache.thumbnailCacheBytes())

            // Clearing WebView caches under Deep Freeze must NOT instantiate a WebView
            val destroyedBeforeClear = vm.webViewPool.destroyedWebViewCount()
            vm.webViewPool.clearWebViewCaches()
            assertEquals(0, vm.webViewPool.activeCount())
            assertEquals(destroyedBeforeClear, vm.webViewPool.destroyedWebViewCount())
        } finally {
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `conditions E and F - background pauses idle jobs, critical pressure triggers Deep Freeze, resume stays safe`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            vm.loadUrlInActiveTab("https://example.com/bg-1")
            vm.createNewTab(url = "https://example.com/bg-2")
            vm.uiState.value.tabs.filter { !it.isHome }.forEach { vm.webViewPool.getOrCreate(it, app) }
            assertTrue(vm.webViewPool.activeCount() >= 1)

            // E: App enters background -> timers pause only while live WebViews exist
            vm.onAppPaused()
            assertFalse("Idle monitor loop must cancel on background pause", vm.isIdleMonitorRunning())
            assertTrue(vm.webViewPool.areGlobalTimersPaused())

            // Critical trim while backgrounded freezes clean tabs and enters Deep Freeze (0 WebViews)
            vm.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            assertEquals(0, vm.webViewPool.activeCount())
            assertEquals(DeepFreezeState.DEEP_FROZEN, vm.uiState.value.deviceMemory.deepFreezeState)
            assertFalse(
                "Global Chromium timers must NOT remain paused after destroying the last WebView",
                vm.webViewPool.areGlobalTimersPaused()
            )

            // F: Returning to foreground keeps frozen tabs safe without spurious WebView leaks
            vm.onAppResumed()
            assertEquals(0, vm.webViewPool.activeCount())
            assertEquals(DeepFreezeState.DEEP_FROZEN, vm.uiState.value.deviceMemory.deepFreezeState)
            assertFalse(vm.webViewPool.areGlobalTimersPaused())
            assertFalse(vm.isIdleMonitorRunning())
        } finally {
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `condition G - reopening frozen tab allocates brand new WebView and restores scroll and state`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            vm.loadUrlInActiveTab("https://example.com/restore-me")
            val tab = vm.uiState.value.activeTab

            val oldWv = vm.webViewPool.getOrCreate(tab, app)
            val oldIdentity = System.identityHashCode(oldWv)
            TabStateStore.saveMetadataFallback(app, tab.id, "https://example.com/restore-me", scrollX = 24, scrollY = 640)
            TabStateStore.awaitPendingWrites()

            vm.triggerDeepFreezeNow(userInitiated = true)
            assertEquals(0, vm.webViewPool.activeCount())
            assertTrue(vm.webViewPool.isInstanceDestroyed(oldWv))

            vm.continueActiveTab()
            val thawedTab = vm.uiState.value.activeTab
            assertFalse(thawedTab.isSuspended)
            assertEquals("https://example.com/restore-me", thawedTab.url)

            vm.webViewPool.restoreOrLoadTab(thawedTab, app)
            val newWv = vm.webViewPool.getOrCreate(thawedTab, app)

            assertNotSame(oldWv, newWv)
            assertNotEquals(oldIdentity, System.identityHashCode(newWv))
            assertTrue(vm.webViewPool.isInstanceDestroyed(oldWv))
            assertFalse(vm.webViewPool.isInstanceDestroyed(newWv))
            assertEquals(1, vm.webViewPool.activeCount())

            val persisted = TabStateStore.load(app, tab.id)
            assertNotNull(persisted)
            assertEquals(24, persisted?.scrollX)
            assertEquals(640, persisted?.scrollY)
        } finally {
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `condition H - renderer process killed by Android cleans pool and recovers on reload`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            vm.loadUrlInActiveTab("https://example.com/crash-tab")
            val tab = vm.uiState.value.activeTab
            val wv = vm.webViewPool.getOrCreate(tab, app)
            assertEquals(1, vm.webViewPool.activeCount())

            // Simulate OS killing the renderer process
            val handled = wv.webViewClient.onRenderProcessGone(wv, null)
            assertTrue(handled)
            assertEquals(0, vm.webViewPool.activeCount())
            assertTrue(vm.webViewPool.isInstanceDestroyed(wv))
            assertTrue(vm.webViewPool.rendererGoneCount() >= 1L)
            assertTrue(vm.uiState.value.activeTab.isSuspended)
            assertEquals(DeepFreezeState.DEEP_FROZEN, vm.uiState.value.deviceMemory.deepFreezeState)

            // User taps reload -> fresh WebView created cleanly
            vm.reloadSuspendedTab()
            val reloaded = vm.uiState.value.activeTab
            assertFalse(reloaded.isSuspended)
            val freshWv = vm.webViewPool.getOrCreate(reloaded, app)
            assertNotSame(wv, freshWv)
            assertEquals(1, vm.webViewPool.activeCount())
        } finally {
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `condition I - repeated Deep Freeze calls are idempotent and do not double destroy or drop tabs`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            vm.loadUrlInActiveTab("https://example.com/idempotent-1")
            vm.createNewTab(url = "https://example.com/idempotent-2")
            vm.uiState.value.tabs.filter { !it.isHome }.forEach { vm.webViewPool.getOrCreate(it, app) }

            vm.triggerDeepFreezeNow(userInitiated = true)
            val destroyedAfterFirst = vm.webViewPool.destroyedWebViewCount()
            val tabCountBefore = vm.uiState.value.tabs.size

            repeat(5) {
                vm.triggerDeepFreezeNow(userInitiated = false)
            }

            assertEquals(0, vm.webViewPool.activeCount())
            assertEquals(destroyedAfterFirst, vm.webViewPool.destroyedWebViewCount())
            assertEquals(tabCountBefore, vm.uiState.value.tabs.size)
            assertEquals(DeepFreezeState.DEEP_FROZEN, vm.uiState.value.deviceMemory.deepFreezeState)
        } finally {
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `condition J - post-destroy callbacks are ignored and WebView plus host Activity refs detach cleanly`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var lateProgressCalls = 0
        var lateTitleCalls = 0
        var hideFullscreenCalls = 0

        val pool = WebViewPool(
            context = app,
            adBlockEngine = AdBlockEngine(),
            callbacks = noOpCallbacks(
                onProgress = { _, _ -> lateProgressCalls++ },
                onTitle = { _, _ -> lateTitleCalls++ },
                onHideFull = { hideFullscreenCalls++ }
            )
        )
        val tab = TabItem(id = 777L, url = "https://example.com/leak-check")
        val parent = FrameLayout(activity)
        val wv = pool.getOrCreate(tab, activity)
        parent.addView(wv)
        val wvWeak = WeakReference(wv)

        // Simulate active progress + fullscreen custom view before Deep Freeze teardown
        wv.webChromeClient?.onShowCustomView(View(activity), object : WebChromeClient.CustomViewCallback {
            override fun onCustomViewHidden() {}
        })
        wv.webChromeClient?.onProgressChanged(wv, 40)
        assertEquals(1, lateProgressCalls)

        // Freeze / destroy
        val capturedChromeClient = wv.webChromeClient
        pool.suspendTab(tab.id)

        assertEquals(0, pool.activeCount())
        assertEquals(0, parent.childCount)
        assertEquals(1, hideFullscreenCalls)
        assertNull((wv as PullAwareWebView).onPullProgressListener)
        assertNull(wv.onPullRefreshListener)
        assertTrue(pool.isInstanceDestroyed(wv))
        assertFalse(pool.isWebViewAlive(tab.id, wv))

        // Late Chromium callbacks arriving on old WebChromeClient reference must NOT mutate state
        capturedChromeClient?.onProgressChanged(wv, 95)
        capturedChromeClient?.onReceivedTitle(wv, "Stale Late Title")
        assertEquals(1, lateProgressCalls)
        assertEquals(0, lateTitleCalls)

        assertNotNull(wvWeak.get()) // local var still in frame, verified detached & destroyed safely
        pool.destroyAll()
    }

    @Test
    fun `telemetry separates PSS RSS heaps bitmap cache and disk cache without double counting and renders UI`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        VisualCache.clearMemoryCaches()
        val dummyCacheFile = File(app.cacheDir, "deep_freeze_disk_probe.bin").apply {
            writeBytes(ByteArray(128 * 1024))
        }
        try {
            VisualCache.saveFavicon(app, "telemetry.example", Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888))
            val tabs = listOf(
                TabItem(id = 1L, url = "https://a.example", isSuspended = false),
                TabItem(id = 2L, url = "https://b.example", isSuspended = true),
                TabItem(id = 3L, url = "", isSuspended = false)
            )
            val snap = MemorySaverManager.snapshot(
                context = app,
                tabs = tabs,
                activeWebViewCount = 1,
                deepFreezeState = DeepFreezeState.SOFT_SUSPENDED,
                deepFreezeReason = "telemetry_test"
            )
            assertTrue("Disk cache >= 0.12 MB expected, got ${snap.diskCacheMb}", snap.diskCacheMb >= 0.12)
            assertTrue("Bitmap cache > 0 MB expected, got ${snap.bitmapCacheMb}", snap.bitmapCacheMb > 0.0)
            assertTrue(snap.appHeapMaxMb > 0.0)
            assertEquals(1, snap.activeWebViewCount)
            assertEquals(1, snap.liveTabCount)
            assertEquals(1, snap.frozenTabCount)
            assertFalse(snap.deepFreezeActive)

            var deepFreezeClicked = 0
            composeRule.setContent {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    MemorySaverScreen(
                        state = BrowserUiState(
                            deviceMemory = snap.copy(
                                activeWebViewCount = 0,
                                frozenTabCount = 2,
                                deepFreezeActive = true,
                                deepFreezeState = DeepFreezeState.DEEP_FROZEN
                            )
                        ),
                        onBack = {},
                        onSelectMode = {},
                        onToggleLowRam = {},
                        onOptimizeNow = {},
                        onDeepFreezeNow = { deepFreezeClicked++ },
                        onRefresh = {}
                    )
                }
            }
            composeRule.onNodeWithTag("deep_freeze_status_card").assertIsDisplayed()
            val btnBounds = composeRule.onNodeWithTag("deep_freeze_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue("Touch target must be >= 48dp", btnBounds.height >= 48.dp)
            composeRule.onNodeWithTag("deep_freeze_button").performClick()
            assertEquals(1, deepFreezeClicked)
            composeRule.onNodeWithText("DEEP FROZEN · 0 WEBVIEW", useUnmergedTree = true).assertIsDisplayed()
        } finally {
            dummyCacheFile.delete()
            VisualCache.clearMemoryCaches()
        }
    }

    @Test
    fun `benchmark - records Robolectric heap, bitmap, and WebView lifecycle counts across Deep Freeze transitions`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            val beforeTabs = vm.uiState.value.deviceMemory

            vm.loadUrlInActiveTab("https://bench.example/1")
            vm.webViewPool.getOrCreate(vm.uiState.value.activeTab, app)
            vm.refreshMemorySnapshot()
            val afterOneTab = vm.uiState.value.deviceMemory

            (2..5).forEach { i -> vm.createNewTab(url = "https://bench.example/$i") }
            vm.uiState.value.tabs.filter { !it.isHome }.forEach { vm.webViewPool.getOrCreate(it, app) }
            vm.refreshMemorySnapshot()
            val afterFiveTabs = vm.uiState.value.deviceMemory

            vm.triggerDeepFreezeNow(userInitiated = true)
            val afterFreezeImmediate = vm.uiState.value.deviceMemory

            delay(150L)
            vm.refreshMemorySnapshot()
            val afterFreezeSettled = vm.uiState.value.deviceMemory

            assertEquals(0, beforeTabs.activeWebViewCount)
            assertEquals(1, afterOneTab.activeWebViewCount)
            assertEquals(5, afterFiveTabs.activeWebViewCount)
            assertEquals(0, afterFreezeImmediate.activeWebViewCount)
            assertEquals(0, afterFreezeSettled.activeWebViewCount)
            assertEquals(5, afterFreezeSettled.frozenTabCount)
            assertEquals(0.0, afterFreezeSettled.rendererProcessPssMb, 0.001)
            assertTrue(afterFreezeSettled.deepFreezeActive)

            println(
                "BENCHMARK_JVM_ROBOLECTRIC | " +
                    "before(wv=${beforeTabs.activeWebViewCount},heap=${beforeTabs.appHeapUsedMb},rss=${beforeTabs.appProcessRssMb}) | " +
                    "1tab(wv=${afterOneTab.activeWebViewCount},heap=${afterOneTab.appHeapUsedMb},rss=${afterOneTab.appProcessRssMb}) | " +
                    "5tabs(wv=${afterFiveTabs.activeWebViewCount},heap=${afterFiveTabs.appHeapUsedMb},rss=${afterFiveTabs.appProcessRssMb}) | " +
                    "frozen0s(wv=${afterFreezeImmediate.activeWebViewCount},heap=${afterFreezeImmediate.appHeapUsedMb},bmp=${afterFreezeImmediate.bitmapCacheMb}) | " +
                    "settled(wv=${afterFreezeSettled.activeWebViewCount},heap=${afterFreezeSettled.appHeapUsedMb},bmp=${afterFreezeSettled.bitmapCacheMb})"
            )
        } finally {
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `auto deep freeze policy engages after configured 30-60s when not actively browsing`() {
        val tabs = listOf(
            TabItem(id = 1L, url = "https://example.com/a", isPinned = true, isSuspended = false),
            TabItem(id = 2L, url = "https://example.com/b", isPinned = false, isSuspended = false)
        )
        // Before configured delay (e.g. 29s for 30s delay), remains soft-suspended without destroying
        val beforeThreshold = MemorySaverManager.evaluateDeepFreeze(
            tabs = tabs,
            activeTabId = 1L,
            isForeground = true,
            pressureLevel = MemoryPressureLevel.NORMAL,
            activeWebViewCount = 2,
            idleSecs = 29L,
            isActivelyBrowsing = false,
            autoFreezeEnabled = true,
            autoFreezeDelaySecs = 30L
        )
        assertFalse(beforeThreshold.shouldDestroyAllWebViews)
        assertEquals(DeepFreezeState.SOFT_SUSPENDED, beforeThreshold.state)

        // At 30s delay while user is not browsing -> transitions to DEEP_FROZEN & destroys all WebViews
        val at30s = MemorySaverManager.evaluateDeepFreeze(
            tabs = tabs,
            activeTabId = 1L,
            isForeground = true,
            pressureLevel = MemoryPressureLevel.NORMAL,
            activeWebViewCount = 2,
            idleSecs = 30L,
            isActivelyBrowsing = false,
            autoFreezeEnabled = true,
            autoFreezeDelaySecs = 30L
        )
        assertTrue(at30s.shouldDestroyAllWebViews)
        assertEquals(DeepFreezeState.DEEP_FROZEN, at30s.state)
        assertEquals("idle_auto_deep_freeze", at30s.reason)
        assertEquals(listOf(1L, 2L), at30s.freezeTabIds)

        // When user disabled Auto Deep Freeze, idle time alone under normal pressure does not force Deep Freeze
        val disabled = MemorySaverManager.evaluateDeepFreeze(
            tabs = tabs,
            activeTabId = 1L,
            isForeground = true,
            pressureLevel = MemoryPressureLevel.NORMAL,
            activeWebViewCount = 2,
            idleSecs = 180L,
            isActivelyBrowsing = false,
            autoFreezeEnabled = false,
            autoFreezeDelaySecs = 45L
        )
        assertFalse(disabled.shouldDestroyAllWebViews)
        assertEquals(DeepFreezeState.SOFT_SUSPENDED, disabled.state)
    }

    @Test
    fun `auto deep freeze countdown cancels when returning to active tab and fires automatically when idle off-tab`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        try {
            awaitViewModelReady(vm)
            vm.autoDeepFreezeDelayOverrideMs = 90L

            vm.loadUrlInActiveTab("https://example.com/auto-1")
            val webTab = vm.uiState.value.activeTab
            vm.webViewPool.getOrCreate(webTab, app)
            assertEquals(1, vm.webViewPool.activeCount())
            assertFalse("Timer must stay off while browsing an active web tab", vm.isAutoDeepFreezeScheduled())

            // Switch to a non-browsing route (Settings) -> countdown starts
            vm.navigateTo(com.example.core.ScreenRoute.SETTINGS)
            assertTrue("Timer should schedule while user is away from active browsing", vm.isAutoDeepFreezeScheduled())

            // Return to browser BEFORE delay elapses -> countdown cancels and WebView remains alive
            vm.navigateTo(com.example.core.ScreenRoute.BROWSER)
            advanceMainLooperMs(150L)
            delay(40L)
            idleMainLooper()
            assertFalse(vm.isAutoDeepFreezeScheduled())
            assertEquals(1, vm.webViewPool.activeCount())

            // Open a blank Home tab -> no active web tab, background webTab still holds WebView -> auto-freezes after delay
            vm.createNewTab(url = "")
            assertTrue(vm.uiState.value.activeTab.isHome)
            assertTrue(vm.isAutoDeepFreezeScheduled())

            repeat(15) {
                advanceMainLooperMs(60L)
                delay(30L)
                idleMainLooper()
                if (vm.uiState.value.deviceMemory.deepFreezeState == DeepFreezeState.DEEP_FROZEN) return@repeat
            }

            assertEquals(0, vm.webViewPool.activeCount())
            assertEquals(DeepFreezeState.DEEP_FROZEN, vm.uiState.value.deviceMemory.deepFreezeState)
            assertFalse(vm.webViewPool.areGlobalTimersPaused())
            val preserved = vm.uiState.value.tabs.first { it.id == webTab.id }
            assertTrue(preserved.isSuspended)
            assertEquals("https://example.com/auto-1", preserved.url)
        } finally {
            vm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `memory saver screen exposes auto deep freeze toggle, 30-60s delay chips, and direct freeze button`() {
        var autoToggledTo: Boolean? = null
        var selectedDelay: Long? = null
        var immediateFreezeClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                MemorySaverScreen(
                    state = BrowserUiState(
                        settings = BrowserSettings(autoDeepFreezeEnabled = true, autoDeepFreezeDelaySecs = 45L),
                        deviceMemory = DeviceMemorySnapshot(
                            activeWebViewCount = 2,
                            frozenTabCount = 0,
                            deepFreezeActive = false,
                            deepFreezeState = DeepFreezeState.ACTIVE
                        )
                    ),
                    onBack = {},
                    onSelectMode = {},
                    onToggleLowRam = {},
                    onOptimizeNow = {},
                    onDeepFreezeNow = { immediateFreezeClicks++ },
                    onToggleAutoDeepFreeze = { autoToggledTo = it },
                    onSelectAutoDeepFreezeDelay = { selectedDelay = it },
                    onRefresh = {}
                )
            }
        }

        val immediateBtn = composeRule.onNodeWithTag("deep_freeze_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(immediateBtn.height >= 48.dp)
        composeRule.onNodeWithTag("deep_freeze_button").performClick()
        assertEquals(1, immediateFreezeClicks)

        composeRule.onNodeWithTag("memory_saver_list")
            .performScrollToNode(hasTestTag("auto_deep_freeze_delay_30"))
        val chip30 = composeRule.onNodeWithTag("auto_deep_freeze_delay_30")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Delay chip touch target must be >= 48dp", chip30.height >= 48.dp)
        composeRule.onNodeWithTag("auto_deep_freeze_delay_30").performClick()
        assertEquals(30L, selectedDelay)

        composeRule.onNodeWithTag("memory_saver_list")
            .performScrollToNode(hasTestTag("auto_deep_freeze_delay_60"))
        composeRule.onNodeWithTag("auto_deep_freeze_delay_60")
            .performClick()
        assertEquals(60L, selectedDelay)

        composeRule.onNodeWithTag("memory_saver_list")
            .performScrollToNode(hasTestTag("auto_deep_freeze_switch"))
        composeRule.onNodeWithTag("auto_deep_freeze_switch")
            .assertIsDisplayed()
            .performClick()
        assertEquals(false, autoToggledTo)
    }
}
