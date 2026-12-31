package com.example

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `app name matches Raswave`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Raswave", context.getString(R.string.app_name))
    }

    @Test
    fun `bundled filter rules asset is readable and non-empty`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val content = context.assets.open("filters/core_filters.txt").bufferedReader().use { it.readText() }
        assert(content.contains("||doubleclick.net^"))
        assert(content.contains("||coinhive.com^"))
    }

    @Test
    fun `bundled filter rules load into AdBlockEngine and block known trackers`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val content = context.assets.open("filters/core_filters.txt").bufferedReader().use { it.readText() }
        val engine = com.example.core.AdBlockEngine()
        engine.clearAllAndReload(content, emptyList())
        assert(engine.loadedRuleCount > 10)
        val settings = com.example.core.BrowserSettings()
        assert(engine.evaluate("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "example.com", settings).blocked)
        assert(engine.isKnownThreatDomain("coinhive.com"))
    }

    @Test
    fun `tab state store marshals and restores bundle with scroll and url`() {
        val inner = android.os.Bundle().apply {
            putByteArray("WEBVIEW_CHROMIUM_STATE", byteArrayOf(1, 2, 3, 4))
        }
        val wrapper = android.os.Bundle().apply {
            putBundle("wv_bundle", inner)
            putInt("scroll_x", 12)
            putInt("scroll_y", 940)
            putString("url", "https://example.com/article")
        }
        val bytes = com.example.core.TabStateStore.marshalBundle(wrapper)!!
        val restored = com.example.core.TabStateStore.unmarshalBundle(bytes)!!
        assertEquals(12, restored.getInt("scroll_x"))
        assertEquals(940, restored.getInt("scroll_y"))
        assertEquals("https://example.com/article", restored.getString("url"))
        assertEquals(4, restored.getBundle("wv_bundle")?.getByteArray("WEBVIEW_CHROMIUM_STATE")?.size)
    }

    @Test
    fun `memory saver and device power telemetry read robolectric context safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tabs = listOf(
            com.example.core.TabItem(id = 1L, url = "https://example.com", lastActiveAt = 1_000_000L),
            com.example.core.TabItem(id = 2L, url = "https://suspended.com", isSuspended = true, lastActiveAt = 500_000L)
        )
        val (snap, plan) = com.example.core.MemorySaverManager.computeMemoryPlan(
            context = context,
            tabs = tabs,
            activeTabId = 1L,
            mode = com.example.core.MemoryMode.BALANCED,
            forceLowRam = false
        )
        assertEquals(1, snap.liveTabCount)
        assertEquals(1, snap.suspendedTabCount)
        assert(plan.maxLiveTabs >= 1)

        val power = com.example.core.DevicePowerTelemetry.read(context)
        assert(power.batteryLevelPct in 0..100)
        val maintenance = com.example.core.DevicePowerTelemetry.evaluateMaintenancePlan(
            power = power,
            pressureCode = plan.pressureLevel.code,
            cacheUsedBytes = 1024L,
            faviconDirBytes = com.example.core.VisualCache.faviconDiskBytes(context),
            budgetMb = 64L,
            isForeground = true
        )
        assert(maintenance.faviconTargetBytes > 0L)
    }

    @Test
    fun `visual cache and tab state store cleanup operate on app directories`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val favDir = java.io.File(context.cacheDir, "favicons").apply { mkdirs() }
        val staleFav = java.io.File(favDir, "stale.png").apply {
            writeBytes(ByteArray(2048))
            setLastModified(1_000L)
        }
        val stateDir = java.io.File(context.filesDir, "tab_states").apply { mkdirs() }
        val tmpFile = java.io.File(stateDir, "tab_42.state.tmp").apply {
            writeBytes(ByteArray(16))
            setLastModified(1_000L)
        }
        val keepState = java.io.File(stateDir, "tab_7.state").apply {
            writeBytes(ByteArray(64))
            setLastModified(System.currentTimeMillis())
        }

        val prunedFavs = com.example.core.VisualCache.pruneFaviconDiskCache(
            context = context,
            targetMaxBytes = 512L,
            maxFiles = 50,
            maxAgeSecs = 60L,
            nowEpochSecs = System.currentTimeMillis() / 1000L
        )
        assert(prunedFavs >= 1)
        assert(!staleFav.exists())

        val cleanedStates = com.example.core.TabStateStore.cleanupOrphanTempAndExpired(
            context = context,
            activeTabIds = setOf(7L),
            maxAgeSecs = 86_400L
        )
        assert(cleanedStates >= 1)
        assert(!tmpFile.exists())
        assert(keepState.exists())
    }

    @Test
    fun `room repository persists normal tabs and excludes private tabs on restore`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.core.BrowserDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val repo = com.example.core.BrowserRepository(context, db)
            kotlinx.coroutines.runBlocking {
                repo.saveTabs(
                    listOf(
                        com.example.core.TabItem(id = 10L, url = "https://rust-lang.org", title = "Rust", isPinned = true),
                        com.example.core.TabItem(id = 11L, url = "https://secret.example", title = "Private", isPrivate = true)
                    ),
                    activeTabId = 10L
                )
                val (restored, activeId) = repo.loadSavedTabs()
                assertEquals(1, restored.size)
                assertEquals(10L, restored.first().id)
                assertEquals("https://rust-lang.org", restored.first().url)
                assertEquals(true, restored.first().isPinned)
                assertEquals(10L, activeId)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `room migration 1 to 2 preserves data and creates all indexes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_v1_to_v2.db"
        context.deleteDatabase(dbName)

        // Create a v1 schema database with real user data and no v2 indexes
        val v1Helper = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(
            context.getDatabasePath(dbName).apply { parentFile?.mkdirs() },
            null
        )
        v1Helper.execSQL("CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `folder` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        v1Helper.execSQL("CREATE TABLE IF NOT EXISTS `history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `visitedAt` INTEGER NOT NULL)")
        v1Helper.execSQL("CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `fileName` TEXT NOT NULL, `url` TEXT NOT NULL, `localPath` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `totalBytes` INTEGER NOT NULL, `downloadedBytes` INTEGER NOT NULL, `status` TEXT NOT NULL, `sha256` TEXT NOT NULL, `errorMessage` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        v1Helper.execSQL("CREATE TABLE IF NOT EXISTS `custom_rules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `rule` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `source` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        v1Helper.execSQL("CREATE TABLE IF NOT EXISTS `filter_subscriptions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `lastUpdatedAt` INTEGER NOT NULL, `ruleCount` INTEGER NOT NULL)")
        v1Helper.execSQL("CREATE TABLE IF NOT EXISTS `site_settings` (`host` TEXT NOT NULL, `shieldsEnabled` INTEGER NOT NULL, `javascriptAllowed` INTEGER NOT NULL, `desktopMode` INTEGER NOT NULL, PRIMARY KEY(`host`))")
        v1Helper.execSQL("CREATE TABLE IF NOT EXISTS `saved_tabs` (`id` INTEGER NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, `isPinned` INTEGER NOT NULL, `groupName` TEXT NOT NULL, `desktopMode` INTEGER NOT NULL, `lastActiveAt` INTEGER NOT NULL, `isActive` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        v1Helper.execSQL("CREATE TABLE IF NOT EXISTS `kv_settings` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))")
        v1Helper.execSQL("INSERT INTO `bookmarks` (`title`, `url`, `folder`, `createdAt`) VALUES ('Rust', 'https://rust-lang.org', 'Dev', 1000)")
        v1Helper.execSQL("INSERT INTO `history` (`title`, `url`, `visitedAt`) VALUES ('Docs', 'https://docs.rs', 2000)")
        v1Helper.execSQL("INSERT INTO `downloads` (`fileName`, `url`, `localPath`, `mimeType`, `totalBytes`, `downloadedBytes`, `status`, `sha256`, `errorMessage`, `createdAt`) VALUES ('app.apk', 'https://github.com/a.apk', '/tmp/app.apk', 'application/vnd.android.package-archive', 10, 10, 'COMPLETED', '', '', 3000)")
        v1Helper.execSQL("INSERT INTO `kv_settings` (`key`, `value`) VALUES ('release_channel_v_1.12.0', 'beta')")
        v1Helper.execSQL("INSERT INTO `kv_settings` (`key`, `value`) VALUES ('ai_usage_today_count', '5')")
        v1Helper.execSQL("INSERT INTO `kv_settings` (`key`, `value`) VALUES ('aiModelId', 'gemini-4-hydrogen')")
        v1Helper.version = 1
        v1Helper.close()

        val migrated = androidx.room.Room.databaseBuilder(
            context,
            com.example.core.BrowserDatabase::class.java,
            dbName
        ).addMigrations(
            com.example.core.BrowserDatabase.MIGRATION_1_2,
            com.example.core.BrowserDatabase.MIGRATION_2_3,
            com.example.core.BrowserDatabase.MIGRATION_3_4,
            com.example.core.BrowserDatabase.MIGRATION_4_5
        )
            .allowMainThreadQueries()
            .build()

        try {
            kotlinx.coroutines.runBlocking {
                assertEquals(1, migrated.bookmarkDao().countByUrlInFolder("https://rust-lang.org", "Dev"))
                assertEquals(1, migrated.historyDao().search("docs").size)
                assertEquals("beta", migrated.kvSettingDao().get("release_channel_v_1.12.0"))
                assertEquals(null, migrated.kvSettingDao().get("ai_usage_today_count"))
                assertEquals(null, migrated.kvSettingDao().get("aiModelId"))
                assertEquals(null, migrated.kvSettingDao().get("missing_key"))
            }

            fun tableExists(table: String): Boolean {
                migrated.openHelper.readableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                    arrayOf(table)
                ).use { c ->
                    return c.moveToFirst()
                }
            }

            fun indexNames(table: String): Set<String> {
                val out = mutableSetOf<String>()
                migrated.openHelper.readableDatabase.query("PRAGMA index_list(`$table`)").use { c ->
                    while (c.moveToNext()) {
                        out.add(c.getString(c.getColumnIndexOrThrow("name")))
                    }
                }
                return out
            }

            assertEquals(false, tableExists("ai_conversations"))
            assertEquals(false, tableExists("ai_messages"))
            assert(indexNames("bookmarks").containsAll(setOf("index_bookmarks_url", "index_bookmarks_folder")))
            assert(indexNames("history").containsAll(setOf("index_history_visitedAt", "index_history_url")))
            assert(indexNames("downloads").containsAll(setOf("index_downloads_createdAt", "index_downloads_status")))
            assertEquals(true, tableExists("site_permissions"))
            assert(indexNames("site_permissions").contains("index_site_permissions_host"))
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `history pruning keeps newest rows and visual cache clearAllCaches removes disk favicons`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.core.BrowserDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            kotlinx.coroutines.runBlocking {
                for (i in 1..15) {
                    db.historyDao().insert(
                        com.example.core.HistoryEntity(
                            title = "Page $i",
                            url = "https://example.com/$i",
                            visitedAt = i.toLong() * 1000L
                        )
                    )
                }
                db.historyDao().pruneToLatest(5)
                val remaining = db.historyDao().search("example.com")
                assertEquals(5, remaining.size)
                assertEquals("https://example.com/15", remaining.first().url)
                assertEquals("https://example.com/11", remaining.last().url)
            }
        } finally {
            db.close()
        }

        val favDir = java.io.File(context.cacheDir, "favicons").apply { mkdirs() }
        val favFile = java.io.File(favDir, "sample.png").apply { writeBytes(ByteArray(32)) }
        assert(favFile.exists())
        com.example.core.VisualCache.clearAllCaches(context)
        Thread.sleep(250L)
        assert(!favFile.exists())
    }

    @Test
    fun `repository persists last update check timestamp across reads`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.core.BrowserDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val repo = com.example.core.BrowserRepository(context, db)
            kotlinx.coroutines.runBlocking {
                assertEquals(0L, repo.loadLastUpdateCheckEpochSecs())
                repo.saveLastUpdateCheckEpochSecs(1_760_000_000L)
                assertEquals(1_760_000_000L, repo.loadLastUpdateCheckEpochSecs())
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `stage 4 extension json persistence, legacy fallback, and sha256 favicon filenames`() {
        val sample = listOf(
            com.example.core.BrowserExtension(
                id = "custom_1",
                name = "Helper \"Pro\"",
                version = "2.0",
                author = "Tester",
                descriptionEn = "Line1\nLine2",
                descriptionId = "Baris1\nBaris2",
                matchPatterns = listOf("*://*.example.com/*", "https://docs.rs/*"),
                runAt = com.example.core.ExtensionRunAt.DOCUMENT_START,
                script = "console.log('hi');\n// <<<RASWAVE_EXT_REC>>> still safe",
                enabled = true,
                isBuiltIn = false
            )
        )
        val encoded = com.example.core.ExtensionEngine.encodeCustomExtensionsJson(sample)
        val decoded = com.example.core.ExtensionEngine.decodeCustomExtensionsJson(encoded)
        assertEquals(1, decoded.size)
        assertEquals("custom_1", decoded.first().id)
        assertEquals("Helper \"Pro\"", decoded.first().name)
        assertEquals("Baris1\nBaris2", decoded.first().descriptionId)
        assertEquals(com.example.core.ExtensionRunAt.DOCUMENT_START, decoded.first().runAt)
        assertEquals(listOf("*://*.example.com/*", "https://docs.rs/*"), decoded.first().matchPatterns)
        assertEquals(sample.first().script, decoded.first().script)

        val legacyRaw = listOf(
            "legacy_1",
            "Legacy Helper",
            "1.0",
            "User",
            "Desc",
            "*://example.org/*, https://sub.example.org/*",
            "document-end",
            "false",
            "console.log(1);"
        ).joinToString("\n<<<RASWAVE_EXT_FLD>>>\n")
        val legacyDecoded = com.example.core.ExtensionEngine.decodeLegacyCustomExtensions(legacyRaw)
        assertEquals(1, legacyDecoded.size)
        assertEquals("legacy_1", legacyDecoded.first().id)
        assertEquals(false, legacyDecoded.first().enabled)
        assertEquals(listOf("*://example.org/*", "https://sub.example.org/*"), legacyDecoded.first().matchPatterns)

        val a = com.example.core.VisualCache.faviconFileName("example.com")
        val aRepeat = com.example.core.VisualCache.faviconFileName("example.com")
        val b = com.example.core.VisualCache.faviconFileName("example.org")
        assertEquals(a, aRepeat)
        assert(a != b)
        assert(a.endsWith(".png"))
        assertEquals(28, a.length) // 24 hex chars + ".png"
    }

    @Test
    fun `v1_16_0 repository persists reader theme, clamps font size, and saves tab group names`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.core.BrowserDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val repo = com.example.core.BrowserRepository(context, db)
            kotlinx.coroutines.runBlocking {
                val base = com.example.core.BrowserSettings(
                    readerTheme = com.example.core.ReaderTheme.SEPIA,
                    readerFontSizeSp = 24
                )
                repo.saveSettings(base)
                val loaded = repo.loadSettings()
                assertEquals(com.example.core.ReaderTheme.SEPIA, loaded.readerTheme)
                assertEquals(24, loaded.readerFontSizeSp)

                repo.saveSettings(base.copy(readerTheme = com.example.core.ReaderTheme.LIGHT, readerFontSizeSp = 99))
                val clampedHigh = repo.loadSettings()
                assertEquals(com.example.core.ReaderTheme.LIGHT, clampedHigh.readerTheme)
                assertEquals(28, clampedHigh.readerFontSizeSp)

                repo.saveSettings(base.copy(readerFontSizeSp = 4))
                val clampedLow = repo.loadSettings()
                assertEquals(14, clampedLow.readerFontSizeSp)

                repo.saveTabs(
                    listOf(
                        com.example.core.TabItem(
                            id = 21L,
                            url = "https://doc.rust-lang.org",
                            title = "Rust Docs",
                            groupName = "Riset Rust"
                        )
                    ),
                    activeTabId = 21L
                )
                val (restoredTabs, activeId) = repo.loadSavedTabs()
                assertEquals(1, restoredTabs.size)
                assertEquals("Riset Rust", restoredTabs.first().groupName)
                assertEquals(21L, activeId)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `settings requires Setuju or Batal confirmation popup before clearing all data`() {
        var clearedAllCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.theme.LocalAppStrings provides com.example.ui.theme.IndonesianStrings
            ) {
                com.example.ui.screens.SettingsScreen(
                    state = com.example.core.BrowserUiState(
                        settings = com.example.core.BrowserSettings(language = com.example.core.AppLanguage.INDONESIAN)
                    ),
                    onBack = {},
                    onUpdateSettings = {},
                    onOpenMemory = {},
                    onOpenExtensions = {},
                    onOpenDownloads = {},
                    onOpenPrivacyReport = {},
                    onOpenAbout = {},
                    onClearAppCache = {},
                    onClearAllData = { clearedAllCount++ }
                )
            }
        }

        // Scroll LazyColumn to bottom action button and tap it
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("clear_all_data_button"))
        composeRule.onNodeWithTag("clear_all_data_button").performClick()
        composeRule.onNodeWithText("Setuju").assertIsDisplayed()
        composeRule.onNodeWithText("Batal").assertIsDisplayed()

        // Clicking Batal must NOT invoke onClearAllData
        composeRule.onNodeWithTag("cancel_clear_all_data_button").performClick()
        assertEquals(0, clearedAllCount)

        // Re-open and click Setuju -> must invoke onClearAllData once
        composeRule.onNodeWithTag("clear_all_data_button").performClick()
        composeRule.onNodeWithTag("confirm_clear_all_data_button").performClick()
        assertEquals(1, clearedAllCount)
    }

    @Test
    fun `history clear button requires Setuju or Batal confirmation popup`() {
        var clearedHistoryCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.theme.LocalAppStrings provides com.example.ui.theme.IndonesianStrings
            ) {
                com.example.ui.screens.HistoryScreen(
                    history = listOf(
                        com.example.core.HistoryEntity(
                            id = 1L,
                            title = "Rust Lang",
                            url = "https://www.rust-lang.org",
                            visitedAt = 1_760_000_000_000L
                        )
                    ),
                    onBack = {},
                    onOpenUrl = {},
                    onDeleteItem = {},
                    onClearAll = { clearedHistoryCount++ }
                )
            }
        }

        composeRule.onNodeWithTag("clear_history_button").performClick()
        composeRule.onNodeWithTag("cancel_clear_history_button").performClick()
        assertEquals(0, clearedHistoryCount)

        composeRule.onNodeWithTag("clear_history_button").performClick()
        composeRule.onNodeWithTag("confirm_clear_history_button").performClick()
        assertEquals(1, clearedHistoryCount)
    }

    @Test
    fun `about screen shows third party license coordinates and code snippet dialog`() {
        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.theme.LocalAppStrings provides com.example.ui.theme.IndonesianStrings
            ) {
                com.example.ui.screens.AboutScreen(
                    state = com.example.core.BrowserUiState(
                        settings = com.example.core.BrowserSettings(language = com.example.core.AppLanguage.INDONESIAN)
                    ),
                    onBack = {},
                    onOpenUpdates = {}
                )
            }
        }

        composeRule.onNodeWithTag("about_list").performScrollToNode(hasTestTag("license_row_rust_crates"))
        composeRule.onNodeWithTag("license_row_rust_crates").performClick()
        composeRule.onNodeWithTag("license_code_block_rust_crates").assertIsDisplayed()
        composeRule.onNodeWithTag("copy_license_code_rust_crates").assertIsDisplayed()
        composeRule.onNodeWithTag("close_license_dialog").performClick()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h780dp-xhdpi")
    fun `narrow 360dp reader control bar keeps Keluar single-line without vertical wrap`() {
        var exited = false
        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.theme.LocalAppStrings provides com.example.ui.theme.IndonesianStrings
            ) {
                Box(modifier = Modifier.width(360.dp)) {
                    com.example.ui.screens.ReaderControlBar(
                        currentTheme = com.example.core.ReaderTheme.SEPIA,
                        fontSizeSp = 14,
                        onSelectTheme = {},
                        onAdjustFontSize = {},
                        onExitReaderMode = { exited = true }
                    )
                }
            }
        }

        val exitBounds = composeRule.onNodeWithTag("reader_exit_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assert(exitBounds.width >= 56.dp) { "Expected single-line Keluar button width >= 56dp, got ${exitBounds.width}" }
        assert(exitBounds.height <= 60.dp) { "Expected single-line Keluar button height <= 60dp, got ${exitBounds.height}" }
        composeRule.onNodeWithTag("reader_theme_sepia").assertIsDisplayed()
        composeRule.onNodeWithTag("reader_font_inc_button").assertIsDisplayed()
        composeRule.onNodeWithTag("reader_exit_button").performClick()
        assertEquals(true, exited)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h780dp-xhdpi")
    fun `narrow 360dp about license dialog keeps Salin kode on single line`() {
        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.theme.LocalAppStrings provides com.example.ui.theme.IndonesianStrings
            ) {
                com.example.ui.screens.AboutScreen(
                    state = com.example.core.BrowserUiState(
                        settings = com.example.core.BrowserSettings(language = com.example.core.AppLanguage.INDONESIAN)
                    ),
                    onBack = {},
                    onOpenUpdates = {}
                )
            }
        }

        composeRule.onNodeWithTag("about_list").performScrollToNode(hasTestTag("license_row_compose_m3"))
        composeRule.onNodeWithTag("license_row_compose_m3").performClick()

        val copyBtnBounds = composeRule.onNodeWithTag("copy_license_code_compose_m3")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assert(copyBtnBounds.height <= 56.dp) {
            "Expected single-line Salin kode height <= 56dp (no vertical wrap), got ${copyBtnBounds.height} x ${copyBtnBounds.width}"
        }
        assert(copyBtnBounds.width >= copyBtnBounds.height) {
            "Expected horizontal Salin kode button (width >= height), got ${copyBtnBounds.width} x ${copyBtnBounds.height}"
        }
        composeRule.onNodeWithText("Salin kode").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h780dp-xhdpi")
    fun `narrow 360dp private mode focused search shows opaque context banner, quick access, and single-line Batal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pool = com.example.core.WebViewPool(
            context = context,
            adBlockEngine = com.example.core.AdBlockEngine(),
            callbacks = object : com.example.core.WebViewCallbacks {
                override fun onPageStarted(tabId: Long, url: String) {}
                override fun onPageFinished(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean) {}
                override fun onNavigationStateChanged(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean) {}
                override fun onTitleChanged(tabId: Long, title: String) {}
                override fun onProgressChanged(tabId: Long, progress: Int) {}
                override fun onRequestBlocked(tabId: Long, decision: com.example.core.FilterDecision) {}
                override fun onRequestFiltered(tabId: Long) {}
                override fun onDataSaved(tabId: Long, estimatedBytes: Long) {}
                override fun onParamsStripped(count: Int) {}
                override fun onHttpsNavigation(upgraded: Boolean) {}
                override fun onSecurityWarning(warning: com.example.core.SecurityWarningState) {}
                override fun onDownloadRequested(
                    url: String,
                    contentDisposition: String?,
                    mimeType: String?,
                    contentLength: Long,
                    userAgent: String?,
                    referer: String?,
                    isPrivate: Boolean
                ) {}
                override fun onShowFullscreen(view: android.view.View, callback: android.webkit.WebChromeClient.CustomViewCallback) {}
                override fun onHideFullscreen() {}
                override fun onRecordHistory(title: String, url: String) {}
                override fun onSiteSettingsLookup(host: String): com.example.core.SiteSettingEntity? = null
                override fun getCurrentSettings() = com.example.core.BrowserSettings(language = com.example.core.AppLanguage.INDONESIAN)
                override fun isTabPrivate(tabId: Long) = true
                override fun onRenderProcessGone(tabId: Long, didCrash: Boolean) {}
                override fun onOpenUrlInNewTab(sourceTabId: Long, url: String) {}
                override fun onCreatePopupTab(sourceTabId: Long): com.example.core.TabItem? = null
                override fun onClosePopupTab(tabId: Long) {}
                override fun getEnabledExtensions(): List<com.example.core.BrowserExtension> = emptyList()
                override fun onSwitchSearchEngineAndSearch(
                    tabId: Long,
                    engine: com.example.core.SearchEngine,
                    query: String,
                    setAsDefault: Boolean
                ) {}
                override fun onShowFileChooser(request: com.example.core.WebFileChooserRequest) = false
                override fun onWebContextMenu(request: com.example.core.WebContextMenuRequest) {}
            }
        )
        val privateTab = com.example.core.TabItem(id = 99L, url = "", isPrivate = true)
        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.theme.LocalAppStrings provides com.example.ui.theme.IndonesianStrings
            ) {
                Box(modifier = Modifier.width(360.dp)) {
                    com.example.ui.screens.BrowserScreen(
                        state = com.example.core.BrowserUiState(
                            tabs = listOf(privateTab),
                            activeTabId = 99L,
                            settings = com.example.core.BrowserSettings(
                                language = com.example.core.AppLanguage.INDONESIAN,
                                searchEngine = com.example.core.SearchEngine.STARTPAGE
                            )
                        ),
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

        composeRule.onNodeWithTag("omnibox_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("start_page_search_input_trigger").performClick()
        composeRule.onNodeWithTag("focused_search_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("focused_search_context_banner", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Startpage", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("AKSES CEPAT", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNode(
            hasText("Facebook") and hasAnyAncestor(hasTestTag("focused_search_overlay"))
        ).assertIsDisplayed()
        val cancelBounds = composeRule.onNodeWithTag("omnibox_cancel_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assert(cancelBounds.height <= 56.dp) { "Expected single-line Batal button height <= 56dp, got ${cancelBounds.height}" }
        composeRule.onNodeWithTag("omnibox_cancel_button").performClick()
    }

    @Test
    fun `yahoo yandex and startpage search engines resolve urls, suggestions, and persist in repository`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(
            "https://www.startpage.com/do/search?query=rust+browser",
            com.example.core.UrlSanitizer.resolveUserInput("rust browser", com.example.core.SearchEngine.STARTPAGE, true)
        )
        assertEquals(
            "https://search.yahoo.com/search?p=rust+browser",
            com.example.core.UrlSanitizer.resolveUserInput("rust browser", com.example.core.SearchEngine.YAHOO, true)
        )
        assertEquals(
            "https://yandex.com/search/?text=rust+browser",
            com.example.core.UrlSanitizer.resolveUserInput("rust browser", com.example.core.SearchEngine.YANDEX, true)
        )

        assert(com.example.core.SearchSuggestionClient.endpointFor(com.example.core.SearchEngine.STARTPAGE, "rust").contains("startpage.com"))
        assert(com.example.core.SearchSuggestionClient.endpointFor(com.example.core.SearchEngine.YAHOO, "rust").contains("search.yahoo.com"))
        assert(com.example.core.SearchSuggestionClient.endpointFor(com.example.core.SearchEngine.YANDEX, "rust").contains("yandex.com"))
        assertEquals("raswave browser", com.example.core.DohWebTunnel.extractSearchQuery("https://yandex.com/search/?text=raswave+browser"))

        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.core.BrowserDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val repo = com.example.core.BrowserRepository(context, db)
            kotlinx.coroutines.runBlocking {
                listOf(
                    com.example.core.SearchEngine.STARTPAGE,
                    com.example.core.SearchEngine.YAHOO,
                    com.example.core.SearchEngine.YANDEX
                ).forEach { engine ->
                    repo.saveSettings(com.example.core.BrowserSettings(searchEngine = engine))
                    assertEquals(engine, repo.loadSettings().searchEngine)
                }
            }
        } finally {
            db.close()
        }

        var selectedEngine = com.example.core.SearchEngine.DUCKDUCKGO
        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.theme.LocalAppStrings provides com.example.ui.theme.IndonesianStrings
            ) {
                com.example.ui.screens.SettingsScreen(
                    state = com.example.core.BrowserUiState(
                        settings = com.example.core.BrowserSettings(
                            language = com.example.core.AppLanguage.INDONESIAN,
                            searchEngine = com.example.core.SearchEngine.DUCKDUCKGO
                        )
                    ),
                    onBack = {},
                    onUpdateSettings = { transform -> selectedEngine = transform(com.example.core.BrowserSettings()).searchEngine },
                    onOpenMemory = {},
                    onOpenExtensions = {},
                    onOpenDownloads = {},
                    onOpenPrivacyReport = {},
                    onOpenAbout = {},
                    onClearAppCache = {},
                    onClearAllData = {}
                )
            }
        }

        composeRule.onNodeWithText("Pencarian").performClick()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("search_engine_startpage"))
        composeRule.onNodeWithTag("search_engine_startpage").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("search_engine_yahoo"))
        composeRule.onNodeWithTag("search_engine_yahoo").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("search_engine_yandex"))
        composeRule.onNodeWithTag("search_engine_yandex").assertIsDisplayed().performClick()
        assertEquals(com.example.core.SearchEngine.YANDEX, selectedEngine)
    }

    @Test
    fun `unchecked switch has clear thumb and border contrast in both dark and light themes`() {
        var darkThumbVsTrackContrast = 0.0
        var lightThumbVsTrackContrast = 0.0
        var darkBorderDistinct = false
        var lightBorderDistinct = false

        composeRule.setContent {
            com.example.ui.theme.RustLightTheme(darkTheme = true, dynamicColor = false) {
                val colors = com.example.ui.components.raswaveSwitchColors()
                val scheme = androidx.compose.material3.MaterialTheme.colorScheme
                darkBorderDistinct = scheme.outline != scheme.surfaceContainerHighest &&
                    colors.uncheckedBorderColor != colors.uncheckedTrackColor
                val thumbArgb = androidx.compose.ui.graphics.Color.let {
                    val composite = androidx.core.graphics.ColorUtils.compositeColors(
                        android.graphics.Color.argb(
                            (colors.uncheckedThumbColor.alpha * 255).toInt(),
                            (colors.uncheckedThumbColor.red * 255).toInt(),
                            (colors.uncheckedThumbColor.green * 255).toInt(),
                            (colors.uncheckedThumbColor.blue * 255).toInt()
                        ),
                        android.graphics.Color.argb(
                            255,
                            (colors.uncheckedTrackColor.red * 255).toInt(),
                            (colors.uncheckedTrackColor.green * 255).toInt(),
                            (colors.uncheckedTrackColor.blue * 255).toInt()
                        )
                    )
                    composite
                }
                val trackArgb = android.graphics.Color.argb(
                    255,
                    (colors.uncheckedTrackColor.red * 255).toInt(),
                    (colors.uncheckedTrackColor.green * 255).toInt(),
                    (colors.uncheckedTrackColor.blue * 255).toInt()
                )
                darkThumbVsTrackContrast = androidx.core.graphics.ColorUtils.calculateContrast(thumbArgb, trackArgb)
            }

            com.example.ui.theme.RustLightTheme(darkTheme = false, dynamicColor = false) {
                val colors = com.example.ui.components.raswaveSwitchColors()
                val scheme = androidx.compose.material3.MaterialTheme.colorScheme
                lightBorderDistinct = scheme.outline != scheme.surfaceContainerHighest &&
                    colors.uncheckedBorderColor != colors.uncheckedTrackColor
                val trackArgb = android.graphics.Color.argb(
                    255,
                    (colors.uncheckedTrackColor.red * 255).toInt(),
                    (colors.uncheckedTrackColor.green * 255).toInt(),
                    (colors.uncheckedTrackColor.blue * 255).toInt()
                )
                val thumbArgb = androidx.core.graphics.ColorUtils.compositeColors(
                    android.graphics.Color.argb(
                        (colors.uncheckedThumbColor.alpha * 255).toInt(),
                        (colors.uncheckedThumbColor.red * 255).toInt(),
                        (colors.uncheckedThumbColor.green * 255).toInt(),
                        (colors.uncheckedThumbColor.blue * 255).toInt()
                    ),
                    trackArgb
                )
                lightThumbVsTrackContrast = androidx.core.graphics.ColorUtils.calculateContrast(thumbArgb, trackArgb)
            }
        }

        assertEquals(true, darkBorderDistinct)
        assertEquals(true, lightBorderDistinct)
        assert(darkThumbVsTrackContrast >= 3.0) {
            "Expected Dark OFF switch thumb vs track contrast >= 3.0, got $darkThumbVsTrackContrast"
        }
        assert(lightThumbVsTrackContrast >= 3.0) {
            "Expected Light OFF switch thumb vs track contrast >= 3.0, got $lightThumbVsTrackContrast"
        }
    }

    @Test
    fun `linkvertise and link shorteners are not threat-blocked and threat warning allows proceed anyway`() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val coreRules = app.assets.open("filters/core_filters.txt").bufferedReader().use { it.readText() }
        val engine = com.example.core.AdBlockEngine()
        engine.clearAllAndReload(coreRules, emptyList())

        listOf("linkvertise.com", "publisher.linkvertise.com", "ouo.io", "adf.ly", "shorte.st", "bc.vc", "za.gl").forEach { host ->
            assertEquals(false, engine.isKnownThreatDomain(host))
        }
        assertEquals(true, engine.isKnownThreatDomain("coinhive.com"))
        assertEquals(true, engine.isKnownThreatDomain("malware-check.disconnect.me"))

        engine.allowThreatDomainOnce("malware-check.disconnect.me")
        assertEquals(false, engine.isKnownThreatDomain("malware-check.disconnect.me"))
        assertEquals(false, engine.isKnownThreatDomain("sub.malware-check.disconnect.me"))

        val vm = com.example.core.BrowserViewModel(app)
        try {
            repeat(40) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                if (vm.uiState.value.coldStartMs > 0L) return@repeat
                Thread.sleep(20L)
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            vm.loadUrlInActiveTab("https://linkvertise.com")
            assertEquals(null, vm.uiState.value.securityWarning)
            assertEquals("https://linkvertise.com", vm.uiState.value.activeTab.url)

            vm.loadUrlInActiveTab("https://bad-domain.test/check")
            assertEquals("bad-domain.test", vm.uiState.value.securityWarning?.host)

            vm.proceedAnywayFromSecurityWarning()
            assertEquals(null, vm.uiState.value.securityWarning)
            assertEquals("https://bad-domain.test/check", vm.uiState.value.activeTab.url)
            assertEquals(false, vm.adBlockEngine.isKnownThreatDomain("bad-domain.test"))
        } finally {
            vm.triggerDeepFreezeNow(userInitiated = false)
            vm.webViewPool.destroyAll()
        }
    }
}

