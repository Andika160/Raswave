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
}
