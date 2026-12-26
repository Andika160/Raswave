package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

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
}
