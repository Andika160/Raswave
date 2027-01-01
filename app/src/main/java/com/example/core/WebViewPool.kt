package com.example.core

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.MutableContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import androidx.core.content.ContextCompat
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.content.res.Configuration
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.io.File
import java.lang.ref.WeakReference
import java.net.URI
import java.security.SecureRandom
import java.util.Collections
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject
import kotlin.math.abs

data class WebFileChooserRequest(
    val tabId: Long,
    val acceptTypes: List<String>,
    val allowMultiple: Boolean,
    val captureEnabled: Boolean,
    val prefersCamera: Boolean
)

data class WebContextMenuRequest(
    val tabId: Long,
    val isPrivateTab: Boolean,
    val linkUrl: String? = null,
    val imageUrl: String? = null
)

data class PendingExternalAppPrompt(
    val tabId: Long,
    val url: String,
    val scheme: String,
    val targetLabel: String,
    val fallbackUrl: String? = null
)

/**
 * Pure gesture guard helpers for [PullAwareWebView] so state rules can be unit-tested on JVM.
 */
object PullRefreshGesture {
    fun shouldAllowAtDown(
        enabled: Boolean,
        isRefreshing: Boolean,
        scrollY: Int,
        canScrollUp: Boolean
    ): Boolean = enabled && !isRefreshing && scrollY <= 0 && !canScrollUp

    fun isHorizontalSwipe(dx: Float, dy: Float, touchSlop: Float): Boolean =
        abs(dx) > touchSlop && abs(dx) > abs(dy)

    fun isScrollingDownPage(dy: Float, touchSlop: Float): Boolean =
        dy < -touchSlop

    fun computeDampedPullPx(rawPullPx: Float, damping: Float, maxPullPx: Float): Float =
        (rawPullPx.coerceAtLeast(0f) * damping).coerceAtMost(maxPullPx)

    fun buildTopElementBlockProbeJs(normX: Float, normY: Float): String {
        val sx = normX.coerceIn(0f, 1f)
        val sy = normY.coerceIn(0f, 1f)
        return "(function(){try{" +
            "if(window.visualViewport&&window.visualViewport.offsetTop>1)return 1;" +
            "var se=document.scrollingElement||document.documentElement;" +
            "if(se&&se.scrollTop>1)return 1;" +
            "if(window.scrollY>1)return 1;" +
            "var x=$sx*window.innerWidth,y=$sy*window.innerHeight;" +
            "var el=document.elementFromPoint(x,y);" +
            "while(el&&el!==document.body&&el!==document.documentElement){" +
            "var s=window.getComputedStyle(el);" +
            "var ta=s.touchAction||'';" +
            "if(ta==='none'||ta==='pan-x')return 1;" +
            "var ob=s.overscrollBehaviorY||'';" +
            "if(ob==='contain'||ob==='none')return 1;" +
            "var oy=s.overflowY||'';" +
            "var isScrollable=(oy==='auto'||oy==='scroll'||oy==='overlay')&&el.scrollHeight>el.clientHeight+1;" +
            "if(isScrollable&&(el.scrollTop>0||el.tagName==='TEXTAREA'||el.isContentEditable))return 1;" +
            "el=el.parentElement;" +
            "}return 0;}catch(e){return 0;}})()"
    }
}

/**
 * WebView subclass that detects pull-to-refresh strictly when the page is already at the top
 * on ACTION_DOWN. Works reliably across Android versions, emulators, and short pages (where
 * Chromium often skips [overScrollBy] when using stretch EdgeEffect), while protecting normal
 * scrolling, inner scrollable containers, horizontal swipes, maps/sliders, and pinch-to-zoom.
 */
class PullAwareWebView(context: Context) : WebView(context) {
    private val density: Float = context.resources.displayMetrics.density
    private val touchSlop: Int = ViewConfiguration.get(context).scaledTouchSlop
    private val maxPullPx: Float = 96f * density
    private val triggerThresholdPx: Float = 56f * density
    private val damping: Float = 0.55f

    var pullToRefreshEnabled: Boolean = true
    var isRefreshing: Boolean = false
    var onPullProgressListener: ((progressPx: Float, thresholdPx: Float) -> Unit)? = null
    var onPullRefreshListener: (() -> Unit)? = null

    private var pullAllowedAtDown: Boolean = false
    private var isPulling: Boolean = false
    private var overscrollSeen: Boolean = false
    private var multiTouchDetected: Boolean = false
    private var horizontalScrollDetected: Boolean = false
    private var domProbeBlocked: Boolean = false
    private var domProbePending: Boolean = false
    private var domProbeSeq: Int = 0
    private var downTimeMs: Long = 0L
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var pullStartY: Float = 0f
    private var currentDampedPullPx: Float = 0f

    init {
        overScrollMode = View.OVER_SCROLL_ALWAYS
    }

    private fun resetPullState(emitZero: Boolean) {
        val wasEmitting = currentDampedPullPx > 0f || isPulling
        pullAllowedAtDown = false
        isPulling = false
        overscrollSeen = false
        multiTouchDetected = false
        horizontalScrollDetected = false
        domProbeBlocked = false
        domProbePending = false
        domProbeSeq++
        currentDampedPullPx = 0f
        if (emitZero && wasEmitting) {
            onPullProgressListener?.invoke(0f, triggerThresholdPx)
        }
    }

    fun clearPullListeners() {
        resetPullState(emitZero = true)
        onPullProgressListener = null
        onPullRefreshListener = null
    }

    private fun cancelPullIfActive() {
        if (isPulling || currentDampedPullPx > 0f) {
            isPulling = false
            currentDampedPullPx = 0f
            onPullProgressListener?.invoke(0f, triggerThresholdPx)
        }
        pullAllowedAtDown = false
    }

    private fun probeInnerScrollabilityAt(x: Float, y: Float) {
        if (width <= 0 || height <= 0 || !settings.javaScriptEnabled) {
            domProbePending = false
            domProbeBlocked = false
            return
        }
        val seq = ++domProbeSeq
        domProbePending = true
        domProbeBlocked = false
        val js = PullRefreshGesture.buildTopElementBlockProbeJs(x / width.toFloat(), y / height.toFloat())
        runCatching {
            evaluateJavascript(js) { raw ->
                if (seq != domProbeSeq) return@evaluateJavascript
                domProbePending = false
                if (raw?.trim() == "1") {
                    domProbeBlocked = true
                    cancelPullIfActive()
                }
            }
        }.onFailure {
            if (seq == domProbeSeq) {
                domProbePending = false
                domProbeBlocked = false
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetPullState(emitZero = true)
                downTimeMs = System.currentTimeMillis()
                downX = ev.x
                downY = ev.y
                pullAllowedAtDown = PullRefreshGesture.shouldAllowAtDown(
                    enabled = pullToRefreshEnabled,
                    isRefreshing = isRefreshing,
                    scrollY = scrollY,
                    canScrollUp = canScrollVertically(-1)
                )
                if (pullAllowedAtDown) {
                    probeInnerScrollabilityAt(ev.x, ev.y)
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouchDetected = true
                cancelPullIfActive()
            }

            MotionEvent.ACTION_MOVE -> {
                if (multiTouchDetected ||
                    ev.pointerCount > 1 ||
                    !pullToRefreshEnabled ||
                    isRefreshing ||
                    domProbeBlocked ||
                    scrollY > 0 ||
                    canScrollVertically(-1)
                ) {
                    cancelPullIfActive()
                } else if (pullAllowedAtDown) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    when {
                        !isPulling && PullRefreshGesture.isHorizontalSwipe(dx, dy, touchSlop.toFloat()) -> {
                            horizontalScrollDetected = true
                            cancelPullIfActive()
                        }

                        !isPulling && PullRefreshGesture.isScrollingDownPage(dy, touchSlop.toFloat()) -> {
                            cancelPullIfActive()
                        }

                        !isPulling && dy > touchSlop && dy > abs(dx) * 1.15f -> {
                            val probeTimedOut = (System.currentTimeMillis() - downTimeMs) > 65L
                            if (!domProbePending || overscrollSeen || probeTimedOut) {
                                isPulling = true
                                pullStartY = ev.y - (dy - touchSlop)
                                val rawPull = (ev.y - pullStartY).coerceAtLeast(0f)
                                val damped = PullRefreshGesture.computeDampedPullPx(rawPull, damping, maxPullPx)
                                currentDampedPullPx = damped
                                onPullProgressListener?.invoke(damped, triggerThresholdPx)
                            }
                        }

                        isPulling && !horizontalScrollDetected -> {
                            val rawPull = (ev.y - pullStartY).coerceAtLeast(0f)
                            if (rawPull <= 0f && dy < touchSlop * 0.5f) {
                                isPulling = false
                                currentDampedPullPx = 0f
                                onPullProgressListener?.invoke(0f, triggerThresholdPx)
                            } else {
                                val damped = PullRefreshGesture.computeDampedPullPx(rawPull, damping, maxPullPx)
                                if (damped != currentDampedPullPx) {
                                    currentDampedPullPx = damped
                                    onPullProgressListener?.invoke(damped, triggerThresholdPx)
                                }
                            }
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                val shouldTrigger = isPulling &&
                    !multiTouchDetected &&
                    !horizontalScrollDetected &&
                    !domProbeBlocked &&
                    pullToRefreshEnabled &&
                    !isRefreshing &&
                    scrollY == 0 &&
                    !canScrollVertically(-1) &&
                    currentDampedPullPx >= triggerThresholdPx
                resetPullState(emitZero = true)
                if (shouldTrigger) {
                    onPullRefreshListener?.invoke()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                resetPullState(emitZero = true)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun overScrollBy(
        deltaX: Int,
        deltaY: Int,
        scrollX: Int,
        scrollY: Int,
        scrollRangeX: Int,
        scrollRangeY: Int,
        maxOverScrollX: Int,
        maxOverScrollY: Int,
        isTouchEvent: Boolean
    ): Boolean {
        val result = super.overScrollBy(
            deltaX,
            deltaY,
            scrollX,
            scrollY,
            scrollRangeX,
            scrollRangeY,
            maxOverScrollX,
            maxOverScrollY,
            isTouchEvent
        )
        if (isTouchEvent && scrollY == 0 && deltaY < 0) {
            overscrollSeen = true
        }
        return result
    }
}

interface WebViewCallbacks {
    fun onPageStarted(tabId: Long, url: String)
    fun onPageFinished(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean)
    fun onNavigationStateChanged(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean)
    fun onTitleChanged(tabId: Long, title: String)
    fun onProgressChanged(tabId: Long, progress: Int)
    fun onRequestBlocked(tabId: Long, decision: FilterDecision)
    fun onRequestFiltered(tabId: Long)
    fun onDataSaved(tabId: Long, estimatedBytes: Long)
    fun onParamsStripped(count: Int)
    fun onHttpsNavigation(upgraded: Boolean)
    fun onSecurityWarning(warning: SecurityWarningState)
    fun onDownloadRequested(
        url: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
        userAgent: String? = null,
        referer: String? = null,
        isPrivate: Boolean = false
    )
    fun onBlobDownloadCaptured(
        tabId: Long,
        blobUrl: String,
        stagedFilePath: String,
        suggestedFileName: String,
        mimeType: String,
        sizeBytes: Long,
        referer: String? = null,
        isPrivate: Boolean = false
    ) {}
    fun onBlobDownloadFailed(
        tabId: Long,
        blobUrl: String,
        reason: String
    ) {}
    fun onShowFullscreen(view: View, callback: WebChromeClient.CustomViewCallback)
    fun onHideFullscreen()
    fun onRecordHistory(title: String, url: String)
    fun onSiteSettingsLookup(host: String): SiteSettingEntity?
    fun getCurrentSettings(): BrowserSettings
    fun isTabPrivate(tabId: Long): Boolean
    fun onRenderProcessGone(tabId: Long, didCrash: Boolean)
    fun onOpenUrlInNewTab(sourceTabId: Long, url: String)
    fun onCreatePopupTab(sourceTabId: Long): TabItem?
    fun onAbortPopupTab(tabId: Long) {}
    fun onClosePopupTab(tabId: Long)
    fun getEnabledExtensions(): List<BrowserExtension>
    fun onSwitchSearchEngineAndSearch(
        tabId: Long,
        engine: SearchEngine,
        query: String,
        setAsDefault: Boolean
    )
    fun onShowFileChooser(request: WebFileChooserRequest): Boolean
    fun onWebContextMenu(request: WebContextMenuRequest)
    fun onSitePermissionState(
        tabId: Long,
        originUrl: String,
        category: SitePermissionCategory
    ): PermissionState = category.defaultState
    fun onEvaluateSitePermission(
        tabId: Long,
        originUrl: String,
        permissionCode: String,
        androidRuntimeGranted: Boolean
    ): SitePermissionPolicyOutcome = SitePermissionPolicyEngine.evaluate(
        originUrl = originUrl,
        permissionCode = permissionCode,
        siteState = null,
        defaultState = SitePermissionCategory.fromCode(permissionCode)?.defaultState ?: PermissionState.BLOCK,
        isPrivate = isTabPrivate(tabId),
        androidRuntimeGranted = androidRuntimeGranted
    )
    fun onRequestWebPermissionPrompt(prompt: PendingWebPermissionPrompt) {}
    fun onDismissWebPermissionPrompt(requestId: Long) {}
    fun onPermissionDeniedNotice(
        tabId: Long,
        originUrl: String,
        categories: List<SitePermissionCategory>,
        reason: String
    ) {}
    fun onDiagnoseMicrophone(
        tabId: Long,
        originUrl: String,
        ownBrowserHasActiveMic: Boolean
    ): MicrophoneDiagnosticOutcome = SitePermissionPolicyEngine.diagnoseMicrophone(
        originUrl = originUrl,
        siteState = null,
        defaultState = PermissionState.ASK,
        isPrivate = isTabPrivate(tabId),
        hasMicHardware = true,
        androidPermGranted = false,
        androidPermPermanentlyDenied = false,
        androidPrivacyBlocked = false,
        micInUseByOtherApp = false
    )
    fun onRequestExternalAppLaunch(prompt: PendingExternalAppPrompt) {}
    fun onNavigateFallbackUrl(tabId: Long, url: String) {}
}

/**
 * Memory-aware WebView pool manager.
 * - Lazily instantiates WebView only when a tab becomes active and is non-home.
 * - Truly destroys WebView instances on tab suspension / closure to reclaim RAM on 2-3 GB devices.
 * - Enforces strict TLS validation (never proceeds on SSL errors).
 */
class WebViewPool(
    private val context: Context,
    private val adBlockEngine: AdBlockEngine,
    private val callbacks: WebViewCallbacks
) {
    private val pool = ConcurrentHashMap<Long, WebView>()
    private val contextWrappers = ConcurrentHashMap<Long, MutableContextWrapper>()
    private val themedWrappers = ConcurrentHashMap<Long, ContextThemeWrapper>()
    private val currentPageHosts = ConcurrentHashMap<Long, String>()
    private val pendingRestoreUseSavedState = ConcurrentHashMap<Long, Boolean>()
    private val pendingScrollRestore = ConcurrentHashMap<Long, Pair<Int, Int>>()
    private val continueCacheModeOverride = ConcurrentHashMap<Long, Boolean>()
    private val tabPageReady = ConcurrentHashMap<Long, Boolean>()
    private val lastInteractionAt = ConcurrentHashMap<Long, Long>()
    private val retriedWithTunnel = ConcurrentHashMap<Long, String>()
    private val recoveryShownForTabUrl = ConcurrentHashMap<Long, String>()
    private val pendingMainFrameUrls = ConcurrentHashMap<Long, MutableSet<String>>()
    private val lastMainFrameUrl = ConcurrentHashMap<Long, String>()
    private val recentSubresourceUrls = ConcurrentHashMap<Long, MutableSet<String>>()
    private val privateVisitedOrigins = ConcurrentHashMap.newKeySet<String>()
    private val pendingStateSaves = ConcurrentHashMap<Long, Runnable>()
    private val temporarySessionGrants = ConcurrentHashMap<Long, MutableSet<String>>()
    private val activeMicGrantTabs = ConcurrentHashMap.newKeySet<Long>()
    private val blobHelperNonces = ConcurrentHashMap<Long, String>()
    private val nonceRandom = SecureRandom()

    private fun getOrCreateBlobNonce(tabId: Long): String =
        blobHelperNonces.computeIfAbsent(tabId) {
            val bytes = ByteArray(16)
            nonceRandom.nextBytes(bytes)
            bytes.joinToString("") { "%02x".format(it) }
        }
    private data class AppliedWebViewConfig(
        val jsAllowed: Boolean,
        val isDesktop: Boolean,
        val isPrivate: Boolean,
        val blockPopups: Boolean,
        val autoplayAllowed: Boolean,
        val siteStorageAllowed: Boolean,
        val cookiesAllowed: Boolean,
        val textZoomPercent: Int,
        val blockImages: Boolean,
        val cacheMode: Int,
        val safeBrowsingEnabled: Boolean,
        val acceptThirdPartyCookies: Boolean,
        val isDarkActive: Boolean,
        val algorithmicDarkeningAllowed: Boolean
    )

    private sealed class ActiveWebPermission {
        abstract val requestId: Long
        abstract val tabId: Long
        abstract val origin: String
        abstract val topLevelOrigin: String
        abstract val promptType: WebPermissionPromptType

        data class Media(
            override val requestId: Long,
            override val tabId: Long,
            override val origin: String,
            override val topLevelOrigin: String,
            val request: PermissionRequest,
            val resources: List<String>,
            val categories: List<SitePermissionCategory>
        ) : ActiveWebPermission() {
            override val promptType: WebPermissionPromptType = WebPermissionPromptType.MEDIA_CAPTURE
        }

        data class Geolocation(
            override val requestId: Long,
            override val tabId: Long,
            override val origin: String,
            override val topLevelOrigin: String,
            val rawOrigin: String,
            val callback: GeolocationPermissions.Callback
        ) : ActiveWebPermission() {
            override val promptType: WebPermissionPromptType = WebPermissionPromptType.GEOLOCATION
        }

        data class FileAccess(
            override val requestId: Long,
            override val tabId: Long,
            override val origin: String,
            override val topLevelOrigin: String,
            val fileRequest: WebFileChooserRequest
        ) : ActiveWebPermission() {
            override val promptType: WebPermissionPromptType = WebPermissionPromptType.FILE_ACCESS
        }

        data class Notifications(
            override val requestId: Long,
            override val tabId: Long,
            override val origin: String,
            override val topLevelOrigin: String,
            val jsCallbackId: String
        ) : ActiveWebPermission() {
            override val promptType: WebPermissionPromptType = WebPermissionPromptType.NOTIFICATIONS
        }
    }

    private val lastStateSaveMeta = ConcurrentHashMap<Long, Pair<String, Long>>()
    private val lastAppliedWebViewConfig = ConcurrentHashMap<Long, AppliedWebViewConfig>()
    private val destroyedIdentityHashes = Collections.synchronizedSet(HashSet<Int>())
    private val destroyedCount = AtomicLong(0L)
    private val rendererGoneCount = AtomicLong(0L)
    private val pendingCacheClearOnNextWebView = AtomicBoolean(false)
    private val globalTimersPaused = AtomicBoolean(false)
    @Volatile
    private var activeFullscreenTabId: Long? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val permissionSeq = AtomicLong(1L)
    private val activePermissions = ConcurrentHashMap<Long, ActiveWebPermission>()
    private val fileChooserLock = Any()
    private var pendingFileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingFileChooserTabId: Long? = null
    private var mobileUserAgent: String? = null
    private val desktopUserAgent: String =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private fun newBoundedUrlSet(maxSize: Int): MutableSet<String> =
        Collections.synchronizedSet(
            Collections.newSetFromMap(
                object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
                    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
                        return size > maxSize
                    }
                }
            )
        )

    private fun recordMainFrameUrl(tabId: Long, rawUrl: String, clearPrevious: Boolean = false) {
        val norm = normalizeUrlForMatch(rawUrl)
        if (norm.isBlank()) return
        val pending = pendingMainFrameUrls.getOrPut(tabId) { newBoundedUrlSet(32) }
        if (clearPrevious) {
            pending.clear()
            recentSubresourceUrls[tabId]?.clear()
        } else {
            recentSubresourceUrls[tabId]?.remove(norm)
        }
        pending.add(norm)
        lastMainFrameUrl[tabId] = norm
        if (callbacks.isTabPrivate(tabId) && (rawUrl.startsWith("https://", true) || rawUrl.startsWith("http://", true))) {
            runCatching {
                val uri = Uri.parse(rawUrl)
                val scheme = uri.scheme?.lowercase().orEmpty()
                val authority = uri.encodedAuthority?.lowercase().orEmpty()
                if (scheme.isNotBlank() && authority.isNotBlank()) {
                    privateVisitedOrigins.add("$scheme://$authority")
                }
            }
        }
    }

    private fun recordSubresourceUrl(tabId: Long, rawUrl: String) {
        val norm = normalizeUrlForMatch(rawUrl)
        if (norm.isBlank()) return
        val sub = recentSubresourceUrls.getOrPut(tabId) { newBoundedUrlSet(256) }
        sub.add(norm)
    }

    private fun clearTabUrlTracking(tabId: Long) {
        pendingMainFrameUrls.remove(tabId)
        lastMainFrameUrl.remove(tabId)
        recentSubresourceUrls.remove(tabId)
    }

    fun deliverFileChooserResult(uris: Array<Uri>?) {
        val callback = synchronized(fileChooserLock) {
            val cb = pendingFileChooserCallback
            pendingFileChooserCallback = null
            pendingFileChooserTabId = null
            cb
        } ?: return
        val invoke = {
            runCatching { callback.onReceiveValue(uris) }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            invoke()
        } else {
            mainHandler.post { invoke() }
        }
    }

    fun cancelPendingFileChooser(onlyForTabId: Long? = null) {
        val callback = synchronized(fileChooserLock) {
            if (onlyForTabId != null && pendingFileChooserTabId != onlyForTabId) {
                return
            }
            val cb = pendingFileChooserCallback
            pendingFileChooserCallback = null
            pendingFileChooserTabId = null
            cb
        } ?: return
        val invoke = {
            runCatching { callback.onReceiveValue(null) }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            invoke()
        } else {
            mainHandler.post { invoke() }
        }
    }

    private val emptyBlockedResponse: WebResourceResponse
        get() = WebResourceResponse(
            "text/plain",
            "UTF-8",
            200,
            "OK",
            mapOf("X-RustLight-Blocked" to "1"),
            ByteArrayInputStream(ByteArray(0))
        )

    fun getExisting(tabId: Long): WebView? = pool[tabId]?.takeUnless { isInstanceDestroyed(it) }

    fun activeCount(): Int = pool.size

    fun hasActiveWebViews(): Boolean = pool.isNotEmpty()

    fun destroyedWebViewCount(): Long = destroyedCount.get()

    fun rendererGoneCount(): Long = rendererGoneCount.get()

    fun isInstanceDestroyed(wv: WebView?): Boolean =
        wv == null || destroyedIdentityHashes.contains(System.identityHashCode(wv))

    fun isWebViewAlive(tabId: Long, wv: WebView?): Boolean =
        wv != null && pool[tabId] === wv && !isInstanceDestroyed(wv)

    fun attachHostContext(tabId: Long, hostContext: Context) {
        contextWrappers[tabId]?.let { wrapper ->
            if (wrapper.baseContext !== hostContext) {
                wrapper.baseContext = hostContext
            }
        }
    }

    fun detachHostContext(tabId: Long) {
        contextWrappers[tabId]?.let { wrapper ->
            val appCtx = context.applicationContext
            if (wrapper.baseContext !== appCtx) {
                wrapper.baseContext = appCtx
            }
        }
    }

    private fun findActivity(ctx: Context?): Activity? {
        var current = ctx
        var depth = 0
        while (current is ContextWrapper && depth < 12) {
            if (current is Activity) return current
            val next = current.baseContext
            if (next === current) break
            current = next
            depth++
        }
        return current as? Activity
    }

    private fun applyRendererPriority(wv: WebView, isActive: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                if (isActive) {
                    wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                } else {
                    wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true)
                }
            }
        }
    }

    fun syncActiveWebView(activeTabId: Long) {
        pool.forEach { (id, wv) ->
            runCatching {
                if (id == activeTabId) {
                    wv.onResume()
                    applyRendererPriority(wv, isActive = true)
                } else {
                    wv.onPause()
                    applyRendererPriority(wv, isActive = false)
                }
            }
        }
    }

    fun pauseInactiveWebViews(activeTabId: Long) {
        pool.forEach { (id, wv) ->
            if (id != activeTabId) {
                runCatching {
                    wv.onPause()
                    applyRendererPriority(wv, isActive = false)
                }
            }
        }
    }

    fun areGlobalTimersPaused(): Boolean = globalTimersPaused.get()

    fun ensureTimersResumed() {
        if (globalTimersPaused.getAndSet(false)) {
            pool.values.firstOrNull()?.let { wv ->
                if (!isInstanceDestroyed(wv)) {
                    runCatching { wv.resumeTimers() }
                }
            }
        }
    }

    fun setAppForeground(isForeground: Boolean, activeTabId: Long) {
        if (isForeground) {
            globalTimersPaused.set(false)
        }
        pool.forEach { (id, wv) ->
            runCatching {
                if (isForeground && id == activeTabId) {
                    wv.onResume()
                    wv.resumeTimers()
                    applyRendererPriority(wv, isActive = true)
                } else {
                    wv.onPause()
                    applyRendererPriority(wv, isActive = false)
                }
            }
        }
        if (isForeground && pool.isNotEmpty()) {
            pool.values.firstOrNull()?.let { wv ->
                if (!isInstanceDestroyed(wv)) {
                    runCatching { wv.resumeTimers() }
                }
            }
        }
        if (!isForeground && pool.isNotEmpty()) {
            pool.values.firstOrNull()?.let { wv ->
                if (!isInstanceDestroyed(wv)) {
                    runCatching {
                        wv.pauseTimers()
                        globalTimersPaused.set(true)
                    }
                }
            }
        }
    }

    fun getOrCreate(tab: TabItem, hostContext: Context = context): WebView {
        pool[tab.id]?.let { existing ->
            if (!isInstanceDestroyed(existing)) {
                attachHostContext(tab.id, hostContext)
                applySettings(existing, tab, callbacks.getCurrentSettings())
                applyRendererPriority(existing, isActive = true)
                return existing
            }
            pool.remove(tab.id, existing)
        }

        val wasEmpty = pool.isEmpty()
        val wrapper = MutableContextWrapper(context.applicationContext).apply {
            if (hostContext !== context.applicationContext) {
                baseContext = hostContext
            }
        }
        contextWrappers[tab.id] = wrapper
        val initialSettings = callbacks.getCurrentSettings()
        val initialThemeRes = if (isDarkThemeActive(initialSettings)) {
            android.R.style.Theme_DeviceDefault_NoActionBar
        } else {
            android.R.style.Theme_DeviceDefault_Light_NoActionBar
        }
        val themedWrapper = ContextThemeWrapper(wrapper, initialThemeRes)
        themedWrappers[tab.id] = themedWrapper

        val wv = PullAwareWebView(themedWrapper).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            )
            applyRendererPriority(this, isActive = true)
        }
        if (wasEmpty || globalTimersPaused.getAndSet(false)) {
            runCatching { wv.resumeTimers() }
        }
        if (wasEmpty && pendingCacheClearOnNextWebView.getAndSet(false)) {
            runCatching { wv.clearCache(true) }
        }
        configureWebView(wv, tab)
        pool[tab.id] = wv
        return wv
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun applySettings(wv: WebView, tab: TabItem, settings: BrowserSettings) {
        val currentUrl = runCatching {
            if (Looper.myLooper() == Looper.getMainLooper()) wv.url else null
        }.getOrNull()
        val effectiveUrl = currentUrl?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
            ?: lastMainFrameUrl[tab.id]?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
            ?: tab.url
        val canonicalOrigin = SitePermissionOriginValidator.canonicalize(effectiveUrl)?.origin.orEmpty()
        val siteOverride = callbacks.onSiteSettingsLookup(tab.host)

        val jsState = if (canonicalOrigin.isNotEmpty()) {
            callbacks.onSitePermissionState(tab.id, canonicalOrigin, SitePermissionCategory.JAVASCRIPT)
        } else {
            if (siteOverride?.javascriptAllowed ?: settings.javascriptEnabled) PermissionState.ALLOW else PermissionState.BLOCK
        }
        val jsAllowed = jsState == PermissionState.ALLOW

        val popupState = if (canonicalOrigin.isNotEmpty()) {
            callbacks.onSitePermissionState(tab.id, canonicalOrigin, SitePermissionCategory.POPUPS)
        } else {
            if (settings.blockPopups) PermissionState.BLOCK else PermissionState.ALLOW
        }
        val blockPopups = popupState != PermissionState.ALLOW

        val autoplayState = if (canonicalOrigin.isNotEmpty()) {
            callbacks.onSitePermissionState(tab.id, canonicalOrigin, SitePermissionCategory.AUTOPLAY)
        } else {
            settings.defaultPermAutoplay
        }
        val autoplayAllowed = autoplayState == PermissionState.ALLOW

        val storageState = if (canonicalOrigin.isNotEmpty()) {
            callbacks.onSitePermissionState(tab.id, canonicalOrigin, SitePermissionCategory.SITE_STORAGE)
        } else {
            settings.defaultPermSiteStorage
        }
        val siteStorageAllowed = storageState == PermissionState.ALLOW

        val cookiesAllowed = settings.defaultPermCookies == PermissionState.ALLOW
        val isDesktop = siteOverride?.desktopMode ?: tab.desktopMode
        val isPrivate = tab.isPrivate
        val blockImages = settings.dataSaverEnabled && settings.dataSaverBlockImages
        val targetTextZoom = settings.textZoomPercent.coerceIn(75, 175)
        val targetCacheMode = when {
            isPrivate -> WebSettings.LOAD_NO_CACHE
            continueCacheModeOverride[tab.id] == true -> WebSettings.LOAD_CACHE_ELSE_NETWORK
            settings.dataSaverEnabled && settings.dataSaverPreferCache -> WebSettings.LOAD_CACHE_ELSE_NETWORK
            else -> WebSettings.LOAD_DEFAULT
        }
        val acceptThirdPartyCookies = !isPrivate && cookiesAllowed && !settings.blockThirdPartyCookies
        val isDarkActive = isDarkThemeActive(settings)
        val algorithmicDarkeningAllowed = settings.webDarkModeEnabled && isDarkActive

        val nextConfig = AppliedWebViewConfig(
            jsAllowed = jsAllowed,
            isDesktop = isDesktop,
            isPrivate = isPrivate,
            blockPopups = blockPopups,
            autoplayAllowed = autoplayAllowed,
            siteStorageAllowed = siteStorageAllowed,
            cookiesAllowed = cookiesAllowed,
            textZoomPercent = targetTextZoom,
            blockImages = blockImages,
            cacheMode = targetCacheMode,
            safeBrowsingEnabled = settings.safeBrowsingEnabled,
            acceptThirdPartyCookies = acceptThirdPartyCookies,
            isDarkActive = isDarkActive,
            algorithmicDarkeningAllowed = algorithmicDarkeningAllowed
        )
        if (lastAppliedWebViewConfig[tab.id] == nextConfig) {
            return
        }

        wv.settings.apply {
            javaScriptEnabled = jsAllowed
            domStorageEnabled = siteStorageAllowed
            databaseEnabled = !isPrivate && siteStorageAllowed
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = !blockPopups
            mediaPlaybackRequiresUserGesture = !autoplayAllowed
            setSupportMultipleWindows(true)
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = isDesktop
            loadWithOverviewMode = true
            textZoom = targetTextZoom
            loadsImagesAutomatically = !blockImages
            blockNetworkImage = blockImages
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = targetCacheMode
            if (mobileUserAgent == null) {
                mobileUserAgent = userAgentString
            }
            val targetUa = if (isDesktop) desktopUserAgent else (mobileUserAgent ?: userAgentString)
            if (userAgentString != targetUa) {
                userAgentString = targetUa
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = settings.safeBrowsingEnabled
            }
            @Suppress("DEPRECATION")
            saveFormData = false
        }

        // Android WebView shares a process-global CookieManager singleton across instances.
        // We honor global cookie allowance and third-party cookie isolation per WebView.
        CookieManager.getInstance().apply {
            setAcceptCookie(cookiesAllowed)
            setAcceptThirdPartyCookies(wv, acceptThirdPartyCookies)
        }

        // Apply algorithmic darkening via androidx.webkit matched to active app theme.
        themedWrappers[tab.id]?.setTheme(
            if (isDarkActive) {
                android.R.style.Theme_DeviceDefault_NoActionBar
            } else {
                android.R.style.Theme_DeviceDefault_Light_NoActionBar
            }
        )
        if (isWebDarkModeSupported()) {
            runCatching {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(
                    wv.settings,
                    algorithmicDarkeningAllowed
                )
            }
        }
        lastAppliedWebViewConfig[tab.id] = nextConfig
    }

    @SuppressLint("ClickableViewAccessibility", "AddJavascriptInterface")
    private fun configureWebView(wv: WebView, tab: TabItem) {
        val tabId = tab.id
        applySettings(wv, tab, callbacks.getCurrentSettings())
        val blobNonce = getOrCreateBlobNonce(tabId)
        val blobHookJs = buildBlobDownloadHookJs(blobNonce)
        val supportsWebMessageListener = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        }.getOrDefault(false)
        if (supportsWebMessageListener) {
            registerAuthenticatedMessageListeners(wv, tabId)
        } else {
            // Fallback strictly for legacy WebView < 81 without WebMessageListener support.
            runCatching { wv.addJavascriptInterface(NotificationJsBridge(tabId), "__rwNotifBridge") }
            runCatching { wv.addJavascriptInterface(PermissionsJsBridge(tabId), "__rwPermBridge") }
            runCatching { wv.addJavascriptInterface(BlobDownloadJsBridge(tabId), "__rwBlobBridge") }
        }
        if (runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) }.getOrDefault(false)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    FingerprintShield.buildPermissionsBridgeScript(),
                    setOf("*")
                )
            }
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    blobHookJs,
                    setOf("*")
                )
            }
        }

        wv.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                lastInteractionAt[tabId] = System.currentTimeMillis()
            }
            false
        }

        wv.setOnLongClickListener { view ->
            val webView = view as? WebView ?: return@setOnLongClickListener false
            val hit = webView.hitTestResult
            val isPriv = callbacks.isTabPrivate(tabId)
            when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE,
                WebView.HitTestResult.IMAGE_TYPE -> {
                    val req = classifyHitTestResult(
                        tabId = tabId,
                        isPrivateTab = isPriv,
                        type = hit.type,
                        extra = hit.extra
                    ) ?: return@setOnLongClickListener false
                    callbacks.onWebContextMenu(req)
                    true
                }

                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val fallbackImageUrl = hit.extra
                    val responseHandler = Handler(Looper.getMainLooper()) { msg ->
                        val bundle = msg.data
                        val href = bundle?.getString("url")
                        val src = bundle?.getString("src")
                        val req = classifyHitTestResult(
                            tabId = tabId,
                            isPrivateTab = callbacks.isTabPrivate(tabId),
                            type = WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE,
                            extra = fallbackImageUrl,
                            focusHrefUrl = href,
                            focusSrcUrl = src
                        )
                        if (req != null) {
                            callbacks.onWebContextMenu(req)
                        }
                        true
                    }
                    val msg = responseHandler.obtainMessage()
                    runCatching { webView.requestFocusNodeHref(msg) }
                        .onFailure {
                            val req = classifyHitTestResult(
                                tabId = tabId,
                                isPrivateTab = isPriv,
                                type = WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE,
                                extra = fallbackImageUrl
                            )
                            if (req != null) callbacks.onWebContextMenu(req)
                        }
                    true
                }

                else -> false // Preserve native text selection on plain text & input fields.
            }
        }

        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            val hintedName = consumeDownloadNameHint(tabId, url)
            val effectiveDisposition = when {
                !contentDisposition.isNullOrBlank() && contentDisposition.contains("filename", ignoreCase = true) ->
                    contentDisposition
                !hintedName.isNullOrBlank() ->
                    "attachment; filename=\"${hintedName.replace("\"", "_")}\""
                else -> contentDisposition
            }
            if (AppDownloadManager.isBlobDownloadUrl(url)) {
                startBlobDownloadCapture(
                    tabId = tabId,
                    wv = wv,
                    blobUrl = url,
                    contentDisposition = effectiveDisposition,
                    mimeType = mimeType,
                    referer = wv.url,
                    isPrivate = callbacks.isTabPrivate(tabId)
                )
                return@setDownloadListener
            }
            callbacks.onDownloadRequested(
                url = url,
                contentDisposition = effectiveDisposition,
                mimeType = mimeType,
                contentLength = contentLength,
                userAgent = userAgent,
                referer = wv.url,
                isPrivate = callbacks.isTabPrivate(tabId)
            )
        }

        wv.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString() ?: return null
                val settings = callbacks.getCurrentSettings()
                val reqHost = UrlSanitizer.extractHost(reqUrl)
                val isHttpGetOrHead = (reqUrl.startsWith("https://", true) || reqUrl.startsWith("http://", true)) &&
                    (request.method.equals("GET", ignoreCase = true) || request.method.equals("HEAD", ignoreCase = true))

                if (request.isForMainFrame) {
                    recordMainFrameUrl(tabId, reqUrl)
                    if (isHttpGetOrHead &&
                        !adBlockEngine.isKnownThreatDomain(reqHost) &&
                        DohWebTunnel.shouldTunnelHost(reqHost, settings.dohEnabled)
                    ) {
                        when (val result = DohWebTunnel.fetchForWebView(request, settings, callbacks.isTabPrivate(tabId))) {
                            is TunnelFetchResult.Success -> {
                                recoveryShownForTabUrl.remove(tabId)
                                return result.response
                            }
                            is TunnelFetchResult.Failure -> {
                                recoveryShownForTabUrl[tabId] = reqUrl
                                return DohWebTunnel.buildRecoveryWebResponse(
                                    failedUrl = reqUrl,
                                    host = reqHost,
                                    errorDetail = result.reason,
                                    isIndonesian = settings.language == AppLanguage.INDONESIAN,
                                    isDarkTheme = isDarkThemeActive(settings)
                                )
                            }
                        }
                    }
                    return null
                }

                recordSubresourceUrl(tabId, reqUrl)

                // Never call view.url / WebView methods here — runs on Chromium background thread.
                val pageHost = currentPageHosts[tabId]
                    ?: request.requestHeaders?.get("Referer")?.let { UrlSanitizer.extractHost(it) }
                    ?: ""
                val siteOverride = callbacks.onSiteSettingsLookup(pageHost)
                val shieldsActive = siteOverride?.shieldsEnabled != false

                if (shieldsActive) {
                    callbacks.onRequestFiltered(tabId)
                }

                if (NativeBridge.isRustNativeLoaded && !adBlockEngine.isWhitelisted(pageHost)) {
                    val flagsMask = NativeBridge.buildFilterFlags(settings)
                    val batch = NativeBridge.evaluateSubresourceBatch(
                        url = reqUrl,
                        pageHost = pageHost,
                        shieldsEnabled = shieldsActive,
                        flagsMask = flagsMask,
                        dataSaverEnabled = settings.dataSaverEnabled && settings.dataSaverBlockFontsAndMedia,
                        blockImages = settings.dataSaverEnabled && settings.dataSaverBlockImages
                    )
                    when (batch) {
                        is NativeBridge.SubresourceBatchResult.BlockedByShield -> {
                            callbacks.onRequestBlocked(tabId, batch.decision)
                            return emptyBlockedResponse
                        }
                        is NativeBridge.SubresourceBatchResult.BlockedByDataSaver -> {
                            callbacks.onDataSaved(tabId, batch.savedBytes)
                            return emptyBlockedResponse
                        }
                        null -> Unit
                    }
                } else if (shieldsActive) {
                    val decision = adBlockEngine.evaluate(reqUrl, pageHost, settings)
                    if (decision.blocked) {
                        callbacks.onRequestBlocked(tabId, decision)
                        return emptyBlockedResponse
                    }
                }

                if (settings.dataSaverEnabled) {
                    val dest = request.requestHeaders?.get("Sec-Fetch-Dest")?.lowercase()
                        ?: request.requestHeaders?.get("sec-fetch-dest")?.lowercase()
                        ?: ""
                    val savedBytes = dataSaverBlockedBytes(
                        rawUrl = reqUrl,
                        fetchDest = dest,
                        blockFontsAndMedia = settings.dataSaverBlockFontsAndMedia,
                        blockImages = settings.dataSaverBlockImages
                    )
                    if (savedBytes > 0L) {
                        callbacks.onDataSaved(tabId, savedBytes)
                        return emptyBlockedResponse
                    }
                }

                if (isHttpGetOrHead && DohWebTunnel.shouldTunnelHost(reqHost, settings.dohEnabled)) {
                    val result = DohWebTunnel.fetchForWebView(request, settings, callbacks.isTabPrivate(tabId))
                    if (result is TunnelFetchResult.Success) {
                        return result.response
                    }
                }
                return null
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val rawUrl = request?.url?.toString() ?: return false
                when (val action = DohWebTunnel.parseRecoveryAction(rawUrl)) {
                    is RecoveryAction.Retry -> {
                        val host = UrlSanitizer.extractHost(action.url)
                        DohWebTunnel.clearCooldown(host)
                        DohWebTunnel.markForceTunnel(host)
                        retriedWithTunnel.remove(tabId)
                        recoveryShownForTabUrl.remove(tabId)
                        val headers = buildPrivacyHeaders(callbacks.getCurrentSettings())
                        val wvRef = WeakReference(view)
                        view?.post {
                            val targetWv = wvRef.get()
                            if (isWebViewAlive(tabId, targetWv)) {
                                targetWv?.loadUrl(action.url, headers)
                            }
                        }
                        return true
                    }
                    is RecoveryAction.SwitchAndSearch -> {
                        retriedWithTunnel.remove(tabId)
                        recoveryShownForTabUrl.remove(tabId)
                        callbacks.onSwitchSearchEngineAndSearch(
                            tabId = tabId,
                            engine = action.engine,
                            query = action.query,
                            setAsDefault = action.setAsDefault
                        )
                        return true
                    }
                    null -> if (rawUrl.startsWith("raswave-action://", ignoreCase = true)) return true
                }
                if (!UrlSanitizer.isSafeExternalScheme(rawUrl)) {
                    tryLaunchExternalApp(view?.context ?: context, rawUrl, view)
                    return true
                }

                val settings = callbacks.getCurrentSettings()
                val host = UrlSanitizer.extractHost(rawUrl)

                if (adBlockEngine.isKnownThreatDomain(host)) {
                    NativeBridge.recordSecurityEvent("THREAT", "host=$host")
                    callbacks.onSecurityWarning(
                        SecurityWarningState(
                            url = rawUrl,
                            host = host,
                            reason = "Domain matched Raswave Malvertising / Crypto-Miner blocklist.",
                            isCertificateError = false
                        )
                    )
                    return true
                }

                val isRedirect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    request?.isRedirect == true
                } else {
                    false
                }
                val bypassRewrite = shouldBypassUrlRewrite(rawUrl, isRedirect)

                var finalUrl = rawUrl
                var upgraded = false
                if (!bypassRewrite && settings.httpsFirst && finalUrl.startsWith("http://", true)) {
                    val up = UrlSanitizer.upgradeToHttps(finalUrl)
                    if (up != finalUrl) {
                        finalUrl = up
                        upgraded = true
                    }
                }

                if (!bypassRewrite && settings.stripTrackingParams) {
                    val nativeCleaned = NativeBridge.stripTrackingParams(finalUrl)
                    if (nativeCleaned != null && nativeCleaned != finalUrl) {
                        finalUrl = nativeCleaned
                        callbacks.onParamsStripped(1)
                    } else {
                        val (cleaned, removed) = UrlSanitizer.stripTrackingParams(finalUrl)
                        if (removed > 0) {
                            finalUrl = cleaned
                            callbacks.onParamsStripped(removed)
                        }
                    }
                }

                val previousHost = currentPageHosts[tabId].orEmpty()
                    .ifBlank { UrlSanitizer.extractHost(view?.url.orEmpty()) }
                val recentTouch = (System.currentTimeMillis() - (lastInteractionAt[tabId] ?: 0L)) in 0L..8_000L
                val hasUserTrigger = (request?.hasGesture() == true) || recentTouch

                if (shouldOpenCrossSiteInNewTab(
                        sourceHost = previousHost,
                        targetUrl = finalUrl,
                        pageReadyForInteraction = tabPageReady[tabId] == true,
                        hasUserGestureOrRecentTouch = hasUserTrigger,
                        isForMainFrame = request?.isForMainFrame != false,
                        isRedirect = isRedirect,
                        featureEnabled = settings.openCrossSiteLinksInNewTab
                    )
                ) {
                    val decision = adBlockEngine.evaluate(finalUrl, previousHost, settings)
                    if (decision.blocked) {
                        callbacks.onRequestBlocked(tabId, decision)
                        return true
                    }
                    lastInteractionAt.remove(tabId)
                    callbacks.onOpenUrlInNewTab(tabId, finalUrl)
                    return true
                }

                if (finalUrl.startsWith("https://", true)) {
                    callbacks.onHttpsNavigation(upgraded)
                }

                if (request?.isForMainFrame != false) {
                    cancelPendingPermissionsForTab(tabId, onlyIfOriginMismatchWithUrl = finalUrl)
                    recordMainFrameUrl(tabId, rawUrl, clearPrevious = !isRedirect)
                    if (finalUrl != rawUrl) {
                        recordMainFrameUrl(tabId, finalUrl, clearPrevious = false)
                    }
                }
                currentPageHosts[tabId] = UrlSanitizer.extractHost(finalUrl)

                return if (!bypassRewrite && finalUrl != rawUrl) {
                    val headers = buildPrivacyHeaders(settings)
                    view?.loadUrl(finalUrl, headers)
                    true
                } else {
                    false
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!pool.containsKey(tabId)) return
                val u = url.orEmpty()
                if (u.isNotBlank() && !u.startsWith("about:")) {
                    cancelPendingPermissionsForTab(tabId, onlyIfOriginMismatchWithUrl = u)
                    clearTemporaryGrantsOnNavigation(tabId, u)
                }
                if (recoveryShownForTabUrl[tabId] != u) {
                    recoveryShownForTabUrl.remove(tabId)
                }
                if (u.isNotBlank() && !u.startsWith("about:")) {
                    val prevOrigin = SitePermissionOriginValidator.canonicalize(lastMainFrameUrl[tabId].orEmpty())?.origin
                    val nextOrigin = SitePermissionOriginValidator.canonicalize(u)?.origin
                    if (prevOrigin != null && nextOrigin != null && prevOrigin != nextOrigin) {
                        val nonce = blobHelperNonces[tabId]
                        if (!nonce.isNullOrBlank()) {
                            val qNonce = JSONObject.quote(nonce)
                            view?.evaluateJavascript("window.__rwClearCapturedBlobs && window.__rwClearCapturedBlobs($qNonce);", null)
                        }
                    }
                    currentPageHosts[tabId] = UrlSanitizer.extractHost(u)
                    recordMainFrameUrl(tabId, u, clearPrevious = false)
                }
                callbacks.onPageStarted(tabId, u)
                callbacks.onNavigationStateChanged(
                    tabId = tabId,
                    url = u,
                    title = view?.title.orEmpty(),
                    canBack = view?.canGoBack() ?: false,
                    canForward = view?.canGoForward() ?: false
                )
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (!pool.containsKey(tabId)) return
                val u = url.orEmpty()
                if (u.isNotBlank() && !u.startsWith("about:")) {
                    currentPageHosts[tabId] = UrlSanitizer.extractHost(u)
                    callbacks.onNavigationStateChanged(
                        tabId = tabId,
                        url = u,
                        title = view?.title.orEmpty(),
                        canBack = view?.canGoBack() ?: false,
                        canForward = view?.canGoForward() ?: false
                    )
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                if (!pool.containsKey(tabId)) return
                val u = url.orEmpty()
                val settings = callbacks.getCurrentSettings()
                val canonicalOrigin = SitePermissionOriginValidator.canonicalize(u)?.origin.orEmpty()
                val jsEnabledForOrigin = if (canonicalOrigin.isNotEmpty()) {
                    callbacks.onSitePermissionState(tabId, canonicalOrigin, SitePermissionCategory.JAVASCRIPT) == PermissionState.ALLOW
                } else {
                    settings.javascriptEnabled
                }
                if (jsEnabledForOrigin && u.startsWith("http")) {
                    val commitHost = UrlSanitizer.extractHost(u)
                    if (settings.fingerprintProtectionEnabled && !isAuthHost(commitHost)) {
                        val strict = settings.protectionLevel == ProtectionLevel.STRICT
                        view?.evaluateJavascript(
                            FingerprintShield.buildMitigationScript(strict, settings.sendDoNotTrack),
                            null
                        )
                    }
                    if (canonicalOrigin.isNotEmpty() &&
                        callbacks.onSitePermissionState(tabId, canonicalOrigin, SitePermissionCategory.CLIPBOARD) == PermissionState.BLOCK
                    ) {
                        view?.evaluateJavascript(FingerprintShield.buildClipboardGuardScript(), null)
                    }
                    if (canonicalOrigin.isNotEmpty()) {
                        view?.evaluateJavascript(FingerprintShield.buildPermissionsBridgeScript(), null)
                        pushPermissionStatesToView(view, tabId, canonicalOrigin)
                        val notifJsState = currentNotificationJsState(tabId, canonicalOrigin)
                        view?.evaluateJavascript(FingerprintShield.buildNotificationBridgeScript(notifJsState), null)
                    }
                    view?.evaluateJavascript(buildBlobDownloadHookJs(getOrCreateBlobNonce(tabId)), null)
                    if (view != null) {
                        injectMatchingExtensions(view, u, ExtensionRunAt.DOCUMENT_START)
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!pool.containsKey(tabId)) return
                val u = url.orEmpty()
                val title = view?.title?.ifBlank { UrlSanitizer.extractHost(u) } ?: "Untitled"

                val scrollTarget = pendingScrollRestore.remove(tabId)
                if (view != null && scrollTarget != null && (scrollTarget.first > 0 || scrollTarget.second > 0)) {
                    val (sx, sy) = scrollTarget
                    val viewRef = WeakReference(view)
                    view.post {
                        val targetWv = viewRef.get()
                        if (isWebViewAlive(tabId, targetWv) && targetWv!!.scrollX == 0 && targetWv.scrollY == 0) {
                            targetWv.scrollTo(sx, sy)
                        }
                    }
                    view.postDelayed({
                        val targetWv = viewRef.get()
                        if (isWebViewAlive(tabId, targetWv) && targetWv!!.scrollX == 0 && targetWv.scrollY == 0) {
                            targetWv.scrollTo(sx, sy)
                        }
                    }, 220L)
                }

                if (continueCacheModeOverride.remove(tabId) == true && view != null) {
                    val settings = callbacks.getCurrentSettings()
                    val isPriv = callbacks.isTabPrivate(tabId)
                    view.settings.cacheMode = when {
                        isPriv -> WebSettings.LOAD_NO_CACHE
                        settings.dataSaverEnabled && settings.dataSaverPreferCache -> WebSettings.LOAD_CACHE_ELSE_NETWORK
                        else -> WebSettings.LOAD_DEFAULT
                    }
                }

                tabPageReady[tabId] = true
                callbacks.onPageFinished(
                    tabId = tabId,
                    url = u,
                    title = title,
                    canBack = view?.canGoBack() ?: false,
                    canForward = view?.canGoForward() ?: false
                )
                if (view != null && u.startsWith("http") && callbacks.getCurrentSettings().javascriptEnabled) {
                    val finishedOrigin = SitePermissionOriginValidator.canonicalize(u)?.origin.orEmpty()
                    if (finishedOrigin.isNotEmpty() &&
                        callbacks.onSitePermissionState(tabId, finishedOrigin, SitePermissionCategory.JAVASCRIPT) == PermissionState.ALLOW
                    ) {
                        view.evaluateJavascript(FingerprintShield.buildPermissionsBridgeScript(), null)
                        pushPermissionStatesToView(view, tabId, finishedOrigin)
                        val notifJsState = currentNotificationJsState(tabId, finishedOrigin)
                        view.evaluateJavascript(FingerprintShield.buildNotificationBridgeScript(notifJsState), null)
                        view.evaluateJavascript(buildBlobDownloadHookJs(getOrCreateBlobNonce(tabId)), null)
                    }
                    injectMatchingExtensions(view, u, ExtensionRunAt.DOCUMENT_END)
                }
                val isRecoveryPage = recoveryShownForTabUrl[tabId] == u
                if (!isRecoveryPage && !callbacks.isTabPrivate(tabId) && u.startsWith("http")) {
                    callbacks.onRecordHistory(title, u)
                    scheduleStateSave(tabId, u)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (!pool.containsKey(tabId)) return
                if (request?.isForMainFrame != true) return
                val failedUrl = request.url?.toString().orEmpty()
                if (!UrlSanitizer.isSafeWebUrl(failedUrl)) return

                val errorCode = error?.errorCode ?: 0
                val errorDesc = error?.description?.toString().orEmpty()
                NativeBridge.recordNetworkSample(0L, false, errorCode, errorDesc)
                if (!DohWebTunnel.isNetworkOrBlockError(errorCode, errorDesc)) return

                val host = UrlSanitizer.extractHost(failedUrl)
                val settings = callbacks.getCurrentSettings()
                if (settings.dohEnabled &&
                    host.isNotBlank() &&
                    !DohWebTunnel.isInCooldown(host) &&
                    retriedWithTunnel[tabId] != failedUrl
                ) {
                    DohWebTunnel.markForceTunnel(host)
                    retriedWithTunnel[tabId] = failedUrl
                    val headers = buildPrivacyHeaders(settings)
                    val viewRef = WeakReference(view)
                    view?.post {
                        val targetWv = viewRef.get()
                        if (isWebViewAlive(tabId, targetWv)) {
                            targetWv?.loadUrl(failedUrl, headers)
                        }
                    }
                    return
                }

                if (recoveryShownForTabUrl[tabId] != failedUrl) {
                    recoveryShownForTabUrl[tabId] = failedUrl
                    val html = DohWebTunnel.buildRecoveryHtml(
                        failedUrl = failedUrl,
                        host = host,
                        errorDetail = errorDesc.ifBlank { "Error $errorCode" },
                        isIndonesian = settings.language == AppLanguage.INDONESIAN,
                        isDarkTheme = isDarkThemeActive(settings)
                    )
                    val viewRef = WeakReference(view)
                    view?.post {
                        val targetWv = viewRef.get()
                        if (isWebViewAlive(tabId, targetWv)) {
                            targetWv?.loadDataWithBaseURL(failedUrl, html, "text/html", "UTF-8", failedUrl)
                        }
                    }
                }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                // CRITICAL SECURITY RULE: NEVER call handler.proceed()
                handler?.cancel()
                val errorUrl = error?.url.orEmpty()
                val viewUrl = view?.url.orEmpty()
                val isMainFrame = isMainFrameSslError(
                    errorUrl = errorUrl,
                    viewUrl = viewUrl,
                    lastMainFrameUrl = lastMainFrameUrl[tabId].orEmpty(),
                    pendingMainFrameUrls = pendingMainFrameUrls[tabId]?.toSet().orEmpty(),
                    recentSubresourceUrls = recentSubresourceUrls[tabId]?.toSet().orEmpty()
                )
                val badUrl = errorUrl.ifBlank { viewUrl }
                val badHost = UrlSanitizer.extractHost(badUrl)
                NativeBridge.recordSecurityEvent(
                    "TLS",
                    "cert_error code=${error?.primaryError ?: -1} host=$badHost main_frame=$isMainFrame"
                )
                if (isMainFrame) {
                    callbacks.onSecurityWarning(
                        SecurityWarningState(
                            url = badUrl,
                            host = badHost,
                            reason = "TLS certificate validation failed (code ${error?.primaryError ?: -1}). Connection blocked to protect against interception.",
                            isCertificateError = true
                        )
                    )
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                // Recover gracefully without crashing the entire browser process and release all refs.
                rendererGoneCount.incrementAndGet()
                val removed = pool.remove(tabId) ?: view
                clearTabRuntimeMaps(tabId)
                VisualCache.removeThumbnail(tabId)
                if (activeFullscreenTabId == tabId) {
                    activeFullscreenTabId = null
                    callbacks.onHideFullscreen()
                }
                destroyWebViewInstance(removed)
                val didCrash = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    detail?.didCrash() ?: false
                } else {
                    false
                }
                callbacks.onRenderProcessGone(tabId, didCrash)
                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (!isWebViewAlive(tabId, view)) return
                callbacks.onProgressChanged(tabId, newProgress)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!isWebViewAlive(tabId, view)) return
                if (!title.isNullOrBlank()) {
                    callbacks.onTitleChanged(tabId, title)
                }
            }

            override fun onReceivedIcon(view: WebView?, icon: android.graphics.Bitmap?) {
                if (!isWebViewAlive(tabId, view) || callbacks.isTabPrivate(tabId)) return
                val host = currentPageHosts[tabId].orEmpty()
                if (host.isNotBlank() && icon != null) {
                    VisualCache.saveFavicon(context, host, icon)
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (!pool.containsKey(tabId)) return
                if (view != null && callback != null) {
                    activeFullscreenTabId = tabId
                    callbacks.onShowFullscreen(view, callback)
                }
            }

            override fun onHideCustomView() {
                if (activeFullscreenTabId == tabId) {
                    activeFullscreenTabId = null
                }
                callbacks.onHideFullscreen()
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val handle = {
                    handleWebPermissionRequest(tabId, request)
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    handle()
                } else {
                    mainHandler.post { handle() }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                if (request == null) return
                val handle = {
                    val matching = activePermissions.values.firstOrNull {
                        it is ActiveWebPermission.Media && it.tabId == tabId && it.request === request
                    }
                    if (matching != null) {
                        activePermissions.remove(matching.requestId)
                        callbacks.onDismissWebPermissionPrompt(matching.requestId)
                    }
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    handle()
                } else {
                    mainHandler.post { handle() }
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                if (callback == null) return
                val handle = {
                    handleGeolocationRequest(tabId, origin.orEmpty(), callback)
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    handle()
                } else {
                    mainHandler.post { handle() }
                }
            }

            override fun onGeolocationPermissionsHidePrompt() {
                val handle = {
                    activePermissions.values
                        .filterIsInstance<ActiveWebPermission.Geolocation>()
                        .filter { it.tabId == tabId }
                        .forEach { geo ->
                            activePermissions.remove(geo.requestId)
                            callbacks.onDismissWebPermissionPrompt(geo.requestId)
                        }
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    handle()
                } else {
                    mainHandler.post { handle() }
                }
            }

            @SuppressLint("SetJavaScriptEnabled")
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val parent = view ?: return false
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val settings = callbacks.getCurrentSettings()
                val parentUrl = parent.url?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
                    ?: lastMainFrameUrl[tabId].orEmpty()
                val parentOrigin = SitePermissionOriginValidator.canonicalize(parentUrl)?.origin.orEmpty()
                val popupPolicy = if (parentOrigin.isNotEmpty()) {
                    callbacks.onSitePermissionState(tabId, parentOrigin, SitePermissionCategory.POPUPS)
                } else {
                    if (settings.blockPopups) PermissionState.BLOCK else PermissionState.ALLOW
                }
                if (!isUserGesture && popupPolicy != PermissionState.ALLOW) {
                    return false
                }

                // For user-tapped non-auth anchor links (target="_blank"), open directly in a
                // managed tab to avoid spawning an empty about:blank WebViewTransport window.
                val hit = runCatching { parent.hitTestResult }.getOrNull()
                val directUrl = shouldHandleWindowOpenAsNewTab(
                    isDialog = isDialog,
                    isUserGesture = isUserGesture,
                    hitTestType = hit?.type ?: WebView.HitTestResult.UNKNOWN_TYPE,
                    hitTestExtra = hit?.extra
                )
                if (directUrl != null) {
                    val targetHost = UrlSanitizer.extractHost(directUrl)
                    if (adBlockEngine.isKnownThreatDomain(targetHost)) {
                        NativeBridge.recordSecurityEvent("MALWARE_BLOCK", "host=$targetHost")
                        callbacks.onSecurityWarning(
                            SecurityWarningState(
                                url = directUrl,
                                host = targetHost,
                                reason = "Blocked locally by Raswave Malvertising / Crypto-Miner list.",
                                isCertificateError = false
                            )
                        )
                        return false
                    }
                    var finalUrl = directUrl
                    if (settings.stripTrackingParams && !shouldBypassUrlRewrite(finalUrl, isRedirect = false)) {
                        val (cleaned, removed) = UrlSanitizer.stripTrackingParams(finalUrl)
                        if (removed > 0) callbacks.onParamsStripped(removed)
                        finalUrl = cleaned
                    }
                    callbacks.onOpenUrlInNewTab(tabId, finalUrl)
                    return false
                }

                // Attach a real managed popup tab WebView directly via WebViewTransport
                // so window.opener, OAuth postMessage(), and window.close() remain intact.
                val popupTab = callbacks.onCreatePopupTab(tabId) ?: return false
                val hostCtx = findActivity(contextWrappers[tabId]?.baseContext)
                    ?: findActivity(parent.context)
                    ?: contextWrappers[tabId]?.baseContext
                    ?: parent.context
                return runCatching {
                    val childWebView = getOrCreate(popupTab, hostCtx)
                    transport.webView = childWebView
                    resultMsg.sendToTarget()
                    true
                }.getOrElse {
                    suspendTab(popupTab.id)
                    callbacks.onAbortPopupTab(popupTab.id)
                    false
                }
            }

            override fun onCloseWindow(window: WebView?) {
                if (!pool.containsKey(tabId)) return
                callbacks.onClosePopupTab(tabId)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                if (filePathCallback == null) return false
                val pageUrl = webView?.url?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
                    ?: lastMainFrameUrl[tabId].orEmpty()
                val originInfo = SitePermissionOriginValidator.canonicalize(pageUrl)

                // Always resolve any previously pending callback with null so uploads never hang.
                cancelPendingFileChooser()
                synchronized(fileChooserLock) {
                    pendingFileChooserCallback = filePathCallback
                    pendingFileChooserTabId = tabId
                }

                val acceptTypes = normalizeAcceptTypes(
                    fileChooserParams?.acceptTypes?.toList().orEmpty()
                )
                val allowMultiple = fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                val captureEnabled = fileChooserParams?.isCaptureEnabled == true
                val prefersCamera = captureEnabled && (
                    acceptTypes.isEmpty() ||
                        acceptTypes.any { it == "*/*" || it.startsWith("image/") }
                    )
                val request = WebFileChooserRequest(
                    tabId = tabId,
                    acceptTypes = acceptTypes,
                    allowMultiple = allowMultiple,
                    captureEnabled = captureEnabled,
                    prefersCamera = prefersCamera
                )

                if (originInfo != null) {
                    val outcome = callbacks.onEvaluateSitePermission(
                        tabId = tabId,
                        originUrl = originInfo.origin,
                        permissionCode = SitePermissionCategory.FILE_ACCESS.code,
                        androidRuntimeGranted = true
                    )
                    when (outcome.action) {
                        PolicyAction.DENY, PolicyAction.UNSUPPORTED -> {
                            cancelPendingFileChooser(onlyForTabId = tabId)
                            callbacks.onPermissionDeniedNotice(
                                tabId = tabId,
                                originUrl = originInfo.origin,
                                categories = listOf(SitePermissionCategory.FILE_ACCESS),
                                reason = outcome.reason
                            )
                            return false
                        }
                        PolicyAction.PROMPT_SITE -> {
                            val reqId = permissionSeq.incrementAndGet()
                            activePermissions[reqId] = ActiveWebPermission.FileAccess(
                                requestId = reqId,
                                tabId = tabId,
                                origin = originInfo.origin,
                                topLevelOrigin = originInfo.origin,
                                fileRequest = request
                            )
                            callbacks.onRequestWebPermissionPrompt(
                                PendingWebPermissionPrompt(
                                    requestId = reqId,
                                    tabId = tabId,
                                    origin = originInfo.origin,
                                    host = originInfo.host,
                                    isHttps = originInfo.isHttps,
                                    isPrivate = callbacks.isTabPrivate(tabId),
                                    promptType = WebPermissionPromptType.FILE_ACCESS,
                                    categories = listOf(SitePermissionCategory.FILE_ACCESS)
                                )
                            )
                            return true
                        }
                        PolicyAction.ALLOW, PolicyAction.PROMPT_ANDROID -> Unit
                    }
                }

                val launched = runCatching { callbacks.onShowFileChooser(request) }.getOrDefault(false)
                if (!launched) {
                    cancelPendingFileChooser(onlyForTabId = tabId)
                    return false
                }
                return true
            }
        }
    }

    private fun hasAndroidPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasAnyLocationPermission(): Boolean =
        hasAndroidPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasAndroidPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun mapResourceToCategoryAndPerm(resource: String): Pair<String, Boolean>? = when (resource) {
        PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
            SitePermissionCategory.CAMERA.code to hasAndroidPermission(Manifest.permission.CAMERA)
        PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
            SitePermissionCategory.MICROPHONE.code to hasAndroidPermission(Manifest.permission.RECORD_AUDIO)
        PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID ->
            "PROTECTED_MEDIA" to true
        else -> null
    }

    private fun recordTemporaryGrant(tabId: Long, origin: String, categoryCode: String) {
        val set = temporarySessionGrants.getOrPut(tabId) {
            Collections.synchronizedSet(mutableSetOf())
        }
        set.add("$origin|$categoryCode")
    }

    private fun hasTemporarySessionGrant(tabId: Long, origin: String, categoryCode: String): Boolean =
        temporarySessionGrants[tabId]?.contains("$origin|$categoryCode") == true

    private fun clearTemporaryGrantsOnNavigation(tabId: Long, newUrl: String) {
        val set = temporarySessionGrants[tabId]
        if (set != null && set.isNotEmpty()) {
            synchronized(set) {
                set.removeAll { entry ->
                    val entryOrigin = entry.substringBefore('|')
                    !SitePermissionOriginValidator.isSameOrigin(entryOrigin, newUrl)
                }
            }
            if (set.isEmpty()) temporarySessionGrants.remove(tabId)
        }
        val prevUrl = lastMainFrameUrl[tabId]
        if (!prevUrl.isNullOrBlank() && !SitePermissionOriginValidator.isSameOrigin(prevUrl, newUrl)) {
            activeMicGrantTabs.remove(tabId)
        }
    }

    private fun handleWebPermissionRequest(tabId: Long, request: PermissionRequest) {
        val wv = pool[tabId]
        if (wv == null || isInstanceDestroyed(wv)) {
            runCatching { request.deny() }
            return
        }
        val originRaw = request.origin?.toString().orEmpty()
        val originInfo = SitePermissionOriginValidator.canonicalize(originRaw)
        if (originInfo == null) {
            NativeBridge.recordSecurityEvent("PERMISSION", "denied_invalid_origin")
            runCatching { request.deny() }
            return
        }
        val resources = request.resources?.toList().orEmpty()
        if (resources.isEmpty()) {
            runCatching { request.deny() }
            return
        }

        val mapped = resources.map { res -> res to mapResourceToCategoryAndPerm(res) }
        if (mapped.any { it.second == null }) {
            NativeBridge.recordSecurityEvent("PERMISSION", "denied_unknown_resource origin=${originInfo.origin}")
            runCatching { request.deny() }
            return
        }

        val requestsMic = PermissionRequest.RESOURCE_AUDIO_CAPTURE in resources
        if (requestsMic) {
            val micDiag = callbacks.onDiagnoseMicrophone(
                tabId = tabId,
                originUrl = originInfo.origin,
                ownBrowserHasActiveMic = activeMicGrantTabs.isNotEmpty()
            )
            when (micDiag.status) {
                MicrophoneDiagnosticStatus.INVALID_ORIGIN,
                MicrophoneDiagnosticStatus.UNTRUSTED_ORIGIN,
                MicrophoneDiagnosticStatus.INSECURE_HTTP,
                MicrophoneDiagnosticStatus.NO_HARDWARE,
                MicrophoneDiagnosticStatus.PRIVACY_CONTROLS_DISABLED,
                MicrophoneDiagnosticStatus.SITE_BLOCKED,
                MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED,
                MicrophoneDiagnosticStatus.MIC_IN_USE -> {
                    NativeBridge.recordSecurityEvent(
                        "PERMISSION",
                        "denied_mic origin=${originInfo.origin} status=${micDiag.status.code}"
                    )
                    runCatching { request.deny() }
                    callbacks.onPermissionDeniedNotice(
                        tabId = tabId,
                        originUrl = originInfo.origin,
                        categories = listOf(SitePermissionCategory.MICROPHONE),
                        reason = micDiag.status.code
                    )
                    return
                }
                MicrophoneDiagnosticStatus.READY,
                MicrophoneDiagnosticStatus.PROMPT_SITE,
                MicrophoneDiagnosticStatus.PROMPT_ANDROID -> Unit
            }
        }

        val categories = linkedSetOf<SitePermissionCategory>()
        val missingAndroid = linkedSetOf<String>()
        var allAllow = true
        var audioApproved = false
        var videoApproved = false
        var protectedMediaApproved = false

        for ((res, pair) in mapped) {
            val (permCode, androidGranted) = pair!!
            SitePermissionCategory.fromCode(permCode)?.let { categories.add(it) }
            val tempAllowed = hasTemporarySessionGrant(tabId, originInfo.origin, permCode)
            val outcome = if (tempAllowed && androidGranted) {
                SitePermissionPolicyOutcome(PolicyAction.ALLOW, originInfo.origin, "temporary_session_grant")
            } else {
                callbacks.onEvaluateSitePermission(
                    tabId = tabId,
                    originUrl = originInfo.origin,
                    permissionCode = permCode,
                    androidRuntimeGranted = androidGranted
                )
            }
            when (outcome.action) {
                PolicyAction.DENY, PolicyAction.UNSUPPORTED -> {
                    NativeBridge.recordSecurityEvent("PERMISSION", "denied origin=${originInfo.origin} reason=${outcome.reason}")
                    runCatching { request.deny() }
                    callbacks.onPermissionDeniedNotice(
                        tabId = tabId,
                        originUrl = originInfo.origin,
                        categories = categories.toList(),
                        reason = outcome.reason
                    )
                    return
                }
                PolicyAction.ALLOW -> {
                    when (res) {
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> audioApproved = androidGranted
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> videoApproved = androidGranted
                        PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> protectedMediaApproved = true
                    }
                }
                PolicyAction.PROMPT_SITE, PolicyAction.PROMPT_ANDROID -> {
                    allAllow = false
                    if (!androidGranted) {
                        when (res) {
                            PermissionRequest.RESOURCE_VIDEO_CAPTURE -> missingAndroid.add(Manifest.permission.CAMERA)
                            PermissionRequest.RESOURCE_AUDIO_CAPTURE -> missingAndroid.add(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }
            }
        }

        if (allAllow) {
            val approvedResources = filterApprovedMediaResources(
                requestedResources = resources,
                audioApproved = audioApproved,
                videoApproved = videoApproved,
                protectedMediaApproved = protectedMediaApproved
            )
            if (approvedResources.isEmpty()) {
                runCatching { request.deny() }
                return
            }
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in approvedResources) {
                activeMicGrantTabs.add(tabId)
            }
            runCatching { request.grant(approvedResources.toTypedArray()) }
                .onFailure { runCatching { request.deny() } }
            wv.evaluateJavascript(
                "window.__rwRefreshPermStatuses && window.__rwRefreshPermStatuses();",
                null
            )
            return
        }

        cancelPendingPermissionsForTab(tabId, onlyTypes = setOf(WebPermissionPromptType.MEDIA_CAPTURE))
        val topUrl = pool[tabId]?.url?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
            ?: lastMainFrameUrl[tabId].orEmpty()
        val topOrigin = SitePermissionOriginValidator.canonicalize(topUrl)?.origin ?: originInfo.origin
        val currentSitePolicy = categories.firstOrNull()?.let { cat ->
            callbacks.onSitePermissionState(tabId, originInfo.origin, cat)
        } ?: PermissionState.ASK
        val reqId = permissionSeq.incrementAndGet()
        activePermissions[reqId] = ActiveWebPermission.Media(
            requestId = reqId,
            tabId = tabId,
            origin = originInfo.origin,
            topLevelOrigin = topOrigin,
            request = request,
            resources = resources,
            categories = categories.toList()
        )
        callbacks.onRequestWebPermissionPrompt(
            PendingWebPermissionPrompt(
                requestId = reqId,
                tabId = tabId,
                origin = originInfo.origin,
                host = originInfo.host,
                isHttps = originInfo.isHttps,
                isPrivate = callbacks.isTabPrivate(tabId),
                promptType = WebPermissionPromptType.MEDIA_CAPTURE,
                categories = categories.toList(),
                requestedResources = resources,
                missingAndroidPermissions = missingAndroid.toList(),
                currentSiteState = currentSitePolicy
            )
        )
    }

    private fun handleGeolocationRequest(
        tabId: Long,
        rawOrigin: String,
        callback: GeolocationPermissions.Callback
    ) {
        if (!pool.containsKey(tabId)) {
            runCatching { callback.invoke(rawOrigin, false, false) }
            return
        }
        val originInfo = SitePermissionOriginValidator.canonicalize(rawOrigin)
        if (originInfo == null) {
            NativeBridge.recordSecurityEvent("PERMISSION", "denied_geo_invalid_origin")
            runCatching { callback.invoke(rawOrigin, false, false) }
            return
        }
        val androidGranted = hasAnyLocationPermission()
        val outcome = callbacks.onEvaluateSitePermission(
            tabId = tabId,
            originUrl = originInfo.origin,
            permissionCode = SitePermissionCategory.LOCATION.code,
            androidRuntimeGranted = androidGranted
        )
        when (outcome.action) {
            PolicyAction.DENY, PolicyAction.UNSUPPORTED -> {
                NativeBridge.recordSecurityEvent("PERMISSION", "denied_geo origin=${originInfo.origin} reason=${outcome.reason}")
                runCatching { callback.invoke(rawOrigin, false, false) }
                callbacks.onPermissionDeniedNotice(
                    tabId = tabId,
                    originUrl = originInfo.origin,
                    categories = listOf(SitePermissionCategory.LOCATION),
                    reason = outcome.reason
                )
            }
            PolicyAction.ALLOW -> {
                runCatching { callback.invoke(rawOrigin, true, false) }
            }
            PolicyAction.PROMPT_SITE, PolicyAction.PROMPT_ANDROID -> {
                cancelPendingPermissionsForTab(tabId, onlyTypes = setOf(WebPermissionPromptType.GEOLOCATION))
                val missing = if (androidGranted) {
                    emptyList()
                } else {
                    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                }
                val topUrl = pool[tabId]?.url?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
                    ?: lastMainFrameUrl[tabId].orEmpty()
                val topOrigin = SitePermissionOriginValidator.canonicalize(topUrl)?.origin ?: originInfo.origin
                val reqId = permissionSeq.incrementAndGet()
                activePermissions[reqId] = ActiveWebPermission.Geolocation(
                    requestId = reqId,
                    tabId = tabId,
                    origin = originInfo.origin,
                    topLevelOrigin = topOrigin,
                    rawOrigin = rawOrigin,
                    callback = callback
                )
                callbacks.onRequestWebPermissionPrompt(
                    PendingWebPermissionPrompt(
                        requestId = reqId,
                        tabId = tabId,
                        origin = originInfo.origin,
                        host = originInfo.host,
                        isHttps = originInfo.isHttps,
                        isPrivate = callbacks.isTabPrivate(tabId),
                        promptType = WebPermissionPromptType.GEOLOCATION,
                        categories = listOf(SitePermissionCategory.LOCATION),
                        missingAndroidPermissions = missing
                    )
                )
            }
        }
    }

    private inner class PermissionsJsBridge(private val tabId: Long) {
        @JavascriptInterface
        fun getPermissionState(permCode: String?, frameOrigin: String?): String {
            if (!pool.containsKey(tabId)) return "denied"
            val normalizedCode = permCode?.trim()?.uppercase().orEmpty()
            val category = when (normalizedCode) {
                "MICROPHONE" -> SitePermissionCategory.MICROPHONE
                "CAMERA" -> SitePermissionCategory.CAMERA
                "GEOLOCATION" -> SitePermissionCategory.LOCATION
                "NOTIFICATIONS" -> SitePermissionCategory.NOTIFICATIONS
                "CLIPBOARD" -> SitePermissionCategory.CLIPBOARD
                else -> return "denied"
            }
            val topInfo = lastMainFrameUrl[tabId]
                ?.takeIf { it.isNotBlank() }
                ?.let { SitePermissionOriginValidator.canonicalize(it) }
                ?: return "denied"
            val frameInfo = frameOrigin
                ?.takeIf { it.isNotBlank() }
                ?.let { SitePermissionOriginValidator.canonicalize(it) }
            val effectiveInfo = if (frameInfo != null &&
                (frameInfo.origin == topInfo.origin || UrlSanitizer.isSameSite(frameInfo.host, topInfo.host))
            ) {
                frameInfo
            } else {
                topInfo
            }
            if (!effectiveInfo.isSecureContext || effectiveInfo.isSuspiciousPunycode) {
                return "denied"
            }
            val androidGranted = when (category) {
                SitePermissionCategory.MICROPHONE -> hasAndroidPermission(Manifest.permission.RECORD_AUDIO)
                SitePermissionCategory.CAMERA -> hasAndroidPermission(Manifest.permission.CAMERA)
                SitePermissionCategory.LOCATION -> hasAnyLocationPermission()
                SitePermissionCategory.NOTIFICATIONS -> SiteNotificationDispatcher.hasRuntimeNotificationPermission(context)
                SitePermissionCategory.CLIPBOARD -> true
                else -> false
            }
            if (androidGranted && hasTemporarySessionGrant(tabId, effectiveInfo.origin, category.code)) {
                return "granted"
            }
            val outcome = callbacks.onEvaluateSitePermission(
                tabId = tabId,
                originUrl = effectiveInfo.origin,
                permissionCode = category.code,
                androidRuntimeGranted = androidGranted
            )
            return when (outcome.action) {
                PolicyAction.ALLOW -> "granted"
                PolicyAction.DENY, PolicyAction.UNSUPPORTED -> "denied"
                PolicyAction.PROMPT_SITE, PolicyAction.PROMPT_ANDROID -> "prompt"
            }
        }
    }

    private fun isOriginMatchingTopFrame(tabId: Long, sourceOrigin: String): Boolean {
        val topInfo = SitePermissionOriginValidator.canonicalize(lastMainFrameUrl[tabId].orEmpty()) ?: return false
        val srcInfo = SitePermissionOriginValidator.canonicalize(sourceOrigin) ?: return false
        return srcInfo.origin == topInfo.origin
    }

    private fun evaluateSinglePermissionForOrigin(
        tabId: Long,
        originUrl: String,
        normalizedCode: String
    ): String {
        val category = when (normalizedCode) {
            "MICROPHONE" -> SitePermissionCategory.MICROPHONE
            "CAMERA" -> SitePermissionCategory.CAMERA
            "GEOLOCATION" -> SitePermissionCategory.LOCATION
            "NOTIFICATIONS" -> SitePermissionCategory.NOTIFICATIONS
            "CLIPBOARD" -> SitePermissionCategory.CLIPBOARD
            else -> return "denied"
        }
        val info = SitePermissionOriginValidator.canonicalize(originUrl) ?: return "denied"
        if (!info.isSecureContext || info.isSuspiciousPunycode) return "denied"
        val androidGranted = when (category) {
            SitePermissionCategory.MICROPHONE -> hasAndroidPermission(Manifest.permission.RECORD_AUDIO)
            SitePermissionCategory.CAMERA -> hasAndroidPermission(Manifest.permission.CAMERA)
            SitePermissionCategory.LOCATION -> hasAnyLocationPermission()
            SitePermissionCategory.NOTIFICATIONS -> SiteNotificationDispatcher.hasRuntimeNotificationPermission(context)
            SitePermissionCategory.CLIPBOARD -> true
            else -> false
        }
        if (androidGranted && hasTemporarySessionGrant(tabId, info.origin, category.code)) {
            return "granted"
        }
        val outcome = callbacks.onEvaluateSitePermission(
            tabId = tabId,
            originUrl = info.origin,
            permissionCode = category.code,
            androidRuntimeGranted = androidGranted
        )
        return when (outcome.action) {
            PolicyAction.ALLOW -> "granted"
            PolicyAction.DENY, PolicyAction.UNSUPPORTED -> "denied"
            PolicyAction.PROMPT_SITE, PolicyAction.PROMPT_ANDROID -> "prompt"
        }
    }

    private fun buildPermissionStatesJson(tabId: Long, originUrl: String): JSONObject {
        val codes = listOf("MICROPHONE", "CAMERA", "GEOLOCATION", "NOTIFICATIONS", "CLIPBOARD")
        return JSONObject().apply {
            for (c in codes) {
                put(c, evaluateSinglePermissionForOrigin(tabId, originUrl, c))
            }
        }
    }

    private fun pushPermissionStatesToView(view: WebView?, tabId: Long, originUrl: String) {
        if (view == null || originUrl.isBlank()) return
        val statesJson = buildPermissionStatesJson(tabId, originUrl).toString()
        view.evaluateJavascript("window.__rwApplyPermStates && window.__rwApplyPermStates($statesJson);", null)
    }

    private fun registerAuthenticatedMessageListeners(wv: WebView, tabId: Long) {
        runCatching {
            WebViewCompat.addWebMessageListener(wv, "__rwNotifMsg", setOf("*")) { _, message, sourceOrigin, isMainFrame, _ ->
                if (!pool.containsKey(tabId) || !isMainFrame) return@addWebMessageListener
                val src = sourceOrigin?.toString().orEmpty()
                if (!isOriginMatchingTopFrame(tabId, src)) return@addWebMessageListener
                val raw = message.data ?: return@addWebMessageListener
                if (raw.length > 4096) return@addWebMessageListener
                val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return@addWebMessageListener
                val action = obj.optString("action")
                when (action) {
                    "requestPermission" -> {
                        NotificationJsBridge(tabId).requestPermission(obj.optString("key"))
                    }
                    "show" -> {
                        NotificationJsBridge(tabId).showNotification(
                            obj.optString("title"),
                            obj.optString("body"),
                            obj.optString("tag")
                        )
                    }
                    "close" -> {
                        NotificationJsBridge(tabId).closeNotification(obj.optString("tag"))
                    }
                }
            }
        }
        runCatching {
            WebViewCompat.addWebMessageListener(wv, "__rwPermMsg", setOf("*")) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                if (!pool.containsKey(tabId)) return@addWebMessageListener
                val topInfo = SitePermissionOriginValidator.canonicalize(lastMainFrameUrl[tabId].orEmpty())
                    ?: return@addWebMessageListener
                val srcInfo = SitePermissionOriginValidator.canonicalize(sourceOrigin?.toString().orEmpty())
                    ?: return@addWebMessageListener
                val effectiveOrigin = if (isMainFrame || srcInfo.origin == topInfo.origin || UrlSanitizer.isSameSite(srcInfo.host, topInfo.host)) {
                    srcInfo.origin
                } else {
                    return@addWebMessageListener
                }
                val raw = message.data ?: return@addWebMessageListener
                if (raw.length > 512) return@addWebMessageListener
                val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return@addWebMessageListener
                when (obj.optString("action")) {
                    "sync" -> {
                        val payload = JSONObject().put("states", buildPermissionStatesJson(tabId, effectiveOrigin))
                        runCatching { replyProxy.postMessage(payload.toString()) }
                    }
                    "query" -> {
                        val code = obj.optString("code").trim().uppercase()
                        val state = evaluateSinglePermissionForOrigin(tabId, effectiveOrigin, code)
                        val payload = JSONObject().put("code", code).put("state", state)
                        runCatching { replyProxy.postMessage(payload.toString()) }
                    }
                }
            }
        }
        runCatching {
            WebViewCompat.addWebMessageListener(wv, "__rwBlobMsg", setOf("*")) { _, message, sourceOrigin, isMainFrame, _ ->
                if (!pool.containsKey(tabId)) return@addWebMessageListener
                val src = sourceOrigin?.toString().orEmpty()
                if (!isMainFrame && !isOriginMatchingTopFrame(tabId, src)) return@addWebMessageListener
                val raw = message.data ?: return@addWebMessageListener
                if (raw.length > 512 * 1024) return@addWebMessageListener
                val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return@addWebMessageListener
                val bridge = BlobDownloadJsBridge(tabId)
                when (obj.optString("action")) {
                    "recordDownloadName" -> bridge.recordDownloadName(obj.optString("href"), obj.optString("fileName"))
                    "onStart" -> bridge.onStart(obj.optString("token"), obj.optString("mimeType"), obj.optDouble("totalBytes", 0.0))
                    "onChunk" -> bridge.onChunk(obj.optString("token"), obj.optString("chunk"))
                    "onFinish" -> bridge.onFinish(obj.optString("token"))
                    "onError" -> bridge.onError(obj.optString("token"), obj.optString("reason"))
                }
            }
        }
    }

    private inner class NotificationJsBridge(private val tabId: Long) {
        @JavascriptInterface
        fun requestPermission(callbackKey: String?) {
            val cleanKey = callbackKey?.trim().orEmpty()
            if (cleanKey.isEmpty() || cleanKey.length > 48 || !cleanKey.all { it.isLetterOrDigit() || it == '_' }) {
                return
            }
            mainHandler.post {
                handleJsNotificationRequestPermission(tabId, cleanKey)
            }
        }

        @JavascriptInterface
        fun showNotification(title: String?, body: String?, tag: String?): Boolean {
            if (!pool.containsKey(tabId)) return false
            val originUrl = lastMainFrameUrl[tabId].orEmpty()
            val originInfo = SitePermissionOriginValidator.canonicalize(originUrl) ?: return false
            if (!originInfo.isSecureContext || originInfo.isSuspiciousPunycode) return false
            val hasOs = SiteNotificationDispatcher.hasRuntimeNotificationPermission(context)
            val outcome = callbacks.onEvaluateSitePermission(
                tabId = tabId,
                originUrl = originInfo.origin,
                permissionCode = SitePermissionCategory.NOTIFICATIONS.code,
                androidRuntimeGranted = hasOs
            )
            if (outcome.action != PolicyAction.ALLOW) return false
            return SiteNotificationDispatcher.showNotification(
                context = context,
                originUrl = originInfo.origin,
                title = title.orEmpty(),
                body = body.orEmpty(),
                tag = tag.orEmpty()
            )
        }

        @JavascriptInterface
        fun closeNotification(tag: String?) {
            if (!pool.containsKey(tabId)) return
            val originUrl = lastMainFrameUrl[tabId].orEmpty()
            if (originUrl.isBlank()) return
            SiteNotificationDispatcher.closeNotification(context, originUrl, tag.orEmpty())
        }
    }

    private data class DownloadNameHint(val fileName: String, val recordedAtMs: Long)

    private class ActiveBlobCapture(
        val tabId: Long,
        val token: String,
        val blobUrl: String,
        val contentDisposition: String?,
        val fallbackMimeType: String?,
        val referer: String?,
        val isPrivate: Boolean,
        val tempFile: java.io.File
    ) {
        val lock = Any()
        var out: java.io.BufferedOutputStream? = null
        var mimeType: String = fallbackMimeType.orEmpty()
        var bytesWritten: Long = 0L
        var finished: Boolean = false
    }

    private val downloadNameHints = java.util.concurrent.ConcurrentHashMap<Long, MutableMap<String, DownloadNameHint>>()
    private val activeBlobCaptures = java.util.concurrent.ConcurrentHashMap<String, ActiveBlobCapture>()

    private fun recordDownloadNameHint(tabId: Long, rawHref: String?, rawName: String?) {
        val href = rawHref?.trim().orEmpty()
        val name = rawName?.trim().orEmpty()
        if (href.isEmpty() || name.isEmpty()) return
        val key = href.take(260)
        val map = downloadNameHints.computeIfAbsent(tabId) {
            java.util.Collections.synchronizedMap(LinkedHashMap())
        }
        val now = System.currentTimeMillis()
        synchronized(map) {
            val iter = map.entries.iterator()
            while (iter.hasNext()) {
                if (now - iter.next().value.recordedAtMs > 30_000L) iter.remove()
            }
            while (map.size >= 20) {
                val first = map.entries.firstOrNull() ?: break
                map.remove(first.key)
            }
            map[key] = DownloadNameHint(AppDownloadManager.sanitizeFileName(name), now)
        }
    }

    private fun consumeDownloadNameHint(tabId: Long, rawUrl: String): String? {
        val map = downloadNameHints[tabId] ?: return null
        val key = rawUrl.trim().take(260)
        val now = System.currentTimeMillis()
        synchronized(map) {
            val exact = map.remove(key)
            if (exact != null && now - exact.recordedAtMs <= 30_000L) return exact.fileName
            val latest = map.entries.lastOrNull { now - it.value.recordedAtMs <= 5_000L } ?: return null
            if (rawUrl.startsWith("blob:", ignoreCase = true) || rawUrl.startsWith("data:", ignoreCase = true)) {
                map.remove(latest.key)
                return latest.value.fileName
            }
            return null
        }
    }

    private fun startBlobDownloadCapture(
        tabId: Long,
        wv: WebView,
        blobUrl: String,
        contentDisposition: String?,
        mimeType: String?,
        referer: String?,
        isPrivate: Boolean
    ) {
        if (!isWebViewAlive(tabId, wv)) return
        val stagingDir = java.io.File(context.cacheDir, "blob_downloads").apply {
            if (!exists()) mkdirs()
        }
        val token = java.util.UUID.randomUUID().toString()
        val tempFile = java.io.File(stagingDir, "$token.tmp")
        val capture = ActiveBlobCapture(
            tabId = tabId,
            token = token,
            blobUrl = blobUrl,
            contentDisposition = contentDisposition,
            fallbackMimeType = mimeType,
            referer = referer,
            isPrivate = isPrivate,
            tempFile = tempFile
        )
        activeBlobCaptures[token] = capture
        val js = buildBlobFetchScript(
            blobUrl = blobUrl,
            token = token,
            maxBytes = AppDownloadManager.MAX_BLOB_DOWNLOAD_BYTES,
            helperNonce = getOrCreateBlobNonce(tabId)
        )
        wv.evaluateJavascript(js, null)
    }

    private fun abortBlobCapture(token: String, reason: String?) {
        val capture = activeBlobCaptures.remove(token) ?: return
        synchronized(capture.lock) {
            if (capture.finished) return
            capture.finished = true
            runCatching { capture.out?.close() }
            capture.out = null
            runCatching { capture.tempFile.delete() }
        }
        if (reason != null) {
            mainHandler.post {
                callbacks.onBlobDownloadFailed(capture.tabId, capture.blobUrl, reason)
            }
        }
    }

    private inner class BlobDownloadJsBridge(private val tabId: Long) {
        @JavascriptInterface
        fun recordDownloadName(href: String?, fileName: String?) {
            if (!pool.containsKey(tabId)) return
            recordDownloadNameHint(tabId, href, fileName)
        }

        @JavascriptInterface
        fun onStart(token: String?, mimeType: String?, totalBytes: Double) {
            val cleanToken = token?.trim().orEmpty()
            val capture = activeBlobCaptures[cleanToken] ?: return
            if (capture.tabId != tabId) return
            if (totalBytes > AppDownloadManager.MAX_BLOB_DOWNLOAD_BYTES.toDouble()) {
                abortBlobCapture(cleanToken, "File exceeds 64 MB limit")
                return
            }
            synchronized(capture.lock) {
                if (capture.finished) return
                val cleanMime = mimeType?.trim().orEmpty()
                if (cleanMime.isNotEmpty() && cleanMime != "application/octet-stream") {
                    capture.mimeType = cleanMime
                }
                runCatching {
                    capture.out = java.io.BufferedOutputStream(java.io.FileOutputStream(capture.tempFile), 32 * 1024)
                }.onFailure { err ->
                    abortBlobCapture(cleanToken, err.message ?: "Cannot create temp file")
                }
            }
        }

        @JavascriptInterface
        fun onChunk(token: String?, base64Chunk: String?) {
            val cleanToken = token?.trim().orEmpty()
            val capture = activeBlobCaptures[cleanToken] ?: return
            if (capture.tabId != tabId || base64Chunk.isNullOrEmpty()) return
            val bytes = runCatching {
                android.util.Base64.decode(base64Chunk, android.util.Base64.DEFAULT)
            }.getOrNull() ?: run {
                abortBlobCapture(cleanToken, "Corrupt download stream")
                return
            }
            synchronized(capture.lock) {
                if (capture.finished) return
                val nextSize = capture.bytesWritten + bytes.size.toLong()
                if (nextSize > AppDownloadManager.MAX_BLOB_DOWNLOAD_BYTES) {
                    abortBlobCapture(cleanToken, "File exceeds 64 MB limit")
                    return
                }
                val stream = capture.out ?: runCatching {
                    java.io.BufferedOutputStream(java.io.FileOutputStream(capture.tempFile), 32 * 1024).also {
                        capture.out = it
                    }
                }.getOrElse { err ->
                    abortBlobCapture(cleanToken, err.message ?: "Cannot write temp file")
                    return
                }
                runCatching {
                    stream.write(bytes)
                    capture.bytesWritten = nextSize
                }.onFailure { err ->
                    abortBlobCapture(cleanToken, err.message ?: "Storage write failed")
                }
            }
        }

        @JavascriptInterface
        fun onFinish(token: String?) {
            val cleanToken = token?.trim().orEmpty()
            val capture = activeBlobCaptures.remove(cleanToken) ?: return
            if (capture.tabId != tabId) return
            val sizeWritten: Long
            synchronized(capture.lock) {
                if (capture.finished) return
                capture.finished = true
                runCatching {
                    capture.out?.flush()
                    capture.out?.close()
                }
                capture.out = null
                sizeWritten = capture.bytesWritten
            }
            if (!capture.tempFile.exists() || sizeWritten <= 0L) {
                runCatching { capture.tempFile.delete() }
                mainHandler.post {
                    callbacks.onBlobDownloadFailed(capture.tabId, capture.blobUrl, "Empty file")
                }
                return
            }
            val resolvedMime = capture.mimeType.ifBlank { "application/octet-stream" }
            val suggested = AppDownloadManager.guessFileName(
                url = capture.blobUrl,
                contentDisposition = capture.contentDisposition,
                mimeType = resolvedMime
            )
            mainHandler.post {
                callbacks.onBlobDownloadCaptured(
                    tabId = capture.tabId,
                    blobUrl = capture.blobUrl,
                    stagedFilePath = capture.tempFile.absolutePath,
                    suggestedFileName = suggested,
                    mimeType = resolvedMime,
                    sizeBytes = sizeWritten,
                    referer = capture.referer,
                    isPrivate = capture.isPrivate
                )
            }
        }

        @JavascriptInterface
        fun onError(token: String?, reason: String?) {
            val cleanToken = token?.trim().orEmpty()
            val capture = activeBlobCaptures[cleanToken] ?: return
            if (capture.tabId != tabId) return
            abortBlobCapture(cleanToken, reason?.take(120) ?: "Failed to read blob")
        }
    }

    private fun buildBlobFetchScript(
        blobUrl: String,
        token: String,
        maxBytes: Long,
        helperNonce: String = ""
    ): String = Companion.buildBlobFetchScript(blobUrl, token, maxBytes, helperNonce)

    private fun currentNotificationJsState(tabId: Long, canonicalOrigin: String): String {
        if (canonicalOrigin.isBlank()) return "denied"
        val originInfo = SitePermissionOriginValidator.canonicalize(canonicalOrigin) ?: return "denied"
        if (!originInfo.isSecureContext || originInfo.isSuspiciousPunycode) return "denied"
        val hasOs = SiteNotificationDispatcher.hasRuntimeNotificationPermission(context)
        val outcome = callbacks.onEvaluateSitePermission(
            tabId = tabId,
            originUrl = originInfo.origin,
            permissionCode = SitePermissionCategory.NOTIFICATIONS.code,
            androidRuntimeGranted = hasOs
        )
        return when (outcome.action) {
            PolicyAction.ALLOW -> "granted"
            PolicyAction.DENY, PolicyAction.UNSUPPORTED -> "denied"
            PolicyAction.PROMPT_SITE, PolicyAction.PROMPT_ANDROID -> "default"
        }
    }

    private fun resolveJsNotificationCallback(tabId: Long, callbackKey: String, permResult: String) {
        val wv = pool[tabId] ?: return
        if (isInstanceDestroyed(wv)) return
        val safePerm = when (permResult) {
            "granted", "denied" -> permResult
            else -> "default"
        }
        val safeKey = callbackKey.filter { it.isLetterOrDigit() || it == '_' }
        if (safeKey.isEmpty()) return
        wv.evaluateJavascript("window.__rwResolveNotifPerm && window.__rwResolveNotifPerm('$safeKey', '$safePerm');", null)
    }

    private fun handleJsNotificationRequestPermission(tabId: Long, callbackKey: String) {
        val wv = pool[tabId]
        if (wv == null || isInstanceDestroyed(wv)) return
        val currentUrl = wv.url?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
            ?: lastMainFrameUrl[tabId].orEmpty()
        val originInfo = SitePermissionOriginValidator.canonicalize(currentUrl)
        if (originInfo == null) {
            NativeBridge.recordSecurityEvent("PERMISSION", "denied_notif_invalid_origin")
            resolveJsNotificationCallback(tabId, callbackKey, "denied")
            return
        }
        val hasOs = SiteNotificationDispatcher.hasRuntimeNotificationPermission(context)
        val outcome = callbacks.onEvaluateSitePermission(
            tabId = tabId,
            originUrl = originInfo.origin,
            permissionCode = SitePermissionCategory.NOTIFICATIONS.code,
            androidRuntimeGranted = hasOs
        )
        when (outcome.action) {
            PolicyAction.ALLOW -> {
                resolveJsNotificationCallback(tabId, callbackKey, "granted")
            }
            PolicyAction.DENY, PolicyAction.UNSUPPORTED -> {
                NativeBridge.recordSecurityEvent("PERMISSION", "denied_notif origin=${originInfo.origin} reason=${outcome.reason}")
                resolveJsNotificationCallback(tabId, callbackKey, "denied")
                callbacks.onPermissionDeniedNotice(
                    tabId = tabId,
                    originUrl = originInfo.origin,
                    categories = listOf(SitePermissionCategory.NOTIFICATIONS),
                    reason = outcome.reason
                )
            }
            PolicyAction.PROMPT_SITE, PolicyAction.PROMPT_ANDROID -> {
                cancelPendingPermissionsForTab(tabId, onlyTypes = setOf(WebPermissionPromptType.NOTIFICATIONS))
                val missing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !hasAndroidPermission(Manifest.permission.POST_NOTIFICATIONS)
                ) {
                    listOf(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    emptyList()
                }
                val reqId = permissionSeq.incrementAndGet()
                activePermissions[reqId] = ActiveWebPermission.Notifications(
                    requestId = reqId,
                    tabId = tabId,
                    origin = originInfo.origin,
                    topLevelOrigin = originInfo.origin,
                    jsCallbackId = callbackKey
                )
                callbacks.onRequestWebPermissionPrompt(
                    PendingWebPermissionPrompt(
                        requestId = reqId,
                        tabId = tabId,
                        origin = originInfo.origin,
                        host = originInfo.host,
                        isHttps = originInfo.isHttps,
                        isPrivate = callbacks.isTabPrivate(tabId),
                        promptType = WebPermissionPromptType.NOTIFICATIONS,
                        categories = listOf(SitePermissionCategory.NOTIFICATIONS),
                        missingAndroidPermissions = missing
                    )
                )
            }
        }
    }

    fun resolvePendingPermission(
        requestId: Long,
        granted: Boolean,
        persistChoice: Boolean = false
    ) {
        val handle = activePermissions.remove(requestId) ?: return
        val runOnMain = {
            val wv = pool[handle.tabId]
            val currentUrl = wv?.url?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
                ?: lastMainFrameUrl[handle.tabId].orEmpty()
            val tabAlive = wv != null && !isInstanceDestroyed(wv)
            val anchorOrigin = handle.topLevelOrigin.ifBlank { handle.origin }
            val sameOrigin = currentUrl.isBlank() ||
                SitePermissionOriginValidator.isSameOrigin(currentUrl, anchorOrigin) ||
                SitePermissionOriginValidator.isSameOrigin(currentUrl, handle.origin)
            val finalGranted = granted && tabAlive && sameOrigin

            when (handle) {
                is ActiveWebPermission.Media -> {
                    val audioRequested = PermissionRequest.RESOURCE_AUDIO_CAPTURE in handle.resources
                    val videoRequested = PermissionRequest.RESOURCE_VIDEO_CAPTURE in handle.resources
                    val drmRequested = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID in handle.resources
                    val audioPermOk = !audioRequested || hasAndroidPermission(Manifest.permission.RECORD_AUDIO)
                    val videoPermOk = !videoRequested || hasAndroidPermission(Manifest.permission.CAMERA)

                    val micBlockedReason: String? = if (finalGranted && audioRequested && audioPermOk) {
                        when {
                            !MicrophoneEnvironmentInspector.hasMicrophoneHardware(context) ->
                                MicrophoneDiagnosticStatus.NO_HARDWARE.code
                            MicrophoneEnvironmentInspector.isMicrophonePrivacySilenced(context) ->
                                MicrophoneDiagnosticStatus.PRIVACY_CONTROLS_DISABLED.code
                            MicrophoneEnvironmentInspector.isMicrophoneBusyByOtherApp(
                                context,
                                ownBrowserHasActiveMic = activeMicGrantTabs.isNotEmpty()
                            ) -> MicrophoneDiagnosticStatus.MIC_IN_USE.code
                            else -> null
                        }
                    } else {
                        null
                    }

                    val approvedResources = if (finalGranted && micBlockedReason == null) {
                        filterApprovedMediaResources(
                            requestedResources = handle.resources,
                            audioApproved = audioRequested && audioPermOk,
                            videoApproved = videoRequested && videoPermOk,
                            protectedMediaApproved = drmRequested && !callbacks.isTabPrivate(handle.tabId)
                        )
                    } else {
                        emptyList()
                    }

                    if (approvedResources.isNotEmpty() && (!audioRequested || audioPermOk) && (!videoRequested || videoPermOk)) {
                        if (!persistChoice) {
                            handle.categories.forEach { cat ->
                                recordTemporaryGrant(handle.tabId, handle.origin, cat.code)
                            }
                        }
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in approvedResources) {
                            activeMicGrantTabs.add(handle.tabId)
                        }
                        runCatching { handle.request.grant(approvedResources.toTypedArray()) }
                            .onFailure { runCatching { handle.request.deny() } }
                        wv?.takeIf { !isInstanceDestroyed(it) }?.evaluateJavascript(
                            "window.__rwRefreshPermStatuses && window.__rwRefreshPermStatuses();",
                            null
                        )
                    } else {
                        runCatching { handle.request.deny() }
                        if (micBlockedReason != null) {
                            callbacks.onPermissionDeniedNotice(
                                tabId = handle.tabId,
                                originUrl = handle.origin,
                                categories = listOf(SitePermissionCategory.MICROPHONE),
                                reason = micBlockedReason
                            )
                        }
                    }
                }
                is ActiveWebPermission.Geolocation -> {
                    if (finalGranted && hasAnyLocationPermission()) {
                        if (!persistChoice) {
                            recordTemporaryGrant(handle.tabId, handle.origin, SitePermissionCategory.LOCATION.code)
                        }
                        runCatching { handle.callback.invoke(handle.rawOrigin, true, false) }
                        wv?.takeIf { !isInstanceDestroyed(it) }?.evaluateJavascript(
                            "window.__rwRefreshPermStatuses && window.__rwRefreshPermStatuses();",
                            null
                        )
                    } else {
                        runCatching { handle.callback.invoke(handle.rawOrigin, false, false) }
                    }
                }
                is ActiveWebPermission.FileAccess -> {
                    if (finalGranted) {
                        val launched = runCatching { callbacks.onShowFileChooser(handle.fileRequest) }.getOrDefault(false)
                        if (!launched) {
                            cancelPendingFileChooser(onlyForTabId = handle.tabId)
                        }
                    } else {
                        cancelPendingFileChooser(onlyForTabId = handle.tabId)
                    }
                }
                is ActiveWebPermission.Notifications -> {
                    val hasOs = SiteNotificationDispatcher.hasRuntimeNotificationPermission(context)
                    val grantedNotif = finalGranted && hasOs
                    if (grantedNotif && !persistChoice) {
                        recordTemporaryGrant(handle.tabId, handle.origin, SitePermissionCategory.NOTIFICATIONS.code)
                    }
                    val result = if (grantedNotif) "granted" else "denied"
                    resolveJsNotificationCallback(handle.tabId, handle.jsCallbackId, result)
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runOnMain()
        } else {
            mainHandler.post { runOnMain() }
        }
    }

    fun cancelPendingPermissionsForTab(
        tabId: Long,
        onlyIfOriginMismatchWithUrl: String? = null,
        onlyTypes: Set<WebPermissionPromptType>? = null
    ) {
        val matching = activePermissions.values.filter { handle ->
            if (handle.tabId != tabId) return@filter false
            if (onlyTypes != null && handle.promptType !in onlyTypes) return@filter false
            if (onlyIfOriginMismatchWithUrl != null) {
                !SitePermissionOriginValidator.isSameOrigin(handle.origin, onlyIfOriginMismatchWithUrl)
            } else {
                true
            }
        }
        matching.forEach { handle ->
            if (activePermissions.remove(handle.requestId, handle)) {
                callbacks.onDismissWebPermissionPrompt(handle.requestId)
                val deny = {
                    when (handle) {
                        is ActiveWebPermission.Media -> runCatching { handle.request.deny() }
                        is ActiveWebPermission.Geolocation -> runCatching { handle.callback.invoke(handle.rawOrigin, false, false) }
                        is ActiveWebPermission.FileAccess -> cancelPendingFileChooser(onlyForTabId = handle.tabId)
                        is ActiveWebPermission.Notifications -> resolveJsNotificationCallback(handle.tabId, handle.jsCallbackId, "default")
                    }
                    Unit
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    deny()
                } else {
                    mainHandler.post { deny() }
                }
            }
        }
    }

    fun enforceOriginPermissionUpdate(
        origin: String,
        tabs: List<TabItem>,
        settings: BrowserSettings,
        clearGeolocationGrant: Boolean = false,
        clearWebStorage: Boolean = false,
        reloadMatchingTabs: Boolean = false
    ) {
        val runOnMain = {
            if (clearGeolocationGrant && origin.isNotBlank()) {
                runCatching { GeolocationPermissions.getInstance().clear(origin) }
            }
            if (clearWebStorage && origin.isNotBlank()) {
                runCatching { WebStorage.getInstance().deleteOrigin(origin) }
            }
            tabs.forEach { tab ->
                val wv = pool[tab.id] ?: return@forEach
                val tabUrl = wv.url?.takeIf { UrlSanitizer.isSafeWebUrl(it) } ?: tab.url
                if (origin.isBlank() || SitePermissionOriginValidator.isSameOrigin(tabUrl, origin)) {
                    lastAppliedWebViewConfig.remove(tab.id)
                    applySettings(wv, tab, settings)
                    if (reloadMatchingTabs && !tab.isHome && !isInstanceDestroyed(wv)) {
                        wv.reload()
                    } else if (!tab.isHome && !isInstanceDestroyed(wv)) {
                        wv.evaluateJavascript("window.__rwRefreshPermStatuses && window.__rwRefreshPermStatuses();", null)
                    }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runOnMain()
        } else {
            mainHandler.post { runOnMain() }
        }
    }

    fun refreshOriginPermissionJs(origin: String, tabs: List<TabItem>) {
        val runOnMain = {
            tabs.forEach { tab ->
                val wv = pool[tab.id] ?: return@forEach
                val tabUrl = wv.url?.takeIf { UrlSanitizer.isSafeWebUrl(it) } ?: tab.url
                if (!tab.isHome && !isInstanceDestroyed(wv) &&
                    (origin.isBlank() || SitePermissionOriginValidator.isSameOrigin(tabUrl, origin))
                ) {
                    val notifState = currentNotificationJsState(tab.id, origin.ifBlank { tabUrl })
                    wv.evaluateJavascript(
                        "window.__rwSetNotifPermission && window.__rwSetNotifPermission('$notifState');" +
                            "window.__rwRefreshPermStatuses && window.__rwRefreshPermStatuses();",
                        null
                    )
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runOnMain()
        } else {
            mainHandler.post { runOnMain() }
        }
    }

    fun captureThumbnail(tabId: Long) {
        val wv = pool[tabId] ?: return
        VisualCache.captureTabThumbnail(tabId, wv)
    }

    fun getCurrentHost(tabId: Long): String = currentPageHosts[tabId].orEmpty()

    fun setPendingRestoreMode(tabId: Long, useSavedState: Boolean) {
        pendingRestoreUseSavedState[tabId] = useSavedState
        if (!useSavedState) {
            pendingScrollRestore.remove(tabId)
            continueCacheModeOverride.remove(tabId)
        }
    }

    private fun scheduleStateSave(tabId: Long, url: String) {
        val now = System.currentTimeMillis()
        val prev = lastStateSaveMeta[tabId]
        if (prev != null && prev.first == url && (now - prev.second) < 30_000L) {
            return
        }
        pendingStateSaves.remove(tabId)?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            pendingStateSaves.remove(tabId)
            if (callbacks.isTabPrivate(tabId)) return@Runnable
            val liveWv = pool[tabId] ?: return@Runnable
            TabStateStore.saveFromWebView(context, tabId, liveWv)?.let { snap ->
                lastStateSaveMeta[tabId] = snap.url to System.currentTimeMillis()
            }
        }
        pendingStateSaves[tabId] = task
        mainHandler.postDelayed(task, 1_200L)
    }

    fun saveLiveTabState(tabId: Long, fallbackUrl: String = ""): LiveTabSnapshot? {
        pendingStateSaves.remove(tabId)?.let { mainHandler.removeCallbacks(it) }
        if (callbacks.isTabPrivate(tabId)) return null
        val wv = pool[tabId] ?: return null
        val pendingScroll = pendingScrollRestore[tabId]
        val resolvedFallbackUrl = fallbackUrl.ifBlank {
            lastMainFrameUrl[tabId].orEmpty()
        }
        return TabStateStore.saveFromWebView(
            context = context,
            tabId = tabId,
            webView = wv,
            fallbackUrl = resolvedFallbackUrl,
            fallbackScrollX = pendingScroll?.first ?: 0,
            fallbackScrollY = pendingScroll?.second ?: 0
        )?.also { snap ->
            lastStateSaveMeta[tabId] = snap.url to System.currentTimeMillis()
        }
    }

    fun saveAllLiveStates(tabs: List<TabItem>): Map<Long, LiveTabSnapshot> {
        val result = mutableMapOf<Long, LiveTabSnapshot>()
        tabs.forEach { tab ->
            pendingStateSaves.remove(tab.id)?.let { mainHandler.removeCallbacks(it) }
            if (!tab.isPrivate && !tab.isHome && !tab.isSuspended) {
                val wv = pool[tab.id] ?: return@forEach
                val pendingScroll = pendingScrollRestore[tab.id]
                TabStateStore.saveFromWebView(
                    context = context,
                    tabId = tab.id,
                    webView = wv,
                    fallbackUrl = tab.url,
                    fallbackScrollX = pendingScroll?.first ?: 0,
                    fallbackScrollY = pendingScroll?.second ?: 0
                )?.let { snap ->
                    lastStateSaveMeta[tab.id] = snap.url to System.currentTimeMillis()
                    result[tab.id] = snap
                }
            }
        }
        return result
    }

    fun restoreOrLoadTab(tab: TabItem, hostContext: Context = context) {
        val useSavedState = pendingRestoreUseSavedState.remove(tab.id) ?: !tab.isPrivate
        if (useSavedState && !tab.isPrivate) {
            val saved = TabStateStore.load(context, tab.id)
            if (saved != null) {
                val wv = getOrCreate(tab, hostContext)
                continueCacheModeOverride[tab.id] = true
                wv.settings.cacheMode = WebSettings.LOAD_CACHE_ELSE_NETWORK
                if (saved.scrollX > 0 || saved.scrollY > 0) {
                    pendingScrollRestore[tab.id] = saved.scrollX to saved.scrollY
                }
                val restoredHistory = saved.webViewBundle?.let { bundle ->
                    runCatching { wv.restoreState(bundle) }.getOrNull()
                }
                if (restoredHistory != null && restoredHistory.size > 0) {
                    val restoredUrl = restoredHistory.currentItem?.url ?: saved.url.ifBlank { tab.url }
                    currentPageHosts[tab.id] = UrlSanitizer.extractHost(restoredUrl)
                    recordMainFrameUrl(tab.id, restoredUrl, clearPrevious = true)
                    return
                }
                val fallbackUrl = saved.url.ifBlank { tab.url }
                if (fallbackUrl.isNotBlank()) {
                    currentPageHosts[tab.id] = UrlSanitizer.extractHost(fallbackUrl)
                    recordMainFrameUrl(tab.id, fallbackUrl, clearPrevious = true)
                    wv.loadUrl(fallbackUrl, buildPrivacyHeaders(callbacks.getCurrentSettings()))
                    return
                }
            }
        }
        pendingScrollRestore.remove(tab.id)
        continueCacheModeOverride.remove(tab.id)
        if (tab.url.isNotBlank()) {
            loadUrl(tab, tab.url, hostContext)
        }
    }

    fun loadUrl(tab: TabItem, rawUrl: String, hostContext: Context = context) {
        pendingRestoreUseSavedState.remove(tab.id)
        pendingScrollRestore.remove(tab.id)
        continueCacheModeOverride.remove(tab.id)
        tabPageReady[tab.id] = false
        lastInteractionAt.remove(tab.id)
        retriedWithTunnel.remove(tab.id)
        recoveryShownForTabUrl.remove(tab.id)
        val settings = callbacks.getCurrentSettings()
        var target = rawUrl
        if (settings.stripTrackingParams) {
            val (cleaned, removed) = UrlSanitizer.stripTrackingParams(target)
            target = cleaned
            if (removed > 0) callbacks.onParamsStripped(removed)
        }
        currentPageHosts[tab.id] = UrlSanitizer.extractHost(target)
        cancelPendingPermissionsForTab(tab.id, onlyIfOriginMismatchWithUrl = target)
        recordMainFrameUrl(tab.id, target, clearPrevious = true)
        val wv = getOrCreate(tab, hostContext)
        if (target.startsWith("https://", true)) {
            callbacks.onHttpsNavigation(false)
        }
        wv.loadUrl(target, buildPrivacyHeaders(settings))
    }

    fun injectExtensionsNow(tabId: Long) {
        val wv = pool[tabId] ?: return
        val u = wv.url.orEmpty()
        if (!u.startsWith("http") || !callbacks.getCurrentSettings().javascriptEnabled) return
        injectMatchingExtensions(wv, u, ExtensionRunAt.DOCUMENT_START)
        injectMatchingExtensions(wv, u, ExtensionRunAt.DOCUMENT_END)
    }

    private fun injectMatchingExtensions(wv: WebView, url: String, phase: ExtensionRunAt) {
        val host = UrlSanitizer.extractHost(url)
        if (isAuthHost(host)) return
        val active = callbacks.getEnabledExtensions()
        if (active.isEmpty()) return
        active.forEach { ext ->
            if (ext.enabled && ext.runAt == phase && ExtensionEngine.matchesUrl(ext.matchPatterns, url)) {
                wv.evaluateJavascript(ExtensionEngine.wrapForWebView(ext), null)
            }
        }
    }

    fun buildPrivacyHeaders(settings: BrowserSettings): Map<String, String> {
        val headers = mutableMapOf<String, String>()
        val rustHeaders = NativeBridge.buildPrivacyHeaders(
            dnt = settings.sendDoNotTrack,
            gpc = settings.sendDoNotTrack,
            saveData = settings.dataSaverEnabled,
            acceptLanguage = settings.language.acceptLanguageHeader
        )
        if (rustHeaders != null) {
            headers.putAll(rustHeaders)
        } else {
            headers["Accept-Language"] = settings.language.acceptLanguageHeader
            if (settings.sendDoNotTrack) {
                headers["DNT"] = "1"
                headers["Sec-GPC"] = "1"
            }
            if (settings.dataSaverEnabled) {
                headers["Save-Data"] = "on"
            }
        }
        if (settings.referrerPolicyStrict) {
            headers["Referrer-Policy"] = "strict-origin-when-cross-origin"
        }
        return headers
    }

    private fun tryLaunchExternalApp(
        hostContext: Context,
        rawUrl: String,
        fallbackWebView: WebView?
    ): Boolean {
        if (!UrlSanitizer.isAllowedExternalAppScheme(rawUrl)) return false
        val trimmed = rawUrl.trim()
        val lower = trimmed.lowercase()
        val tabId = pool.entries.firstOrNull { it.value === fallbackWebView }?.key ?: -1L
        return try {
            if (lower.startsWith("intent://")) {
                val parsed = Intent.parseUri(trimmed, Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val innerScheme = parsed.data?.scheme?.lowercase().orEmpty()
                if (innerScheme in UrlSanitizer.BLOCKED_APP_SCHEMES) return false
                val fallbackUrl = parsed.getStringExtra("browser_fallback_url")
                    ?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
                val targetLabel = parsed.`package`?.takeIf { it.isNotBlank() }
                    ?: parsed.data?.host?.takeIf { it.isNotBlank() }
                    ?: innerScheme.ifBlank { "intent" }
                callbacks.onRequestExternalAppLaunch(
                    PendingExternalAppPrompt(
                        tabId = tabId,
                        url = trimmed,
                        scheme = innerScheme.ifBlank { "intent" },
                        targetLabel = targetLabel,
                        fallbackUrl = fallbackUrl
                    )
                )
                true
            } else {
                val uri = Uri.parse(trimmed)
                val scheme = uri.scheme?.lowercase().orEmpty()
                if (scheme.isBlank() || scheme in UrlSanitizer.BLOCKED_APP_SCHEMES) return false
                val targetLabel = uri.host?.takeIf { it.isNotBlank() } ?: uri.schemeSpecificPart.take(40)
                callbacks.onRequestExternalAppLaunch(
                    PendingExternalAppPrompt(
                        tabId = tabId,
                        url = trimmed,
                        scheme = scheme,
                        targetLabel = targetLabel.ifBlank { scheme },
                        fallbackUrl = null
                    )
                )
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun launchConfirmedExternalApp(prompt: PendingExternalAppPrompt): Boolean {
        if (!UrlSanitizer.isAllowedExternalAppScheme(prompt.url)) return false
        val trimmed = prompt.url.trim()
        val lower = trimmed.lowercase()
        return runCatching {
            if (lower.startsWith("intent://")) {
                val parsed = Intent.parseUri(trimmed, Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val innerScheme = parsed.data?.scheme?.lowercase().orEmpty()
                if (innerScheme in UrlSanitizer.BLOCKED_APP_SCHEMES) return false
                val launched = runCatching {
                    context.startActivity(parsed)
                    true
                }.getOrDefault(false)
                if (launched) return@runCatching true
                val fallback = prompt.fallbackUrl ?: parsed.getStringExtra("browser_fallback_url")
                if (!fallback.isNullOrBlank() && UrlSanitizer.isSafeWebUrl(fallback) && prompt.tabId >= 0L) {
                    callbacks.onNavigateFallbackUrl(prompt.tabId, fallback)
                    true
                } else {
                    false
                }
            } else {
                val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(viewIntent)
                true
            }
        }.getOrDefault(false)
    }

    private fun dataSaverBlockedBytes(
        rawUrl: String,
        fetchDest: String = "",
        blockFontsAndMedia: Boolean = true,
        blockImages: Boolean = false
    ): Long = estimateDataSaverBlockedBytes(
        rawUrl = rawUrl,
        fetchDest = fetchDest,
        blockFontsAndMedia = blockFontsAndMedia,
        blockImages = blockImages
    )

    companion object {
        /**
         * Passive `<a download>` + `URL.createObjectURL` / `revokeObjectURL` recorder:
         * - Keeps a bounded JS reference to recently created `Blob`/`File` objects (max 24, <= 64 MB)
         *   so `buildBlobFetchScript` can stream bytes directly without `fetch`/`XHR` even when the
         *   site enforces strict `connect-src` CSP or calls `URL.revokeObjectURL()` synchronously.
         * - Defers `URL.revokeObjectURL()` briefly for pinned/recent blobs and exposes
         *   `__rwReleaseBlob(url)` so references are released immediately once download completes.
         * - Never calls `preventDefault()` or alters page behavior.
         */
        private fun jsStringLiteral(value: String): String = buildString(value.length + 2) {
            append('"')
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\u2028' -> append("\\u2028")
                    '\u2029' -> append("\\u2029")
                    else -> if (ch.code < 0x20) {
                        append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
            append('"')
        }

        val BLOB_DOWNLOAD_HOOK_JS: String = buildBlobDownloadHookJs("")

        fun buildBlobDownloadHookJs(helperNonce: String = ""): String {
            val escapedNonce = jsStringLiteral(helperNonce)
            return """
            (function() {
                try {
                    if (window.__rwBlobHooked) return;
                    window.__rwBlobHooked = true;
                    var HELPER_NONCE = $escapedNonce;
                    var MAX_CACHE_BYTES = 67108864;
                    var RECENT_REVOKE_MAX_BYTES = 26214400;
                    var MAX_ENTRIES = 24;
                    var UNPINNED_TTL_MS = 60000;
                    var PINNED_REVOKE_DELAY_MS = 30000;
                    var RECENT_REVOKE_DELAY_MS = 12000;
                    var cache = Object.create(null);
                    var keys = [];
                    var origRevokeMap = Object.create(null);

                    function prune(now) {
                        for (var i = keys.length - 1; i >= 0; i--) {
                            var k = keys[i];
                            var entry = cache[k];
                            if (!entry) {
                                keys.splice(i, 1);
                                continue;
                            }
                            var age = now - (entry.pinned ? entry.pinnedAt : entry.createdAt);
                            var maxAge = entry.pinned ? PINNED_REVOKE_DELAY_MS + 30000 : UNPINNED_TTL_MS;
                            if (age > maxAge) {
                                releaseUrl(k);
                            }
                        }
                        while (keys.length > MAX_ENTRIES) {
                            var evictIdx = -1;
                            for (var j = 0; j < keys.length; j++) {
                                if (!cache[keys[j]] || !cache[keys[j]].pinned) {
                                    evictIdx = j;
                                    break;
                                }
                            }
                            if (evictIdx < 0) evictIdx = 0;
                            releaseUrl(keys[evictIdx]);
                        }
                    }

                    function releaseUrl(url) {
                        if (!url) return false;
                        var entry = cache[url];
                        var existed = !!entry;
                        if (entry && entry.revokeTimer) {
                            try { clearTimeout(entry.revokeTimer); } catch (_) {}
                            entry.revokeTimer = null;
                        }
                        delete cache[url];
                        var idx = keys.indexOf(url);
                        if (idx >= 0) keys.splice(idx, 1);
                        if (entry && entry.deferredRevoke) {
                            var fn = entry.origRevoke || origRevokeMap[url];
                            delete origRevokeMap[url];
                            if (typeof fn === "function") {
                                try { fn(url); } catch (_) {}
                            }
                        }
                        return existed;
                    }

                    function pinBlob(url) {
                        if (!url || !/^blob:/i.test(url)) return null;
                        var entry = cache[url];
                        if (entry) {
                            entry.pinned = true;
                            entry.pinnedAt = Date.now();
                            return entry;
                        }
                        return null;
                    }

                    function storeBlob(url, obj, origRevoke) {
                        try {
                            if (!url || !/^blob:/i.test(url) || typeof Blob === "undefined" || !(obj instanceof Blob)) return;
                            if (typeof obj.size === "number" && obj.size > MAX_CACHE_BYTES) return;
                            var now = Date.now();
                            prune(now);
                            var fileName = (typeof obj.name === "string" && obj.name) ? obj.name : "";
                            cache[url] = {
                                blob: obj,
                                name: fileName,
                                createdAt: now,
                                pinned: false,
                                pinnedAt: 0,
                                deferredRevoke: false,
                                revokeTimer: null,
                                origRevoke: origRevoke
                            };
                            var idx = keys.indexOf(url);
                            if (idx >= 0) keys.splice(idx, 1);
                            keys.push(url);
                        } catch (_) {}
                    }

                    function wrapUrlApi(api) {
                        if (!api || typeof api.createObjectURL !== "function") return;
                        var origCreate = api.createObjectURL.bind(api);
                        var origRevoke = typeof api.revokeObjectURL === "function" ? api.revokeObjectURL.bind(api) : null;
                        try {
                            Object.defineProperty(api, "createObjectURL", {
                                configurable: true,
                                writable: true,
                                value: function(obj) {
                                    var url = origCreate(obj);
                                    storeBlob(url, obj, origRevoke);
                                    return url;
                                }
                            });
                        } catch (_) {
                            try {
                                api.createObjectURL = function(obj) {
                                    var url = origCreate(obj);
                                    storeBlob(url, obj, origRevoke);
                                    return url;
                                };
                            } catch (__) {}
                        }
                        if (origRevoke) {
                            var wrappedRevoke = function(url) {
                                try {
                                    var key = String(url || "");
                                    var entry = cache[key];
                                    if (entry) {
                                        var age = Date.now() - entry.createdAt;
                                        var size = typeof entry.blob.size === "number" ? entry.blob.size : 0;
                                        var keep = entry.pinned || (age < 10000 && size <= RECENT_REVOKE_MAX_BYTES);
                                        if (keep) {
                                            entry.deferredRevoke = true;
                                            entry.origRevoke = origRevoke;
                                            origRevokeMap[key] = origRevoke;
                                            if (!entry.revokeTimer) {
                                                var delay = entry.pinned ? PINNED_REVOKE_DELAY_MS : RECENT_REVOKE_DELAY_MS;
                                                entry.revokeTimer = setTimeout(function() { releaseUrl(key); }, delay);
                                            }
                                            return;
                                        }
                                        releaseUrl(key);
                                        return;
                                    }
                                } catch (_) {}
                                return origRevoke(url);
                            };
                            try {
                                Object.defineProperty(api, "revokeObjectURL", {
                                    configurable: true,
                                    writable: true,
                                    value: wrappedRevoke
                                });
                            } catch (_) {
                                try { api.revokeObjectURL = wrappedRevoke; } catch (__) {}
                            }
                        }
                    }

                    wrapUrlApi(window.URL);
                    if (window.webkitURL && window.webkitURL !== window.URL) {
                        wrapUrlApi(window.webkitURL);
                    }

                    window.__rwGetCapturedBlob = function(url, nonce) {
                        try {
                            if (HELPER_NONCE && nonce !== HELPER_NONCE) return null;
                            var entry = cache[String(url || "")];
                            return entry ? entry.blob : null;
                        } catch (_) {
                            return null;
                        }
                    };
                    window.__rwReleaseBlob = function(url, nonce) {
                        try {
                            if (HELPER_NONCE && nonce !== HELPER_NONCE) return false;
                            return releaseUrl(String(url || ""));
                        } catch (_) { return false; }
                    };
                    window.__rwClearCapturedBlobs = function(nonce) {
                        try {
                            if (HELPER_NONCE && nonce !== HELPER_NONCE) return false;
                            var snapshot = keys.slice();
                            for (var i = 0; i < snapshot.length; i++) {
                                releaseUrl(snapshot[i]);
                            }
                            return true;
                        } catch (_) { return false; }
                    };

                    function reportAnchor(el) {
                        if (!el || !el.getAttribute) return;
                        var href = el.href || el.getAttribute("href") || "";
                        var hrefStr = href ? String(href) : "";
                        var entry = /^blob:/i.test(hrefStr) ? pinBlob(hrefStr) : null;
                        var name = el.getAttribute("download") || el.download || (entry && entry.name) || "";
                        if (name && hrefStr) {
                            if (window.__rwBlobMsg && typeof window.__rwBlobMsg.postMessage === "function") {
                                window.__rwBlobMsg.postMessage(JSON.stringify({
                                    action: "recordDownloadName",
                                    href: hrefStr,
                                    fileName: String(name)
                                }));
                            } else if (window.__rwBlobBridge && typeof window.__rwBlobBridge.recordDownloadName === "function") {
                                window.__rwBlobBridge.recordDownloadName(hrefStr, String(name));
                            }
                        }
                    }

                    document.addEventListener("click", function(ev) {
                        var t = ev && ev.target;
                        if (t && typeof t.closest === "function") {
                            var a = t.closest("a[download], a[href^='blob:']");
                            if (a) reportAnchor(a);
                        }
                    }, true);
                    if (typeof HTMLAnchorElement !== "undefined" && HTMLAnchorElement.prototype) {
                        if (HTMLAnchorElement.prototype.click) {
                            var origClick = HTMLAnchorElement.prototype.click;
                            HTMLAnchorElement.prototype.click = function() {
                                try { reportAnchor(this); } catch (_) {}
                                return origClick.apply(this, arguments);
                            };
                        }
                        if (HTMLAnchorElement.prototype.dispatchEvent) {
                            var origDispatch = HTMLAnchorElement.prototype.dispatchEvent;
                            HTMLAnchorElement.prototype.dispatchEvent = function(ev) {
                                try {
                                    if (ev && ev.type === "click") reportAnchor(this);
                                } catch (_) {}
                                return origDispatch.apply(this, arguments);
                            };
                        }
                    }
                } catch (_) {}
            })();
            """.trimIndent()
        }

        fun buildBlobFetchScript(
            blobUrl: String,
            token: String,
            maxBytes: Long,
            helperNonce: String = ""
        ): String {
            val escapedUrl = jsStringLiteral(blobUrl)
            val escapedToken = jsStringLiteral(token)
            val escapedNonce = jsStringLiteral(helperNonce)
            return """
                (function() {
                    var msgChannel = window.__rwBlobMsg;
                    var legacyBridge = window.__rwBlobBridge;
                    if ((!msgChannel || typeof msgChannel.postMessage !== "function") && !legacyBridge) return;
                    var send = function(action, payload) {
                        if (msgChannel && typeof msgChannel.postMessage === "function") {
                            payload.action = action;
                            msgChannel.postMessage(JSON.stringify(payload));
                            return;
                        }
                        if (!legacyBridge) return;
                        if (action === "onStart") legacyBridge.onStart(payload.token, payload.mimeType, payload.totalBytes);
                        else if (action === "onChunk") legacyBridge.onChunk(payload.token, payload.chunk);
                        else if (action === "onFinish") legacyBridge.onFinish(payload.token);
                        else if (action === "onError") legacyBridge.onError(payload.token, payload.reason);
                    };
                    var url = $escapedUrl;
                    var token = $escapedToken;
                    var nonce = $escapedNonce;
                    var maxBytes = $maxBytes;
                    var chunkSize = 262144;
                    var done = false;

                    function findCapturedBlob(win, targetUrl, depth) {
                        if (!win || depth > 3) return null;
                        try {
                            if (typeof win.__rwGetCapturedBlob === "function") {
                                var b = win.__rwGetCapturedBlob(targetUrl, nonce);
                                if (b) return b;
                            }
                        } catch (_) {}
                        try {
                            var frames = win.frames;
                            if (frames && frames.length) {
                                for (var i = 0; i < frames.length; i++) {
                                    var found = findCapturedBlob(frames[i], targetUrl, depth + 1);
                                    if (found) return found;
                                }
                            }
                        } catch (_) {}
                        return null;
                    }

                    function releaseCapturedBlob(win, targetUrl, depth) {
                        if (!win || depth > 3) return;
                        try {
                            if (typeof win.__rwReleaseBlob === "function") {
                                win.__rwReleaseBlob(targetUrl, nonce);
                            }
                        } catch (_) {}
                        try {
                            var frames = win.frames;
                            if (frames && frames.length) {
                                for (var i = 0; i < frames.length; i++) {
                                    releaseCapturedBlob(frames[i], targetUrl, depth + 1);
                                }
                            }
                        } catch (_) {}
                    }

                    function fail(reason) {
                        if (done) return;
                        done = true;
                        releaseCapturedBlob(window, url, 0);
                        try { send("onError", { token: token, reason: String(reason || "Blob read failed") }); } catch (_) {}
                    }

                    function finish() {
                        if (done) return;
                        done = true;
                        releaseCapturedBlob(window, url, 0);
                        try { send("onFinish", { token: token }); } catch (_) {}
                    }

                    function streamBlob(blob) {
                        if (done) return;
                        if (!blob) { fail("Blob unavailable"); return; }
                        if (blob.size > maxBytes) { fail("File exceeds 64 MB limit"); return; }
                        try {
                            send("onStart", { token: token, mimeType: blob.type || "application/octet-stream", totalBytes: blob.size || 0 });
                        } catch (e) {
                            fail(String(e || "Bridge start failed"));
                            return;
                        }
                        var offset = 0;
                        function next() {
                            if (done) return;
                            if (offset >= blob.size) { finish(); return; }
                            var end = Math.min(offset + chunkSize, blob.size);
                            var slice = blob.slice(offset, end);
                            var reader = new FileReader();
                            reader.onloadend = function() {
                                if (done) return;
                                try {
                                    var res = reader.result || "";
                                    var idx = typeof res === "string" ? res.indexOf(",") : -1;
                                    if (idx < 0) { fail("Read error"); return; }
                                    send("onChunk", { token: token, chunk: res.substring(idx + 1) });
                                    offset = end;
                                    next();
                                } catch (e) {
                                    fail(String(e || "Chunk error"));
                                }
                            };
                            reader.onerror = function() { fail("FileReader error"); };
                            reader.readAsDataURL(slice);
                        }
                        next();
                    }

                    function viaXhr(fetchReason) {
                        if (done) return;
                        try {
                            var xhr = new XMLHttpRequest();
                            xhr.open("GET", url, true);
                            xhr.responseType = "blob";
                            xhr.onload = function() {
                                if (xhr.status === 0 || (xhr.status >= 200 && xhr.status < 300)) {
                                    streamBlob(xhr.response);
                                } else {
                                    fail(fetchReason ? (fetchReason + "; HTTP " + xhr.status) : ("HTTP " + xhr.status));
                                }
                            };
                            xhr.onerror = function() {
                                var xhrMsg = "Blob revoked or blocked (status " + xhr.status + ")";
                                fail(fetchReason ? (fetchReason + "; " + xhrMsg) : xhrMsg);
                            };
                            xhr.send();
                        } catch (e) {
                            var excMsg = String(e || "XHR exception");
                            fail(fetchReason ? (fetchReason + "; " + excMsg) : excMsg);
                        }
                    }

                    var cached = findCapturedBlob(window, url, 0);
                    if (cached) {
                        streamBlob(cached);
                        return;
                    }

                    if (typeof fetch === "function") {
                        fetch(url).then(function(r) {
                            if (!r.ok) throw new Error("HTTP " + r.status);
                            return r.blob();
                        }).then(streamBlob).catch(function(err) {
                            var reason = err && err.message ? ((err.name || "FetchError") + ": " + err.message) : String(err || "fetch failed");
                            viaXhr(reason);
                        });
                    } else {
                        viaXhr("");
                    }
                })();
            """.trimIndent()
        }

        fun filterApprovedMediaResources(
            requestedResources: List<String>,
            audioApproved: Boolean,
            videoApproved: Boolean,
            protectedMediaApproved: Boolean
        ): List<String> {
            if (requestedResources.isEmpty()) return emptyList()
            val approved = ArrayList<String>(requestedResources.size)
            for (res in requestedResources) {
                when (res) {
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                        if (audioApproved) approved.add(res)
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
                        if (videoApproved) approved.add(res)
                    PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID ->
                        if (protectedMediaApproved) approved.add(res)
                }
            }
            return approved
        }

        fun estimateDataSaverBlockedBytes(
            rawUrl: String,
            fetchDest: String = "",
            blockFontsAndMedia: Boolean = true,
            blockImages: Boolean = false
        ): Long {
            val clean = rawUrl.substringBefore('?').substringBefore('#').lowercase()
            val host = UrlSanitizer.extractHost(rawUrl)

            if (blockFontsAndMedia) {
                when {
                    fetchDest == "video" ||
                        clean.endsWith(".mp4") || clean.endsWith(".webm") ||
                        clean.endsWith(".m3u8") || clean.endsWith(".mpd") ||
                        clean.endsWith(".m4s") || clean.endsWith(".ogv") -> return 800_000L

                    fetchDest == "audio" ||
                        clean.endsWith(".mp3") || clean.endsWith(".m4a") ||
                        clean.endsWith(".wav") || clean.endsWith(".ogg") ||
                        clean.endsWith(".aac") || clean.endsWith(".flac") -> return 250_000L

                    fetchDest == "font" ||
                        clean.endsWith(".woff2") || clean.endsWith(".woff") ||
                        clean.endsWith(".ttf") || clean.endsWith(".otf") ||
                        clean.endsWith(".eot") ||
                        host == "fonts.googleapis.com" ||
                        host == "fonts.gstatic.com" ||
                        host == "use.typekit.net" -> return 110_000L
                }
            }

            if (blockImages && !clean.endsWith("favicon.ico") && !clean.contains("apple-touch-icon")) {
                if (fetchDest == "image" ||
                    clean.endsWith(".jpg") || clean.endsWith(".jpeg") ||
                    clean.endsWith(".png") || clean.endsWith(".webp") ||
                    clean.endsWith(".gif") || clean.endsWith(".avif")
                ) {
                    return 85_000L
                }
            }

            return 0L
        }

        private val authPathHints = listOf("/oauth", "/authorize", "/login", "/signin", "/sso", "/gsi/")
        private val authHosts = setOf(
            "accounts.google.com",
            "oauth2.googleapis.com",
            "appleid.apple.com",
            "login.microsoftonline.com",
            "login.live.com",
            "auth0.com"
        )

        fun isAuthHost(host: String): Boolean {
            val clean = UrlSanitizer.normalizeHost(host)
            if (clean.isBlank()) return false
            return clean in authHosts || clean.startsWith("sso.") || clean.startsWith("auth.") ||
                clean.endsWith(".firebaseapp.com") || clean.endsWith(".auth0.com")
        }

        fun shouldBypassUrlRewrite(rawUrl: String, isRedirect: Boolean): Boolean {
            if (isRedirect) return true
            val host = UrlSanitizer.extractHost(rawUrl)
            if (isAuthHost(host)) return true
            val lowerUrl = rawUrl.lowercase()
            return authPathHints.any { lowerUrl.contains(it) }
        }

        fun shouldHandleWindowOpenAsNewTab(
            isDialog: Boolean,
            isUserGesture: Boolean,
            hitTestType: Int,
            hitTestExtra: String?
        ): String? {
            if (isDialog || !isUserGesture) return null
            if (hitTestType != WebView.HitTestResult.SRC_ANCHOR_TYPE) return null
            val candidate = hitTestExtra?.trim().orEmpty()
            if (!candidate.startsWith("http://", ignoreCase = true) &&
                !candidate.startsWith("https://", ignoreCase = true)
            ) {
                return null
            }
            val host = UrlSanitizer.extractHost(candidate)
            if (host.isBlank() || isAuthHost(host)) return null
            val lowerUrl = candidate.lowercase()
            if (authPathHints.any { lowerUrl.contains(it) }) return null
            return candidate
        }

        fun shouldOpenCrossSiteInNewTab(
            sourceHost: String,
            targetUrl: String,
            pageReadyForInteraction: Boolean,
            hasUserGestureOrRecentTouch: Boolean,
            isForMainFrame: Boolean,
            isRedirect: Boolean,
            featureEnabled: Boolean
        ): Boolean {
            if (!featureEnabled || !isForMainFrame || !pageReadyForInteraction || !hasUserGestureOrRecentTouch || isRedirect) {
                return false
            }
            if (!targetUrl.startsWith("http://", true) && !targetUrl.startsWith("https://", true)) {
                return false
            }
            val cleanSource = UrlSanitizer.normalizeHost(sourceHost)
            val targetHost = UrlSanitizer.extractHost(targetUrl)
            if (cleanSource.isBlank() || targetHost.isBlank()) return false
            NativeBridge.shouldOpenCrossSiteInNewTab(
                currentUrl = "https://$cleanSource/",
                targetUrl = targetUrl,
                isUserGesture = hasUserGestureOrRecentTouch,
                openExternalInNewTab = featureEnabled
            )?.let { return it }
            if (UrlSanitizer.isSameSite(cleanSource, targetHost)) return false

            val lowerUrl = targetUrl.lowercase()
            if (targetHost in authHosts || targetHost.startsWith("sso.") || targetHost.startsWith("auth.")) {
                return false
            }
            if (authPathHints.any { lowerUrl.contains(it) }) {
                return false
            }
            return true
        }

        private val extensionToMimeFallback = mapOf(
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "png" to "image/png",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "avif" to "image/avif",
            "svg" to "image/svg+xml",
            "heic" to "image/heic",
            "pdf" to "application/pdf",
            "txt" to "text/plain",
            "csv" to "text/csv",
            "json" to "application/json",
            "xml" to "application/xml",
            "doc" to "application/msword",
            "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "xls" to "application/vnd.ms-excel",
            "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "zip" to "application/zip",
            "mp3" to "audio/mpeg",
            "wav" to "audio/wav",
            "mp4" to "video/mp4",
            "webm" to "video/webm",
            "apk" to "application/vnd.android.package-archive"
        )

        /**
         * Normalizes HTML `<input accept="...">` entries into valid deduplicated MIME types.
         * Handles comma-separated entries, file extensions (e.g. `.jpg`, `.pdf`), and blanks safely on JVM.
         */
        fun normalizeAcceptTypes(rawTypes: List<String>): List<String> {
            val result = LinkedHashSet<String>()
            for (raw in rawTypes) {
                raw.split(',').forEach { token ->
                    val cleaned = token.trim().lowercase()
                    if (cleaned.isEmpty()) return@forEach
                    if (cleaned.startsWith(".")) {
                        val ext = cleaned.removePrefix(".")
                        if (ext.isBlank()) return@forEach
                        val mimeFromAndroid = runCatching {
                            MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext)
                        }.getOrNull()
                        val resolved = mimeFromAndroid?.lowercase() ?: extensionToMimeFallback[ext]
                        if (!resolved.isNullOrBlank()) {
                            result.add(resolved)
                        }
                    } else if (cleaned.contains("/")) {
                        result.add(cleaned)
                    }
                }
            }
            return result.toList()
        }

        /**
         * Normalizes URLs for reliable main-frame vs subresource TLS error matching.
         * Strips fragment, lowercases scheme/host, removes default ports (:80/:443), and normalizes empty path to "/".
         */
        fun normalizeUrlForMatch(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            val noFragment = trimmed.substringBefore('#')
            return runCatching {
                val uri = URI(noFragment)
                val scheme = uri.scheme?.lowercase() ?: return noFragment.lowercase()
                val host = uri.host?.lowercase() ?: return noFragment.lowercase()
                val port = when {
                    uri.port == -1 -> ""
                    scheme == "https" && uri.port == 443 -> ""
                    scheme == "http" && uri.port == 80 -> ""
                    else -> ":${uri.port}"
                }
                val path = uri.rawPath.orEmpty().ifEmpty { "/" }
                val query = uri.rawQuery?.let { "?$it" }.orEmpty()
                "$scheme://$host$port$path$query"
            }.getOrElse {
                noFragment.lowercase()
            }
        }

        /**
         * Determines whether a TLS error came from the main frame (direct load or redirect)
         * rather than a subresource (image, script, CSS, font, iframe, XHR, or tracker).
         */
        fun isMainFrameSslError(
            errorUrl: String,
            viewUrl: String,
            lastMainFrameUrl: String,
            pendingMainFrameUrls: Set<String>,
            recentSubresourceUrls: Set<String>
        ): Boolean {
            val normError = normalizeUrlForMatch(errorUrl)
            if (normError.isBlank()) return false

            val normPending = pendingMainFrameUrls.mapTo(HashSet()) { normalizeUrlForMatch(it) }
            if (normError in normPending) return true

            val normSubs = recentSubresourceUrls.mapTo(HashSet()) { normalizeUrlForMatch(it) }
            if (normError in normSubs) return false

            val normLast = normalizeUrlForMatch(lastMainFrameUrl)
            if (normLast.isNotBlank() && normError == normLast) return true

            val normView = normalizeUrlForMatch(viewUrl)
            if (normView.isNotBlank() && normError == normView) return true

            return false
        }

        fun isWebDarkModeSupported(): Boolean = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        }.getOrDefault(false)

        /**
         * Classifies a WebView [HitTestResult] into a safe [WebContextMenuRequest].
         * Returns null for plain text, input fields, or unsafe schemes so native selection stays intact.
         */
        fun classifyHitTestResult(
            tabId: Long,
            isPrivateTab: Boolean,
            type: Int,
            extra: String?,
            focusHrefUrl: String? = null,
            focusSrcUrl: String? = null
        ): WebContextMenuRequest? {
            fun safeHttpUrl(candidate: String?): String? {
                val trimmed = candidate?.trim().orEmpty()
                return if (trimmed.isNotBlank() && UrlSanitizer.isSafeWebUrl(trimmed)) trimmed else null
            }

            return when (type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                    val link = safeHttpUrl(extra) ?: return null
                    WebContextMenuRequest(tabId = tabId, isPrivateTab = isPrivateTab, linkUrl = link)
                }

                WebView.HitTestResult.IMAGE_TYPE -> {
                    val image = safeHttpUrl(extra) ?: return null
                    WebContextMenuRequest(tabId = tabId, isPrivateTab = isPrivateTab, imageUrl = image)
                }

                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val link = safeHttpUrl(focusHrefUrl)
                    val image = safeHttpUrl(focusSrcUrl) ?: safeHttpUrl(extra)
                    if (link == null && image == null) return null
                    WebContextMenuRequest(
                        tabId = tabId,
                        isPrivateTab = isPrivateTab,
                        linkUrl = link,
                        imageUrl = image
                    )
                }

                else -> null
            }
        }
    }

    private fun isDarkThemeActive(settings: BrowserSettings): Boolean = when (settings.themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> {
            val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            nightMask == Configuration.UI_MODE_NIGHT_YES
        }
    }

    fun probeTabUnsavedOrPlayingState(tabId: Long, onResult: (Boolean) -> Unit) {
        val wv = pool[tabId]
        if (wv == null || !callbacks.getCurrentSettings().javascriptEnabled) {
            onResult(false)
            return
        }
        runCatching {
            wv.evaluateJavascript(
                "(function(){try{var fs=document.querySelectorAll('input,textarea,select');for(var i=0;i<fs.length;i++){var el=fs[i];var t=(el.type||'').toLowerCase();if(t==='hidden'||t==='submit'||t==='button'||t==='reset')continue;if(el.tagName==='TEXTAREA'&&el.value&&el.value!==el.defaultValue)return 1;if(el.tagName==='INPUT'&&(t==='checkbox'||t==='radio')){if(el.checked!==el.defaultChecked)return 1;}else if(el.value&&el.value!==el.defaultValue&&t!=='search'){return 1;}}var ed=document.querySelector('[contenteditable=\"true\"]');if(ed&&ed.innerText&&ed.innerText.trim().length>0)return 1;var m=document.querySelectorAll('video,audio');for(var j=0;j<m.length;j++){if(!m[j].paused&&!m[j].ended)return 1;}return 0;}catch(e){return 0;}})()"
            ) { raw ->
                val busy = raw?.trim() == "1"
                onResult(busy)
            }
        }.onFailure {
            onResult(false)
        }
    }

    fun extractPageTranslationPayload(tabId: Long, onResult: (DomTextNodeBatch) -> Unit) {
        val empty = DomTextNodeBatch(emptyList(), "", 0, 0, truncated = false, hasDynamicPending = false)
        val wv = pool[tabId]
        if (wv == null || destroyedIdentityHashes.contains(System.identityHashCode(wv))) {
            onResult(empty)
            return
        }
        runCatching {
            wv.evaluateJavascript(PageTranslator.EXTRACT_PAGE_V2_JS) { raw ->
                onResult(PageTranslator.decodePageExtractionPayload(raw))
            }
        }.onFailure {
            onResult(empty)
        }
    }

    fun extractTranslatableTextNodes(tabId: Long, onResult: (List<String>) -> Unit) {
        extractPageTranslationPayload(tabId) { batch -> onResult(batch.items) }
    }

    fun applyTranslatedTextNodes(
        tabId: Long,
        translatedTexts: List<String>,
        startIndex: Int = 0,
        onResult: (Int) -> Unit = {}
    ) {
        val wv = pool[tabId]
        if (wv == null || destroyedIdentityHashes.contains(System.identityHashCode(wv)) || translatedTexts.isEmpty()) {
            onResult(0)
            return
        }
        runCatching {
            wv.evaluateJavascript(PageTranslator.buildApplyTranslationsJs(translatedTexts, startIndex)) { raw ->
                onResult(raw?.trim()?.toIntOrNull() ?: 0)
            }
        }.onFailure {
            onResult(0)
        }
    }

    fun startDynamicTranslationObserver(tabId: Long, onResult: (Boolean) -> Unit = {}) {
        val wv = pool[tabId]
        if (wv == null || destroyedIdentityHashes.contains(System.identityHashCode(wv))) {
            onResult(false)
            return
        }
        runCatching {
            wv.evaluateJavascript(PageTranslator.START_DYNAMIC_OBSERVER_JS) { raw ->
                onResult(raw?.trim() == "1")
            }
        }.onFailure {
            onResult(false)
        }
    }

    fun stopDynamicTranslationObserver(tabId: Long) {
        val wv = pool[tabId] ?: return
        if (destroyedIdentityHashes.contains(System.identityHashCode(wv))) return
        runCatching {
            wv.evaluateJavascript(PageTranslator.STOP_DYNAMIC_OBSERVER_JS, null)
        }
    }

    fun drainDynamicTranslationNodes(tabId: Long, onResult: (Int, List<String>) -> Unit) {
        val wv = pool[tabId]
        if (wv == null || destroyedIdentityHashes.contains(System.identityHashCode(wv))) {
            onResult(0, emptyList())
            return
        }
        runCatching {
            wv.evaluateJavascript(PageTranslator.DRAIN_DYNAMIC_NODES_JS) { raw ->
                val pair = PageTranslator.decodeDynamicNodesPayload(raw)
                onResult(pair.first, pair.second)
            }
        }.onFailure {
            onResult(0, emptyList())
        }
    }

    fun restoreOriginalPageTranslation(tabId: Long, onResult: () -> Unit = {}) {
        val wv = pool[tabId]
        if (wv == null || destroyedIdentityHashes.contains(System.identityHashCode(wv))) {
            onResult()
            return
        }
        runCatching {
            wv.evaluateJavascript(PageTranslator.RESTORE_ORIGINALS_JS) {
                onResult()
            }
        }.onFailure {
            onResult()
        }
    }

    private fun clearTabRuntimeMaps(tabId: Long) {
        pendingStateSaves.remove(tabId)?.let { mainHandler.removeCallbacks(it) }
        lastStateSaveMeta.remove(tabId)
        lastAppliedWebViewConfig.remove(tabId)
        cancelPendingPermissionsForTab(tabId)
        cancelPendingFileChooser(onlyForTabId = tabId)
        clearTabUrlTracking(tabId)
        currentPageHosts.remove(tabId)
        tabPageReady.remove(tabId)
        lastInteractionAt.remove(tabId)
        retriedWithTunnel.remove(tabId)
        recoveryShownForTabUrl.remove(tabId)
        pendingScrollRestore.remove(tabId)
        continueCacheModeOverride.remove(tabId)
        temporarySessionGrants.remove(tabId)
        activeMicGrantTabs.remove(tabId)
        blobHelperNonces.remove(tabId)
        downloadNameHints.remove(tabId)
        val staleTokens = activeBlobCaptures.entries.filter { it.value.tabId == tabId }.map { it.key }
        staleTokens.forEach { abortBlobCapture(it, reason = null) }
        contextWrappers.remove(tabId)?.baseContext = context.applicationContext
        themedWrappers.remove(tabId)
    }

    private fun destroyWebViewInstance(wv: WebView?) {
        if (wv == null) return
        val identity = System.identityHashCode(wv)
        if (!destroyedIdentityHashes.add(identity)) {
            return
        }
        destroyedCount.incrementAndGet()
        runCatching {
            (wv as? PullAwareWebView)?.clearPullListeners()
            wv.stopLoading()
            wv.onPause()
            if (pool.isEmpty() && globalTimersPaused.getAndSet(false)) {
                // WebView.pauseTimers() is process-global: never leave Chromium timers paused
                // after destroying the final browser WebView so newly created WebViews keep working.
                wv.resumeTimers()
            }
            applyRendererPriority(wv, isActive = false)
            runCatching { wv.removeJavascriptInterface("__rwNotifBridge") }
            runCatching { wv.removeJavascriptInterface("__rwPermBridge") }
            runCatching { wv.removeJavascriptInterface("__rwBlobBridge") }
            if (runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) }.getOrDefault(false)) {
                runCatching { WebViewCompat.removeWebMessageListener(wv, "__rwNotifMsg") }
                runCatching { WebViewCompat.removeWebMessageListener(wv, "__rwPermMsg") }
                runCatching { WebViewCompat.removeWebMessageListener(wv, "__rwBlobMsg") }
            }
            wv.setDownloadListener(null)
            wv.setOnTouchListener(null)
            wv.setOnLongClickListener(null)
            wv.webChromeClient = null
            wv.webViewClient = WebViewClient()
            (wv.parent as? android.view.ViewGroup)?.removeView(wv)
            wv.removeAllViews()
            wv.destroy()
        }
    }

    fun suspendTab(tabId: Long) {
        val wv = pool.remove(tabId)
        clearTabRuntimeMaps(tabId)
        if (activeFullscreenTabId == tabId) {
            activeFullscreenTabId = null
            callbacks.onHideFullscreen()
        }
        if (wv != null) {
            destroyWebViewInstance(wv)
        }
    }

    /**
     * Deep Freeze teardown: persists live non-private tab states, then destroys every active
     * WebView instance and detaches all Activity/ViewGroup/observer references cleanly.
     */
    fun freezeAllWebViews(
        tabs: List<TabItem>,
        saveStates: Boolean = true,
        flushStatesToDisk: Boolean = false
    ): Map<Long, LiveTabSnapshot> {
        val savedSnapshots = if (saveStates) {
            saveAllLiveStates(tabs)
        } else {
            emptyMap()
        }
        val ids = pool.keys.toList()
        ids.forEach { suspendTab(it) }
        // Defensive sweep of any stray wrapper entries whose tabId wasn't in pool
        contextWrappers.keys.toList().forEach { id ->
            contextWrappers.remove(id)?.baseContext = context.applicationContext
        }
        themedWrappers.clear()
        if (flushStatesToDisk && savedSnapshots.isNotEmpty()) {
            TabStateStore.awaitPendingWrites()
        }
        return savedSnapshots
    }

    fun destroyAllPrivate(privateTabIds: Set<Long>, hasRemainingNormalTabs: Boolean = true) {
        privateTabIds.forEach { id ->
            pool[id]?.let { wv ->
                runCatching {
                    wv.clearHistory()
                    wv.clearFormData()
                    wv.clearCache(!hasRemainingNormalTabs)
                }
            }
            suspendTab(id)
        }
        val originsToWipe = privateVisitedOrigins.toList()
        privateVisitedOrigins.clear()
        runCatching {
            val storage = WebStorage.getInstance()
            if (!hasRemainingNormalTabs) {
                storage.deleteAllData()
                CookieManager.getInstance().removeSessionCookies(null)
                CookieManager.getInstance().flush()
            } else {
                val activeNormalHosts = pool.keys
                    .filterNot { callbacks.isTabPrivate(it) }
                    .mapNotNull { currentPageHosts[it]?.takeIf(String::isNotBlank) }
                    .toSet()
                originsToWipe.forEach { origin ->
                    val originHost = UrlSanitizer.extractHost(origin)
                    if (originHost.isBlank() || originHost !in activeNormalHosts) {
                        storage.deleteOrigin(origin)
                    }
                }
            }
        }
    }

    fun clearWebViewCaches() {
        if (pool.isNotEmpty()) {
            pool.values.forEach { wv ->
                runCatching { wv.clearCache(true) }
            }
            pendingCacheClearOnNextWebView.set(false)
        } else {
            // Do NOT instantiate a WebView just to clear caches when Deep Freeze / idle has 0 WebViews:
            // spawning WebView launches a Chromium renderer process unnecessarily. Clear HTTP disk cache safely
            // if present and schedule clearCache(true) for when a real WebView is next created.
            pendingCacheClearOnNextWebView.set(true)
            runCatching {
                File(context.cacheDir, "WebView/Default/HTTP Cache")
                    .takeIf { it.exists() && it.isDirectory }
                    ?.deleteRecursively()
            }
        }
    }

    fun destroyAll() {
        activePermissions.keys.toList().forEach { reqId ->
            resolvePendingPermission(reqId, granted = false)
        }
        cancelPendingFileChooser()
        val ids = pool.keys.toList()
        ids.forEach { suspendTab(it) }
        contextWrappers.keys.toList().forEach { id ->
            contextWrappers.remove(id)?.baseContext = context.applicationContext
        }
        themedWrappers.clear()
    }
}
