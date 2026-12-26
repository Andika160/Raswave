package com.example.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.content.res.Configuration
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap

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
    fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?, contentLength: Long)
    fun onShowFullscreen(view: View, callback: WebChromeClient.CustomViewCallback)
    fun onHideFullscreen()
    fun onRecordHistory(title: String, url: String)
    fun onSiteSettingsLookup(host: String): SiteSettingEntity?
    fun getCurrentSettings(): BrowserSettings
    fun isTabPrivate(tabId: Long): Boolean
    fun onRenderProcessGone(tabId: Long, didCrash: Boolean)
    fun onOpenUrlInNewTab(sourceTabId: Long, url: String)
    fun getEnabledExtensions(): List<BrowserExtension>
    fun onSwitchSearchEngineAndSearch(
        tabId: Long,
        engine: SearchEngine,
        query: String,
        setAsDefault: Boolean
    )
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
    private val currentPageHosts = ConcurrentHashMap<Long, String>()
    private val pendingRestoreUseSavedState = ConcurrentHashMap<Long, Boolean>()
    private val pendingScrollRestore = ConcurrentHashMap<Long, Pair<Int, Int>>()
    private val continueCacheModeOverride = ConcurrentHashMap<Long, Boolean>()
    private val tabPageReady = ConcurrentHashMap<Long, Boolean>()
    private val lastInteractionAt = ConcurrentHashMap<Long, Long>()
    private val retriedWithTunnel = ConcurrentHashMap<Long, String>()
    private val recoveryShownForTabUrl = ConcurrentHashMap<Long, String>()
    private var mobileUserAgent: String? = null
    private val desktopUserAgent: String =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private val emptyBlockedResponse: WebResourceResponse
        get() = WebResourceResponse(
            "text/plain",
            "UTF-8",
            200,
            "OK",
            mapOf("X-RustLight-Blocked" to "1"),
            ByteArrayInputStream(ByteArray(0))
        )

    fun getExisting(tabId: Long): WebView? = pool[tabId]

    fun activeCount(): Int = pool.size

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

    fun setAppForeground(isForeground: Boolean, activeTabId: Long) {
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
        if (!isForeground) {
            pool.values.firstOrNull()?.let { runCatching { it.pauseTimers() } }
        }
    }

    fun getOrCreate(tab: TabItem, hostContext: Context = context): WebView {
        pool[tab.id]?.let { existing ->
            attachHostContext(tab.id, hostContext)
            applySettings(existing, tab, callbacks.getCurrentSettings())
            applyRendererPriority(existing, isActive = true)
            return existing
        }

        val wrapper = MutableContextWrapper(context.applicationContext).apply {
            if (hostContext !== context.applicationContext) {
                baseContext = hostContext
            }
        }
        contextWrappers[tab.id] = wrapper

        val wv = WebView(wrapper).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            )
            applyRendererPriority(this, isActive = true)
        }
        configureWebView(wv, tab)
        pool[tab.id] = wv
        return wv
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun applySettings(wv: WebView, tab: TabItem, settings: BrowserSettings) {
        val siteOverride = callbacks.onSiteSettingsLookup(tab.host)
        val jsAllowed = siteOverride?.javascriptAllowed ?: settings.javascriptEnabled
        val isDesktop = siteOverride?.desktopMode ?: tab.desktopMode
        val isPrivate = tab.isPrivate

        wv.settings.apply {
            javaScriptEnabled = jsAllowed
            domStorageEnabled = true
            databaseEnabled = !isPrivate
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = !settings.blockPopups
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(true)
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = isDesktop
            loadWithOverviewMode = true
            textZoom = settings.textZoomPercent.coerceIn(75, 175)
            val blockImages = settings.dataSaverEnabled && settings.dataSaverBlockImages
            loadsImagesAutomatically = !blockImages
            blockNetworkImage = blockImages
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = when {
                isPrivate -> WebSettings.LOAD_NO_CACHE
                continueCacheModeOverride[tab.id] == true -> WebSettings.LOAD_CACHE_ELSE_NETWORK
                settings.dataSaverEnabled && settings.dataSaverPreferCache -> WebSettings.LOAD_CACHE_ELSE_NETWORK
                else -> WebSettings.LOAD_DEFAULT
            }
            if (mobileUserAgent == null) {
                mobileUserAgent = userAgentString
            }
            userAgentString = if (isDesktop) desktopUserAgent else (mobileUserAgent ?: userAgentString)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = settings.safeBrowsingEnabled
            }
            @Suppress("DEPRECATION")
            saveFormData = false
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(!isPrivate)
            setAcceptThirdPartyCookies(wv, !isPrivate && !settings.blockThirdPartyCookies)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun configureWebView(wv: WebView, tab: TabItem) {
        val tabId = tab.id
        applySettings(wv, tab, callbacks.getCurrentSettings())

        wv.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                lastInteractionAt[tabId] = System.currentTimeMillis()
            }
            false
        }

        wv.setDownloadListener { url, _, contentDisposition, mimeType, contentLength ->
            callbacks.onDownloadRequested(url, contentDisposition, mimeType, contentLength)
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
                        view?.post { view.loadUrl(action.url, headers) }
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

                var finalUrl = rawUrl
                var upgraded = false
                if (settings.httpsFirst && finalUrl.startsWith("http://", true)) {
                    val up = UrlSanitizer.upgradeToHttps(finalUrl)
                    if (up != finalUrl) {
                        finalUrl = up
                        upgraded = true
                    }
                }

                if (settings.stripTrackingParams) {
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
                val isRedirect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    request?.isRedirect == true
                } else {
                    false
                }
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

                currentPageHosts[tabId] = UrlSanitizer.extractHost(finalUrl)

                return if (finalUrl != rawUrl) {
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
                if (recoveryShownForTabUrl[tabId] != u) {
                    recoveryShownForTabUrl.remove(tabId)
                }
                if (u.isNotBlank() && !u.startsWith("about:")) {
                    currentPageHosts[tabId] = UrlSanitizer.extractHost(u)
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
                if (settings.javascriptEnabled && u.startsWith("http")) {
                    if (settings.fingerprintProtectionEnabled) {
                        val strict = settings.protectionLevel == ProtectionLevel.STRICT
                        view?.evaluateJavascript(
                            FingerprintShield.buildMitigationScript(strict, settings.sendDoNotTrack),
                            null
                        )
                    }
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
                    view.post {
                        if (view.scrollX == 0 && view.scrollY == 0) {
                            view.scrollTo(sx, sy)
                        }
                    }
                    view.postDelayed({
                        if (view.scrollX == 0 && view.scrollY == 0) {
                            view.scrollTo(sx, sy)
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
                    injectMatchingExtensions(view, u, ExtensionRunAt.DOCUMENT_END)
                }
                val isRecoveryPage = recoveryShownForTabUrl[tabId] == u
                if (!isRecoveryPage && !callbacks.isTabPrivate(tabId) && u.startsWith("http")) {
                    callbacks.onRecordHistory(title, u)
                    if (view != null) {
                        TabStateStore.saveFromWebView(context, tabId, view)
                    }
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
                    view?.post { view.loadUrl(failedUrl, headers) }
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
                    view?.post {
                        view.loadDataWithBaseURL(failedUrl, html, "text/html", "UTF-8", failedUrl)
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
                val badUrl = error?.url ?: view?.url.orEmpty()
                val badHost = UrlSanitizer.extractHost(badUrl)
                NativeBridge.recordSecurityEvent("TLS", "cert_error code=${error?.primaryError ?: -1} host=$badHost")
                callbacks.onSecurityWarning(
                    SecurityWarningState(
                        url = badUrl,
                        host = badHost,
                        reason = "TLS certificate validation failed (code ${error?.primaryError ?: -1}). Connection blocked to protect against interception.",
                        isCertificateError = true
                    )
                )
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                // Recover gracefully without crashing the entire browser process.
                currentPageHosts.remove(tabId)
                VisualCache.removeThumbnail(tabId)
                val removed = pool.remove(tabId) ?: view
                runCatching {
                    removed?.stopLoading()
                    (removed?.parent as? android.view.ViewGroup)?.removeView(removed)
                    removed?.destroy()
                }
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
                callbacks.onProgressChanged(tabId, newProgress)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    callbacks.onTitleChanged(tabId, title)
                }
            }

            override fun onReceivedIcon(view: WebView?, icon: android.graphics.Bitmap?) {
                val host = currentPageHosts[tabId].orEmpty()
                if (host.isNotBlank() && icon != null) {
                    VisualCache.saveFavicon(context, host, icon)
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view != null && callback != null) {
                    callbacks.onShowFullscreen(view, callback)
                }
            }

            override fun onHideCustomView() {
                callbacks.onHideFullscreen()
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val origin = request.origin?.toString().orEmpty()
                val isPrivate = callbacks.isTabPrivate(tabId)
                val resources = request.resources ?: emptyArray()
                val allowedResources = resources.filter { res ->
                    when (res) {
                        PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> {
                            NativeBridge.evaluateSitePermission(origin, "PROTECTED_MEDIA", isPrivate)?.allowed
                                ?: origin.startsWith("https://", true)
                        }
                        else -> {
                            val code = when (res) {
                                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "CAMERA"
                                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "MICROPHONE"
                                else -> "MEDIA"
                            }
                            NativeBridge.evaluateSitePermission(origin, code, isPrivate)
                            false
                        }
                    }
                }
                if (allowedResources.isNotEmpty() && allowedResources.size == resources.size) {
                    request.grant(allowedResources.toTypedArray())
                } else {
                    NativeBridge.recordSecurityEvent("PERMISSION", "denied origin=$origin")
                    request.deny()
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                val safeOrigin = origin.orEmpty()
                NativeBridge.evaluateSitePermission(safeOrigin, "GEOLOCATION", callbacks.isTabPrivate(tabId))
                NativeBridge.recordSecurityEvent("PERMISSION", "denied_geo origin=$safeOrigin")
                callback?.invoke(origin, false, false)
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
                if (!isUserGesture && settings.blockPopups) {
                    return false
                }

                val sourceHost = currentPageHosts[tabId].orEmpty()
                    .ifBlank { UrlSanitizer.extractHost(parent.url.orEmpty()) }
                val tempWebView = WebView(parent.context).apply {
                    this.settings.javaScriptEnabled = true
                }
                var handled = false
                fun cleanupTemp() {
                    runCatching {
                        tempWebView.stopLoading()
                        tempWebView.destroy()
                    }
                }
                fun handleTargetUrl(rawUrl: String): Boolean {
                    if (handled) return true
                    if (rawUrl.isBlank() || rawUrl == "about:blank") return false
                    if (!UrlSanitizer.isSafeExternalScheme(rawUrl)) {
                        handled = true
                        tryLaunchExternalApp(parent.context, rawUrl, parent)
                        tempWebView.post { cleanupTemp() }
                        return true
                    }
                    handled = true
                    var finalUrl = rawUrl
                    if (settings.httpsFirst && finalUrl.startsWith("http://", true)) {
                        finalUrl = UrlSanitizer.upgradeToHttps(finalUrl)
                    }
                    if (settings.stripTrackingParams) {
                        val nativeCleaned = NativeBridge.stripTrackingParams(finalUrl)
                        finalUrl = if (nativeCleaned != null && nativeCleaned != finalUrl) {
                            nativeCleaned
                        } else {
                            UrlSanitizer.stripTrackingParams(finalUrl).first
                        }
                    }
                    val targetHost = UrlSanitizer.extractHost(finalUrl)
                    if (adBlockEngine.isKnownThreatDomain(targetHost)) {
                        callbacks.onSecurityWarning(
                            SecurityWarningState(
                                url = finalUrl,
                                host = targetHost,
                                reason = "Domain matched Raswave Malvertising / Crypto-Miner blocklist.",
                                isCertificateError = false
                            )
                        )
                    } else {
                        val decision = adBlockEngine.evaluate(finalUrl, sourceHost, settings)
                        if (decision.blocked) {
                            callbacks.onRequestBlocked(tabId, decision)
                        } else {
                            callbacks.onOpenUrlInNewTab(tabId, finalUrl)
                        }
                    }
                    tempWebView.post { cleanupTemp() }
                    return true
                }

                tempWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        wv: WebView?,
                        req: WebResourceRequest?
                    ): Boolean {
                        val rawUrl = req?.url?.toString().orEmpty()
                        return handleTargetUrl(rawUrl)
                    }

                    override fun onPageStarted(wv: WebView?, url: String?, favicon: Bitmap?) {
                        val u = url.orEmpty()
                        if (u.isNotBlank() && u != "about:blank") {
                            handleTargetUrl(u)
                        }
                    }
                }
                tempWebView.postDelayed({
                    if (!handled) {
                        handled = true
                        cleanupTemp()
                    }
                }, 5000L)

                transport.webView = tempWebView
                resultMsg.sendToTarget()
                return true
            }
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

    fun saveLiveTabState(tabId: Long): LiveTabSnapshot? {
        if (callbacks.isTabPrivate(tabId)) return null
        val wv = pool[tabId] ?: return null
        return TabStateStore.saveFromWebView(context, tabId, wv)
    }

    fun saveAllLiveStates(tabs: List<TabItem>): Map<Long, LiveTabSnapshot> {
        val result = mutableMapOf<Long, LiveTabSnapshot>()
        tabs.forEach { tab ->
            if (!tab.isPrivate && !tab.isHome && !tab.isSuspended) {
                val wv = pool[tab.id] ?: return@forEach
                TabStateStore.saveFromWebView(context, tab.id, wv)?.let { snap ->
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
                    return
                }
                val fallbackUrl = saved.url.ifBlank { tab.url }
                if (fallbackUrl.isNotBlank()) {
                    currentPageHosts[tab.id] = UrlSanitizer.extractHost(fallbackUrl)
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

                val launched = runCatching {
                    hostContext.startActivity(parsed)
                    true
                }.getOrDefault(false)
                if (launched) return true

                val fallbackUrl = parsed.getStringExtra("browser_fallback_url")
                if (!fallbackUrl.isNullOrBlank() && UrlSanitizer.isSafeWebUrl(fallbackUrl)) {
                    fallbackWebView?.post { fallbackWebView.loadUrl(fallbackUrl) }
                    return true
                }
                false
            } else {
                val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    hostContext.startActivity(viewIntent)
                    true
                }.getOrDefault(false)
            }
        } catch (_: Throwable) {
            false
        }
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

        private val authPathHints = listOf("/oauth", "/authorize", "/login", "/signin", "/sso")
        private val authHosts = setOf(
            "accounts.google.com",
            "appleid.apple.com",
            "login.microsoftonline.com",
            "login.live.com",
            "auth0.com"
        )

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

    fun extractTranslatableTextNodes(tabId: Long, onResult: (List<String>) -> Unit) {
        val wv = pool[tabId]
        if (wv == null) {
            onResult(emptyList())
            return
        }
        runCatching {
            wv.evaluateJavascript(PageTranslator.EXTRACT_TEXT_NODES_JS) { raw ->
                onResult(PageTranslator.decodeExtractedJsonStrings(raw))
            }
        }.onFailure {
            onResult(emptyList())
        }
    }

    fun applyTranslatedTextNodes(tabId: Long, translatedTexts: List<String>, onResult: (Int) -> Unit = {}) {
        val wv = pool[tabId]
        if (wv == null || translatedTexts.isEmpty()) {
            onResult(0)
            return
        }
        runCatching {
            wv.evaluateJavascript(PageTranslator.buildApplyTranslationsJs(translatedTexts)) { raw ->
                onResult(raw?.trim()?.toIntOrNull() ?: translatedTexts.size)
            }
        }.onFailure {
            onResult(0)
        }
    }

    fun restoreOriginalPageTranslation(tabId: Long, onResult: () -> Unit = {}) {
        val wv = pool[tabId]
        if (wv == null) {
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

    fun suspendTab(tabId: Long) {
        currentPageHosts.remove(tabId)
        tabPageReady.remove(tabId)
        lastInteractionAt.remove(tabId)
        retriedWithTunnel.remove(tabId)
        recoveryShownForTabUrl.remove(tabId)
        contextWrappers.remove(tabId)?.baseContext = context.applicationContext
        val wv = pool.remove(tabId) ?: return
        runCatching {
            wv.stopLoading()
            wv.onPause()
            applyRendererPriority(wv, isActive = false)
            (wv.parent as? android.view.ViewGroup)?.removeView(wv)
            wv.destroy()
        }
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
        if (!hasRemainingNormalTabs) {
            runCatching {
                WebStorage.getInstance().deleteAllData()
                CookieManager.getInstance().removeSessionCookies(null)
                CookieManager.getInstance().flush()
            }
        }
    }

    fun clearWebViewCaches() {
        if (pool.isNotEmpty()) {
            pool.values.forEach { wv ->
                runCatching { wv.clearCache(true) }
            }
        } else {
            runCatching {
                WebView(context.applicationContext).apply {
                    clearCache(true)
                    destroy()
                }
            }
        }
    }

    fun destroyAll() {
        val ids = pool.keys.toList()
        ids.forEach { suspendTab(it) }
    }
}
