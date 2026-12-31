package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.room.Room
import com.example.core.BrowserDatabase
import com.example.core.BrowserRepository
import com.example.core.VisualCache
import java.io.File

class RustLightApp : Application() {

    lateinit var database: BrowserDatabase
        private set

    lateinit var repository: BrowserRepository
        private set

    override fun onCreate() {
        super.onCreate()
        cleanupIncompleteWebViewCodeCache()
        database = Room.databaseBuilder(
            applicationContext,
            BrowserDatabase::class.java,
            "rustlight_browser.db"
        ).addMigrations(
            BrowserDatabase.MIGRATION_1_2,
            BrowserDatabase.MIGRATION_2_3,
            BrowserDatabase.MIGRATION_3_4,
            BrowserDatabase.MIGRATION_4_5
        )
            .build()
        repository = BrowserRepository(applicationContext, database)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            VisualCache.clearThumbnails()
            com.example.core.NativeBridge.trimMemory(level)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        VisualCache.clearThumbnails()
        com.example.core.NativeBridge.trimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    private fun cleanupIncompleteWebViewCodeCache() {
        runCatching {
            val codeCacheBase = File(cacheDir, "WebView/Default/HTTP Cache/Code Cache")
            if (!codeCacheBase.exists()) return
            listOf("wasm", "js").forEach { name ->
                val dir = File(codeCacheBase, name)
                if (dir.exists() && !File(dir, "index").exists()) {
                    dir.deleteRecursively()
                }
            }
            if (codeCacheBase.listFiles().isNullOrEmpty()) {
                codeCacheBase.delete()
            }
        }
    }
}
