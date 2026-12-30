package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppLanguage
import com.example.core.BookmarkEntity
import com.example.core.BrowserDatabase
import com.example.core.BrowserRepository
import com.example.core.BrowserSettings
import com.example.core.BrowserUiState
import com.example.core.TabItem
import com.example.ui.screens.EditStartPageSheet
import com.example.ui.screens.SafariStartPage
import com.example.ui.screens.favoriteTileTag
import com.example.ui.screens.normalizeFavKey
import com.example.ui.theme.EnglishStrings
import com.example.ui.theme.IndonesianStrings
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustLightTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class FavoritesAndBrandingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `repository persists and restores hiddenDefaultFavorites safely`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = BrowserRepository(context, db)
            assertTrue(repo.loadSettings().hiddenDefaultFavorites.isEmpty())

            val hidden = setOf(
                normalizeFavKey("https://www.google.com"),
                normalizeFavKey("https://x.com/")
            )
            repo.saveSettings(BrowserSettings(hiddenDefaultFavorites = hidden))

            val reloaded = repo.loadSettings()
            assertEquals(hidden, reloaded.hiddenDefaultFavorites)

            repo.saveSettings(reloaded.copy(hiddenDefaultFavorites = emptySet()))
            assertTrue(repo.loadSettings().hiddenDefaultFavorites.isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `long pressing built-in and duplicate favorite deletes both cleanly`() {
        var settings by mutableStateOf(
            BrowserSettings(language = AppLanguage.INDONESIAN)
        )
        var bookmarks by mutableStateOf(
            listOf(
                BookmarkEntity(id = 42L, title = "Facebook", url = "https://www.facebook.com", folder = "Favorites")
            )
        )
        val deletedBookmarkIds = mutableListOf<Long>()
        val hiddenKeys = mutableListOf<String>()

        composeRule.setContent {
            RustLightTheme(darkTheme = false) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    SafariStartPage(
                        state = BrowserUiState(settings = settings),
                        activeTab = TabItem(id = 1L, url = "", title = "New Tab"),
                        bookmarks = bookmarks,
                        history = emptyList(),
                        isDark = false,
                        hasCustomWallpaper = false,
                        onOpenUrl = {},
                        onOpenPrivacy = {},
                        onEditStartPage = {},
                        onExitPrivate = {},
                        onAddFavorite = { _, _ -> },
                        onDeleteFavorite = { id ->
                            deletedBookmarkIds.add(id)
                            bookmarks = bookmarks.filterNot { it.id == id }
                        },
                        onHideDefaultFavorite = { key ->
                            hiddenKeys.add(key)
                            settings = settings.copy(
                                hiddenDefaultFavorites = settings.hiddenDefaultFavorites + key
                            )
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Delete pure built-in favorite (Google)
        val googleTag = favoriteTileTag("https://www.google.com")
        composeRule.onNodeWithTag(googleTag).assertIsDisplayed()
            .performTouchInput { longClick() }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Hapus Favorit").assertIsDisplayed()
        composeRule.onNodeWithText("Hapus \"Google\" dari favorit Beranda Anda?").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_delete_favorite_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(googleTag).assertDoesNotExist()
        assertTrue(normalizeFavKey("https://www.google.com") in hiddenKeys)

        // 2. Delete favorite that exists in BOTH DefaultFavorites and user bookmarks (Facebook)
        val fbTag = favoriteTileTag("https://www.facebook.com")
        composeRule.onNodeWithTag(fbTag).assertIsDisplayed()
            .performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_favorite_button").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(42L), deletedBookmarkIds)
        assertTrue(normalizeFavKey("https://www.facebook.com") in hiddenKeys)
        composeRule.onNodeWithTag(fbTag).assertDoesNotExist()
    }

    @Test
    fun `edit start page sheet shows restore default favorites only when some are hidden`() {
        var settings by mutableStateOf(
            BrowserSettings(hiddenDefaultFavorites = emptySet())
        )
        composeRule.setContent {
            RustLightTheme(darkTheme = false) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    EditStartPageSheet(
                        settings = settings,
                        isDark = false,
                        onDismiss = {},
                        onUpdateSettings = { transform -> settings = transform(settings) },
                        onOpenWallpaperStudio = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("restore_default_favorites_button").assertDoesNotExist()

        settings = settings.copy(hiddenDefaultFavorites = setOf(normalizeFavKey("https://www.google.com")))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("restore_default_favorites_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(settings.hiddenDefaultFavorites.isEmpty())
    }

    @Test
    fun `Raswave AI labels omit the word Mode in both English and Indonesian`() {
        listOf(EnglishStrings, IndonesianStrings).forEach { s ->
            assertEquals("Raswave AI", s.aiModeTitle)
            assertEquals("Raswave AI", s.aiSettingsTitle)
            assertFalse("Expected no 'Mode' in ${s.aiModeTitle}", s.aiModeTitle.contains("Mode", ignoreCase = true))
            assertFalse("Expected no 'Mode' in ${s.aiSettingsTitle}", s.aiSettingsTitle.contains("Mode", ignoreCase = true))
            assertFalse("Expected no 'AI Mode' in ${s.aiConfirmClearMessage}", s.aiConfirmClearMessage.contains("AI Mode", ignoreCase = true))
        }
    }

    @Test
    fun `version metadata is bumped to 1_23_1`() {
        assertEquals("1.23.1", BuildConfig.VERSION_NAME)
        assertEquals(1_023_001, BuildConfig.VERSION_CODE)
    }
}
