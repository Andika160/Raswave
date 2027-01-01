package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppLanguage
import com.example.core.BrowserDatabase
import com.example.core.BrowserRepository
import com.example.core.BrowserSettings
import com.example.core.BrowserUiState
import com.example.core.BrowserViewModel
import com.example.core.DeepFreezeState
import com.example.core.DefaultBrowserHelper
import com.example.core.KvSettingEntity
import com.example.core.OnboardingAction
import com.example.core.OnboardingManager
import com.example.core.OnboardingStep
import com.example.core.ScreenRoute
import com.example.core.SearchEngine
import com.example.core.ThemeMode
import com.example.ui.components.bundledSiteLogoRes
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.searchEngineIconRes
import com.example.ui.theme.EnglishStrings
import com.example.ui.theme.IndonesianStrings
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustLightTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OnboardingTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun waitForInit(vm: BrowserViewModel) {
        repeat(60) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (vm.uiState.value.onboardingInitialized && vm.uiState.value.coldStartMs > 0L) return
            Thread.sleep(15L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `eligibility policy handles fresh install, app upgrade, completion, and restart`() {
        assertTrue(OnboardingManager.shouldShowOnboarding(completed = false, hasExistingUserData = false, forceRestart = false))
        assertFalse(OnboardingManager.shouldShowOnboarding(completed = false, hasExistingUserData = true, forceRestart = false))
        assertFalse(OnboardingManager.shouldShowOnboarding(completed = true, hasExistingUserData = false, forceRestart = false))
        assertFalse(OnboardingManager.shouldShowOnboarding(completed = true, hasExistingUserData = true, forceRestart = false))
        assertTrue(OnboardingManager.shouldShowOnboarding(completed = true, hasExistingUserData = true, forceRestart = true))
        assertTrue(OnboardingManager.shouldShowOnboarding(completed = true, hasExistingUserData = false, forceRestart = true))
    }

    @Test
    fun `transition state machine and choice normalizers match rust contract`() {
        val step1 = OnboardingManager.evaluateTransition(OnboardingStep.WELCOME, OnboardingAction.NEXT)
        assertEquals(OnboardingStep.SEARCH_ENGINE, step1.nextStep)
        assertEquals(50, step1.progressPct)
        assertTrue(step1.canGoBack)
        assertTrue(step1.canSkip)
        assertFalse(step1.shouldExit)

        val step2 = OnboardingManager.evaluateTransition(step1.nextStep, OnboardingAction.NEXT)
        assertEquals(OnboardingStep.PERSONALIZE, step2.nextStep)
        assertEquals(75, step2.progressPct)

        val step3 = OnboardingManager.evaluateTransition(step2.nextStep, OnboardingAction.NEXT)
        assertEquals(OnboardingStep.READY, step3.nextStep)
        assertEquals(100, step3.progressPct)
        assertFalse(step3.canSkip)

        val done = OnboardingManager.evaluateTransition(step3.nextStep, OnboardingAction.NEXT)
        assertTrue(done.shouldExit)
        assertTrue(done.markCompleted)

        val back = OnboardingManager.evaluateTransition(OnboardingStep.READY, OnboardingAction.BACK)
        assertEquals(OnboardingStep.PERSONALIZE, back.nextStep)
        assertFalse(back.shouldExit)

        val backAtStart = OnboardingManager.evaluateTransition(OnboardingStep.WELCOME, OnboardingAction.BACK)
        assertEquals(OnboardingStep.WELCOME, backAtStart.nextStep)
        assertFalse(backAtStart.canGoBack)
        assertFalse(backAtStart.shouldExit)

        val skipWelcome = OnboardingManager.evaluateTransition(OnboardingStep.WELCOME, OnboardingAction.SKIP)
        assertTrue(skipWelcome.shouldExit)
        assertTrue(skipWelcome.markCompleted)

        val skipSearch = OnboardingManager.evaluateTransition(OnboardingStep.SEARCH_ENGINE, OnboardingAction.SKIP)
        assertEquals(OnboardingStep.PERSONALIZE, skipSearch.nextStep)
        assertFalse(skipSearch.shouldExit)

        val skipTheme = OnboardingManager.evaluateTransition(OnboardingStep.PERSONALIZE, OnboardingAction.SKIP)
        assertEquals(OnboardingStep.READY, skipTheme.nextStep)
        assertFalse(skipTheme.shouldExit)

        val restart = OnboardingManager.evaluateTransition(OnboardingStep.READY, OnboardingAction.RESTART)
        assertEquals(OnboardingStep.WELCOME, restart.nextStep)
        assertEquals(25, restart.progressPct)
        assertFalse(restart.shouldExit)

        assertEquals(SearchEngine.BRAVE, OnboardingManager.normalizeSearchEngine("brave"))
        assertEquals(SearchEngine.DUCKDUCKGO, OnboardingManager.normalizeSearchEngine("unknown"))
        assertEquals(ThemeMode.DARK, OnboardingManager.normalizeThemeMode(" dark "))
        assertEquals(ThemeMode.SYSTEM, OnboardingManager.normalizeThemeMode("invalid"))
    }

    @Test
    fun `repository detects existing user data and persists onboarding completion`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = BrowserRepository(context, db)
            assertFalse(repo.loadOnboardingCompleted())
            assertFalse(repo.hasExistingUserData())

            // Simulate pre-onboarding upgrade with an existing setting key
            db.kvSettingDao().put(KvSettingEntity("searchEngine", "BRAVE"))
            assertFalse(repo.loadOnboardingCompleted())
            assertTrue(repo.hasExistingUserData())
            assertFalse(
                OnboardingManager.shouldShowOnboarding(
                    completed = repo.loadOnboardingCompleted(),
                    hasExistingUserData = repo.hasExistingUserData()
                )
            )

            repo.saveOnboardingCompleted(true)
            assertTrue(repo.loadOnboardingCompleted())
        } finally {
            db.close()
        }
    }

    @Test
    fun `viewmodel shows onboarding on fresh install, keeps zero webviews, persists completion, and supports restart`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>() as RustLightApp
        // Clear any leftover state from other tests on IO thread
        withContext(Dispatchers.IO) {
            app.database.clearAllTables()
        }

        val freshVm = BrowserViewModel(app)
        try {
            waitForInit(freshVm)
            assertEquals(ScreenRoute.ONBOARDING, freshVm.uiState.value.currentRoute)
            assertEquals(OnboardingStep.WELCOME, freshVm.uiState.value.onboardingStep)
            assertEquals(0, freshVm.webViewPool.activeCount())
            assertEquals(DeepFreezeState.DEEP_FROZEN, freshVm.currentDeepFreezeState())

            freshVm.onboardingNext()
            assertEquals(OnboardingStep.SEARCH_ENGINE, freshVm.uiState.value.onboardingStep)
            freshVm.onboardingSelectSearchEngine(SearchEngine.BRAVE)

            freshVm.onboardingNext()
            assertEquals(OnboardingStep.PERSONALIZE, freshVm.uiState.value.onboardingStep)
            freshVm.onboardingSelectTheme(ThemeMode.DARK)

            freshVm.onboardingNext()
            assertEquals(OnboardingStep.READY, freshVm.uiState.value.onboardingStep)

            freshVm.completeOnboarding()
            repeat(60) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (app.repository.loadOnboardingCompleted()) return@repeat
                Thread.sleep(20L)
            }
            assertEquals(ScreenRoute.BROWSER, freshVm.uiState.value.currentRoute)
            assertTrue(app.repository.loadOnboardingCompleted())
            val savedSettings = app.repository.loadSettings()
            assertEquals(SearchEngine.BRAVE, savedSettings.searchEngine)
            assertEquals(ThemeMode.DARK, savedSettings.themeMode)
        } finally {
            freshVm.webViewPool.destroyAll()
        }

        // Second launch after completion must never show onboarding again
        val secondVm = BrowserViewModel(app)
        try {
            waitForInit(secondVm)
            assertEquals(ScreenRoute.BROWSER, secondVm.uiState.value.currentRoute)
            assertEquals(SearchEngine.BRAVE, secondVm.uiState.value.settings.searchEngine)
            assertEquals(ThemeMode.DARK, secondVm.uiState.value.settings.themeMode)

            // Restart from Settings re-enters onboarding cleanly and Back on Welcome returns to Settings
            secondVm.restartOnboarding()
            assertEquals(ScreenRoute.ONBOARDING, secondVm.uiState.value.currentRoute)
            assertEquals(OnboardingStep.WELCOME, secondVm.uiState.value.onboardingStep)
            assertTrue(secondVm.uiState.value.onboardingFromSettings)

            secondVm.onboardingBack()
            assertEquals(ScreenRoute.SETTINGS, secondVm.uiState.value.currentRoute)
        } finally {
            secondVm.webViewPool.destroyAll()
        }
    }

    @Test
    fun `onboarding UI navigates all 4 steps, enforces 48dp touch targets, and applies choices`() {
        var step by mutableStateOf(OnboardingStep.WELCOME)
        var engine by mutableStateOf(SearchEngine.DUCKDUCKGO)
        var theme by mutableStateOf(ThemeMode.SYSTEM)
        var isDefaultBrowser by mutableStateOf(false)
        var requestedDefaultBrowser = false
        var startedBrowsing = false

        composeRule.setContent {
            RustLightTheme(darkTheme = theme == ThemeMode.DARK) {
                CompositionLocalProvider(LocalAppStrings provides EnglishStrings) {
                    OnboardingScreen(
                        currentStep = step,
                        selectedSearchEngine = engine,
                        selectedThemeMode = theme,
                        reduceMotion = true,
                        isDefaultBrowser = isDefaultBrowser,
                        onRequestDefaultBrowser = {
                            requestedDefaultBrowser = true
                            isDefaultBrowser = true
                        },
                        onBack = {
                            step = OnboardingManager.evaluateTransitionFallback(step, OnboardingAction.BACK).nextStep
                        },
                        onNext = {
                            step = OnboardingManager.evaluateTransitionFallback(step, OnboardingAction.NEXT).nextStep
                        },
                        onSkip = {
                            val d = OnboardingManager.evaluateTransitionFallback(step, OnboardingAction.SKIP)
                            if (d.shouldExit) startedBrowsing = true else step = d.nextStep
                        },
                        onSelectSearchEngine = { engine = it },
                        onSelectThemeMode = { theme = it },
                        onJumpToStep = { step = it },
                        onStartBrowsing = { startedBrowsing = true }
                    )
                }
            }
        }

        // Step 1: Welcome
        composeRule.onNodeWithText("Welcome to Raswave").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_back_button").assertIsDisplayed().assertIsNotEnabled()
        val continueBounds = composeRule.onNodeWithTag("onboarding_continue_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Expected Continue height >= 48dp, got ${continueBounds.height}", continueBounds.height >= 48.dp)

        composeRule.onNodeWithTag("onboarding_continue_button").performClick()

        // Step 2: Search Engine — all 7 engines render dedicated logo badges
        composeRule.onNodeWithText("Choose your search engine").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_back_button").assertIsEnabled()
        SearchEngine.entries.forEach { searchEngine ->
            composeRule.onNodeWithTag(
                "onboarding_engine_logo_${searchEngine.name.lowercase()}",
                useUnmergedTree = true
            ).assertExists()
        }
        composeRule.onNodeWithTag("onboarding_engine_brave").performClick()
        assertEquals(SearchEngine.BRAVE, engine)
        composeRule.onNodeWithTag("onboarding_continue_button").performClick()

        // Step 3: Personalize
        composeRule.onNodeWithText("Make it yours").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_theme_dark").performClick()
        assertEquals(ThemeMode.DARK, theme)
        composeRule.onNodeWithTag("onboarding_continue_button").performClick()

        // Step 4: Ready to Browse + Default browser option
        composeRule.onNodeWithText("Ready to browse").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_summary_search_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Brave Search").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_summary_theme_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Dark").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_default_browser_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Default browser").assertIsDisplayed()
        composeRule.onNodeWithText("Set").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_default_browser_row").performClick()
        assertTrue(requestedDefaultBrowser)
        composeRule.onNodeWithText("Active").assertIsDisplayed()
        composeRule.onNodeWithText("Start Browsing").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_continue_button").performClick()
        assertTrue(startedBrowsing)
    }

    @Test
    fun `all search engines map to unique bundled logos and default browser check is safe`() {
        val resources = SearchEngine.entries.map { searchEngineIconRes(it) }
        assertEquals(SearchEngine.entries.size, resources.toSet().size)
        assertEquals(R.drawable.ic_site_bing, bundledSiteLogoRes("www.bing.com"))
        assertEquals(R.drawable.ic_site_startpage, bundledSiteLogoRes("www.startpage.com"))
        assertEquals(R.drawable.ic_site_yahoo, bundledSiteLogoRes("search.yahoo.com"))
        assertEquals(R.drawable.ic_site_yandex, bundledSiteLogoRes("yandex.com"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        // In Robolectric's isolated manifest, Raswave is the sole http/https handler
        assertTrue(DefaultBrowserHelper.isDefaultBrowser(context))
        // createRequestIntent must never throw regardless of RoleManager availability
        runCatching { DefaultBrowserHelper.createRequestIntent(context) }.onFailure { throw it }
    }

    @Test
    fun `settings screen exposes Restart Onboarding entry in Indonesian`() {
        var restarted = false
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                SettingsScreen(
                    state = BrowserUiState(
                        settings = BrowserSettings(language = AppLanguage.INDONESIAN)
                    ),
                    onBack = {},
                    onUpdateSettings = {},
                    onOpenMemory = {},
                    onOpenExtensions = {},
                    onOpenDownloads = {},
                    onOpenPrivacyReport = {},
                    onOpenAbout = {},
                    onClearAppCache = {},
                    onClearAllData = {},
                    onRestartOnboarding = { restarted = true }
                )
            }
        }

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("settings_restart_onboarding_row"))
        composeRule.onNodeWithTag("settings_restart_onboarding_row")
            .assertIsDisplayed()
            .performClick()
        assertTrue(restarted)
    }

    @Test
    fun `version metadata is bumped to 1_25_11`() {
        assertEquals("1.25.16", BuildConfig.VERSION_NAME)
        assertEquals(1_025_016, BuildConfig.VERSION_CODE)
    }
}
