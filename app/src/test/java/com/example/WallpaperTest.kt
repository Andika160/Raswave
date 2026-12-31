package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.BrowserDatabase
import com.example.core.BrowserRepository
import com.example.core.BrowserSettings
import com.example.core.KvSettingEntity
import com.example.core.StartPageBackground
import com.example.core.WallpaperCatalog
import com.example.core.WallpaperCategory
import com.example.core.WallpaperConfig
import com.example.core.WallpaperPosition
import com.example.core.WallpaperScaleMode
import com.example.core.WallpaperSourceType
import com.example.core.WallpaperStore
import com.example.ui.screens.WallpaperSettingsSheet
import com.example.ui.theme.EnglishStrings
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustLightTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WallpaperTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `builtin catalog contains all 10 curated wallpapers with real bundled jpg assets`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val items = WallpaperCatalog.items

        assertEquals(10, items.size)
        assertEquals(10, items.map { it.id }.toSet().size)

        val expectedTitles = setOf(
            "Mountain Lake Dawn",
            "Electric Blue Flow",
            "Blue Purple Wave",
            "Milky Way Lake",
            "Minimal Sunset",
            "Cloudscape",
            "Golden Abstract",
            "Ocean Sunset",
            "Midnight Flower",
            "Aurora Mountains"
        )
        assertEquals(expectedTitles, items.map { it.title }.toSet())

        items.forEach { item ->
            assertTrue("Expected jpg asset for ${item.id}", item.assetPath.endsWith(".jpg"))
            val bytes = context.assets.open(item.assetPath).use { it.readBytes() }
            assertTrue("Expected non-empty asset for ${item.id}", bytes.size > 1024)
            assertTrue(
                "Expected JPEG magic bytes FF D8 FF for ${item.assetPath}",
                bytes.size >= 3 &&
                    bytes[0] == 0xFF.toByte() &&
                    bytes[1] == 0xD8.toByte() &&
                    bytes[2] == 0xFF.toByte()
            )
            assertNotNull(WallpaperCatalog.findById(item.id.uppercase()))
        }

        // Category filtering returns non-empty subsets for every category
        WallpaperCategory.entries.forEach { cat ->
            val filtered = WallpaperCatalog.filterByCategory(cat)
            assertTrue("Expected items in category $cat", filtered.isNotEmpty())
        }
        assertEquals(10, WallpaperCatalog.filterByCategory(WallpaperCategory.ALL).size)
    }

    @Test
    fun `normalizeConfig clamps bounds handles NaN Infinity and rejects unknown builtin ids`() {
        val outOfBounds = WallpaperConfig(
            source = WallpaperSourceType.BUILTIN,
            builtinId = "  AURORA_MOUNTAINS  ",
            blurDp = 99f,
            brightness = -2f,
            overlayDarkness = 3.5f,
            opacity = 0.01f,
            scaleMode = WallpaperScaleMode.CONTAIN,
            position = WallpaperPosition.TOP
        )
        val normalized = WallpaperCatalog.normalizeConfig(outOfBounds)
        assertEquals(WallpaperSourceType.BUILTIN, normalized.source)
        assertEquals("aurora_mountains", normalized.builtinId)
        assertEquals(WallpaperConfig.MAX_BLUR_DP, normalized.blurDp, 0.001f)
        assertEquals(WallpaperConfig.MIN_BRIGHTNESS, normalized.brightness, 0.001f)
        assertEquals(WallpaperConfig.MAX_OVERLAY, normalized.overlayDarkness, 0.001f)
        assertEquals(WallpaperConfig.MIN_OPACITY, normalized.opacity, 0.001f)
        assertEquals(WallpaperScaleMode.CONTAIN, normalized.scaleMode)
        assertEquals(WallpaperPosition.TOP, normalized.position)

        val nonFinite = WallpaperConfig(
            source = WallpaperSourceType.BUILTIN,
            builtinId = "unknown_wallpaper_id",
            blurDp = Float.NaN,
            brightness = Float.POSITIVE_INFINITY,
            overlayDarkness = Float.NEGATIVE_INFINITY,
            opacity = Float.NaN
        )
        val fallback = WallpaperCatalog.normalizeConfig(nonFinite)
        assertEquals(WallpaperSourceType.NONE, fallback.source)
        assertEquals("", fallback.builtinId)
        assertEquals(0f, fallback.blurDp, 0.001f)
        assertEquals(1.0f, fallback.brightness, 0.001f)
        assertEquals(0.35f, fallback.overlayDarkness, 0.001f)
        assertEquals(1.0f, fallback.opacity, 0.001f)
    }

    @Test
    fun `decode budget and sampling respect low RAM caps`() {
        assertEquals(280, WallpaperCatalog.recommendMaxDimension(2400, isThumbnail = true, lowRamMode = true))
        assertEquals(360, WallpaperCatalog.recommendMaxDimension(2400, isThumbnail = true, lowRamMode = false))
        assertEquals(1080, WallpaperCatalog.recommendMaxDimension(3200, isThumbnail = false, lowRamMode = true))
        assertEquals(1440, WallpaperCatalog.recommendMaxDimension(3200, isThumbnail = false, lowRamMode = false))
        assertEquals(512, WallpaperCatalog.recommendMaxDimension(128, isThumbnail = false, lowRamMode = false))

        assertEquals(4, WallpaperStore.calculateInSampleSize(4000, 3000, 1280))
        assertEquals(1, WallpaperStore.calculateInSampleSize(800, 600, 1280))

        val (tw, th) = WallpaperStore.calculateTargetDimensions(4000, 2000, 1000)
        assertEquals(1000, tw)
        assertEquals(500, th)
    }

    @Test
    fun `repository persists wallpaper metadata and migrates legacy custom path`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = BrowserRepository(context, db)

            // 1. Legacy upgrade: only customWallpaperPath stored -> auto-migrates to CUSTOM
            db.kvSettingDao().put(KvSettingEntity("customWallpaperPath", "/data/user/0/com.diz.raswave/files/wallpaper/legacy.jpg"))
            val migrated = repo.loadSettings()
            assertEquals(WallpaperSourceType.CUSTOM, migrated.wallpaperSource)
            assertEquals("/data/user/0/com.diz.raswave/files/wallpaper/legacy.jpg", migrated.customWallpaperPath)

            // 2. Full metadata round-trip (no image bytes in Room)
            val saved = BrowserSettings(
                startPageBackground = StartPageBackground.OCEAN,
                customWallpaperPath = "",
                wallpaperSource = WallpaperSourceType.BUILTIN,
                builtinWallpaperId = "milky_way_lake",
                wallpaperBlurDp = 8f,
                wallpaperBrightness = 0.85f,
                wallpaperOverlayDarkness = 0.55f,
                wallpaperOpacity = 0.9f,
                wallpaperScaleMode = WallpaperScaleMode.CONTAIN,
                wallpaperPosition = WallpaperPosition.BOTTOM
            )
            repo.saveSettings(saved)
            val loaded = repo.loadSettings()
            assertEquals(StartPageBackground.OCEAN, loaded.startPageBackground)
            assertEquals(WallpaperSourceType.BUILTIN, loaded.wallpaperSource)
            assertEquals("milky_way_lake", loaded.builtinWallpaperId)
            assertEquals(8f, loaded.wallpaperBlurDp, 0.001f)
            assertEquals(0.85f, loaded.wallpaperBrightness, 0.001f)
            assertEquals(0.55f, loaded.wallpaperOverlayDarkness, 0.001f)
            assertEquals(0.9f, loaded.wallpaperOpacity, 0.001f)
            assertEquals(WallpaperScaleMode.CONTAIN, loaded.wallpaperScaleMode)
            assertEquals(WallpaperPosition.BOTTOM, loaded.wallpaperPosition)
        } finally {
            db.close()
        }
    }

    @Test
    fun `trimMemoryCaches releases RAM caches without deleting custom wallpaper file`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.filesDir, "wallpaper").apply { mkdirs() }
        val customFile = File(dir, "test_custom_keep.jpg")
        val sampleBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.RGB_565)
        FileOutputStream(customFile).use { out ->
            sampleBmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }
        sampleBmp.recycle()

        try {
            val loadedDisplay = WallpaperStore.loadWallpaperBitmap(customFile.absolutePath, maxDimension = 128)
            val loadedThumb = WallpaperStore.loadCustomThumbnail(customFile.absolutePath, maxDimension = 64)
            assertNotNull(loadedDisplay)
            assertNotNull(loadedThumb)
            assertTrue(WallpaperStore.estimatedRamCacheBytes() > 0L)

            // Trimming memory drops RAM caches while preserving user's file on disk
            WallpaperStore.trimMemoryCaches(clearDisplay = true)
            assertEquals(0L, WallpaperStore.estimatedRamCacheBytes())
            assertTrue("Custom wallpaper file must survive memory trim", customFile.exists())

            // Explicit remove deletes the file
            WallpaperStore.clearCustomWallpaper(context, customFile.absolutePath)
            assertFalse(customFile.exists())
        } finally {
            customFile.delete()
            WallpaperStore.trimMemoryCaches(clearDisplay = true)
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
    fun `wallpaper settings sheet navigates Library Custom and Adjust tabs and applies changes`() {
        var appliedConfig: WallpaperConfig? = null
        var appliedGradient: StartPageBackground? = null
        var dismissed = false

        composeRule.setContent {
            RustLightTheme(darkTheme = false) {
                CompositionLocalProvider(LocalAppStrings provides EnglishStrings) {
                    WallpaperSettingsSheet(
                        settings = BrowserSettings(
                            wallpaperSource = WallpaperSourceType.NONE,
                            customWallpaperPath = ""
                        ),
                        isDark = false,
                        isImportingCustom = false,
                        onDismiss = { dismissed = true },
                        onApply = { cfg, grad ->
                            appliedConfig = cfg
                            appliedGradient = grad
                        },
                        onLaunchCustomPicker = {},
                        onRemoveCustomWallpaper = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Library tab renders category chips & grid
        composeRule.onNodeWithTag("wallpaper_settings_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("wallpaper_library_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("wallpaper_cat_all").assertIsDisplayed()
        composeRule.onNodeWithTag("wallpaper_library_grid")
            .performScrollToNode(hasTestTag("wallpaper_item_mountain_lake_dawn"))
        composeRule.onNodeWithTag("wallpaper_item_mountain_lake_dawn").assertIsDisplayed().performClick()

        // Custom tab shows empty state & restore default button
        composeRule.onNodeWithTag("wallpaper_tab_custom").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("wallpaper_custom_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("choose_custom_wallpaper_button").assertIsDisplayed()
        composeRule.onNodeWithTag("wallpaper_restore_default_button").performScrollTo().assertIsDisplayed()

        // Adjust tab exposes sliders + scaling + position chips
        composeRule.onNodeWithTag("wallpaper_tab_adjust").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("wallpaper_slider_blur").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("wallpaper_slider_brightness").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("wallpaper_slider_overlay").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("wallpaper_slider_opacity").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("wallpaper_scale_contain").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        // Scroll the vertical Adjust container down so the horizontally-scrollable position chips are fully on-screen
        composeRule.onNodeWithTag("wallpaper_reset_adjustments_button").performScrollTo()
        composeRule.onNodeWithTag("wallpaper_pos_top").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Apply passes normalized config with selected wallpaper, scaling & position
        composeRule.onNodeWithTag("wallpaper_apply_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(dismissed)
        val cfg = appliedConfig!!
        assertEquals(WallpaperSourceType.BUILTIN, cfg.source)
        assertEquals("mountain_lake_dawn", cfg.builtinId)
        assertEquals(WallpaperScaleMode.CONTAIN, cfg.scaleMode)
        assertEquals(WallpaperPosition.TOP, cfg.position)
        assertEquals(StartPageBackground.CLEAN, appliedGradient)
    }

    @Test
    fun `wallpaper sheet stays anchored when library grid is overscrolled past bottom`() {
        var dismissed = false
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides EnglishStrings) {
                RustLightTheme(darkTheme = true, dynamicColor = false) {
                    WallpaperSettingsSheet(
                        settings = BrowserSettings(),
                        isDark = true,
                        isImportingCustom = false,
                        onDismiss = { dismissed = true },
                        onApply = { _, _ -> },
                        onLaunchCustomPicker = {},
                        onRemoveCustomWallpaper = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialSheetBounds = composeRule.onNodeWithTag("wallpaper_settings_sheet").getUnclippedBoundsInRoot()
        val initialApplyBounds = composeRule.onNodeWithTag("wallpaper_apply_button").getUnclippedBoundsInRoot()

        composeRule.onNodeWithTag("wallpaper_library_grid")
            .performScrollToNode(hasTestTag("wallpaper_item_aurora_mountains"))
        composeRule.waitForIdle()

        // Extra upward swipe past bottom edge ("scroll sampe mentok") must NOT shift the sheet or Apply button
        composeRule.onNodeWithTag("wallpaper_library_grid")
            .performTouchInput { swipeUp(startY = bottom * 0.85f, endY = top * 1.15f) }
        composeRule.waitForIdle()

        val afterSheetBounds = composeRule.onNodeWithTag("wallpaper_settings_sheet").getUnclippedBoundsInRoot()
        val afterApplyBounds = composeRule.onNodeWithTag("wallpaper_apply_button").getUnclippedBoundsInRoot()

        assertFalse("Overscrolling the library grid must not dismiss the sheet", dismissed)
        assertEquals(initialSheetBounds.top, afterSheetBounds.top)
        assertEquals(initialSheetBounds.bottom, afterSheetBounds.bottom)
        assertEquals(initialApplyBounds.top, afterApplyBounds.top)
        assertEquals(initialApplyBounds.bottom, afterApplyBounds.bottom)
    }

    @Test
    fun `version metadata is bumped to 1_25_10`() {
        assertEquals("1.25.10", BuildConfig.VERSION_NAME)
        assertEquals(1_025_010, BuildConfig.VERSION_CODE)
    }
}
