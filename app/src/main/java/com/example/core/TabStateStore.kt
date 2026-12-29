package com.example.core

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import android.webkit.WebView
import java.io.File
import java.util.concurrent.Executors

data class SavedTabWebState(
    val webViewBundle: Bundle?,
    val scrollX: Int,
    val scrollY: Int,
    val url: String
)

data class LiveTabSnapshot(
    val url: String,
    val title: String,
    val canGoBack: Boolean,
    val canGoForward: Boolean
)

/**
 * Persists per-tab WebView state (back/forward navigation history + scroll position)
 * to app-private files so closing and reopening Raswave can resume previous progress.
 */
object TabStateStore {

    private const val DIR_NAME = "tab_states"
    private const val KEY_WEB_BUNDLE = "wv_bundle"
    private const val KEY_SCROLL_X = "scroll_x"
    private const val KEY_SCROLL_Y = "scroll_y"
    private const val KEY_URL = "url"

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val deletedTabIds = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    private val inFlightStates = java.util.concurrent.ConcurrentHashMap<Long, SavedTabWebState>()

    private fun stateDir(context: Context): File = File(context.filesDir, DIR_NAME)

    private fun stateFile(context: Context, tabId: Long): File =
        File(stateDir(context), "tab_${tabId}.state")

    /**
     * Must be invoked on the Main thread because it reads WebView state.
     * Marshals the Bundle synchronously and writes bytes asynchronously on a dedicated IO thread.
     */
    fun saveFromWebView(
        context: Context,
        tabId: Long,
        webView: WebView,
        fallbackUrl: String = "",
        fallbackScrollX: Int = 0,
        fallbackScrollY: Int = 0
    ): LiveTabSnapshot? {
        val wvUrl = webView.url?.takeIf { it.isNotBlank() && it != "about:blank" }.orEmpty()
        val candidateUrl = wvUrl.ifBlank {
            fallbackUrl.takeIf { it.isNotBlank() && it != "about:blank" }.orEmpty()
        }
        val currentTitle = webView.title.orEmpty()
        val canBack = webView.canGoBack()
        val canFwd = webView.canGoForward()

        val webBundle = Bundle()
        val history = runCatching { webView.saveState(webBundle) }.getOrNull()
        val hasNewHistory = history != null && history.size > 0
        val existing = if (!hasNewHistory || candidateUrl.isBlank() || (webView.scrollX == 0 && webView.scrollY == 0)) {
            load(context, tabId)
        } else {
            null
        }

        val currentUrl = candidateUrl.ifBlank { existing?.url.orEmpty() }
        val sameUrlAsExisting = existing != null &&
            (existing.url == currentUrl || existing.url.isBlank() || currentUrl.isBlank())
        val resolvedScrollX = when {
            webView.scrollX != 0 -> webView.scrollX
            fallbackScrollX != 0 -> fallbackScrollX
            sameUrlAsExisting -> existing.scrollX
            else -> 0
        }
        val resolvedScrollY = when {
            webView.scrollY != 0 -> webView.scrollY
            fallbackScrollY != 0 -> fallbackScrollY
            sameUrlAsExisting -> existing.scrollY
            else -> 0
        }
        val resolvedBundle = when {
            hasNewHistory -> webBundle
            sameUrlAsExisting -> existing.webViewBundle
            else -> null
        }

        if (currentUrl.isNotBlank() || resolvedBundle != null || resolvedScrollX != 0 || resolvedScrollY != 0) {
            val wrapper = Bundle().apply {
                resolvedBundle?.let { putBundle(KEY_WEB_BUNDLE, it) }
                putInt(KEY_SCROLL_X, resolvedScrollX)
                putInt(KEY_SCROLL_Y, resolvedScrollY)
                putString(KEY_URL, currentUrl)
            }

            val state = SavedTabWebState(
                webViewBundle = resolvedBundle,
                scrollX = resolvedScrollX,
                scrollY = resolvedScrollY,
                url = currentUrl
            )
            val bytes = marshalBundle(wrapper)
            if (bytes != null) {
                deletedTabIds.remove(tabId)
                inFlightStates[tabId] = state
                val appCtx = context.applicationContext
                ioExecutor.execute {
                    try {
                        writeBytesAtomic(stateDir(appCtx), stateFile(appCtx, tabId), bytes)
                    } finally {
                        inFlightStates.remove(tabId, state)
                    }
                }
            }
        }

        return LiveTabSnapshot(
            url = currentUrl,
            title = currentTitle,
            canGoBack = canBack,
            canGoForward = canFwd
        )
    }

    fun saveMetadataFallback(context: Context, tabId: Long, url: String, scrollX: Int = 0, scrollY: Int = 0) {
        if (url.isBlank() || url == "about:blank") return
        val existing = load(context, tabId)
        val sameUrl = existing != null && (existing.url == url || existing.url.isBlank())
        val resolvedScrollX = if (scrollX != 0) scrollX else if (sameUrl) existing.scrollX else 0
        val resolvedScrollY = if (scrollY != 0) scrollY else if (sameUrl) existing.scrollY else 0
        val resolvedBundle = if (sameUrl) existing.webViewBundle else null
        val wrapper = Bundle().apply {
            resolvedBundle?.let { putBundle(KEY_WEB_BUNDLE, it) }
            putInt(KEY_SCROLL_X, resolvedScrollX)
            putInt(KEY_SCROLL_Y, resolvedScrollY)
            putString(KEY_URL, url)
        }
        val state = SavedTabWebState(
            webViewBundle = resolvedBundle,
            scrollX = resolvedScrollX,
            scrollY = resolvedScrollY,
            url = url
        )
        val bytes = marshalBundle(wrapper) ?: return
        deletedTabIds.remove(tabId)
        inFlightStates[tabId] = state
        val appCtx = context.applicationContext
        ioExecutor.execute {
            try {
                writeBytesAtomic(stateDir(appCtx), stateFile(appCtx, tabId), bytes)
            } finally {
                inFlightStates.remove(tabId, state)
            }
        }
    }

    fun awaitPendingWrites(timeoutMs: Long = 1_500L): Boolean = runCatching {
        ioExecutor.submit {}.get(timeoutMs.coerceAtLeast(50L), java.util.concurrent.TimeUnit.MILLISECONDS)
        true
    }.getOrDefault(false)

    fun load(context: Context, tabId: Long): SavedTabWebState? {
        if (deletedTabIds.contains(tabId)) return null
        inFlightStates[tabId]?.let { return it }
        val file = stateFile(context, tabId)
        if (!file.exists()) return null
        return runCatching {
            val bytes = file.readBytes()
            val bundle = unmarshalBundle(bytes) ?: return null
            val webBundle = bundle.getBundle(KEY_WEB_BUNDLE)
            SavedTabWebState(
                webViewBundle = webBundle,
                scrollX = bundle.getInt(KEY_SCROLL_X, 0),
                scrollY = bundle.getInt(KEY_SCROLL_Y, 0),
                url = bundle.getString(KEY_URL).orEmpty()
            )
        }.onFailure {
            runCatching { file.delete() }
        }.getOrNull()
    }

    fun delete(context: Context, tabId: Long) {
        deletedTabIds.add(tabId)
        inFlightStates.remove(tabId)
        val appCtx = context.applicationContext
        ioExecutor.execute {
            runCatching { stateFile(appCtx, tabId).delete() }
        }
    }

    fun clearAll(context: Context) {
        val appCtx = context.applicationContext
        deletedTabIds.clear()
        inFlightStates.clear()
        ioExecutor.execute {
            runCatching {
                stateDir(appCtx).listFiles()?.forEach { it.delete() }
            }
        }
    }

    fun pruneExcept(context: Context, activeTabIds: Set<Long>) {
        val appCtx = context.applicationContext
        ioExecutor.execute {
            cleanupOrphanTempAndExpiredInDir(
                dir = stateDir(appCtx),
                activeTabIds = activeTabIds,
                maxAgeSecs = 14L * 24L * 3600L,
                nowMs = System.currentTimeMillis()
            )
        }
    }

    fun cleanupOrphanTempAndExpired(
        context: Context,
        activeTabIds: Set<Long>,
        maxAgeSecs: Long = 14L * 24L * 3600L,
        nowMs: Long = System.currentTimeMillis()
    ): Int = cleanupOrphanTempAndExpiredInDir(
        dir = stateDir(context),
        activeTabIds = activeTabIds,
        maxAgeSecs = maxAgeSecs,
        nowMs = nowMs
    )

    internal fun cleanupOrphanTempAndExpiredInDir(
        dir: File,
        activeTabIds: Set<Long>,
        maxAgeSecs: Long,
        nowMs: Long
    ): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        var removed = 0
        val maxAgeMs = maxAgeSecs.coerceAtLeast(60L) * 1000L
        runCatching {
            dir.listFiles()?.forEach { file ->
                val name = file.name
                val ageMs = (nowMs - file.lastModified()).coerceAtLeast(0L)
                when {
                    name.endsWith(".tmp") && ageMs >= 60_000L -> {
                        if (file.delete()) removed++
                    }
                    name.startsWith("tab_") && name.endsWith(".state") -> {
                        val id = name.removePrefix("tab_").removeSuffix(".state").toLongOrNull()
                        val isOrphan = id == null || id !in activeTabIds
                        val isExpired = ageMs >= maxAgeMs
                        if (isOrphan || isExpired) {
                            if (file.delete()) removed++
                        }
                    }
                }
            }
        }
        return removed
    }

    internal fun marshalBundle(bundle: Bundle): ByteArray? {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(bundle)
            parcel.marshall()
        } catch (_: Throwable) {
            null
        } finally {
            parcel.recycle()
        }
    }

    internal fun unmarshalBundle(bytes: ByteArray): Bundle? {
        if (bytes.isEmpty()) return null
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            parcel.readBundle(TabStateStore::class.java.classLoader)
        } catch (_: Throwable) {
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun writeBytesAtomic(dir: File, target: File, bytes: ByteArray) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, "${target.name}.tmp")
            tmp.writeBytes(bytes)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
        }
    }
}
