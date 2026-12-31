package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.view.View
import android.webkit.WebChromeClient
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.AdBlockEngine
import com.example.core.AppLanguage
import com.example.core.BrowserDatabase
import com.example.core.BrowserExtension
import com.example.core.BrowserRepository
import com.example.core.BrowserSettings
import com.example.core.BrowserUiState
import com.example.core.FilterDecision
import com.example.core.HistoryEntity
import com.example.core.ScreenRoute
import com.example.core.SearchEngine
import com.example.core.SecurityWarningState
import com.example.core.SiteSettingEntity
import com.example.core.TabItem
import com.example.core.ThemeMode
import com.example.core.UiSurfaceStyle
import com.example.core.WebContextMenuRequest
import com.example.core.WebFileChooserRequest
import com.example.core.WebViewCallbacks
import com.example.core.WebViewPool
import com.example.ui.components.InsetGroupedSection
import com.example.ui.components.createBlurredBackdropImage
import com.example.ui.components.frostedSurfacePalette
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.IndonesianStrings
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustLightTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class StartPageUiStyleTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var db: BrowserDatabase? = null

    @After
    fun tearDown() {
        db?.close()
        db = null
    }

    @Test
    fun `repository defaults to standard and persists frosted blur surface style`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db = database
        val repo = BrowserRepository(context, database)

        val initial = repo.loadSettings()
        assertEquals(UiSurfaceStyle.STANDARD, initial.uiSurfaceStyle)

        repo.saveSettings(initial.copy(uiSurfaceStyle = UiSurfaceStyle.FROSTED))
        val reloaded = repo.loadSettings()
        assertEquals(UiSurfaceStyle.FROSTED, reloaded.uiSurfaceStyle)
    }

    @Test
    fun `frosted surface palette adapts to light and dark themes`() {
        val lightScheme = lightColorScheme()
        val darkScheme = darkColorScheme()

        val stdLight = frostedSurfacePalette(UiSurfaceStyle.STANDARD, lightScheme)
        val frostedLight = frostedSurfacePalette(UiSurfaceStyle.FROSTED, lightScheme)
        val frostedDark = frostedSurfacePalette(UiSurfaceStyle.FROSTED, darkScheme)

        assertFalse(stdLight.isFrosted)
        assertTrue(frostedLight.isFrosted)
        assertTrue(frostedDark.isFrosted)
        assertTrue(frostedLight.containerColor.alpha < 1f)
        assertTrue(frostedDark.containerColor.alpha < 1f)
        assertNotEquals(frostedLight.containerColor, frostedDark.containerColor)
    }

    @Test
    fun `appearance settings toggles standard and frosted blur styles`() {
        var currentSettings by mutableStateOf(BrowserSettings(language = AppLanguage.INDONESIAN))

        composeRule.setContent {
            RustLightTheme(uiSurfaceStyle = currentSettings.uiSurfaceStyle) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    SettingsScreen(
                        state = BrowserUiState(
                            currentRoute = ScreenRoute.SETTINGS,
                            settings = currentSettings
                        ),
                        onBack = {},
                        onUpdateSettings = { reducer -> currentSettings = reducer(currentSettings) },
                        onOpenMemory = {},
                        onOpenExtensions = {},
                        onOpenDownloads = {},
                        onOpenPrivacyReport = {},
                        onOpenAbout = {},
                        onClearAppCache = {},
                        onClearAllData = {},
                        onRestartOnboarding = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Open "Tampilan" (Appearance) category
        composeRule.onNodeWithText("Tampilan").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("ui_style_standard").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("ui_style_frosted").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(UiSurfaceStyle.FROSTED, currentSettings.uiSurfaceStyle)
        composeRule.onNodeWithTag("ui_style_frosted").assertIsSelected()
    }

    @Test
    fun `new page hides bottom search bar until focused while keeping top search bar and bottom toolbar`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pool = WebViewPool(
            context = context,
            adBlockEngine = AdBlockEngine(),
            callbacks = object : WebViewCallbacks {
                override fun onPageStarted(tabId: Long, url: String) = Unit
                override fun onPageFinished(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean) = Unit
                override fun onNavigationStateChanged(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean) = Unit
                override fun onTitleChanged(tabId: Long, title: String) = Unit
                override fun onProgressChanged(tabId: Long, progress: Int) = Unit
                override fun onRequestBlocked(tabId: Long, decision: FilterDecision) = Unit
                override fun onRequestFiltered(tabId: Long) = Unit
                override fun onDataSaved(tabId: Long, estimatedBytes: Long) = Unit
                override fun onParamsStripped(count: Int) = Unit
                override fun onHttpsNavigation(upgraded: Boolean) = Unit
                override fun onSecurityWarning(warning: SecurityWarningState) = Unit
                override fun onDownloadRequested(
                    url: String,
                    contentDisposition: String?,
                    mimeType: String?,
                    contentLength: Long,
                    userAgent: String?,
                    referer: String?,
                    isPrivate: Boolean
                ) = Unit
                override fun onShowFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) = Unit
                override fun onHideFullscreen() = Unit
                override fun onRecordHistory(title: String, url: String) = Unit
                override fun onSiteSettingsLookup(host: String): SiteSettingEntity? = null
                override fun getCurrentSettings(): BrowserSettings = BrowserSettings()
                override fun isTabPrivate(tabId: Long): Boolean = false
                override fun onRenderProcessGone(tabId: Long, didCrash: Boolean) = Unit
                override fun onOpenUrlInNewTab(sourceTabId: Long, url: String) = Unit
                override fun onCreatePopupTab(sourceTabId: Long): TabItem? = null
                override fun onClosePopupTab(tabId: Long) = Unit
                override fun getEnabledExtensions(): List<BrowserExtension> = emptyList()
                override fun onSwitchSearchEngineAndSearch(
                    tabId: Long,
                    engine: SearchEngine,
                    query: String,
                    setAsDefault: Boolean
                ) = Unit
                override fun onShowFileChooser(request: WebFileChooserRequest): Boolean = false
                override fun onWebContextMenu(request: WebContextMenuRequest) = Unit
            }
        )

        var state by mutableStateOf(
            BrowserUiState(
                tabs = listOf(TabItem(id = 1L, url = "", title = "New Tab")),
                activeTabId = 1L,
                settings = BrowserSettings(
                    language = AppLanguage.INDONESIAN,
                    uiSurfaceStyle = UiSurfaceStyle.FROSTED
                )
            )
        )

        composeRule.setContent {
            RustLightTheme(uiSurfaceStyle = state.settings.uiSurfaceStyle) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    BrowserScreen(
                        state = state,
                        webViewPool = pool,
                        bookmarks = emptyList(),
                        history = emptyList(),
                        onSubmitUrl = {},
                        onOmniboxQueryChange = {},
                        onClearSuggestions = {},
                        onBack = {},
                        onForward = {},
                        onHome = {},
                        onReloadOrStop = {},
                        onSharePage = {},
                        onOpenTabs = {},
                        onOpenMenu = {},
                        onOpenShields = {},
                        onOpenPrivacy = {},
                        onFindQueryChange = {},
                        onFindNext = {},
                        onCloseFind = {},
                        onContinueSuspendedTab = {},
                        onReloadSuspendedTab = {},
                        onExitPrivate = {},
                        onAddFavorite = { _, _ -> },
                        onDeleteFavorite = {},
                        onUpdateSettings = { reducer -> state = state.copy(settings = reducer(state.settings)) },
                        onPickCustomWallpaper = {},
                        onRemoveCustomWallpaper = {},
                        onTranslatePage = {},
                        onUndoTranslation = {},
                        onDismissTranslateBar = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // On New Page, bottom omnibox pill is removed for a clean look
        composeRule.onNodeWithTag("start_page_search_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tabs_button").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_menu_button").assertIsDisplayed()
        composeRule.onNodeWithTag("omnibox_pill").assertDoesNotExist()

        // Tapping top start-page search opens focused search bar
        composeRule.onNodeWithTag("start_page_search_input_trigger").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("omnibox_input").assertIsDisplayed()
        composeRule.onNodeWithTag("omnibox_cancel_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("omnibox_pill").assertDoesNotExist()

        // Switching to a regular paused web page brings back bottom omnibox pill
        state = state.copy(
            tabs = listOf(
                TabItem(
                    id = 2L,
                    url = "https://example.com",
                    title = "Example",
                    isSuspended = true
                )
            ),
            activeTabId = 2L
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("omnibox_pill").assertIsDisplayed()
    }

    @Test
    fun `createBlurredBackdropImage produces downscaled smoothed bitmap without recycling source`() {
        val src = Bitmap.createBitmap(240, 320, Bitmap.Config.ARGB_8888)
        for (y in 0 until 320) {
            val rowColor = if (y < 160) AndroidColor.WHITE else AndroidColor.BLACK
            for (x in 0 until 240) {
                src.setPixel(x, y, rowColor)
            }
        }

        val blurred = createBlurredBackdropImage(src, maxDimension = 160, blurRadius = 10)
        assertNotNull(blurred)
        assertFalse(src.isRecycled)

        val outBmp = blurred!!.asAndroidBitmap()
        assertTrue(maxOf(outBmp.width, outBmp.height) <= 160)

        // Pixels near the center horizontal boundary should be blurred into mid-gray shades
        val midY = outBmp.height / 2
        val seamRed = AndroidColor.red(outBmp.getPixel(outBmp.width / 2, midY))
        assertTrue("Expected smoothed mid-gray pixel across seam, got red=$seamRed", seamRed in 40..220)
        src.recycle()
    }

    @Test
    fun `dark mode frosted InsetGroupedSection supplies high-contrast light content color`() {
        var resolvedContentColor: Color = Color.Black

        composeRule.setContent {
            RustLightTheme(darkTheme = true, uiSurfaceStyle = UiSurfaceStyle.FROSTED) {
                InsetGroupedSection {
                    resolvedContentColor = LocalContentColor.current
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Dark frosted InsetGroupedSection must not fall back to black LocalContentColor (got $resolvedContentColor)",
            resolvedContentColor.luminance() > 0.5f
        )
    }

    @Test
    fun `dark mode frosted start page displays Recently Visited entries cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pool = WebViewPool(
            context = context,
            adBlockEngine = AdBlockEngine(),
            callbacks = object : WebViewCallbacks {
                override fun onPageStarted(tabId: Long, url: String) = Unit
                override fun onPageFinished(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean) = Unit
                override fun onNavigationStateChanged(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean) = Unit
                override fun onTitleChanged(tabId: Long, title: String) = Unit
                override fun onProgressChanged(tabId: Long, progress: Int) = Unit
                override fun onRequestBlocked(tabId: Long, decision: FilterDecision) = Unit
                override fun onRequestFiltered(tabId: Long) = Unit
                override fun onDataSaved(tabId: Long, estimatedBytes: Long) = Unit
                override fun onParamsStripped(count: Int) = Unit
                override fun onHttpsNavigation(upgraded: Boolean) = Unit
                override fun onSecurityWarning(warning: SecurityWarningState) = Unit
                override fun onDownloadRequested(
                    url: String,
                    contentDisposition: String?,
                    mimeType: String?,
                    contentLength: Long,
                    userAgent: String?,
                    referer: String?,
                    isPrivate: Boolean
                ) = Unit
                override fun onShowFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) = Unit
                override fun onHideFullscreen() = Unit
                override fun onRecordHistory(title: String, url: String) = Unit
                override fun onSiteSettingsLookup(host: String): SiteSettingEntity? = null
                override fun getCurrentSettings(): BrowserSettings = BrowserSettings(themeMode = ThemeMode.DARK)
                override fun isTabPrivate(tabId: Long): Boolean = false
                override fun onRenderProcessGone(tabId: Long, didCrash: Boolean) = Unit
                override fun onOpenUrlInNewTab(sourceTabId: Long, url: String) = Unit
                override fun onCreatePopupTab(sourceTabId: Long): TabItem? = null
                override fun onClosePopupTab(tabId: Long) = Unit
                override fun getEnabledExtensions(): List<BrowserExtension> = emptyList()
                override fun onSwitchSearchEngineAndSearch(
                    tabId: Long,
                    engine: SearchEngine,
                    query: String,
                    setAsDefault: Boolean
                ) = Unit
                override fun onShowFileChooser(request: WebFileChooserRequest): Boolean = false
                override fun onWebContextMenu(request: WebContextMenuRequest) = Unit
            }
        )

        val state = BrowserUiState(
            tabs = listOf(TabItem(id = 1L, url = "", title = "New Tab")),
            activeTabId = 1L,
            settings = BrowserSettings(
                language = AppLanguage.INDONESIAN,
                themeMode = ThemeMode.DARK,
                uiSurfaceStyle = UiSurfaceStyle.FROSTED
            )
        )
        val history = listOf(
            HistoryEntity(
                id = 1L,
                title = "Google Gemini Test",
                url = "https://gemini.google.com/",
                visitedAt = 1_767_130_380_000L
            )
        )

        composeRule.setContent {
            RustLightTheme(darkTheme = true, uiSurfaceStyle = UiSurfaceStyle.FROSTED) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    BrowserScreen(
                        state = state,
                        webViewPool = pool,
                        bookmarks = emptyList(),
                        history = history,
                        onSubmitUrl = {},
                        onOmniboxQueryChange = {},
                        onClearSuggestions = {},
                        onBack = {},
                        onForward = {},
                        onHome = {},
                        onReloadOrStop = {},
                        onSharePage = {},
                        onOpenTabs = {},
                        onOpenMenu = {},
                        onOpenShields = {},
                        onOpenPrivacy = {},
                        onFindQueryChange = {},
                        onFindNext = {},
                        onCloseFind = {},
                        onContinueSuspendedTab = {},
                        onReloadSuspendedTab = {},
                        onExitPrivate = {},
                        onAddFavorite = { _, _ -> },
                        onDeleteFavorite = {},
                        onUpdateSettings = {},
                        onPickCustomWallpaper = {},
                        onRemoveCustomWallpaper = {},
                        onTranslatePage = {},
                        onUndoTranslation = {},
                        onDismissTranslateBar = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("start_page_list")
            .performScrollToNode(hasText(IndonesianStrings.recentlyVisited))
        composeRule.onNodeWithText(IndonesianStrings.recentlyVisited).assertIsDisplayed()
        composeRule.onAllNodesWithText("Google Gemini Test").onLast().assertIsDisplayed()
    }
}
