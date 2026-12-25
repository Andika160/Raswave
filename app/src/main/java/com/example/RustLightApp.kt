package com.example

import android.app.Application
import androidx.room.Room
import com.example.core.BrowserDatabase
import com.example.core.BrowserRepository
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
        ).fallbackToDestructiveMigration(true)
            .build()
        repository = BrowserRepository(applicationContext, database)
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
