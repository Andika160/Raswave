package com.example

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.core.AppLanguage
import com.example.core.BrowserSettings
import com.example.core.BrowserUiState
import com.example.core.SearchEngine
import com.example.core.StartPageClockFormatter
import com.example.core.TabItem
import com.example.core.VisualSearchHelper
import com.example.ui.screens.SafariStartPage
import com.example.ui.screens.favoriteTileTag
import com.example.ui.theme.IndonesianStrings
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustLightTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class StartPageClockTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `format renders 24 hour time and full localized Indonesian date`() {
        val wib = TimeZone.getTimeZone("Asia/Jakarta")
        val cal = Calendar.getInstance(wib).apply {
            set(2026, Calendar.DECEMBER, 31, 21, 5, 12)
            set(Calendar.MILLISECOND, 0)
        }
        val display = StartPageClockFormatter.format(
            timeMillis = cal.timeInMillis,
            language = AppLanguage.INDONESIAN,
            timeZone = wib
        )
        assertEquals("21:05", display.timeText)
        assertEquals("Kamis, 31 Desember 2026", display.dateText)
    }

    @Test
    fun `format respects 24 hour morning format English locale and timezone crossing midnight`() {
        val wib = TimeZone.getTimeZone("Asia/Jakarta")
        val utc = TimeZone.getTimeZone("UTC")
        // 2027-01-01 01:08 WIB == 2026-12-31 18:08 UTC
        val cal = Calendar.getInstance(wib).apply {
            set(2027, Calendar.JANUARY, 1, 1, 8, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val idWib = StartPageClockFormatter.format(cal.timeInMillis, AppLanguage.INDONESIAN, wib)
        val enUtc = StartPageClockFormatter.format(cal.timeInMillis, AppLanguage.ENGLISH, utc)

        assertEquals("01:08", idWib.timeText)
        assertEquals("Jumat, 1 Januari 2027", idWib.dateText)
        assertEquals("18:08", enUtc.timeText)
        assertEquals("Thursday, 31 December 2026", enUtc.dateText)
        assertTrue(idWib.dayKey != enUtc.dayKey)
    }

    @Test
    fun `wallpaper top luminance adapts to bright dark and overlay settings`() {
        val whiteBmp = Bitmap.createBitmap(120, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        val blackBmp = Bitmap.createBitmap(120, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
        }
        try {
            val brightLum = StartPageClockFormatter.estimateTopRegionLuminance(
                bitmap = whiteBmp,
                brightness = 1.0f,
                overlayDarkness = 0.1f,
                opacity = 1.0f,
                baseBackgroundLuminance = 0.08f
            )
            assertTrue("Bright wallpaper with light overlay should use dark text", StartPageClockFormatter.isLightBackdrop(brightLum))

            val darkenedLum = StartPageClockFormatter.estimateTopRegionLuminance(
                bitmap = whiteBmp,
                brightness = 1.0f,
                overlayDarkness = 0.65f,
                opacity = 1.0f,
                baseBackgroundLuminance = 0.08f
            )
            assertFalse("Heavy overlay should switch back to light text", StartPageClockFormatter.isLightBackdrop(darkenedLum))

            val darkLum = StartPageClockFormatter.estimateTopRegionLuminance(
                bitmap = blackBmp,
                brightness = 1.0f,
                overlayDarkness = 0.2f,
                opacity = 1.0f,
                baseBackgroundLuminance = 0.94f
            )
            assertFalse("Dark wallpaper should use light text", StartPageClockFormatter.isLightBackdrop(darkLum))
        } finally {
            whiteBmp.recycle()
            blackBmp.recycle()
        }
    }

    @Test
    fun `visual search helper resolves Lens URLs and safe fallbacks`() {
        assertEquals(
            "https://lens.google.com/search?ep=gisbubu&hl=id",
            VisualSearchHelper.extractLensResultUrl(
                responseUrl = "https://lens.google.com/search?ep=gisbubu&hl=id",
                bodyHtml = null
            )
        )
        assertEquals(
            "https://lens.google.com/search?p=abc&hl=id",
            VisualSearchHelper.extractLensResultUrl(
                responseUrl = "https://lens.google.com/v3/upload",
                bodyHtml = """<a href="https://lens.google.com/search?p=abc&amp;hl=id">Open</a>"""
            )
        )
        assertNull(
            VisualSearchHelper.extractLensResultUrl(
                responseUrl = "https://lens.google.com/v3/upload",
                bodyHtml = "<html><body>no redirect</body></html>"
            )
        )
        assertEquals("https://www.bing.com/images/search", VisualSearchHelper.fallbackVisualSearchUrl(SearchEngine.BING))
        assertEquals("https://yandex.com/images/", VisualSearchHelper.fallbackVisualSearchUrl(SearchEngine.YANDEX))
        assertEquals("https://lens.google.com/", VisualSearchHelper.fallbackVisualSearchUrl(SearchEngine.GOOGLE))

        // 303 Location redirect must be preserved directly without server-side pre-consumption
        assertEquals(
            "https://www.google.com/search?vsrid=abc123&udm=26",
            VisualSearchHelper.resolveResponseUrl(
                responseCode = 303,
                requestUrl = "https://lens.google.com/v3/upload?hl=id-ID&re=df",
                locationHeader = "https://www.google.com/search?vsrid=abc123&udm=26",
                bodyHtml = null
            )
        )
        assertNull(
            VisualSearchHelper.resolveResponseUrl(
                responseCode = 303,
                requestUrl = "https://lens.google.com/v3/upload",
                locationHeader = "https://lens.google.com/v3/upload",
                bodyHtml = null
            )
        )

        // Cookie merge keeps insertion order while deduplicating overlapping names
        assertEquals(
            "NID=new123; 1P_JAR=2026; SID=xyz",
            VisualSearchHelper.mergeCookieStrings(
                "NID=old; 1P_JAR=2026",
                "NID=new123; SID=xyz",
                "  "
            )
        )
    }

    @Test
    fun `start page orders clock above date above search bar above FavWeb with accessible actions`() {
        var searchClicked = false
        var voiceClicked = false
        var imageClicked = false

        composeRule.setContent {
            RustLightTheme(darkTheme = true) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    SafariStartPage(
                        state = BrowserUiState(
                            settings = BrowserSettings(language = AppLanguage.INDONESIAN)
                        ),
                        activeTab = TabItem(id = 1L, url = "", title = "New Tab"),
                        bookmarks = emptyList(),
                        history = emptyList(),
                        isDark = true,
                        hasCustomWallpaper = false,
                        isWallpaperLight = false,
                        isClockActive = true,
                        onOpenUrl = {},
                        onOpenPrivacy = {},
                        onEditStartPage = {},
                        onExitPrivate = {},
                        onAddFavorite = { _, _ -> },
                        onDeleteFavorite = {},
                        onSearchBarClick = { searchClicked = true },
                        onVoiceSearchClick = { voiceClicked = true },
                        onImageSearchClick = { imageClicked = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val clockNode = composeRule.onNodeWithTag("start_page_clock_time").assertIsDisplayed()
        val dateNode = composeRule.onNodeWithTag("start_page_clock_date").assertIsDisplayed()
        val searchNode = composeRule.onNodeWithTag("start_page_search_bar").assertIsDisplayed()
        val favTitleNode = composeRule.onNodeWithText("Favorit").assertIsDisplayed()
        composeRule.onNodeWithTag(favoriteTileTag("https://www.google.com")).assertIsDisplayed()

        val clockBounds = clockNode.getUnclippedBoundsInRoot()
        val dateBounds = dateNode.getUnclippedBoundsInRoot()
        val searchBounds = searchNode.getUnclippedBoundsInRoot()
        val favBounds = favTitleNode.getUnclippedBoundsInRoot()

        assertTrue("Clock must be above date", clockBounds.top < dateBounds.top)
        assertTrue("Date must be above search bar", dateBounds.top < searchBounds.top)
        assertTrue("Search bar must be above FavWeb", searchBounds.top < favBounds.top)

        val voiceBtn = composeRule.onNodeWithTag("start_page_voice_search_button").assertIsDisplayed()
        val imageBtn = composeRule.onNodeWithTag("start_page_image_search_button").assertIsDisplayed()
        val voiceBounds = voiceBtn.getUnclippedBoundsInRoot()
        val imageBounds = imageBtn.getUnclippedBoundsInRoot()
        val voiceW = voiceBounds.right - voiceBounds.left
        val voiceH = voiceBounds.bottom - voiceBounds.top
        val imageW = imageBounds.right - imageBounds.left
        val imageH = imageBounds.bottom - imageBounds.top
        assertTrue("Voice button touch target >= 48dp (was ${voiceW}x${voiceH})", voiceW >= 48.dp && voiceH >= 48.dp)
        assertTrue("Image button touch target >= 48dp (was ${imageW}x${imageH})", imageW >= 48.dp && imageH >= 48.dp)

        composeRule.onNodeWithTag("start_page_search_input_trigger").performClick()
        voiceBtn.performClick()
        imageBtn.performClick()

        assertTrue(searchClicked)
        assertTrue(voiceClicked)
        assertTrue(imageClicked)
    }

    @Test
    fun `version metadata is bumped to 1_25_10`() {
        assertEquals("1.25.10", BuildConfig.VERSION_NAME)
        assertEquals(1_025_010, BuildConfig.VERSION_CODE)
    }
}
