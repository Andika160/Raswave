package com.example.core

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ui.theme.appStringsFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

data class BrowserUiState(
    val tabs: List<TabItem> = listOf(TabItem(id = 1L, title = "New Tab")),
    val activeTabId: Long = 1L,
    val closedTabStack: List<TabItem> = emptyList(),
    val currentRoute: ScreenRoute = ScreenRoute.BROWSER,
    val settings: BrowserSettings = BrowserSettings(),
    val stats: PrivacyStatsSnapshot = PrivacyStatsSnapshot(),
    val deviceMemory: DeviceMemorySnapshot = DeviceMemorySnapshot(),
    val lastDnsResult: DnsCheckResult? = null,
    val omniboxSuggestions: List<HistoryEntity> = emptyList(),
    val searchHints: List<String> = emptyList(),
    val findInPageQuery: String = "",
    val findInPageVisible: Boolean = false,
    val securityWarning: SecurityWarningState? = null,
    val statusMessage: String? = null,
    val isRefreshingFilters: Boolean = false,
    val shieldSheetVisible: Boolean = false,
    val menuSheetVisible: Boolean = false,
    val siteSettingsMap: Map<String, SiteSettingEntity> = emptyMap(),
    val sitePermissionsMap: Map<String, SitePermissionSnapshot> = emptyMap(),
    val privateSessionPermissions: Map<Long, Map<String, SitePermissionSnapshot>> = emptyMap(),
    val pendingWebPermissionPrompt: PendingWebPermissionPrompt? = null,
    val pendingAndroidPermissionGrant: PendingAndroidPermissionGrant? = null,
    val permissionDiagnosticAlert: PermissionDiagnosticAlert? = null,
    val selectedSitePermissionOrigin: String? = null,
    val protectedSiteCounts: Map<String, Int> = emptyMap(),
    val pendingDownload: PendingDownloadPrompt? = null,
    val pendingExternalAppPrompt: PendingExternalAppPrompt? = null,
    val extensions: List<BrowserExtension> = emptyList(),
    val isInstallingExtension: Boolean = false,
    val coldStartMs: Long = 0L,
    val nativeHealthSummary: NativeBridge.NativeHealthSummary? = null,
    val securityAuditSummary: NativeBridge.NativeSecurityAuditSummary? = null,
    val updateState: AppUpdateUiState = AppUpdateUiState(),
    val tabTranslations: Map<Long, TabTranslationState> = emptyMap(),
    val pendingFileChooserRequest: WebFileChooserRequest? = null,
    val pendingContextMenu: WebContextMenuRequest? = null,
    val installedReleaseChannel: ReleaseChannel? = null,
    val onboardingStep: OnboardingStep = OnboardingStep.WELCOME,
    val onboardingProgressPct: Int = OnboardingStep.WELCOME.progressPct,
    val onboardingInitialized: Boolean = false,
    val onboardingFromSettings: Boolean = false
) {
    val activeTab: TabItem
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()

    val activeTranslation: TabTranslationState
        get() = tabTranslations[activeTabId] ?: TabTranslationState(
            targetLangCode = if (settings.rememberTranslateTargetLang && settings.lastTranslateTargetLang.isNotBlank()) {
                PageTranslator.normalizeLangCode(settings.lastTranslateTargetLang)
            } else {
                PageTranslator.defaultTargetLang(settings.language)
            }
        )
}

class BrowserViewModel(application: Application) : AndroidViewModel(application), WebViewCallbacks {

    companion object {
        fun normalizeGroupName(raw: String): String {
            val trimmed = raw.trim().replace(Regex("\\s+"), " ").take(28)
            if (trimmed.isBlank() || trimmed.equals("Private", true) || trimmed.equals("All", true)) {
                return "General"
            }
            return trimmed
        }
    }

    private val app = application as com.example.RustLightApp
    private val repository = app.repository
    private val tabIdSeq = AtomicLong(10L)
    private val coldStartTimestamp = System.currentTimeMillis()

    val adBlockEngine = AdBlockEngine()
    val dohResolver = DohResolver(adBlockEngine)
    val downloadManager = AppDownloadManager(
        context = application,
        downloadDao = repository.downloadDao,
        scope = viewModelScope,
        onDownloadCompleted = { localPath, fileName, _ ->
            if (fileName.endsWith(".apk", ignoreCase = true)) {
                val detected = runCatching { AppUpdater.inspectApk(app, localPath) }.getOrNull()
                if (detected != null) {
                    _uiState.update { st ->
                        st.copy(
                            updateState = AppUpdateUiState(
                                visible = true,
                                release = detected,
                                readyApkPath = localPath,
                                statusMessage = "Raswave ${detected.tagName} APK ready"
                            )
                        )
                    }
                }
            }
        },
        isIndonesianProvider = { _uiState.value.settings.language == AppLanguage.INDONESIAN },
        lowRamModeProvider = { _uiState.value.settings.lowRamMode }
    )
    val webViewPool = WebViewPool(application, adBlockEngine, this)

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    val bookmarks = repository.bookmarks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val history = repository.history.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val downloads = repository.downloads.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val customRules = repository.customRules.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val subscriptions = repository.subscriptions.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _fullscreenView = MutableStateFlow<View?>(null)
    val fullscreenView: StateFlow<View?> = _fullscreenView.asStateFlow()
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var statsPersistJob: Job? = null
    private var filteredFlushJob: Job? = null
    private var blockedFlushJob: Job? = null
    private var idleMonitorJob: Job? = null
    private var autoDeepFreezeJob: Job? = null
    private var suggestJob: Job? = null
    private val translateJobs = mutableMapOf<Long, Job>()
    private val translateGenerations = mutableMapOf<Long, Long>()
    private val translateFallbackGenSeq = AtomicLong(1L)
    private val dynamicTranslateJobs = mutableMapOf<Long, Job>()
    private val sessionPersistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cachedCustomRules: List<String> = emptyList()
    private val pendingFilteredCount = AtomicLong(0L)
    private val intentLock = Any()
    private val pendingExternalUrls = mutableListOf<String>()

    private data class BlockedTabDelta(
        var ads: Int = 0,
        var trackers: Int = 0,
        var total: Int = 0,
        var bytes: Long = 0L
    )

    private val blockedLock = Any()
    private val pendingTabBlocked = mutableMapOf<Long, BlockedTabDelta>()
    private val pendingSiteCounts = mutableMapOf<String, Int>()
    private var pendingStatAds = 0L
    private var pendingStatTrackers = 0L
    private var pendingStatAnalytics = 0L
    private var pendingStatSocial = 0L
    private var pendingStatMiners = 0L
    private var pendingStatFp = 0L
    private var pendingStatMalv = 0L
    private var pendingStatBytes = 0L

    @Volatile
    private var isAppForeground: Boolean = true
    @Volatile
    private var lastPausedAtMs: Long = 0L
    @Volatile
    private var nonBrowsingSinceMs: Long = 0L
    @Volatile
    private var scheduledAutoFreezeDelayMs: Long = 0L
    @Volatile
    internal var autoDeepFreezeDelayOverrideMs: Long? = null
    @Volatile
    private var coldStartCompleted: Boolean = false
    @Volatile
    private var lastUpdateCheckEpochSecs: Long = 0L
    @Volatile
    private var lastMaintenanceMs: Long = 0L
    @Volatile
    private var releaseChannelFetchedThisSession: Boolean = false
    @Volatile
    private var currentDeepFreezeState: DeepFreezeState = DeepFreezeState.DEEP_FROZEN
    @Volatile
    private var currentDeepFreezeReason: String = "initial_idle"
    private val popupParents = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    fun isIdleMonitorRunning(): Boolean = idleMonitorJob?.isActive == true

    fun isAutoDeepFreezeScheduled(): Boolean = autoDeepFreezeJob?.isActive == true

    fun currentDeepFreezeState(): DeepFreezeState = currentDeepFreezeState

    init {
        viewModelScope.launch {
            val storedOnboardingCompleted = repository.loadOnboardingCompleted()
            val hasExistingUserData = if (storedOnboardingCompleted) true else repository.hasExistingUserData()
            val shouldShowOnboarding = OnboardingManager.shouldShowOnboarding(
                completed = storedOnboardingCompleted,
                hasExistingUserData = hasExistingUserData,
                forceRestart = false
            )
            if (!shouldShowOnboarding && !storedOnboardingCompleted && hasExistingUserData) {
                repository.saveOnboardingCompleted(true)
            }

            val settings = repository.loadSettings()
            val stats = repository.loadStats()
            val cachedReleaseChannel = repository.loadInstalledReleaseChannel(com.example.BuildConfig.VERSION_NAME)
            repository.ensureDefaultSubscriptions()

            val rulesStartMs = System.currentTimeMillis()
            val baseRules = repository.loadBundledFilterRules()
            adBlockEngine.clearAllAndReload(baseRules, emptyList())
            val rulesLoadMs = (System.currentTimeMillis() - rulesStartMs).coerceAtLeast(0L)

            val savedPair = if (settings.restoreTabsOnStartup) {
                repository.loadSavedTabs()
            } else {
                emptyList<TabItem>() to null
            }
            val restoredTabs = savedPair.first
            val restoredActiveId = savedPair.second
            if (restoredTabs.isNotEmpty()) {
                val maxId = restoredTabs.maxOf { it.id }
                if (maxId >= tabIdSeq.get()) tabIdSeq.set(maxId + 1L)
            }

            val loadedExtensions = ExtensionEngine.loadAll(app)
            DohWebTunnel.configure(settings)

            val (initialTabs, initialActiveId, hadPendingExternal) = synchronized(intentLock) {
                coldStartCompleted = true
                val queuedUrls = if (pendingExternalUrls.isNotEmpty()) {
                    pendingExternalUrls.toList().also { pendingExternalUrls.clear() }
                } else {
                    emptyList()
                }
                val externalTabs = queuedUrls.map { extUrl ->
                    val newId = tabIdSeq.incrementAndGet()
                    webViewPool.setPendingRestoreMode(newId, useSavedState = false)
                    TabStateStore.delete(app, newId)
                    TabItem(
                        id = newId,
                        url = extUrl,
                        title = UrlSanitizer.extractHost(extUrl).ifBlank { extUrl },
                        isPrivate = false,
                        groupName = "General",
                        isSuspended = false,
                        isLoading = true,
                        loadProgress = 10,
                        lastActiveAt = System.currentTimeMillis(),
                        isHttps = extUrl.startsWith("https://", true)
                    )
                }
                val baseTabs = when {
                    restoredTabs.isNotEmpty() -> restoredTabs + externalTabs
                    externalTabs.isNotEmpty() -> externalTabs
                    else -> listOf(TabItem(id = tabIdSeq.incrementAndGet(), title = "New Tab"))
                }
                val activeId = when {
                    externalTabs.isNotEmpty() -> externalTabs.last().id
                    restoredTabs.isNotEmpty() -> restoredActiveId ?: restoredTabs.first().id
                    else -> baseTabs.first().id
                }
                Triple(baseTabs, activeId, externalTabs.isNotEmpty())
            }
            TabStateStore.pruneExcept(app, initialTabs.map { it.id }.toSet())

            val elapsed = (System.currentTimeMillis() - coldStartTimestamp).coerceAtLeast(1L)
            NativeBridge.recordStartupMetric(elapsedMs = elapsed, rulesLoadMs = rulesLoadMs, isCold = true)

            val initialDecision = MemorySaverManager.evaluateDeepFreeze(
                tabs = initialTabs,
                activeTabId = initialActiveId,
                isForeground = isAppForeground,
                pressureLevel = MemoryPressureLevel.NORMAL,
                activeWebViewCount = webViewPool.activeCount(),
                idleSecs = 0L,
                forceDeepFreeze = false,
                protectPinnedAndDirty = true,
                isActivelyBrowsing = isAppForeground && initialTabs.firstOrNull { it.id == initialActiveId }?.let { !it.isHome && !it.isSuspended } == true,
                autoFreezeEnabled = settings.autoDeepFreezeEnabled,
                autoFreezeDelaySecs = settings.autoDeepFreezeDelaySecs
            )
            currentDeepFreezeState = initialDecision.state
            currentDeepFreezeReason = initialDecision.reason
            if (initialDecision.shouldTrimBitmaps) {
                VisualCache.enterDeepFreezeCleanup()
            }

            val initialMemory = MemorySaverManager.snapshot(
                context = app,
                tabs = initialTabs,
                activeWebViewCount = webViewPool.activeCount(),
                deepFreezeState = currentDeepFreezeState,
                deepFreezeReason = currentDeepFreezeReason
            )
            val initialRoute = if (shouldShowOnboarding && !hadPendingExternal) {
                ScreenRoute.ONBOARDING
            } else {
                ScreenRoute.BROWSER
            }
            if (shouldShowOnboarding && hadPendingExternal && !storedOnboardingCompleted) {
                repository.saveOnboardingCompleted(true)
            }
            _uiState.update {
                it.copy(
                    tabs = initialTabs,
                    activeTabId = initialActiveId,
                    currentRoute = initialRoute,
                    settings = settings,
                    stats = stats.copy(loadedRuleCount = adBlockEngine.loadedRuleCount),
                    deviceMemory = initialMemory,
                    extensions = loadedExtensions,
                    coldStartMs = elapsed,
                    installedReleaseChannel = cachedReleaseChannel,
                    onboardingStep = OnboardingStep.WELCOME,
                    onboardingProgressPct = OnboardingStep.WELCOME.progressPct,
                    onboardingInitialized = true,
                    onboardingFromSettings = false
                )
            }
            refreshInstalledReleaseChannelIfNeeded()
            if (hadPendingExternal) {
                persistNormalTabs()
            }

            // Start foreground idle monitor only when at least one non-home live web tab exists
            if (isAppForeground && !initialDecision.shouldPauseIdleJobs && initialTabs.any { !it.isHome && !it.isSuspended }) {
                startIdleMonitor()
            }
            rescheduleAutoDeepFreezeIfNeeded()

            // Defer background GitHub update check when active tab is loading, during onboarding, cold paint, or checked recently
            launch {
                if (_uiState.value.currentRoute == ScreenRoute.ONBOARDING) return@launch
                val nowSecs = System.currentTimeMillis() / 1000L
                val persistedLastCheck = repository.loadLastUpdateCheckEpochSecs()
                if (persistedLastCheck > lastUpdateCheckEpochSecs) {
                    lastUpdateCheckEpochSecs = persistedLastCheck
                }
                val isPageLoading = _uiState.value.tabs.any { it.isLoading }
                val power = withContext(Dispatchers.IO) { DevicePowerTelemetry.read(app) }
                val idlePrecheck = DevicePowerTelemetry.evaluateMaintenancePlan(
                    power = power,
                    pressureCode = if (initialMemory.isLowMemory) "CRITICAL" else "NORMAL",
                    cacheUsedBytes = (initialMemory.webViewCacheMb * 1024.0 * 1024.0).toLong(),
                    faviconDirBytes = withContext(Dispatchers.IO) { VisualCache.faviconDiskBytes(app) },
                    budgetMb = settings.memoryMode.autoClearCacheMb,
                    isForeground = isAppForeground
                )
                if (!idlePrecheck.runFilterSync) return@launch

                val schedule = NativeBridge.evaluateTaskSchedule(
                    taskId = "github_update",
                    priority = 2,
                    isForeground = isAppForeground,
                    isPageLoading = isPageLoading,
                    pressureLevelCode = if (initialMemory.isLowMemory) "CRITICAL" else "NORMAL",
                    nowEpochSecs = nowSecs,
                    lastRunEpochSecs = lastUpdateCheckEpochSecs,
                    minIntervalSecs = 1800L
                )
                when (schedule?.action) {
                    NativeBridge.TaskAction.SKIP -> return@launch
                    NativeBridge.TaskAction.DEFER -> delay(schedule.deferMs.coerceIn(1000L, 6000L))
                    else -> {
                        if (lastUpdateCheckEpochSecs > 0L && (nowSecs - lastUpdateCheckEpochSecs) in 0L..1799L) {
                            return@launch
                        }
                        delay(1200L)
                    }
                }
                val checkedAt = System.currentTimeMillis() / 1000L
                lastUpdateCheckEpochSecs = checkedAt
                repository.saveLastUpdateCheckEpochSecs(checkedAt)
                val check = AppUpdater.checkGithubLatestRelease(
                    currentVersionCode = com.example.BuildConfig.VERSION_CODE,
                    includeBeta = _uiState.value.settings.betaUpdatesEnabled
                )
                if (check is GithubReleaseCheckResult.UpdateAvailable) {
                    _uiState.update { st ->
                        st.copy(
                            updateState = AppUpdateUiState(
                                visible = true,
                                release = check.release
                            )
                        )
                    }
                }
            }

            // Observe site settings and keep whitelist synced with AdBlockEngine
            launch {
                repository.siteSettings.collect { rows ->
                    val map = rows.associateBy { it.host }
                    _uiState.update { it.copy(siteSettingsMap = map) }
                    rows.forEach { adBlockEngine.setWhitelisted(it.host, !it.shieldsEnabled) }
                }
            }

            // Observe per-origin site permissions
            launch {
                repository.sitePermissions.collect { rows ->
                    val map = rows.mapNotNull { entity ->
                        val canonical = SitePermissionOriginValidator.canonicalize(entity.origin) ?: return@mapNotNull null
                        canonical.origin to entity.toSnapshot().copy(
                            origin = canonical.origin,
                            host = canonical.host
                        )
                    }.toMap()
                    _uiState.update { it.copy(sitePermissionsMap = map) }
                }
            }

            // Observe custom filter rules
            launch {
                repository.customRules.collect { rows ->
                    cachedCustomRules = rows.filter { it.enabled }.map { it.rule }
                    val added = adBlockEngine.addCustomRules(cachedCustomRules)
                    _uiState.update {
                        it.copy(stats = it.stats.copy(loadedRuleCount = adBlockEngine.loadedRuleCount))
                    }
                    if (added > 0) {
                        val active = _uiState.value.activeTab
                        webViewPool.getExisting(active.id)?.reload()
                    }
                }
            }
        }
    }

    fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        val openRoute = intent.getStringExtra("open_route")
        if (openRoute == ScreenRoute.DOWNLOADS.name) {
            navigateTo(ScreenRoute.DOWNLOADS)
            return
        }
        val data = intent.dataString?.trim() ?: return
        if (intent.action == Intent.ACTION_VIEW && (data.startsWith("http://", true) || data.startsWith("https://", true))) {
            val sanitized = UrlSanitizer.stripTrackingParams(data).first
            if (!UrlSanitizer.isSafeWebUrl(sanitized)) return
            val host = UrlSanitizer.extractHost(sanitized)
            if (host.isNotBlank() && adBlockEngine.isKnownThreatDomain(host)) {
                _uiState.update {
                    it.copy(
                        securityWarning = SecurityWarningState(
                            url = sanitized,
                            host = host,
                            reason = "Blocked locally by Raswave Malvertising / Crypto-Miner list.",
                            isCertificateError = false
                        )
                    )
                }
                return
            }
            val finalUrl = if (_uiState.value.settings.httpsFirst && sanitized.startsWith("http://", true)) {
                UrlSanitizer.upgradeToHttps(sanitized)
            } else {
                sanitized
            }
            synchronized(intentLock) {
                if (!coldStartCompleted) {
                    pendingExternalUrls.add(finalUrl)
                    return
                }
            }
            createNewTab(url = finalUrl, isPrivate = false)
        }
    }

    fun navigateTo(route: ScreenRoute) {
        if (route == ScreenRoute.TABS) {
            val active = _uiState.value.activeTab
            if (!active.isHome && !active.isSuspended && !active.isPrivate) {
                webViewPool.captureThumbnail(active.id)
                webViewPool.saveLiveTabState(active.id)
            }
        }
        _uiState.update {
            it.copy(
                currentRoute = route,
                menuSheetVisible = false,
                shieldSheetVisible = false
            )
        }
        if (route == ScreenRoute.MEMORY || route == ScreenRoute.PRIVACY || route == ScreenRoute.ABOUT || route == ScreenRoute.SETTINGS) {
            refreshMemorySnapshot()
        }
        if (route == ScreenRoute.ABOUT) {
            refreshInstalledReleaseChannelIfNeeded()
        }
        rescheduleAutoDeepFreezeIfNeeded()
    }

    // ---------- First Launch Onboarding Actions ----------

    fun restartOnboarding() {
        val decision = OnboardingManager.evaluateTransition(_uiState.value.onboardingStep, OnboardingAction.RESTART)
        _uiState.update {
            it.copy(
                currentRoute = ScreenRoute.ONBOARDING,
                onboardingStep = decision.nextStep,
                onboardingProgressPct = decision.progressPct,
                onboardingInitialized = true,
                onboardingFromSettings = true,
                menuSheetVisible = false,
                shieldSheetVisible = false
            )
        }
        rescheduleAutoDeepFreezeIfNeeded()
    }

    fun onboardingNext() {
        val st = _uiState.value
        val decision = OnboardingManager.evaluateTransition(st.onboardingStep, OnboardingAction.NEXT)
        applyOnboardingDecision(decision)
    }

    fun onboardingBack() {
        val st = _uiState.value
        if (st.onboardingStep == OnboardingStep.WELCOME && st.onboardingFromSettings) {
            _uiState.update {
                it.copy(
                    currentRoute = ScreenRoute.SETTINGS,
                    onboardingFromSettings = false
                )
            }
            rescheduleAutoDeepFreezeIfNeeded()
            return
        }
        val decision = OnboardingManager.evaluateTransition(st.onboardingStep, OnboardingAction.BACK)
        applyOnboardingDecision(decision)
    }

    fun onboardingSkip() {
        val st = _uiState.value
        val decision = OnboardingManager.evaluateTransition(st.onboardingStep, OnboardingAction.SKIP)
        applyOnboardingDecision(decision)
    }

    fun onboardingGoToStep(step: OnboardingStep) {
        _uiState.update {
            it.copy(
                onboardingStep = step,
                onboardingProgressPct = step.progressPct
            )
        }
    }

    fun onboardingSelectSearchEngine(engine: SearchEngine) {
        val (normalized, _) = OnboardingManager.validateChoices(engine, _uiState.value.settings.themeMode)
        updateSettings { it.copy(searchEngine = normalized) }
    }

    fun onboardingSelectTheme(mode: ThemeMode) {
        val (_, normalized) = OnboardingManager.validateChoices(_uiState.value.settings.searchEngine, mode)
        updateSettings { it.copy(themeMode = normalized) }
    }

    fun completeOnboarding() {
        val decision = OnboardingManager.evaluateTransition(_uiState.value.onboardingStep, OnboardingAction.COMPLETE)
        applyOnboardingDecision(decision)
    }

    private fun applyOnboardingDecision(decision: OnboardingDecision) {
        if (decision.shouldExit) {
            val st = _uiState.value
            val (normalizedEngine, normalizedTheme) = OnboardingManager.validateChoices(
                st.settings.searchEngine,
                st.settings.themeMode
            )
            val normalizedSettings = st.settings.copy(
                searchEngine = normalizedEngine,
                themeMode = normalizedTheme
            )
            _uiState.update {
                it.copy(
                    settings = normalizedSettings,
                    currentRoute = ScreenRoute.BROWSER,
                    onboardingStep = OnboardingStep.READY,
                    onboardingProgressPct = 100,
                    onboardingInitialized = true,
                    onboardingFromSettings = false
                )
            }
            viewModelScope.launch {
                repository.saveSettings(normalizedSettings)
                if (decision.markCompleted) {
                    repository.saveOnboardingCompleted(true)
                }
            }
            rescheduleAutoDeepFreezeIfNeeded()
        } else {
            _uiState.update {
                it.copy(
                    onboardingStep = decision.nextStep,
                    onboardingProgressPct = decision.progressPct
                )
            }
        }
    }

    private fun refreshInstalledReleaseChannelIfNeeded() {
        if (releaseChannelFetchedThisSession) return
        viewModelScope.launch {
            val versionName = com.example.BuildConfig.VERSION_NAME
            val fetched = AppUpdater.fetchReleaseChannelForVersion(versionName) ?: return@launch
            releaseChannelFetchedThisSession = true
            repository.saveInstalledReleaseChannel(versionName, fetched)
            _uiState.update { it.copy(installedReleaseChannel = fetched) }
        }
    }

    fun setMenuSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(menuSheetVisible = visible) }
    }

    fun setShieldSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(shieldSheetVisible = visible) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun dismissSecurityWarning() {
        val warning = _uiState.value.securityWarning
        _uiState.update { it.copy(securityWarning = null) }
        if (warning != null) {
            val active = _uiState.value.activeTab
            webViewPool.getExisting(active.id)?.stopLoading()
            val warnedHost = UrlSanitizer.normalizeHost(warning.host)
            val activeHost = UrlSanitizer.normalizeHost(UrlSanitizer.extractHost(active.url))
            if (!active.isHome && (active.url == warning.url || (warnedHost.isNotBlank() && activeHost == warnedHost))) {
                if (active.isLoading) {
                    replaceTab(active.copy(isLoading = false, loadProgress = 0))
                }
                goBack()
            } else if (active.isLoading) {
                replaceTab(active.copy(isLoading = false, loadProgress = 0))
            }
        }
    }

    fun proceedAnywayFromSecurityWarning() {
        val warning = _uiState.value.securityWarning ?: return
        _uiState.update { it.copy(securityWarning = null) }
        if (warning.isCertificateError) return
        val host = warning.host.ifBlank { UrlSanitizer.extractHost(warning.url) }
        if (host.isNotBlank()) {
            adBlockEngine.allowThreatDomainOnce(host)
        }
        if (UrlSanitizer.isSafeWebUrl(warning.url)) {
            loadUrlInActiveTab(warning.url)
        }
    }

    fun updateOmniboxQuery(query: String) {
        val trimmed = query.trim()
        viewModelScope.launch {
            val matches = if (trimmed.length >= 2) {
                repository.searchHistory(trimmed)
            } else {
                emptyList()
            }
            _uiState.update { it.copy(omniboxSuggestions = matches) }
        }

        suggestJob?.cancel()
        val settings = _uiState.value.settings
        val looksLikeFullUrl = trimmed.startsWith("http://", true) ||
            trimmed.startsWith("https://", true) ||
            (!trimmed.contains(' ') && trimmed.contains('.'))
        if (trimmed.length < 2 || looksLikeFullUrl || !settings.searchSuggestionsEnabled || settings.dataSaverEnabled) {
            _uiState.update { it.copy(searchHints = emptyList()) }
            return
        }
        val engine = settings.searchEngine
        val dohEnabled = settings.dohEnabled
        val dohProvider = settings.dohProvider
        val customDohEndpoint = settings.customDohEndpoint
        suggestJob = viewModelScope.launch {
            delay(220L)
            val hints = SearchSuggestionClient.fetch(
                query = trimmed,
                engine = engine,
                dohEnabled = dohEnabled,
                dohProvider = dohProvider,
                customDohEndpoint = customDohEndpoint
            )
            _uiState.update { it.copy(searchHints = hints) }
        }
    }

    fun clearSuggestions() {
        suggestJob?.cancel()
        _uiState.update { it.copy(omniboxSuggestions = emptyList(), searchHints = emptyList()) }
    }

    fun submitOmnibox(input: String) {
        val settings = _uiState.value.settings
        val resolved = UrlSanitizer.resolveUserInput(input, settings.searchEngine, settings.httpsFirst)
        if (resolved.isBlank()) return
        clearSuggestions()
        loadUrlInActiveTab(resolved)
    }

    fun loadUrlInActiveTab(url: String) {
        val current = _uiState.value.activeTab
        val host = UrlSanitizer.extractHost(url)

        if (adBlockEngine.isKnownThreatDomain(host)) {
            _uiState.update {
                it.copy(
                    securityWarning = SecurityWarningState(
                        url = url,
                        host = host,
                        reason = "Blocked locally by Raswave Malvertising / Crypto-Miner list.",
                        isCertificateError = false
                    )
                )
            }
            return
        }

        val updated = current.copy(
            url = url,
            title = host.ifBlank { url },
            isSuspended = false,
            isLoading = true,
            loadProgress = 10,
            lastActiveAt = System.currentTimeMillis(),
            isHttps = url.startsWith("https://", true),
            hasTlsError = false,
            hasUnsavedForm = false,
            blockedAds = 0,
            blockedTrackers = 0,
            blockedRequests = 0,
            estimatedBytesSaved = 0L,
            isReaderMode = false
        )
        webViewPool.setPendingRestoreMode(updated.id, useSavedState = false)
        TabStateStore.delete(app, updated.id)
        clearTranslationForTab(updated.id)
        currentDeepFreezeState = DeepFreezeState.ACTIVE
        currentDeepFreezeReason = "active_navigation"
        replaceTab(updated)
        _uiState.update { it.copy(currentRoute = ScreenRoute.BROWSER) }
        if (webViewPool.getExisting(updated.id) != null) {
            webViewPool.loadUrl(updated, url)
        }
        if (isAppForeground && idleMonitorJob?.isActive != true) {
            startIdleMonitor()
        }
        enforceMemoryPolicy()
        rescheduleAutoDeepFreezeIfNeeded()
        persistNormalTabs()

        // Asynchronous DoH verification (non-blocking for fast first paint)
        viewModelScope.launch {
            val result = dohResolver.resolveHost(host, _uiState.value.settings)
            _uiState.update {
                it.copy(
                    lastDnsResult = result,
                    stats = it.stats.copy(
                        dnsQueries = dohResolver.totalQueries.get(),
                        dnsBlocked = dohResolver.totalBlocked.get(),
                        dnsCacheHits = dohResolver.cacheHits.get()
                    )
                )
            }
            if (result.blocked) {
                webViewPool.getExisting(updated.id)?.stopLoading()
                _uiState.update {
                    it.copy(
                        securityWarning = SecurityWarningState(
                            url = url,
                            host = host,
                            reason = result.statusNote,
                            isCertificateError = false
                        )
                    )
                }
            }
        }
    }

    fun createNewTab(
        url: String = "",
        isPrivate: Boolean = false,
        groupName: String = "General",
        parentTabId: Long? = null
    ) {
        val prevActive = _uiState.value.activeTab
        if (!prevActive.isHome && !prevActive.isSuspended) {
            webViewPool.probeTabUnsavedOrPlayingState(prevActive.id) { busy ->
                setTabUnsavedForm(prevActive.id, busy)
            }
        }
        val newTab = TabItem(
            id = tabIdSeq.incrementAndGet(),
            url = url,
            title = if (url.isBlank()) (if (isPrivate) "Private Tab" else "New Tab") else UrlSanitizer.extractHost(url),
            isPrivate = isPrivate,
            groupName = if (isPrivate) "Private" else groupName,
            lastActiveAt = System.currentTimeMillis(),
            isHttps = url.startsWith("https://", true),
            isLoading = url.isNotBlank(),
            loadProgress = if (url.isNotBlank()) 10 else 0,
            parentTabId = parentTabId
        )
        if (url.isNotBlank()) {
            webViewPool.setPendingRestoreMode(newTab.id, useSavedState = false)
            TabStateStore.delete(app, newTab.id)
            currentDeepFreezeState = DeepFreezeState.ACTIVE
            currentDeepFreezeReason = "new_web_tab"
            if (isAppForeground && idleMonitorJob?.isActive != true) {
                startIdleMonitor()
            }
        }
        _uiState.update {
            it.copy(
                tabs = it.tabs + newTab,
                activeTabId = newTab.id,
                currentRoute = ScreenRoute.BROWSER,
                menuSheetVisible = false
            )
        }
        enforceMemoryPolicy()
        persistNormalTabs()
    }

    fun selectTab(tabId: Long) {
        val prevId = _uiState.value.activeTabId
        if (prevId != tabId) {
            webViewPool.saveLiveTabState(prevId)
            webViewPool.probeTabUnsavedOrPlayingState(prevId) { busy ->
                setTabUnsavedForm(prevId, busy)
            }
        }
        val target = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (target.isSuspended) {
            webViewPool.setPendingRestoreMode(tabId, useSavedState = true)
        }
        val restored = target.copy(isSuspended = false, lastActiveAt = System.currentTimeMillis())
        if (!restored.isHome) {
            currentDeepFreezeState = if (target.isSuspended) DeepFreezeState.RESTORING else DeepFreezeState.ACTIVE
            currentDeepFreezeReason = if (target.isSuspended) "restoring_frozen_tab" else "foreground_active"
            if (isAppForeground && idleMonitorJob?.isActive != true) {
                startIdleMonitor()
            }
        }
        replaceTab(restored)
        _uiState.update { it.copy(activeTabId = tabId, currentRoute = ScreenRoute.BROWSER) }
        webViewPool.syncActiveWebView(tabId)
        enforceMemoryPolicy()
    }

    fun continueActiveTab() {
        val tab = _uiState.value.activeTab
        if (tab.url.isBlank()) return
        webViewPool.setPendingRestoreMode(tab.id, useSavedState = true)
        currentDeepFreezeState = DeepFreezeState.RESTORING
        currentDeepFreezeReason = "restoring_frozen_tab"
        if (isAppForeground && idleMonitorJob?.isActive != true) {
            startIdleMonitor()
        }
        replaceTab(tab.copy(isSuspended = false, isLoading = true, loadProgress = 15, lastActiveAt = System.currentTimeMillis()))
        rescheduleAutoDeepFreezeIfNeeded()
        refreshMemorySnapshot()
    }

    fun reloadSuspendedTab() {
        val tab = _uiState.value.activeTab
        if (tab.url.isBlank()) return
        webViewPool.setPendingRestoreMode(tab.id, useSavedState = false)
        currentDeepFreezeState = DeepFreezeState.RESTORING
        currentDeepFreezeReason = "reloading_frozen_tab"
        if (isAppForeground && idleMonitorJob?.isActive != true) {
            startIdleMonitor()
        }
        replaceTab(tab.copy(isSuspended = false, isLoading = true, loadProgress = 10, lastActiveAt = System.currentTimeMillis()))
        rescheduleAutoDeepFreezeIfNeeded()
        refreshMemorySnapshot()
    }

    fun resumeActiveTab() = continueActiveTab()

    fun duplicateTab(tabId: Long) {
        val source = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        createNewTab(url = source.url, isPrivate = source.isPrivate, groupName = source.groupName)
    }

    fun togglePinTab(tabId: Long) {
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        replaceTab(tab.copy(isPinned = !tab.isPinned))
        persistNormalTabs()
    }

    fun moveTabToGroup(tabId: Long, targetGroupName: String) {
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.isPrivate) return
        val normalized = normalizeGroupName(targetGroupName)
        if (tab.groupName == normalized) return
        replaceTab(tab.copy(groupName = normalized))
        persistNormalTabs()
    }

    fun renameTabGroup(oldName: String, newName: String) {
        val cleanOld = oldName.trim()
        if (cleanOld.isBlank() || cleanOld.equals("Private", true) || cleanOld.equals("All", true)) return
        val normalizedNew = normalizeGroupName(newName)
        if (cleanOld == normalizedNew) return
        var changed = false
        _uiState.update { st ->
            val updatedTabs = st.tabs.map { tab ->
                if (!tab.isPrivate && tab.groupName.ifBlank { "General" } == cleanOld) {
                    changed = true
                    tab.copy(groupName = normalizedNew)
                } else tab
            }
            if (changed) st.copy(tabs = updatedTabs) else st
        }
        if (changed) {
            persistNormalTabs()
        }
    }

    fun createNewTabInGroup(groupName: String) {
        createNewTab(isPrivate = false, groupName = normalizeGroupName(groupName))
    }

    fun suspendTab(tabId: Long) {
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.isHome || tab.isPinned) return
        clearTranslationForTab(tabId)
        if (!tab.isPrivate) {
            val saved = webViewPool.saveLiveTabState(tabId)
            if (saved == null && tab.url.isNotBlank()) {
                TabStateStore.saveMetadataFallback(app, tabId, tab.url)
            }
            webViewPool.captureThumbnail(tabId)
        }
        webViewPool.suspendTab(tabId)
        replaceTab(tab.copy(isSuspended = true, isLoading = false, loadProgress = 0))
        syncDeepFreezeAfterMutation()
        refreshMemorySnapshot()
    }

    fun closeTab(tabId: Long) {
        val state = _uiState.value
        val target = state.tabs.firstOrNull { it.id == tabId } ?: return
        clearTranslationForTab(tabId)
        webViewPool.cancelPendingPermissionsForTab(tabId)
        synchronized(blockedLock) { pendingTabBlocked.remove(tabId) }
        VisualCache.removeThumbnail(tabId)
        TabStateStore.delete(app, tabId)
        webViewPool.suspendTab(tabId)

        val remaining = state.tabs.filterNot { it.id == tabId }
        val newClosed = if (!target.isPrivate && !target.isHome) {
            (listOf(target) + state.closedTabStack).take(15)
        } else {
            state.closedTabStack
        }

        if (target.isPrivate && remaining.none { it.isPrivate }) {
            webViewPool.destroyAllPrivate(
                privateTabIds = setOf(tabId),
                hasRemainingNormalTabs = remaining.any { !it.isPrivate }
            )
        }

        val preferredParent = popupParents.remove(tabId)
        popupParents.entries.removeIf { it.value == tabId }
        if (remaining.isEmpty()) {
            val replacement = TabItem(id = tabIdSeq.incrementAndGet(), title = "New Tab")
            _uiState.update {
                it.copy(
                    tabs = listOf(replacement),
                    activeTabId = replacement.id,
                    closedTabStack = newClosed,
                    privateSessionPermissions = it.privateSessionPermissions - tabId,
                    pendingWebPermissionPrompt = it.pendingWebPermissionPrompt?.takeUnless { p -> p.tabId == tabId },
                    pendingAndroidPermissionGrant = it.pendingAndroidPermissionGrant?.takeUnless { p -> p.tabId == tabId },
                    pendingExternalAppPrompt = it.pendingExternalAppPrompt?.takeUnless { p -> p.tabId == tabId }
                )
            }
        } else {
            val nextActive = if (state.activeTabId == tabId) {
                if (preferredParent != null && remaining.any { it.id == preferredParent }) {
                    preferredParent
                } else {
                    remaining.last().id
                }
            } else {
                state.activeTabId
            }
            _uiState.update {
                it.copy(
                    tabs = remaining,
                    activeTabId = nextActive,
                    closedTabStack = newClosed,
                    privateSessionPermissions = it.privateSessionPermissions - tabId,
                    pendingWebPermissionPrompt = it.pendingWebPermissionPrompt?.takeUnless { p -> p.tabId == tabId },
                    pendingAndroidPermissionGrant = it.pendingAndroidPermissionGrant?.takeUnless { p -> p.tabId == tabId },
                    pendingExternalAppPrompt = it.pendingExternalAppPrompt?.takeUnless { p -> p.tabId == tabId }
                )
            }
        }
        persistNormalTabs()
        syncDeepFreezeAfterMutation()
        refreshMemorySnapshot()
    }

    fun restoreLastClosedTab() {
        val stack = _uiState.value.closedTabStack
        if (stack.isEmpty()) return
        val item = stack.first()
        _uiState.update { it.copy(closedTabStack = stack.drop(1)) }
        createNewTab(url = item.url, isPrivate = false, groupName = item.groupName)
    }

    fun restoreClosedTabById(tabId: Long) {
        val stack = _uiState.value.closedTabStack
        val target = stack.firstOrNull { it.id == tabId } ?: return
        _uiState.update { it.copy(closedTabStack = stack.filterNot { tab -> tab.id == tabId }) }
        createNewTab(url = target.url, isPrivate = false, groupName = target.groupName)
    }

    fun closeAllTabs(privateOnly: Boolean = false) {
        val state = _uiState.value
        val toClose = if (privateOnly) state.tabs.filter { it.isPrivate } else state.tabs
        val closedIds = toClose.map { it.id }.toSet()
        val privateIds = toClose.filter { it.isPrivate }.map { it.id }.toSet()
        synchronized(blockedLock) {
            toClose.forEach { pendingTabBlocked.remove(it.id) }
        }
        toClose.forEach {
            clearTranslationForTab(it.id)
            webViewPool.cancelPendingPermissionsForTab(it.id)
            VisualCache.removeThumbnail(it.id)
            if (privateOnly) TabStateStore.delete(app, it.id)
            webViewPool.suspendTab(it.id)
        }
        if (!privateOnly) {
            popupParents.clear()
            TabStateStore.clearAll(app)
        } else if (privateIds.isNotEmpty()) {
            popupParents.entries.removeIf { it.key in privateIds || it.value in privateIds }
        }
        val kept = if (privateOnly) state.tabs.filterNot { it.isPrivate } else emptyList()
        if (privateIds.isNotEmpty()) {
            webViewPool.destroyAllPrivate(privateIds, hasRemainingNormalTabs = kept.isNotEmpty())
        }

        val finalTabs = kept.ifEmpty { listOf(TabItem(id = tabIdSeq.incrementAndGet(), title = "New Tab")) }
        _uiState.update {
            it.copy(
                tabs = finalTabs,
                activeTabId = finalTabs.last().id,
                currentRoute = ScreenRoute.BROWSER,
                privateSessionPermissions = if (privateOnly) {
                    it.privateSessionPermissions - privateIds
                } else {
                    emptyMap()
                },
                pendingWebPermissionPrompt = it.pendingWebPermissionPrompt?.takeUnless { p -> p.tabId in closedIds },
                pendingAndroidPermissionGrant = it.pendingAndroidPermissionGrant?.takeUnless { p -> p.tabId in closedIds }
            )
        }
        persistNormalTabs()
        syncDeepFreezeAfterMutation()
        refreshMemorySnapshot()
    }

    fun exitPrivateMode() {
        val state = _uiState.value
        val privateTabs = state.tabs.filter { it.isPrivate }
        val privateIds = privateTabs.map { it.id }.toSet()
        synchronized(blockedLock) {
            privateIds.forEach { pendingTabBlocked.remove(it) }
        }
        privateTabs.forEach {
            clearTranslationForTab(it.id)
            webViewPool.cancelPendingPermissionsForTab(it.id)
            VisualCache.removeThumbnail(it.id)
            TabStateStore.delete(app, it.id)
            webViewPool.suspendTab(it.id)
        }
        val kept = state.tabs.filterNot { it.isPrivate }
        if (privateIds.isNotEmpty()) {
            webViewPool.destroyAllPrivate(privateIds, hasRemainingNormalTabs = kept.isNotEmpty())
        }

        val finalTabs = kept.ifEmpty { listOf(TabItem(id = tabIdSeq.incrementAndGet(), title = "New Tab")) }
        val nextActive = finalTabs.maxByOrNull { it.lastActiveAt }?.id ?: finalTabs.last().id
        _uiState.update {
            it.copy(
                tabs = finalTabs,
                activeTabId = nextActive,
                currentRoute = ScreenRoute.BROWSER,
                menuSheetVisible = false,
                privateSessionPermissions = it.privateSessionPermissions - privateIds,
                pendingWebPermissionPrompt = it.pendingWebPermissionPrompt?.takeUnless { p -> p.tabId in privateIds },
                pendingAndroidPermissionGrant = it.pendingAndroidPermissionGrant?.takeUnless { p -> p.tabId in privateIds },
                statusMessage = "Private Mode off · Session cleared"
            )
        }
        persistNormalTabs()
        syncDeepFreezeAfterMutation()
        refreshMemorySnapshot()
    }

    fun togglePrivateMode() {
        if (_uiState.value.activeTab.isPrivate) {
            exitPrivateMode()
        } else {
            createNewTab(isPrivate = true)
        }
    }

    fun goBack() {
        val state = _uiState.value
        val tab = state.activeTab
        val wv = webViewPool.getExisting(tab.id)
        if (wv?.canGoBack() == true) {
            wv.goBack()
            return
        }
        val parentId = tab.parentTabId
        if (parentId != null && state.tabs.any { it.id == parentId }) {
            closeTab(tab.id)
            selectTab(parentId)
            return
        }
        if (!tab.isHome) {
            clearTranslationForTab(tab.id)
            VisualCache.removeThumbnail(tab.id)
            TabStateStore.delete(app, tab.id)
            webViewPool.suspendTab(tab.id)
            replaceTab(
                tab.copy(
                    url = "",
                    title = if (tab.isPrivate) "Private Tab" else "New Tab",
                    canGoBack = false,
                    canGoForward = false,
                    isLoading = false,
                    isSuspended = false,
                    isHttps = false,
                    blockedAds = 0,
                    blockedTrackers = 0,
                    blockedRequests = 0,
                    estimatedBytesSaved = 0L,
                    isReaderMode = false,
                    parentTabId = null
                )
            )
            persistNormalTabs()
            syncDeepFreezeAfterMutation()
            refreshMemorySnapshot()
        }
    }

    fun goForward() {
        webViewPool.getExisting(_uiState.value.activeTabId)?.goForward()
    }

    fun goHome() {
        val tab = _uiState.value.activeTab
        clearTranslationForTab(tab.id)
        if (_uiState.value.findInPageVisible) {
            webViewPool.getExisting(tab.id)?.clearMatches()
        }
        val custom = _uiState.value.settings.customHomepage.trim()
        if (custom.startsWith("https://") || custom.startsWith("http://")) {
            _uiState.update { it.copy(findInPageVisible = false, findInPageQuery = "") }
            loadUrlInActiveTab(custom)
        } else {
            VisualCache.removeThumbnail(tab.id)
            TabStateStore.delete(app, tab.id)
            webViewPool.suspendTab(tab.id)
            replaceTab(
                tab.copy(
                    url = "",
                    title = if (tab.isPrivate) "Private Tab" else "New Tab",
                    isLoading = false,
                    canGoBack = false,
                    canGoForward = false,
                    isSuspended = false,
                    isHttps = false,
                    blockedAds = 0,
                    blockedTrackers = 0,
                    blockedRequests = 0,
                    estimatedBytesSaved = 0L,
                    isReaderMode = false
                )
            )
            _uiState.update {
                it.copy(
                    currentRoute = ScreenRoute.BROWSER,
                    findInPageVisible = false,
                    findInPageQuery = ""
                )
            }
            persistNormalTabs()
            syncDeepFreezeAfterMutation()
            refreshMemorySnapshot()
        }
    }

    fun reloadOrStop() {
        val tab = _uiState.value.activeTab
        val wv = webViewPool.getExisting(tab.id)
        if (tab.isLoading) {
            wv?.stopLoading()
            replaceTab(tab.copy(isLoading = false, loadProgress = 0))
        } else if (!tab.isHome) {
            clearTranslationForTab(tab.id)
            if (wv != null) wv.reload() else resumeActiveTab()
        }
    }

    private fun clearTranslationForTab(tabId: Long) {
        translateJobs.remove(tabId)?.cancel()
        dynamicTranslateJobs.remove(tabId)?.cancel()
        translateGenerations.remove(tabId)
        NativeBridge.cancelTranslationJob(tabId)
        webViewPool.stopDynamicTranslationObserver(tabId)
        _uiState.update { st ->
            if (st.tabTranslations.containsKey(tabId)) {
                st.copy(tabTranslations = st.tabTranslations - tabId)
            } else st
        }
    }

    private fun startTranslationGeneration(tabId: Long, totalItems: Int): Long {
        val nativeGen = NativeBridge.startTranslationJob(tabId, totalItems)
        val gen = nativeGen ?: translateFallbackGenSeq.incrementAndGet()
        translateGenerations[tabId] = gen
        return gen
    }

    private fun isTranslationGenerationCurrent(tabId: Long, generation: Long): Boolean {
        if (translateGenerations[tabId] != generation) return false
        return NativeBridge.isTranslationJobCurrent(tabId, generation) ?: true
    }

    private fun updateTabTranslationState(
        tabId: Long,
        generation: Long,
        transform: (TabTranslationState) -> TabTranslationState
    ) {
        if (!isTranslationGenerationCurrent(tabId, generation)) return
        _uiState.update { cur ->
            val existing = cur.tabTranslations[tabId] ?: TabTranslationState(
                targetLangCode = preferredTranslateTargetLang(cur.settings)
            )
            cur.copy(tabTranslations = cur.tabTranslations + (tabId to transform(existing)))
        }
    }

    private fun preferredTranslateTargetLang(settings: BrowserSettings): String {
        if (settings.rememberTranslateTargetLang && settings.lastTranslateTargetLang.isNotBlank()) {
            val norm = PageTranslator.normalizeLangCode(settings.lastTranslateTargetLang)
            if (norm != "auto") return norm
        }
        return PageTranslator.defaultTargetLang(settings.language)
    }

    private fun localizedTranslateError(reason: TranslationErrorReason, detail: String?, lang: AppLanguage): String {
        val strings = appStringsFor(lang)
        val base = when (reason) {
            TranslationErrorReason.NO_TEXT -> strings.translateNoTextLabel
            TranslationErrorReason.SAME_LANGUAGE -> strings.translateSameLanguageHint
            TranslationErrorReason.NETWORK_UNAVAILABLE -> strings.translateErrorNetworkLabel
            TranslationErrorReason.RATE_LIMITED -> strings.translateErrorRateLimitLabel
            TranslationErrorReason.TIMEOUT -> strings.translateErrorTimeoutLabel
            TranslationErrorReason.UNSUPPORTED_LANGUAGE -> strings.translateErrorUnsupportedLabel
            TranslationErrorReason.CANCELLED -> strings.translateCancelledLabel
            else -> strings.translateErrorGenericLabel
        }
        return if (!detail.isNullOrBlank() && reason in setOf(
                TranslationErrorReason.HTTP_ERROR,
                TranslationErrorReason.INVALID_RESPONSE,
                TranslationErrorReason.ENGINE_ERROR
            )
        ) "$base ($detail)" else base
    }

    fun setRememberTranslateTargetLang(enabled: Boolean) {
        updateSettings { s ->
            if (enabled) s.copy(rememberTranslateTargetLang = true)
            else s.copy(rememberTranslateTargetLang = false, lastTranslateTargetLang = "")
        }
    }

    fun cancelTranslation(tabId: Long = _uiState.value.activeTabId) {
        translateJobs.remove(tabId)?.cancel()
        dynamicTranslateJobs.remove(tabId)?.cancel()
        translateGenerations.remove(tabId)
        NativeBridge.cancelTranslationJob(tabId)
        val appLang = _uiState.value.settings.language
        _uiState.update { cur ->
            val existing = cur.tabTranslations[tabId] ?: return@update cur
            cur.copy(
                tabTranslations = cur.tabTranslations + (tabId to existing.copy(
                    barVisible = true,
                    status = TranslateStatus.IDLE,
                    stage = TranslateStage.CANCELLED,
                    errorReason = TranslationErrorReason.CANCELLED,
                    errorMessage = appStringsFor(appLang).translateCancelledLabel,
                    progressPct = 0,
                    canRetry = true
                ))
            )
        }
    }

    fun translateActiveTab(
        targetLangCode: String? = null,
        sourceLangCode: String = "auto"
    ) {
        val st = _uiState.value
        val tab = st.activeTab
        if (tab.isHome || tab.isSuspended) {
            setMenuSheetVisible(false)
            return
        }
        val prev = st.tabTranslations[tab.id]
        val resolvedTarget = PageTranslator.normalizeLangCode(
            targetLangCode ?: prev?.targetLangCode ?: preferredTranslateTargetLang(st.settings)
        ).let { if (it == "auto") PageTranslator.defaultTargetLang(st.settings.language) else it }
        val resolvedSource = PageTranslator.normalizeLangCode(sourceLangCode)
        val tabUrlSnapshot = tab.url

        if (st.settings.rememberTranslateTargetLang && st.settings.lastTranslateTargetLang != resolvedTarget) {
            updateSettings { it.copy(lastTranslateTargetLang = resolvedTarget) }
        }

        translateJobs.remove(tab.id)?.cancel()
        dynamicTranslateJobs.remove(tab.id)?.cancel()
        val generation = startTranslationGeneration(tab.id, 0)

        _uiState.update { cur ->
            cur.copy(
                menuSheetVisible = false,
                tabTranslations = cur.tabTranslations + (tab.id to TabTranslationState(
                    barVisible = true,
                    status = TranslateStatus.TRANSLATING,
                    stage = TranslateStage.PREPARING,
                    sourceLangCode = resolvedSource,
                    targetLangCode = resolvedTarget,
                    detectedSourceCode = prev?.detectedSourceCode,
                    progressPct = 5,
                    errorReason = TranslationErrorReason.NONE,
                    errorMessage = null,
                    canRetry = false
                ))
            )
        }

        val job = viewModelScope.launch {
            try {
                // 1) Extract DOM text nodes with bounded timeout so suspended WebViews never spin forever.
                NativeBridge.updateTranslationJob(tab.id, generation, "PREPARING", 0, 0)
                val extraction = withTimeoutOrNull(10_000L) {
                    suspendCancellableCoroutine<DomTextNodeBatch> { cont ->
                        webViewPool.extractPageTranslationPayload(tab.id) { batch ->
                            if (cont.isActive) cont.resume(batch)
                        }
                    }
                }
                if (!isTranslationGenerationCurrent(tab.id, generation)) return@launch
                if (extraction == null) {
                    updateTabTranslationState(tab.id, generation) {
                        it.copy(
                            status = TranslateStatus.ERROR,
                            stage = TranslateStage.ERROR,
                            errorReason = TranslationErrorReason.TIMEOUT,
                            errorMessage = localizedTranslateError(TranslationErrorReason.TIMEOUT, null, _uiState.value.settings.language),
                            canRetry = true,
                            progressPct = 0
                        )
                    }
                    return@launch
                }
                if (extraction.items.isEmpty()) {
                    updateTabTranslationState(tab.id, generation) {
                        it.copy(
                            status = TranslateStatus.ERROR,
                            stage = TranslateStage.ERROR,
                            inaccessibleIframeCount = extraction.inaccessibleIframeCount,
                            errorReason = TranslationErrorReason.NO_TEXT,
                            errorMessage = localizedTranslateError(TranslationErrorReason.NO_TEXT, null, _uiState.value.settings.language),
                            canRetry = true,
                            progressPct = 0
                        )
                    }
                    return@launch
                }

                // 2) Lightweight local language hint detection (0 KB) before online call.
                NativeBridge.updateTranslationJob(tab.id, generation, "DETECTING_LANGUAGE", 0, extraction.items.size)
                updateTabTranslationState(tab.id, generation) {
                    it.copy(
                        stage = TranslateStage.DETECTING_LANGUAGE,
                        totalItems = extraction.items.size,
                        inaccessibleIframeCount = extraction.inaccessibleIframeCount,
                        truncated = extraction.truncated,
                        progressPct = 12
                    )
                }
                val sample = extraction.items.take(12).joinToString(" ").take(1000)
                val hintSource = if (resolvedSource == "auto") {
                    PageTranslator.detectSourceLangHint(sample, extraction.htmlLangHint)
                } else {
                    resolvedSource
                }
                if (!isTranslationGenerationCurrent(tab.id, generation)) return@launch

                if (hintSource != "auto" && hintSource.equals(resolvedTarget, ignoreCase = true)) {
                    updateTabTranslationState(tab.id, generation) {
                        it.copy(
                            status = TranslateStatus.TRANSLATED,
                            stage = TranslateStage.TRANSLATED,
                            detectedSourceCode = hintSource,
                            engineSource = TranslateEngineSource.CACHE_ONLY,
                            progressPct = 100,
                            errorReason = TranslationErrorReason.SAME_LANGUAGE,
                            errorMessage = localizedTranslateError(TranslationErrorReason.SAME_LANGUAGE, null, _uiState.value.settings.language),
                            translatedNodeCount = 0,
                            lastUpdatedAtMs = System.currentTimeMillis()
                        )
                    }
                    return@launch
                }

                // 3) Translate online with multi-provider failover, dedup, and bounded LRU cache.
                val (uniqueItems, _) = PageTranslator.deduplicate(extraction.items)
                NativeBridge.updateTranslationJob(tab.id, generation, "TRANSLATING", 0, uniqueItems.size)
                updateTabTranslationState(tab.id, generation) {
                    it.copy(
                        stage = TranslateStage.TRANSLATING,
                        detectedSourceCode = hintSource.takeIf { h -> h != "auto" },
                        completedItems = 0,
                        totalItems = uniqueItems.size,
                        progressPct = 18
                    )
                }

                val onlineRes = PageTranslator.translateOnline(
                    texts = extraction.items,
                    sourceLang = if (resolvedSource == "auto") "auto" else resolvedSource,
                    targetLang = resolvedTarget,
                    htmlLangHint = extraction.htmlLangHint,
                    onProgress = { done, total ->
                        val safeTotal = total.coerceAtLeast(1)
                        val pct = (18 + (done.toFloat() / safeTotal) * 68f).toInt().coerceIn(18, 86)
                        NativeBridge.updateTranslationJob(tab.id, generation, "TRANSLATING", done, safeTotal)
                        updateTabTranslationState(tab.id, generation) {
                            it.copy(
                                stage = TranslateStage.TRANSLATING,
                                completedItems = done,
                                totalItems = safeTotal,
                                progressPct = pct
                            )
                        }
                    }
                )
                if (!isTranslationGenerationCurrent(tab.id, generation)) return@launch

                val batchOut = onlineRes.getOrElse { err ->
                    val reason = (err as? PageTranslator.TranslationException)?.reason
                        ?: TranslationErrorReason.NETWORK_UNAVAILABLE
                    updateTabTranslationState(tab.id, generation) {
                        it.copy(
                            status = TranslateStatus.ERROR,
                            stage = TranslateStage.ERROR,
                            detectedSourceCode = hintSource.takeIf { h -> h != "auto" },
                            errorReason = reason,
                            errorMessage = localizedTranslateError(reason, err.message, _uiState.value.settings.language),
                            canRetry = true,
                            progressPct = 0
                        )
                    }
                    return@launch
                }

                val detectedSource = PageTranslator.normalizeLangCode(batchOut.detectedSourceLang)
                    .takeIf { it != "auto" } ?: hintSource.takeIf { it != "auto" } ?: "auto"
                val usedEngine = batchOut.engineSource

                // Guard against tab navigation / suspension before mutating DOM.
                val latestTab = _uiState.value.tabs.firstOrNull { it.id == tab.id }
                if (latestTab == null || latestTab.url != tabUrlSnapshot || latestTab.isSuspended || !isTranslationGenerationCurrent(tab.id, generation)) {
                    return@launch
                }

                // 4) Apply translated nodes in incremental chunks so main thread stays responsive.
                val fullTranslations = batchOut.translatedItems
                NativeBridge.updateTranslationJob(tab.id, generation, "APPLYING", uniqueItems.size, uniqueItems.size)
                updateTabTranslationState(tab.id, generation) {
                    it.copy(stage = TranslateStage.APPLYING, progressPct = 90)
                }

                var appliedTotal = 0
                val applyChunkSize = 180
                var offset = 0
                while (offset < fullTranslations.size) {
                    if (!isTranslationGenerationCurrent(tab.id, generation)) return@launch
                    val end = minOf(offset + applyChunkSize, fullTranslations.size)
                    val slice = fullTranslations.subList(offset, end)
                    val applied = withTimeoutOrNull(8_000L) {
                        suspendCancellableCoroutine<Int> { cont ->
                            webViewPool.applyTranslatedTextNodes(tab.id, slice, startIndex = offset) { count ->
                                if (cont.isActive) cont.resume(count)
                            }
                        }
                    } ?: 0
                    appliedTotal += applied
                    offset = end
                }

                // Start lightweight observer for infinite scroll / SPA dynamic nodes.
                webViewPool.startDynamicTranslationObserver(tab.id)
                NativeBridge.updateTranslationJob(tab.id, generation, "COMPLETED", uniqueItems.size, uniqueItems.size)
                updateTabTranslationState(tab.id, generation) {
                    TabTranslationState(
                        barVisible = true,
                        status = TranslateStatus.TRANSLATED,
                        stage = TranslateStage.TRANSLATED,
                        sourceLangCode = resolvedSource,
                        targetLangCode = resolvedTarget,
                        detectedSourceCode = detectedSource.takeIf { d -> d != "auto" },
                        engineSource = usedEngine,
                        progressPct = 100,
                        completedItems = uniqueItems.size,
                        totalItems = uniqueItems.size,
                        translatedNodeCount = appliedTotal,
                        inaccessibleIframeCount = extraction.inaccessibleIframeCount,
                        truncated = extraction.truncated,
                        lastUpdatedAtMs = System.currentTimeMillis()
                    )
                }
                scheduleDynamicTranslationPass(
                    tabId = tab.id,
                    generation = generation,
                    sourceLang = detectedSource,
                    targetLang = resolvedTarget,
                    urlSnapshot = tabUrlSnapshot,
                    htmlLangHint = extraction.htmlLangHint
                )
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Cancelled explicitly via navigation/undo/cancel button.
            } catch (t: Throwable) {
                updateTabTranslationState(tab.id, generation) {
                    it.copy(
                        status = TranslateStatus.ERROR,
                        stage = TranslateStage.ERROR,
                        errorReason = TranslationErrorReason.ENGINE_ERROR,
                        errorMessage = localizedTranslateError(TranslationErrorReason.ENGINE_ERROR, t.message, _uiState.value.settings.language),
                        canRetry = true,
                        progressPct = 0
                    )
                }
            }
        }
        translateJobs[tab.id] = job
    }

    private fun scheduleDynamicTranslationPass(
        tabId: Long,
        generation: Long,
        sourceLang: String,
        targetLang: String,
        urlSnapshot: String,
        htmlLangHint: String = ""
    ) {
        dynamicTranslateJobs.remove(tabId)?.cancel()
        dynamicTranslateJobs[tabId] = viewModelScope.launch {
            var checks = 0
            while (checks < 10 && isTranslationGenerationCurrent(tabId, generation)) {
                delay(2_200L)
                checks++
                val latestTab = _uiState.value.tabs.firstOrNull { it.id == tabId }
                if (latestTab == null || latestTab.url != urlSnapshot || latestTab.isSuspended) break
                val (startIndex, newItems) = withTimeoutOrNull(4_000L) {
                    suspendCancellableCoroutine<Pair<Int, List<String>>> { cont ->
                        webViewPool.drainDynamicTranslationNodes(tabId) { start, items ->
                            if (cont.isActive) cont.resume(start to items)
                        }
                    }
                } ?: break
                if (newItems.isEmpty()) continue
                val res = PageTranslator.translateOnline(
                    texts = newItems,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    htmlLangHint = htmlLangHint
                ).getOrNull() ?: continue
                if (!isTranslationGenerationCurrent(tabId, generation)) break
                val addedCount = withTimeoutOrNull(5_000L) {
                    suspendCancellableCoroutine<Int> { cont ->
                        webViewPool.applyTranslatedTextNodes(tabId, res.translatedItems, startIndex = startIndex) { count ->
                            if (cont.isActive) cont.resume(count)
                        }
                    }
                } ?: 0
                if (addedCount > 0) {
                    updateTabTranslationState(tabId, generation) {
                        it.copy(
                            translatedNodeCount = it.translatedNodeCount + addedCount,
                            lastUpdatedAtMs = System.currentTimeMillis()
                        )
                    }
                }
            }
        }
    }

    fun undoTabTranslation(tabId: Long = _uiState.value.activeTabId) {
        translateJobs.remove(tabId)?.cancel()
        dynamicTranslateJobs.remove(tabId)?.cancel()
        translateGenerations.remove(tabId)
        NativeBridge.cancelTranslationJob(tabId)
        webViewPool.restoreOriginalPageTranslation(tabId)
        _uiState.update { st ->
            st.copy(tabTranslations = st.tabTranslations - tabId)
        }
    }

    fun dismissTranslateBar(tabId: Long = _uiState.value.activeTabId) {
        _uiState.update { st ->
            val current = st.tabTranslations[tabId] ?: return@update st
            st.copy(tabTranslations = st.tabTranslations + (tabId to current.copy(barVisible = false)))
        }
    }

    fun toggleDesktopMode() {
        val tab = _uiState.value.activeTab
        val next = tab.copy(desktopMode = !tab.desktopMode)
        replaceTab(next)
        webViewPool.getExisting(tab.id)?.let { wv ->
            webViewPool.applySettings(wv, next, _uiState.value.settings)
            wv.reload()
        }
        showToast(if (next.desktopMode) "Desktop mode enabled" else "Mobile mode enabled")
    }

    fun activateReaderMode() {
        val tab = _uiState.value.activeTab
        if (tab.isHome) return
        val s = _uiState.value.settings
        val isIndo = s.language == AppLanguage.INDONESIAN
        val wv = webViewPool.getExisting(tab.id)
        if (tab.isReaderMode) {
            replaceTab(tab.copy(isReaderMode = false))
            wv?.evaluateJavascript(FingerprintShield.buildReaderModeExitJs(), null)
            showToast(if (isIndo) "Mode Baca ditutup" else "Reader Mode off")
        } else {
            replaceTab(tab.copy(isReaderMode = true))
            wv?.evaluateJavascript(
                FingerprintShield.buildReaderModeEnterJs(s.readerTheme, s.readerFontSizeSp),
                null
            )
            showToast(if (isIndo) "Mode Baca aktif" else "Reader Mode on")
        }
        setMenuSheetVisible(false)
    }

    fun setReaderTheme(theme: ReaderTheme) {
        updateSettings { it.copy(readerTheme = theme) }
        val tab = _uiState.value.activeTab
        if (!tab.isHome && tab.isReaderMode) {
            webViewPool.getExisting(tab.id)?.evaluateJavascript(
                FingerprintShield.buildReaderModeUpdateJs(theme, _uiState.value.settings.readerFontSizeSp),
                null
            )
        }
    }

    fun adjustReaderFontSize(deltaSp: Int) {
        val nextSize = (_uiState.value.settings.readerFontSizeSp + deltaSp).coerceIn(14, 28)
        updateSettings { it.copy(readerFontSizeSp = nextSize) }
        val tab = _uiState.value.activeTab
        if (!tab.isHome && tab.isReaderMode) {
            webViewPool.getExisting(tab.id)?.evaluateJavascript(
                FingerprintShield.buildReaderModeUpdateJs(_uiState.value.settings.readerTheme, nextSize),
                null
            )
        }
    }

    fun toggleFindInPage() {
        val nextVisible = !_uiState.value.findInPageVisible
        setFindInPageVisible(nextVisible)
    }

    fun setFindInPageVisible(visible: Boolean) {
        _uiState.update { it.copy(findInPageVisible = visible, findInPageQuery = if (!visible) "" else it.findInPageQuery, menuSheetVisible = false) }
        if (!visible) webViewPool.getExisting(_uiState.value.activeTabId)?.clearMatches()
    }

    fun updateFindInPage(query: String) {
        _uiState.update { it.copy(findInPageQuery = query) }
        val wv = webViewPool.getExisting(_uiState.value.activeTabId)
        if (query.isBlank()) wv?.clearMatches() else wv?.findAllAsync(query)
    }

    fun findNext(forward: Boolean) {
        webViewPool.getExisting(_uiState.value.activeTabId)?.findNext(forward)
    }

    fun toggleBookmarkCurrentPage() {
        val tab = _uiState.value.activeTab
        if (tab.isHome) return
        val existing = bookmarks.value.filter {
            it.url == tab.url && !it.folder.equals("Reading List", ignoreCase = true)
        }
        viewModelScope.launch {
            if (existing.isNotEmpty()) {
                existing.forEach { repository.deleteBookmark(it.id) }
                showToast("Removed from Bookmarks")
            } else {
                repository.addBookmark(tab.title, tab.url)
                showToast("Saved to Bookmarks")
            }
        }
    }

    fun addToReadingList() {
        val tab = _uiState.value.activeTab
        if (tab.isHome) return
        val existing = bookmarks.value.filter {
            it.url == tab.url && it.folder.equals("Reading List", ignoreCase = true)
        }
        viewModelScope.launch {
            if (existing.isNotEmpty()) {
                existing.forEach { repository.deleteBookmark(it.id) }
                showToast("Removed from Reading List")
            } else {
                repository.addBookmark(tab.title, tab.url, "Reading List")
                showToast("Added to Reading List")
            }
        }
    }

    fun downloadCurrentPage() {
        val tab = _uiState.value.activeTab
        if (tab.isHome || !tab.url.startsWith("http")) return
        val fileName = (tab.host.ifBlank { "page" }).replace('.', '_') + ".html"
        setMenuSheetVisible(false)
        onDownloadRequested(
            url = tab.url,
            contentDisposition = "attachment; filename=\"$fileName\"",
            mimeType = "text/html",
            contentLength = 0L,
            referer = tab.url.takeIf { it.startsWith("https://", true) },
            isPrivate = tab.isPrivate
        )
    }

    fun availableStorageLocations(): List<DownloadStorageOption> {
        val s = _uiState.value.settings
        return downloadManager.availableStorageLocations(
            customTreeUri = s.customDownloadTreeUri,
            customFolderLabel = s.customDownloadFolderLabel
        )
    }

    fun saveCustomDownloadFolder(treeUri: String, label: String) {
        updateSettings {
            it.copy(
                customDownloadTreeUri = treeUri,
                customDownloadFolderLabel = label,
                preferredDownloadStoragePath = treeUri
            )
        }
    }

    fun confirmDownload(fileName: String, storagePath: String, dontShowAgain: Boolean) {
        val prompt = _uiState.value.pendingDownload ?: return
        updateSettings { s ->
            s.copy(
                preferredDownloadStoragePath = storagePath,
                askWhereToDownload = if (dontShowAgain) false else s.askWhereToDownload,
                defaultPermAutoDownload = if (dontShowAgain) PermissionState.ALLOW else s.defaultPermAutoDownload
            )
        }
        val savedName = when {
            !prompt.stagedFilePath.isNullOrBlank() -> downloadManager.saveStagedFile(
                stagedFilePath = prompt.stagedFilePath,
                sourceUrl = prompt.url,
                fileName = fileName,
                mimeType = prompt.mimeType,
                targetDirPath = storagePath
            )
            AppDownloadManager.isDataDownloadUrl(prompt.url) -> downloadManager.saveDataUrl(
                dataUrl = prompt.url,
                contentDisposition = prompt.contentDisposition,
                mimeType = prompt.mimeType,
                customFileName = fileName,
                targetDirPath = storagePath
            )
            else -> downloadManager.enqueue(
                url = prompt.url,
                contentDisposition = prompt.contentDisposition,
                mimeType = prompt.mimeType,
                customFileName = fileName,
                targetDirPath = storagePath,
                estimatedSizeBytes = prompt.contentLengthBytes,
                userAgent = prompt.userAgent,
                referer = prompt.referer,
                isPrivate = prompt.isPrivate
            )
        }
        _uiState.update { it.copy(pendingDownload = null) }
        if (savedName != null) {
            showToast("Downloading $savedName")
        } else {
            showToast(
                if (_uiState.value.settings.language == AppLanguage.INDONESIAN) "Hanya unduhan HTTPS, blob, atau data yang didukung"
                else "Only HTTPS, blob, or data downloads are supported"
            )
        }
    }

    fun dismissPendingDownload() {
        val stagedPath = _uiState.value.pendingDownload?.stagedFilePath
        if (!stagedPath.isNullOrBlank()) {
            runCatching { java.io.File(stagedPath).delete() }
        }
        _uiState.update { it.copy(pendingDownload = null) }
    }

    fun dismissUpdateDialog() {
        _uiState.update {
            it.copy(updateState = it.updateState.copy(visible = false))
        }
    }

    fun checkGithubUpdatesNow() {
        val isIndo = _uiState.value.settings.language == AppLanguage.INDONESIAN
        _uiState.update {
            it.copy(
                menuSheetVisible = false,
                updateState = AppUpdateUiState(
                    visible = true,
                    checking = true,
                    readyApkPath = it.updateState.readyApkPath
                )
            )
        }
        viewModelScope.launch {
            val includeBeta = _uiState.value.settings.betaUpdatesEnabled
            when (
                val result = AppUpdater.checkGithubLatestRelease(
                    currentVersionCode = com.example.BuildConfig.VERSION_CODE,
                    includeBeta = includeBeta
                )
            ) {
                is GithubReleaseCheckResult.UpdateAvailable -> {
                    _uiState.update { st ->
                        st.copy(
                            updateState = st.updateState.copy(
                                checking = false,
                                release = result.release,
                                statusMessage = null,
                                errorMessage = null
                            )
                        )
                    }
                }
                is GithubReleaseCheckResult.UpToDate -> {
                    _uiState.update { st ->
                        st.copy(
                            updateState = st.updateState.copy(
                                checking = false,
                                release = null,
                                errorMessage = null,
                                statusMessage = if (isIndo) {
                                    "Sudah menggunakan versi terbaru (${result.latestTag})"
                                } else {
                                    "You are on the latest version (${result.latestTag})"
                                }
                            )
                        )
                    }
                }
                is GithubReleaseCheckResult.Error -> {
                    _uiState.update { st ->
                        st.copy(
                            updateState = st.updateState.copy(
                                checking = false,
                                errorMessage = if (isIndo) {
                                    "Gagal memeriksa GitHub Releases: ${result.message}"
                                } else {
                                    "Failed to check GitHub Releases: ${result.message}"
                                }
                            )
                        )
                    }
                }
            }
        }
    }

    fun openGithubReleaseInBrowser() {
        val release = _uiState.value.updateState.release ?: return
        val url = release.apkDownloadUrl.trim()
        if (url.isNotBlank()) {
            AppUpdater.openUrlInBrowser(app, url)
        }
    }

    fun downloadAndInstallGithubUpdate() {
        val isIndo = _uiState.value.settings.language == AppLanguage.INDONESIAN
        val release = _uiState.value.updateState.release ?: return
        val target = release.apkDownloadUrl.trim()
        if (target.isBlank()) {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        errorMessage = if (isIndo) "Tautan APK tidak ditemukan pada rilis ini" else "No APK asset URL found in this release"
                    )
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        downloading = true,
                        downloadProgress = 0,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }
            val result = AppUpdater.downloadAndVerifyUpdateApk(app, target) { pct ->
                _uiState.update {
                    it.copy(updateState = it.updateState.copy(downloadProgress = pct))
                }
            }
            result.onSuccess { path ->
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            downloading = false,
                            downloadProgress = 100,
                            readyApkPath = path,
                            statusMessage = if (isIndo) {
                                "APK terverifikasi & siap dipasang tanpa menghapus aplikasi"
                            } else {
                                "APK verified & ready to update without uninstalling"
                            }
                        )
                    )
                }
                installReadyUpdateApk()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            downloading = false,
                            errorMessage = err.message ?: if (isIndo) "Gagal mengunduh pembaruan" else "Update download failed"
                        )
                    )
                }
            }
        }
    }

    fun installReadyUpdateApk() {
        val path = _uiState.value.updateState.readyApkPath ?: return
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                AppFileOpener.prepareShareableUri(app, path, "raswave-update.apk", forApk = true)
            }
            if (uri == null) {
                _uiState.update {
                    it.copy(updateState = it.updateState.copy(errorMessage = "File APK tidak ditemukan"))
                }
                return@launch
            }
            when (
                AppFileOpener.launchOpenIntent(
                    context = app,
                    uri = uri,
                    fileName = "raswave-update.apk",
                    storedMime = "application/vnd.android.package-archive",
                    forceApkInstall = true
                )
            ) {
                is FileOpenResult.Opened -> Unit
                is FileOpenResult.PermissionRequired -> _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            statusMessage = "Izinkan \"Instal aplikasi tidak dikenal\" untuk Raswave, lalu ketuk Pasang"
                        )
                    )
                }
                else -> _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            errorMessage = "Tidak dapat membuka pemasang paket"
                        )
                    )
                }
            }
        }
    }

    fun installDownloadedApk(dl: DownloadEntity) {
        openDownloadedFile(dl, forceApkInstall = true)
    }

    fun openDownloadedFile(dl: DownloadEntity, forceApkInstall: Boolean = false) {
        val isIndo = _uiState.value.settings.language == AppLanguage.INDONESIAN
        val wantsApk = forceApkInstall || AppFileOpener.isApkFile(dl.fileName)
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                AppFileOpener.prepareShareableUri(
                    context = app,
                    localPath = dl.localPath,
                    fileName = dl.fileName,
                    forApk = wantsApk
                )
            }
            if (uri == null) {
                showToast(
                    if (isIndo) "File tidak ditemukan atau sudah dipindahkan: ${dl.fileName}"
                    else "File not found or moved: ${dl.fileName}"
                )
                return@launch
            }
            when (
                val res = AppFileOpener.launchOpenIntent(
                    context = app,
                    uri = uri,
                    fileName = dl.fileName,
                    storedMime = dl.mimeType,
                    forceApkInstall = wantsApk
                )
            ) {
                is FileOpenResult.Opened -> Unit
                is FileOpenResult.PermissionRequired -> showToast(
                    if (isIndo) "Izinkan \"Instal aplikasi tidak dikenal\" untuk Raswave, lalu ketuk lagi"
                    else "Allow \"Install unknown apps\" for Raswave, then tap again"
                )
                is FileOpenResult.FileMissing -> showToast(
                    if (isIndo) "File tidak ditemukan: ${dl.fileName}"
                    else "File not found: ${dl.fileName}"
                )
                is FileOpenResult.NoAppFound -> showToast(
                    if (isIndo) "Tidak ada aplikasi di perangkat untuk membuka ${dl.fileName}"
                    else "No app installed to open ${dl.fileName}"
                )
                is FileOpenResult.Failed -> showToast(res.reason)
            }
        }
    }

    fun addBookmark(title: String, url: String, folder: String) {
        viewModelScope.launch {
            repository.addBookmark(title, url, folder)
            showToast("Bookmark added")
        }
    }

    fun addFavorite(title: String, url: String) {
        val cleanedUrl = UrlSanitizer.resolveUserInput(url, _uiState.value.settings.searchEngine, _uiState.value.settings.httpsFirst)
        if (!cleanedUrl.startsWith("http://", true) && !cleanedUrl.startsWith("https://", true)) {
            showToast("Enter a valid website URL")
            return
        }
        val cleanTitle = title.trim().ifBlank { UrlSanitizer.extractHost(cleanedUrl) }
        viewModelScope.launch {
            if (repository.isInFolder(cleanedUrl, "Favorites")) {
                showToast("Already in Favorites")
            } else {
                repository.addBookmark(cleanTitle, cleanedUrl, "Favorites")
                showToast("Added $cleanTitle to Favorites")
            }
            VisualCache.ensureFavicon(getApplication(), cleanedUrl, forceRetry = true)
        }
    }

    fun toggleDataSaver() {
        updateSettings { it.copy(dataSaverEnabled = !it.dataSaverEnabled) }
        val enabled = _uiState.value.settings.dataSaverEnabled
        showToast(if (enabled) "Data Saver enabled" else "Data Saver disabled")
    }

    fun deleteBookmark(id: Long) = viewModelScope.launch { repository.deleteBookmark(id) }

    fun deleteHistoryItem(id: Long) = viewModelScope.launch { repository.deleteHistoryItem(id) }

    fun clearHistory() = viewModelScope.launch {
        repository.clearHistory()
        showToast("Browsing history cleared")
    }

    fun toggleSiteShields(host: String) {
        val norm = UrlSanitizer.normalizeHost(host)
        if (norm.isBlank()) return
        val existing = _uiState.value.siteSettingsMap[norm] ?: SiteSettingEntity(norm)
        val updated = existing.copy(shieldsEnabled = !existing.shieldsEnabled)
        _uiState.update { st -> st.copy(siteSettingsMap = st.siteSettingsMap + (norm to updated)) }
        adBlockEngine.setWhitelisted(norm, !updated.shieldsEnabled)
        viewModelScope.launch {
            repository.upsertSiteSetting(updated)
            webViewPool.getExisting(_uiState.value.activeTabId)?.reload()
            showToast(if (updated.shieldsEnabled) "Shields ON for $norm" else "Shields paused for $norm")
        }
    }

    fun toggleSiteJavascript(host: String) {
        val norm = UrlSanitizer.normalizeHost(host)
        if (norm.isBlank()) return
        val active = _uiState.value.activeTab
        val existing = _uiState.value.siteSettingsMap[norm] ?: SiteSettingEntity(norm)
        val nextAllowed = !existing.javascriptAllowed
        val updated = existing.copy(javascriptAllowed = nextAllowed)
        _uiState.update { st -> st.copy(siteSettingsMap = st.siteSettingsMap + (norm to updated)) }
        if (!active.isPrivate) {
            viewModelScope.launch { repository.upsertSiteSetting(updated) }
        }
        val targetOrigin = SitePermissionOriginValidator.canonicalize(active.url)?.takeIf {
            UrlSanitizer.normalizeHost(it.host) == norm
        }?.origin
        if (targetOrigin != null) {
            setSitePermissionState(
                originUrl = targetOrigin,
                category = SitePermissionCategory.JAVASCRIPT,
                newState = if (nextAllowed) PermissionState.ALLOW else PermissionState.BLOCK,
                isPrivateTab = active.isPrivate,
                tabId = active.id
            )
        } else {
            webViewPool.getExisting(active.id)?.let {
                webViewPool.applySettings(it, active, _uiState.value.settings)
                it.reload()
            }
        }
    }

    fun openSiteSettings(originUrl: String? = null) {
        val canonical = originUrl?.let { SitePermissionOriginValidator.canonicalize(it)?.origin }
        _uiState.update {
            it.copy(
                selectedSitePermissionOrigin = canonical,
                shieldSheetVisible = false,
                menuSheetVisible = false,
                currentRoute = ScreenRoute.SITE_SETTINGS
            )
        }
        rescheduleAutoDeepFreezeIfNeeded()
    }

    fun selectSitePermissionOrigin(originUrl: String?) {
        val canonical = originUrl?.let { SitePermissionOriginValidator.canonicalize(it)?.origin }
        _uiState.update { it.copy(selectedSitePermissionOrigin = canonical) }
    }

    fun setSitePermissionState(
        originUrl: String,
        category: SitePermissionCategory,
        newState: PermissionState?,
        isPrivateTab: Boolean = false,
        tabId: Long = _uiState.value.activeTabId,
        reloadOnChange: Boolean = true
    ) {
        if (category.capabilitySupport == WebViewCapabilitySupport.UNSUPPORTED) return
        val originInfo = SitePermissionOriginValidator.canonicalize(originUrl) ?: return
        val normalizedState = newState?.let { category.coerceSupportedState(it) }
        val now = System.currentTimeMillis()
        val state = _uiState.value

        if (isPrivateTab) {
            val currentTabMap = state.privateSessionPermissions[tabId].orEmpty()
            val baseSnap = currentTabMap[originInfo.origin] ?: SitePermissionSnapshot(
                origin = originInfo.origin,
                host = originInfo.host,
                updatedAt = now
            )
            val updatedSnap = baseSnap.withCategoryState(category, normalizedState, now)
            val nextTabMap = if (updatedSnap.hasAnyExplicitRule()) {
                currentTabMap + (originInfo.origin to updatedSnap)
            } else {
                currentTabMap - originInfo.origin
            }
            _uiState.update { st ->
                val nextPriv = if (nextTabMap.isEmpty()) {
                    st.privateSessionPermissions - tabId
                } else {
                    st.privateSessionPermissions + (tabId to nextTabMap)
                }
                st.copy(privateSessionPermissions = nextPriv)
            }
        } else {
            val baseSnap = state.sitePermissionsMap[originInfo.origin] ?: SitePermissionSnapshot(
                origin = originInfo.origin,
                host = originInfo.host,
                updatedAt = now
            )
            val updatedSnap = baseSnap.withCategoryState(category, normalizedState, now)
            val hasExplicit = updatedSnap.hasAnyExplicitRule()
            _uiState.update { st ->
                val nextMap = if (hasExplicit) {
                    st.sitePermissionsMap + (originInfo.origin to updatedSnap)
                } else {
                    st.sitePermissionsMap - originInfo.origin
                }
                var nextSiteSettings = st.siteSettingsMap
                if (category == SitePermissionCategory.JAVASCRIPT) {
                    val hostKey = UrlSanitizer.normalizeHost(originInfo.host)
                    if (hostKey.isNotBlank()) {
                        val existingHost = st.siteSettingsMap[hostKey] ?: SiteSettingEntity(hostKey)
                        val allowJs = (normalizedState ?: SitePermissionPolicyEngine.defaultStateFor(category, st.settings)) != PermissionState.BLOCK
                        nextSiteSettings = st.siteSettingsMap + (hostKey to existingHost.copy(javascriptAllowed = allowJs))
                    }
                }
                st.copy(sitePermissionsMap = nextMap, siteSettingsMap = nextSiteSettings)
            }
            viewModelScope.launch {
                if (hasExplicit) {
                    repository.upsertSitePermission(SitePermissionEntity.fromSnapshot(updatedSnap))
                } else {
                    repository.deleteSitePermissionByOrigin(originInfo.origin)
                }
                if (category == SitePermissionCategory.JAVASCRIPT) {
                    val hostKey = UrlSanitizer.normalizeHost(originInfo.host)
                    if (hostKey.isNotBlank()) {
                        val updatedHost = _uiState.value.siteSettingsMap[hostKey]
                        if (updatedHost != null) {
                            repository.upsertSiteSetting(updatedHost)
                        }
                    }
                }
            }
        }

        val revokedOrBlocked = normalizedState == PermissionState.BLOCK || normalizedState == null
        val shouldReload = reloadOnChange && category in setOf(
            SitePermissionCategory.CAMERA,
            SitePermissionCategory.MICROPHONE,
            SitePermissionCategory.LOCATION,
            SitePermissionCategory.NOTIFICATIONS,
            SitePermissionCategory.CLIPBOARD,
            SitePermissionCategory.AUTOPLAY,
            SitePermissionCategory.JAVASCRIPT,
            SitePermissionCategory.SITE_STORAGE,
            SitePermissionCategory.COOKIES
        )
        val latest = _uiState.value
        webViewPool.enforceOriginPermissionUpdate(
            origin = originInfo.origin,
            tabs = latest.tabs,
            settings = latest.settings,
            clearGeolocationGrant = category == SitePermissionCategory.LOCATION && revokedOrBlocked,
            clearWebStorage = category == SitePermissionCategory.SITE_STORAGE && normalizedState == PermissionState.BLOCK,
            reloadMatchingTabs = shouldReload
        )
        if (!shouldReload) {
            webViewPool.refreshOriginPermissionJs(originInfo.origin, latest.tabs)
        }
    }

    fun resetSitePermissions(
        originUrl: String,
        isPrivateTab: Boolean = false,
        tabId: Long = _uiState.value.activeTabId
    ) {
        val originInfo = SitePermissionOriginValidator.canonicalize(originUrl) ?: return
        if (isPrivateTab) {
            _uiState.update { st ->
                val tabMap = st.privateSessionPermissions[tabId].orEmpty() - originInfo.origin
                val nextPriv = if (tabMap.isEmpty()) {
                    st.privateSessionPermissions - tabId
                } else {
                    st.privateSessionPermissions + (tabId to tabMap)
                }
                st.copy(privateSessionPermissions = nextPriv)
            }
        } else {
            val hostKey = UrlSanitizer.normalizeHost(originInfo.host)
            _uiState.update { st ->
                val existingHost = st.siteSettingsMap[hostKey]
                val nextSiteSettings = if (existingHost != null) {
                    st.siteSettingsMap + (hostKey to existingHost.copy(javascriptAllowed = st.settings.javascriptEnabled))
                } else {
                    st.siteSettingsMap
                }
                st.copy(
                    sitePermissionsMap = st.sitePermissionsMap - originInfo.origin,
                    siteSettingsMap = nextSiteSettings,
                    selectedSitePermissionOrigin = if (st.selectedSitePermissionOrigin == originInfo.origin) {
                        st.selectedSitePermissionOrigin
                    } else {
                        st.selectedSitePermissionOrigin
                    }
                )
            }
            viewModelScope.launch {
                repository.deleteSitePermissionByOrigin(originInfo.origin)
                val updatedHost = _uiState.value.siteSettingsMap[hostKey]
                if (updatedHost != null) {
                    repository.upsertSiteSetting(updatedHost)
                }
            }
        }
        val latest = _uiState.value
        webViewPool.enforceOriginPermissionUpdate(
            origin = originInfo.origin,
            tabs = latest.tabs,
            settings = latest.settings,
            clearGeolocationGrant = true,
            clearWebStorage = false,
            reloadMatchingTabs = true
        )
        val strings = appStringsFor(latest.settings.language)
        showToast(strings.sitePermissionsResetDone)
    }

    fun clearSitePermissionData(originUrl: String) {
        val originInfo = SitePermissionOriginValidator.canonicalize(originUrl) ?: return
        _uiState.update { st ->
            st.copy(
                sitePermissionsMap = st.sitePermissionsMap - originInfo.origin,
                selectedSitePermissionOrigin = if (st.selectedSitePermissionOrigin == originInfo.origin) null else st.selectedSitePermissionOrigin
            )
        }
        viewModelScope.launch {
            repository.deleteSitePermissionByOrigin(originInfo.origin)
        }
        runCatching {
            GeolocationPermissions.getInstance().clear(originInfo.origin)
            WebStorage.getInstance().deleteOrigin(originInfo.origin)
        }
        val latest = _uiState.value
        webViewPool.enforceOriginPermissionUpdate(
            origin = originInfo.origin,
            tabs = latest.tabs,
            settings = latest.settings,
            clearGeolocationGrant = true,
            clearWebStorage = true,
            reloadMatchingTabs = true
        )
        val strings = appStringsFor(latest.settings.language)
        showToast(strings.siteDataDeletedDone)
    }

    fun deleteSitePermissionsByHost(host: String) {
        val normalizedHost = UrlSanitizer.normalizeHost(host)
        if (normalizedHost.isBlank()) return
        val matchingOrigins = _uiState.value.sitePermissionsMap.values
            .filter { UrlSanitizer.normalizeHost(it.host) == normalizedHost }
            .map { it.origin }
        _uiState.update { st ->
            val filtered = st.sitePermissionsMap.filterValues { UrlSanitizer.normalizeHost(it.host) != normalizedHost }
            val clearedSelection = if (st.selectedSitePermissionOrigin in matchingOrigins) null else st.selectedSitePermissionOrigin
            st.copy(sitePermissionsMap = filtered, selectedSitePermissionOrigin = clearedSelection)
        }
        viewModelScope.launch {
            repository.deleteSitePermissionByHost(normalizedHost)
        }
        matchingOrigins.forEach { origin ->
            runCatching {
                GeolocationPermissions.getInstance().clear(origin)
                WebStorage.getInstance().deleteOrigin(origin)
            }
        }
        val latest = _uiState.value
        matchingOrigins.forEach { origin ->
            webViewPool.enforceOriginPermissionUpdate(
                origin = origin,
                tabs = latest.tabs,
                settings = latest.settings,
                clearGeolocationGrant = true,
                clearWebStorage = true,
                reloadMatchingTabs = true
            )
        }
        val strings = appStringsFor(latest.settings.language)
        showToast(strings.siteDataDeletedDone)
    }

    fun clearAllSitePermissions() {
        _uiState.update { st ->
            st.copy(
                sitePermissionsMap = emptyMap(),
                privateSessionPermissions = emptyMap(),
                selectedSitePermissionOrigin = null
            )
        }
        viewModelScope.launch { repository.clearAllSitePermissions() }
        runCatching { GeolocationPermissions.getInstance().clearAll() }
        val latest = _uiState.value
        webViewPool.enforceOriginPermissionUpdate(
            origin = "",
            tabs = latest.tabs,
            settings = latest.settings,
            clearGeolocationGrant = true,
            clearWebStorage = false,
            reloadMatchingTabs = false
        )
        val strings = appStringsFor(latest.settings.language)
        showToast(strings.sitePermissionsResetDone)
    }

    fun updateDefaultPermission(category: SitePermissionCategory, state: PermissionState) {
        if (category.capabilitySupport == WebViewCapabilitySupport.UNSUPPORTED) return
        val coerced = category.coerceSupportedState(state)
        updateSettings { s ->
            when (category) {
                SitePermissionCategory.CAMERA -> s.copy(defaultPermCamera = coerced)
                SitePermissionCategory.MICROPHONE -> s.copy(defaultPermMicrophone = coerced)
                SitePermissionCategory.LOCATION -> s.copy(defaultPermLocation = coerced)
                SitePermissionCategory.NOTIFICATIONS -> s.copy(defaultPermNotifications = coerced)
                SitePermissionCategory.CLIPBOARD -> s.copy(defaultPermClipboard = coerced)
                SitePermissionCategory.POPUPS -> s.copy(blockPopups = coerced != PermissionState.ALLOW)
                SitePermissionCategory.AUTO_DOWNLOAD -> s.copy(
                    defaultPermAutoDownload = coerced,
                    askWhereToDownload = coerced != PermissionState.ALLOW
                )
                SitePermissionCategory.AUTOPLAY -> s.copy(defaultPermAutoplay = coerced)
                SitePermissionCategory.JAVASCRIPT -> s.copy(javascriptEnabled = coerced != PermissionState.BLOCK)
                SitePermissionCategory.COOKIES -> s.copy(
                    defaultPermCookies = coerced,
                    blockThirdPartyCookies = coerced == PermissionState.BLOCK
                )
                SitePermissionCategory.SITE_STORAGE -> s.copy(defaultPermSiteStorage = coerced)
                SitePermissionCategory.FILE_ACCESS -> s.copy(defaultPermFileAccess = coerced)
            }
        }
    }

    fun dismissPermissionDiagnosticAlert() {
        _uiState.update { it.copy(permissionDiagnosticAlert = null) }
    }

    fun respondToWebPermissionPrompt(allow: Boolean, persistChoice: Boolean) {
        val prompt = _uiState.value.pendingWebPermissionPrompt ?: return
        _uiState.update { it.copy(pendingWebPermissionPrompt = null) }

        if (!allow) {
            if (persistChoice) {
                prompt.categories.forEach { cat ->
                    setSitePermissionState(
                        originUrl = prompt.origin,
                        category = cat,
                        newState = PermissionState.BLOCK,
                        isPrivateTab = prompt.isPrivate,
                        tabId = prompt.tabId,
                        reloadOnChange = false
                    )
                }
            }
            webViewPool.resolvePendingPermission(prompt.requestId, granted = false, persistChoice = false)
            return
        }

        val stillMissing = prompt.missingAndroidPermissions.filter { perm ->
            if (perm == Manifest.permission.ACCESS_FINE_LOCATION || perm == Manifest.permission.ACCESS_COARSE_LOCATION) {
                ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(app, perm) != PackageManager.PERMISSION_GRANTED
            }
        }

        if (stillMissing.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    pendingAndroidPermissionGrant = PendingAndroidPermissionGrant(
                        requestId = prompt.requestId,
                        tabId = prompt.tabId,
                        origin = prompt.origin,
                        categories = prompt.categories,
                        persistSiteAllow = persistChoice,
                        requiredAndroidPermissions = stillMissing
                    )
                )
            }
            return
        }

        if (persistChoice) {
            prompt.categories.forEach { cat ->
                setSitePermissionState(
                    originUrl = prompt.origin,
                    category = cat,
                    newState = PermissionState.ALLOW,
                    isPrivateTab = prompt.isPrivate,
                    tabId = prompt.tabId,
                    reloadOnChange = false
                )
            }
        }
        webViewPool.resolvePendingPermission(prompt.requestId, granted = true, persistChoice = persistChoice)
    }

    fun onAndroidPermissionsResultForPrompt(
        grantedMap: Map<String, Boolean>,
        permanentlyDeniedPermissions: Set<String> = emptySet()
    ) {
        val pending = _uiState.value.pendingAndroidPermissionGrant ?: return
        _uiState.update { it.copy(pendingAndroidPermissionGrant = null) }

        val needsLocation = pending.requiredAndroidPermissions.any {
            it == Manifest.permission.ACCESS_FINE_LOCATION || it == Manifest.permission.ACCESS_COARSE_LOCATION
        }
        val locationOk = !needsLocation ||
            grantedMap[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grantedMap[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        val otherOk = pending.requiredAndroidPermissions
            .filterNot { it == Manifest.permission.ACCESS_FINE_LOCATION || it == Manifest.permission.ACCESS_COARSE_LOCATION }
            .all { perm ->
                grantedMap[perm] == true || ContextCompat.checkSelfPermission(app, perm) == PackageManager.PERMISSION_GRANTED
            }

        val allGranted = locationOk && otherOk
        val tabIsPrivate = _uiState.value.tabs.firstOrNull { it.id == pending.tabId }?.isPrivate ?: false

        if (allGranted && pending.persistSiteAllow) {
            pending.categories.forEach { cat ->
                setSitePermissionState(
                    originUrl = pending.origin,
                    category = cat,
                    newState = PermissionState.ALLOW,
                    isPrivateTab = tabIsPrivate,
                    tabId = pending.tabId,
                    reloadOnChange = false
                )
            }
        } else if (!allGranted) {
            val strings = appStringsFor(_uiState.value.settings.language)
            val isPermanent = permanentlyDeniedPermissions.isNotEmpty() ||
                pending.requiredAndroidPermissions.any { perm ->
                    MicrophoneEnvironmentInspector.isRuntimePermissionPermanentlyDenied(null, app, perm)
                }
            if (isPermanent) {
                _uiState.update {
                    it.copy(
                        permissionDiagnosticAlert = PermissionDiagnosticAlert(
                            originUrl = pending.origin,
                            statusCode = MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED.code,
                            categories = pending.categories,
                            shouldOpenAppSettings = true
                        )
                    )
                }
            } else {
                showToast(strings.permissionOsDeniedNotice)
            }
        }
        webViewPool.resolvePendingPermission(
            requestId = pending.requestId,
            granted = allGranted,
            persistChoice = pending.persistSiteAllow
        )
    }

    fun addCustomRule(rule: String) {
        val cleaned = rule.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch {
            repository.addCustomRule(cleaned)
            showToast("Custom filter rule added")
        }
    }

    fun toggleCustomRule(id: Long, enabled: Boolean) = viewModelScope.launch {
        repository.setCustomRuleEnabled(id, enabled)
    }

    fun deleteCustomRule(id: Long) = viewModelScope.launch {
        repository.deleteCustomRule(id)
    }

    fun addSubscription(name: String, url: String) {
        val cleanName = name.trim()
        val cleanUrl = url.trim()
        if (cleanName.isBlank() || !cleanUrl.startsWith("https://")) {
            showToast("Enter a name and an HTTPS filter list URL")
            return
        }
        viewModelScope.launch {
            repository.addSubscription(cleanName, cleanUrl)
            showToast("Filter subscription added")
        }
    }

    fun deleteSubscription(id: Long) = viewModelScope.launch {
        repository.deleteSubscription(id)
        val baseRules = repository.loadBundledFilterRules()
        adBlockEngine.clearAllAndReload(baseRules, cachedCustomRules)
        _uiState.update { it.copy(stats = it.stats.copy(loadedRuleCount = adBlockEngine.loadedRuleCount)) }
    }

    fun updateFilterLists() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingFilters = true) }
            val enabledSubs = subscriptions.value.filter { it.enabled }
            var totalFetched = 0
            enabledSubs.forEach { sub ->
                runCatching { totalFetched += repository.refreshSubscription(sub) }
            }
            val baseRules = repository.loadBundledFilterRules(enabledSubs.map { it.id }.toSet())
            adBlockEngine.clearAllAndReload(baseRules, cachedCustomRules)
            _uiState.update {
                it.copy(
                    isRefreshingFilters = false,
                    stats = it.stats.copy(loadedRuleCount = adBlockEngine.loadedRuleCount),
                    statusMessage = if (enabledSubs.isEmpty()) {
                        "Core filters reloaded (${adBlockEngine.loadedRuleCount} rules)"
                    } else {
                        "Updated ${enabledSubs.size} lists (+$totalFetched remote rules)"
                    }
                )
            }
        }
    }

    fun toggleSubscription(sub: FilterSubscriptionEntity) {
        viewModelScope.launch {
            val nextEnabled = !sub.enabled
            repository.setSubscriptionEnabled(sub.id, nextEnabled)
            val baseRules = repository.loadBundledFilterRules()
            adBlockEngine.clearAllAndReload(baseRules, cachedCustomRules)
            _uiState.update { it.copy(stats = it.stats.copy(loadedRuleCount = adBlockEngine.loadedRuleCount)) }
        }
    }

    fun updateSettings(transform: (BrowserSettings) -> BrowserSettings) {
        val next = transform(_uiState.value.settings)
        DohWebTunnel.configure(next)
        _uiState.update { it.copy(settings = next) }
        _uiState.value.tabs.forEach { tab ->
            webViewPool.getExisting(tab.id)?.let { webViewPool.applySettings(it, tab, next) }
        }
        viewModelScope.launch { repository.saveSettings(next) }
        enforceMemoryPolicy()
    }

    fun toggleExtension(id: String) {
        val current = _uiState.value.extensions
        val target = current.firstOrNull { it.id == id } ?: return
        val nextEnabled = !target.enabled
        val updated = current.map { if (it.id == id) it.copy(enabled = nextEnabled) else it }
        _uiState.update { it.copy(extensions = updated) }
        ExtensionEngine.saveEnabledStates(app, updated)
        val active = _uiState.value.activeTab
        if (!active.isHome && !active.isSuspended) {
            if (nextEnabled) {
                webViewPool.injectExtensionsNow(active.id)
            } else {
                webViewPool.getExisting(active.id)?.reload()
            }
        }
        showToast(
            if (nextEnabled) "${target.name} enabled" else "${target.name} disabled"
        )
    }

    fun installExtensionFromScript(name: String, rawScript: String) {
        val cleaned = rawScript.trim()
        if (cleaned.isEmpty()) {
            showToast("Script cannot be empty")
            return
        }
        val parsed = runCatching {
            ExtensionEngine.parseUserScript(cleaned, fallbackName = name)
        }.getOrElse { err ->
            showToast("Install rejected: ${err.message ?: "invalid userscript"}")
            return
        }
        val updated = _uiState.value.extensions + parsed
        _uiState.update { it.copy(extensions = updated) }
        ExtensionEngine.saveCustomExtensions(app, updated)
        ExtensionEngine.saveEnabledStates(app, updated)
        showToast("Installed ${parsed.name} (disabled — review and enable to activate)")
    }

    fun installExtensionFromUrl(url: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isInstallingExtension = true) }
            val result = ExtensionEngine.fetchScriptFromUrl(url)
            _uiState.update { it.copy(isInstallingExtension = false) }
            result.onSuccess { script ->
                val fallback = url.substringAfterLast('/').substringBefore('?').removeSuffix(".user.js").removeSuffix(".js")
                installExtensionFromScript(fallback.ifBlank { "Userscript" }, script)
            }.onFailure { err ->
                showToast("Install failed: ${err.message ?: "network error"}")
            }
        }
    }

    fun deleteExtension(id: String) {
        val target = _uiState.value.extensions.firstOrNull { it.id == id } ?: return
        if (target.isBuiltIn) return
        val updated = _uiState.value.extensions.filterNot { it.id == id }
        _uiState.update { it.copy(extensions = updated) }
        ExtensionEngine.saveCustomExtensions(app, updated)
        ExtensionEngine.saveEnabledStates(app, updated)
        showToast("Removed ${target.name}")
    }

    fun applyProtectionLevel(level: ProtectionLevel) {
        updateSettings { s ->
            when (level) {
                ProtectionLevel.STANDARD -> s.copy(
                    protectionLevel = level,
                    adBlockEnabled = true,
                    antiTrackingEnabled = true,
                    blockThirdPartyScripts = false,
                    blockThirdPartyCookies = true,
                    stripTrackingParams = true,
                    httpsFirst = true,
                    fingerprintProtectionEnabled = true
                )
                ProtectionLevel.STRICT -> s.copy(
                    protectionLevel = level,
                    adBlockEnabled = true,
                    antiTrackingEnabled = true,
                    blockThirdPartyScripts = true,
                    blockThirdPartyCookies = true,
                    stripTrackingParams = true,
                    httpsFirst = true,
                    fingerprintProtectionEnabled = true,
                    sendDoNotTrack = true,
                    referrerPolicyStrict = true
                )
                ProtectionLevel.CUSTOM -> s.copy(protectionLevel = level)
            }
        }
    }

    fun optimizeMemoryNow() {
        val state = _uiState.value
        val toSuspend = MemorySaverManager.selectTabsToSuspend(
            tabs = state.tabs,
            activeTabId = state.activeTabId,
            mode = MemoryMode.ULTRA_SAVER,
            forceLowRam = true
        )
        toSuspend.forEach { suspendTab(it) }
        VisualCache.trimMemoryCaches(maxThumbnails = 2, maxFavicons = 16)
        WallpaperStore.trimMemoryCaches(clearDisplay = true)
        dohResolver.clearCache()
        NativeBridge.trimMemory(15)
        syncDeepFreezeAfterMutation()
        refreshMemorySnapshot()
        showToast("Suspended ${toSuspend.size} tab(s), trimmed RAM")
    }

    /**
     * Explicit Deep Freeze Mode:
     * Saves URL, navigation metadata, history Bundle, scroll position, and tab ordering for all tabs,
     * destroys all live WebViews on the main thread, cancels idle coroutines/polling/animations,
     * and releases unused bitmap & thumbnail caches while keeping user history and tabs intact.
     */
    fun triggerDeepFreezeNow(userInitiated: Boolean = true) {
        val stateSnapshot = _uiState.value
        val liveSnapshots = webViewPool.freezeAllWebViews(
            tabs = stateSnapshot.tabs,
            saveStates = true,
            flushStatesToDisk = false
        )
        var frozenCount = 0
        val frozenTabs = stateSnapshot.tabs.map { tab ->
            if (!tab.isHome) {
                if (!tab.isPrivate && liveSnapshots[tab.id] == null && tab.url.isNotBlank()) {
                    TabStateStore.saveMetadataFallback(app, tab.id, tab.url)
                }
                if (!tab.isSuspended) frozenCount++
                val snap = liveSnapshots[tab.id]
                val resolvedUrl = snap?.url?.takeIf { it.isNotBlank() && !it.startsWith("about:") } ?: tab.url
                tab.copy(
                    url = resolvedUrl,
                    title = snap?.title?.takeIf { it.isNotBlank() } ?: tab.title,
                    canGoBack = snap?.canGoBack ?: tab.canGoBack,
                    canGoForward = snap?.canGoForward ?: tab.canGoForward,
                    isHttps = resolvedUrl.startsWith("https://", true),
                    isSuspended = true,
                    isLoading = false,
                    loadProgress = 0
                )
            } else {
                tab.copy(isLoading = false, loadProgress = 0)
            }
        }
        pauseIdleCoroutinesForDeepFreeze(cancelAutoDeepFreeze = true)
        VisualCache.enterDeepFreezeCleanup(retainFaviconKb = 128)
        WallpaperStore.trimMemoryCaches(clearDisplay = !isAppForeground)
        dohResolver.clearCache()
        NativeBridge.trimMemory(if (userInitiated) 80 else 40)
        currentDeepFreezeState = DeepFreezeState.DEEP_FROZEN
        currentDeepFreezeReason = if (userInitiated) "manual_deep_freeze" else "idle_deep_freeze"

        val updatedMemory = MemorySaverManager.snapshot(
            context = app,
            tabs = frozenTabs,
            activeWebViewCount = webViewPool.activeCount(),
            deepFreezeState = currentDeepFreezeState,
            deepFreezeReason = currentDeepFreezeReason
        )
        _uiState.update { st ->
            st.copy(
                tabs = frozenTabs,
                deviceMemory = updatedMemory,
                findInPageVisible = false,
                findInPageQuery = ""
            )
        }
        persistNormalTabs()
        NativeBridge.recordDiagnosticEvent(
            category = "MEMORY",
            message = "deep_freeze frozen=$frozenCount activeWebViews=${webViewPool.activeCount()} reason=$currentDeepFreezeReason"
        )
        if (userInitiated) {
            val isIndo = stateSnapshot.settings.language == AppLanguage.INDONESIAN
            val msg = if (isIndo) {
                "Deep Freeze aktif · $frozenCount tab dibekukan, 0 WebView aktif"
            } else {
                "Deep Freeze active · $frozenCount tab(s) frozen, 0 active WebViews"
            }
            showToast(msg)
        }
    }

    private fun hasLiveWebContent(state: BrowserUiState = _uiState.value): Boolean =
        state.tabs.any { !it.isHome && !it.isSuspended } || webViewPool.hasActiveWebViews()

    private fun isActivelyBrowsingWeb(state: BrowserUiState = _uiState.value): Boolean {
        if (!isAppForeground) return false
        if (state.currentRoute != ScreenRoute.BROWSER) return false
        val active = state.activeTab
        return !active.isHome && !active.isSuspended
    }

    private fun currentNonBrowsingIdleSecs(nowMs: Long = System.currentTimeMillis()): Long {
        if (isActivelyBrowsingWeb()) return 0L
        val anchor = nonBrowsingSinceMs
        if (anchor <= 0L) return 0L
        return ((nowMs - anchor) / 1000L).coerceAtLeast(0L)
    }

    private fun cancelAutoDeepFreezeTimer(resetAnchor: Boolean) {
        autoDeepFreezeJob?.cancel()
        autoDeepFreezeJob = null
        scheduledAutoFreezeDelayMs = 0L
        if (resetAnchor) {
            nonBrowsingSinceMs = 0L
        }
    }

    private fun rescheduleAutoDeepFreezeIfNeeded() {
        val st = _uiState.value
        if (!hasLiveWebContent(st) || isActivelyBrowsingWeb(st) || !st.settings.autoDeepFreezeEnabled) {
            cancelAutoDeepFreezeTimer(resetAnchor = true)
            return
        }
        val now = System.currentTimeMillis()
        if (nonBrowsingSinceMs <= 0L) {
            nonBrowsingSinceMs = now
        }
        val targetDelayMs = autoDeepFreezeDelayOverrideMs
            ?: (st.settings.autoDeepFreezeDelaySecs.coerceIn(30L, 60L) * 1000L)
        if (autoDeepFreezeJob?.isActive == true && scheduledAutoFreezeDelayMs == targetDelayMs) {
            return
        }
        autoDeepFreezeJob?.cancel()
        scheduledAutoFreezeDelayMs = targetDelayMs
        autoDeepFreezeJob = viewModelScope.launch {
            val waitMs = if (autoDeepFreezeDelayOverrideMs != null) {
                targetDelayMs
            } else {
                val elapsed = (System.currentTimeMillis() - nonBrowsingSinceMs).coerceAtLeast(0L)
                (targetDelayMs - elapsed).coerceAtLeast(0L)
            }
            if (waitMs > 0L) {
                delay(waitMs)
            }
            executeAutoDeepFreezeIfStillIdle()
        }
    }

    internal suspend fun executeAutoDeepFreezeIfStillIdle() {
        val st = _uiState.value
        if (!st.settings.autoDeepFreezeEnabled || !hasLiveWebContent(st) || isActivelyBrowsingWeb(st)) {
            cancelAutoDeepFreezeTimer(resetAnchor = isActivelyBrowsingWeb(st) || !hasLiveWebContent(st))
            return
        }
        val liveTabs = st.tabs.filter { !it.isHome && !it.isSuspended && webViewPool.getExisting(it.id) != null }
        liveTabs.forEach { tab ->
            val busy = kotlinx.coroutines.withTimeoutOrNull(300L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    webViewPool.probeTabUnsavedOrPlayingState(tab.id) { result ->
                        if (cont.isActive) cont.resumeWith(Result.success(result))
                    }
                }
            } ?: tab.hasUnsavedForm
            if (busy != tab.hasUnsavedForm) {
                setTabUnsavedForm(tab.id, busy)
            }
        }
        val refreshed = _uiState.value
        if (!refreshed.settings.autoDeepFreezeEnabled || !hasLiveWebContent(refreshed) || isActivelyBrowsingWeb(refreshed)) {
            cancelAutoDeepFreezeTimer(resetAnchor = isActivelyBrowsingWeb(refreshed) || !hasLiveWebContent(refreshed))
            return
        }
        val hasProtectedDirty = refreshed.tabs.any { !it.isHome && !it.isSuspended && it.hasUnsavedForm }
        if (!hasProtectedDirty) {
            triggerDeepFreezeNow(userInitiated = false)
        } else {
            val cleanDelay = refreshed.settings.autoDeepFreezeDelaySecs.coerceIn(30L, 60L)
            val decision = MemorySaverManager.evaluateDeepFreeze(
                tabs = refreshed.tabs,
                activeTabId = refreshed.activeTabId,
                isForeground = isAppForeground,
                pressureLevel = if (refreshed.deviceMemory.isLowMemory) MemoryPressureLevel.CRITICAL else MemoryPressureLevel.NORMAL,
                activeWebViewCount = webViewPool.activeCount(),
                idleSecs = cleanDelay,
                forceDeepFreeze = false,
                protectPinnedAndDirty = true,
                isActivelyBrowsing = false,
                autoFreezeEnabled = true,
                autoFreezeDelaySecs = cleanDelay
            )
            applyDeepFreezeDecision(decision)
            refreshMemorySnapshot()
        }
    }

    private fun pauseIdleCoroutinesForDeepFreeze(cancelAutoDeepFreeze: Boolean = true) {
        idleMonitorJob?.cancel()
        idleMonitorJob = null
        if (cancelAutoDeepFreeze) {
            cancelAutoDeepFreezeTimer(resetAnchor = true)
        }
        suggestJob?.cancel()
        suggestJob = null
        translateJobs.values.forEach { it.cancel() }
        translateJobs.clear()
        dynamicTranslateJobs.values.forEach { it.cancel() }
        dynamicTranslateJobs.clear()
        flushPendingFilteredCount()
        flushPendingBlockedUpdates()
    }

    private fun syncDeepFreezeAfterMutation(idleSecs: Long = 0L, trimLevel: Int = 0) {
        val st = _uiState.value
        val effectiveIdleSecs = maxOf(idleSecs, currentNonBrowsingIdleSecs())
        val decision = MemorySaverManager.evaluateDeepFreeze(
            tabs = st.tabs,
            activeTabId = st.activeTabId,
            isForeground = isAppForeground,
            pressureLevel = if (st.deviceMemory.isLowMemory) MemoryPressureLevel.CRITICAL else MemoryPressureLevel.NORMAL,
            activeWebViewCount = webViewPool.activeCount(),
            idleSecs = effectiveIdleSecs,
            forceDeepFreeze = false,
            protectPinnedAndDirty = true,
            isActivelyBrowsing = isActivelyBrowsingWeb(st),
            autoFreezeEnabled = st.settings.autoDeepFreezeEnabled,
            autoFreezeDelaySecs = st.settings.autoDeepFreezeDelaySecs
        )
        applyDeepFreezeDecision(decision)
    }

    private fun applyDeepFreezeDecision(decision: DeepFreezeDecision) {
        currentDeepFreezeState = decision.state
        currentDeepFreezeReason = decision.reason
        if (decision.freezeTabIds.isNotEmpty()) {
            val frozenSet = decision.freezeTabIds.toSet()
            _uiState.value.tabs.forEach { tab ->
                if (tab.id in frozenSet && !tab.isPrivate) {
                    val saved = webViewPool.saveLiveTabState(tab.id, tab.url)
                    if (saved == null && tab.url.isNotBlank()) {
                        TabStateStore.saveMetadataFallback(app, tab.id, tab.url)
                    }
                }
            }
            frozenSet.forEach { tabId ->
                clearTranslationForTab(tabId)
                webViewPool.suspendTab(tabId)
            }
            _uiState.update { st ->
                st.copy(
                    tabs = st.tabs.map { tab ->
                        if (tab.id in frozenSet) tab.copy(isSuspended = true, isLoading = false, loadProgress = 0)
                        else tab
                    }
                )
            }
        }
        if (decision.shouldDestroyAllWebViews && webViewPool.hasActiveWebViews()) {
            webViewPool.freezeAllWebViews(_uiState.value.tabs, saveStates = true)
        }
        if (decision.shouldTrimBitmaps) {
            VisualCache.enterDeepFreezeCleanup(retainFaviconKb = if (decision.state == DeepFreezeState.DEEP_FROZEN) 128 else 512)
        }
        if (decision.shouldPauseIdleJobs || decision.state == DeepFreezeState.DEEP_FROZEN) {
            pauseIdleCoroutinesForDeepFreeze(cancelAutoDeepFreeze = decision.state == DeepFreezeState.DEEP_FROZEN)
        } else if (isAppForeground && idleMonitorJob?.isActive != true) {
            startIdleMonitor()
        }
        rescheduleAutoDeepFreezeIfNeeded()
    }

    fun clearAppCacheOnly() {
        viewModelScope.launch {
            val beforeBytes = withContext(Dispatchers.IO) {
                MemorySaverManager.cacheDirBytes(app)
            }
            webViewPool.clearWebViewCaches()
            val freedDiskBytes = withContext(Dispatchers.IO) {
                MemorySaverManager.clearAppCache(app)
            }
            VisualCache.clearMemoryCaches()
            WallpaperStore.trimMemoryCaches(clearDisplay = false)
            dohResolver.clearCache()
            NativeBridge.trimMemory(5)
            // Allow Chromium's async clearCache(true) IO thread to flush deleted HTTP cache files
            delay(120L)
            val afterBytes = withContext(Dispatchers.IO) {
                MemorySaverManager.cacheDirBytes(app)
            }
            refreshMemorySnapshot()
            val totalFreedKb = (maxOf(freedDiskBytes, (beforeBytes - afterBytes).coerceAtLeast(0L)) / 1024L).coerceAtLeast(0L)
            val strings = appStringsFor(_uiState.value.settings.language)
            val formatted = if (totalFreedKb >= 1024L) {
                String.format(java.util.Locale.US, "%.1f MB", totalFreedKb / 1024.0)
            } else {
                "$totalFreedKb KB"
            }
            showToast("${strings.appCacheClearedPrefix} $formatted")
        }
    }

    fun setCustomWallpaperFromUri(uri: Uri) {
        viewModelScope.launch {
            val longest = maxOf(
                app.resources.displayMetrics.widthPixels,
                app.resources.displayMetrics.heightPixels
            )
            val maxDim = WallpaperCatalog.recommendMaxDimension(
                screenLongestPx = longest,
                isThumbnail = false,
                lowRamMode = _uiState.value.settings.lowRamMode
            )
            val savedPath = withContext(Dispatchers.IO) {
                WallpaperStore.saveCustomWallpaper(app, uri, maxDimension = maxDim)
            }
            val strings = appStringsFor(_uiState.value.settings.language)
            if (savedPath.isNullOrBlank()) {
                showToast(strings.wallpaperFailed)
            } else {
                updateSettings {
                    it.copy(
                        customWallpaperPath = savedPath,
                        wallpaperSource = WallpaperSourceType.CUSTOM
                    )
                }
                showToast(strings.wallpaperUpdated)
            }
        }
    }

    fun removeCustomWallpaper() {
        viewModelScope.launch {
            val currentPath = _uiState.value.settings.customWallpaperPath
            withContext(Dispatchers.IO) {
                WallpaperStore.clearCustomWallpaper(app, currentPath)
            }
            val strings = appStringsFor(_uiState.value.settings.language)
            updateSettings {
                it.copy(
                    customWallpaperPath = "",
                    wallpaperSource = if (it.wallpaperSource == WallpaperSourceType.CUSTOM) {
                        WallpaperSourceType.NONE
                    } else {
                        it.wallpaperSource
                    }
                )
            }
            showToast(strings.wallpaperRemoved)
        }
    }

    fun clearBrowsingData() {
        viewModelScope.launch {
            repository.clearHistory()
            popupParents.clear()
            _uiState.update {
                it.copy(
                    closedTabStack = emptyList(),
                    privateSessionPermissions = emptyMap()
                )
            }
            TabStateStore.clearAll(app)
            webViewPool.clearWebViewCaches()
            MemorySaverManager.clearAppCache(app)
            VisualCache.clearAllCaches(app)
            dohResolver.clearCache()
            runCatching {
                GeolocationPermissions.getInstance().clearAll()
                WebStorage.getInstance().deleteAllData()
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
            refreshMemorySnapshot()
            showToast("Cache, cookies, and history cleared")
        }
    }

    fun refreshMemorySnapshot() {
        val health = NativeBridge.getNativeHealthSummary()
        val audit = NativeBridge.getSecurityAuditSummary()
        val currentState = _uiState.value
        val decision = MemorySaverManager.evaluateDeepFreeze(
            tabs = currentState.tabs,
            activeTabId = currentState.activeTabId,
            isForeground = isAppForeground,
            pressureLevel = if (currentState.deviceMemory.isLowMemory) MemoryPressureLevel.CRITICAL else MemoryPressureLevel.NORMAL,
            activeWebViewCount = webViewPool.activeCount(),
            idleSecs = maxOf(
                if (!isAppForeground && lastPausedAtMs > 0L) ((System.currentTimeMillis() - lastPausedAtMs) / 1000L).coerceAtLeast(0L) else 0L,
                currentNonBrowsingIdleSecs()
            ),
            forceDeepFreeze = false,
            protectPinnedAndDirty = true,
            isActivelyBrowsing = isActivelyBrowsingWeb(currentState),
            autoFreezeEnabled = currentState.settings.autoDeepFreezeEnabled,
            autoFreezeDelaySecs = currentState.settings.autoDeepFreezeDelaySecs
        )
        currentDeepFreezeState = decision.state
        currentDeepFreezeReason = decision.reason
        _uiState.update {
            it.copy(
                deviceMemory = MemorySaverManager.snapshot(
                    context = app,
                    tabs = it.tabs,
                    activeWebViewCount = webViewPool.activeCount(),
                    deepFreezeState = currentDeepFreezeState,
                    deepFreezeReason = currentDeepFreezeReason
                ),
                nativeHealthSummary = health,
                securityAuditSummary = audit
            )
        }
    }

    fun clearDnsCache() {
        dohResolver.clearCache()
        showToast("DNS cache cleared")
    }

    fun testDohEndpoint(host: String) {
        viewModelScope.launch {
            val res = dohResolver.resolveHost(host, _uiState.value.settings)
            _uiState.update {
                it.copy(
                    lastDnsResult = res,
                    stats = it.stats.copy(
                        dnsQueries = dohResolver.totalQueries.get(),
                        dnsBlocked = dohResolver.totalBlocked.get(),
                        dnsCacheHits = dohResolver.cacheHits.get()
                    ),
                    statusMessage = "${res.host}: ${res.statusNote} (${res.latencyMs}ms)"
                )
            }
        }
    }

    fun clearFinishedDownloads() = viewModelScope.launch { repository.clearFinishedDownloads() }

    fun onTrimMemory(level: Int) {
        NativeBridge.trimMemory(level)
        enforceMemoryPolicy(trimLevel = level)
    }

    private fun startIdleMonitor() {
        val hasLiveWeb = _uiState.value.tabs.any { !it.isHome && !it.isSuspended }
        if (!hasLiveWeb && !webViewPool.hasActiveWebViews()) {
            idleMonitorJob?.cancel()
            idleMonitorJob = null
            return
        }
        idleMonitorJob?.cancel()
        idleMonitorJob = viewModelScope.launch {
            while (isAppForeground) {
                delay(30_000L)
                if (!isAppForeground) break
                if (_uiState.value.tabs.none { !it.isHome && !it.isSuspended } && !webViewPool.hasActiveWebViews()) {
                    syncDeepFreezeAfterMutation()
                    break
                }
                enforceMemoryPolicyWithProbe()
            }
        }
    }

    fun onAppPaused() {
        isAppForeground = false
        val now = System.currentTimeMillis()
        if (nonBrowsingSinceMs <= 0L) {
            nonBrowsingSinceMs = now
        }
        lastPausedAtMs = now
        pauseIdleCoroutinesForDeepFreeze(cancelAutoDeepFreeze = false)
        saveSessionOnBackground()
        webViewPool.setAppForeground(isForeground = false, activeTabId = _uiState.value.activeTabId)
        syncDeepFreezeAfterMutation(idleSecs = 0L, trimLevel = 20)
        runIdleStorageAndBatteryMaintenance(isForeground = false)
        refreshMemorySnapshot()
    }

    fun onAppResumed() {
        val now = System.currentTimeMillis()
        val idleSecs = if (lastPausedAtMs > 0L) ((now - lastPausedAtMs) / 1000L).coerceAtLeast(0L) else 0L
        isAppForeground = true
        webViewPool.setAppForeground(isForeground = true, activeTabId = _uiState.value.activeTabId)
        syncDeepFreezeAfterMutation(idleSecs = 0L)
        if (_uiState.value.tabs.any { !it.isHome && !it.isSuspended }) {
            startIdleMonitor()
        }
        refreshMemorySnapshot()
        if (coldStartCompleted && lastPausedAtMs > 0L) {
            val resumeDelta = (now - lastPausedAtMs).coerceIn(1L, 10_000L)
            NativeBridge.recordStartupMetric(elapsedMs = resumeDelta, rulesLoadMs = 0L, isCold = false)
            lastPausedAtMs = 0L
        } else if (idleSecs > 0L) {
            lastPausedAtMs = 0L
        }
        val micNowGranted = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (micNowGranted && _uiState.value.permissionDiagnosticAlert?.statusCode ==
            MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED.code
        ) {
            _uiState.update { it.copy(permissionDiagnosticAlert = null) }
        }
        webViewPool.refreshOriginPermissionJs("", _uiState.value.tabs)
    }

    private fun runIdleStorageAndBatteryMaintenance(isForeground: Boolean) {
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastMaintenanceMs < 5 * 60 * 1000L) return
        lastMaintenanceMs = nowMs

        val stateSnapshot = _uiState.value
        val activeIds = stateSnapshot.tabs.map { it.id }.toSet()
        val budgetMb = stateSnapshot.settings.memoryMode.autoClearCacheMb
        val pressureCode = if (stateSnapshot.deviceMemory.isLowMemory) "CRITICAL" else "NORMAL"
        val cacheUsedBytes = (stateSnapshot.deviceMemory.webViewCacheMb * 1024.0 * 1024.0).toLong()

        sessionPersistScope.launch {
            val power = DevicePowerTelemetry.read(app)
            val faviconBytes = VisualCache.faviconDiskBytes(app)
            val plan = DevicePowerTelemetry.evaluateMaintenancePlan(
                power = power,
                pressureCode = pressureCode,
                cacheUsedBytes = cacheUsedBytes,
                faviconDirBytes = faviconBytes,
                budgetMb = budgetMb,
                isForeground = isForeground
            )

            var evictedFavicons = 0
            if (plan.runCacheEviction) {
                evictedFavicons = VisualCache.pruneFaviconDiskCache(
                    context = app,
                    targetMaxBytes = plan.faviconTargetBytes,
                    maxFiles = if (plan.storageHealth == "LOW_DISK") 120 else 250
                )
            }
            var removedTempOrExpired = 0
            if (plan.runTempCleanup) {
                removedTempOrExpired = TabStateStore.cleanupOrphanTempAndExpired(
                    context = app,
                    activeTabIds = activeIds,
                    maxAgeSecs = plan.tabStateMaxAgeSecs,
                    nowMs = nowMs
                )
            }
            if (plan.throttleBackgroundTimers) {
                withContext(Dispatchers.Main) {
                    webViewPool.pauseInactiveWebViews(_uiState.value.activeTabId)
                }
            }
            if (evictedFavicons > 0 || removedTempOrExpired > 0 || plan.batteryProfile != "NORMAL") {
                NativeBridge.recordDiagnosticEvent(
                    category = "STORAGE",
                    message = "profile=${plan.batteryProfile} storage=${plan.storageHealth} evicted=$evictedFavicons cleaned=$removedTempOrExpired"
                )
            }
        }
    }

    private fun setTabUnsavedForm(tabId: Long, hasUnsaved: Boolean) {
        _uiState.update { st ->
            val target = st.tabs.firstOrNull { it.id == tabId } ?: return@update st
            if (target.hasUnsavedForm == hasUnsaved) return@update st
            st.copy(tabs = st.tabs.map { if (it.id == tabId) it.copy(hasUnsavedForm = hasUnsaved) else it })
        }
    }

    private suspend fun enforceMemoryPolicyWithProbe() {
        val st = _uiState.value
        val bgCandidates = st.tabs.filter {
            it.id != st.activeTabId && !it.isHome && !it.isSuspended && !it.isPinned && webViewPool.getExisting(it.id) != null
        }
        if (bgCandidates.isNotEmpty()) {
            bgCandidates.forEach { tab ->
                val busy = kotlinx.coroutines.withTimeoutOrNull(450L) {
                    kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { cont ->
                        webViewPool.probeTabUnsavedOrPlayingState(tab.id) { result ->
                            if (cont.isActive) cont.resumeWith(Result.success(result))
                        }
                    }
                } ?: tab.hasUnsavedForm
                if (busy != tab.hasUnsavedForm) {
                    setTabUnsavedForm(tab.id, busy)
                }
            }
        }
        enforceMemoryPolicy()
    }

    fun enforceMemoryPolicy(trimLevel: Int = 0) {
        val state = _uiState.value
        val forceLow = state.settings.lowRamMode
        val (mem, plan) = MemorySaverManager.computeMemoryPlan(
            context = app,
            tabs = state.tabs,
            activeTabId = state.activeTabId,
            mode = state.settings.memoryMode,
            forceLowRam = forceLow,
            trimLevel = trimLevel,
            activeWebViewCount = webViewPool.activeCount(),
            deepFreezeState = currentDeepFreezeState,
            deepFreezeReason = currentDeepFreezeReason
        )
        val protectedParentIds = popupParents.values.toSet()
        val suspendSet = plan.suspendTabIds.filterNot { it in protectedParentIds }.toSet()
        suspendSet.forEach { tabId ->
            val tab = state.tabs.firstOrNull { it.id == tabId }
            val saved = webViewPool.saveLiveTabState(tabId)
            if (saved == null && tab != null && !tab.isPrivate && tab.url.isNotBlank()) {
                TabStateStore.saveMetadataFallback(app, tabId, tab.url)
            }
            webViewPool.suspendTab(tabId)
        }
        if (plan.shouldPauseTimers) {
            webViewPool.pauseInactiveWebViews(state.activeTabId)
        }
        if (plan.shouldTrimCaches) {
            VisualCache.clearThumbnails()
            VisualCache.trimMemoryCaches(plan.maxThumbnails, plan.maxFavicons)
            WallpaperStore.trimMemoryCaches(clearDisplay = !isAppForeground)
            NativeBridge.recordDiagnosticEvent("MEMORY", "trim=${plan.pressureLevel.code} tier=${plan.deviceTier}")
        } else {
            VisualCache.trimMemoryCaches(plan.maxThumbnails, plan.maxFavicons)
        }
        val updatedTabs = if (suspendSet.isEmpty()) state.tabs else {
            state.tabs.map { if (it.id in suspendSet) it.copy(isSuspended = true, isLoading = false, loadProgress = 0) else it }
        }
        val idleSecs = maxOf(
            if (!isAppForeground && lastPausedAtMs > 0L) ((System.currentTimeMillis() - lastPausedAtMs) / 1000L).coerceAtLeast(0L) else 0L,
            currentNonBrowsingIdleSecs()
        )
        val dfDecision = MemorySaverManager.evaluateDeepFreeze(
            tabs = updatedTabs,
            activeTabId = state.activeTabId,
            isForeground = isAppForeground,
            pressureLevel = plan.pressureLevel,
            activeWebViewCount = webViewPool.activeCount(),
            idleSecs = idleSecs,
            forceDeepFreeze = false,
            protectPinnedAndDirty = true,
            isActivelyBrowsing = isActivelyBrowsingWeb(state.copy(tabs = updatedTabs)),
            autoFreezeEnabled = state.settings.autoDeepFreezeEnabled,
            autoFreezeDelaySecs = state.settings.autoDeepFreezeDelaySecs
        )
        _uiState.update { st ->
            st.copy(tabs = updatedTabs, deviceMemory = mem)
        }
        applyDeepFreezeDecision(dfDecision)
        refreshMemorySnapshot()
    }

    private fun replaceTab(updated: TabItem) {
        _uiState.update { st ->
            st.copy(tabs = st.tabs.map { if (it.id == updated.id) updated else it })
        }
    }

    fun saveSessionOnBackground() {
        flushPendingFilteredCount()
        flushPendingBlockedUpdates()
        val st = _uiState.value
        val liveSnapshots = webViewPool.saveAllLiveStates(st.tabs)
        val mergedTabs = if (liveSnapshots.isEmpty()) st.tabs else {
            st.tabs.map { tab ->
                val snap = liveSnapshots[tab.id]
                if (snap != null && snap.url.isNotBlank() && !snap.url.startsWith("about:")) {
                    tab.copy(
                        url = snap.url,
                        title = snap.title.ifBlank { tab.title },
                        canGoBack = snap.canGoBack,
                        canGoForward = snap.canGoForward,
                        isHttps = snap.url.startsWith("https://", true),
                        lastActiveAt = if (tab.id == st.activeTabId) System.currentTimeMillis() else tab.lastActiveAt
                    )
                } else tab
            }
        }
        if (mergedTabs !== st.tabs) {
            _uiState.update { it.copy(tabs = mergedTabs) }
        }
        if (st.settings.restoreTabsOnStartup) {
            sessionPersistScope.launch { repository.saveTabs(mergedTabs, st.activeTabId) }
        }
    }

    private fun persistNormalTabs() {
        val st = _uiState.value
        if (st.settings.restoreTabsOnStartup) {
            val persistable = st.tabs.filterNot { it.url == "about:blank" }
            val fallbackActive = if (persistable.any { it.id == st.activeTabId }) {
                st.activeTabId
            } else {
                persistable.lastOrNull()?.id ?: st.activeTabId
            }
            sessionPersistScope.launch { repository.saveTabs(persistable, fallbackActive) }
        }
    }

    @Synchronized
    private fun scheduleStatsPersist() {
        statsPersistJob?.cancel()
        statsPersistJob = viewModelScope.launch {
            delay(1500L)
            repository.saveStats(_uiState.value.stats)
        }
    }

    private fun flushPendingFilteredCount() {
        val delta = pendingFilteredCount.getAndSet(0L)
        if (delta <= 0L) return
        _uiState.update { st ->
            st.copy(stats = st.stats.copy(totalRequestsFiltered = st.stats.totalRequestsFiltered + delta))
        }
    }

    @Synchronized
    private fun scheduleFilteredFlush() {
        if (filteredFlushJob?.isActive == true) return
        val loadingCount = _uiState.value.tabs.count { it.isLoading }
        val flushMs = NativeBridge.getPerformanceSnapshot(
            isForeground = isAppForeground,
            activeLoadingTabs = loadingCount,
            pressureLevelCode = if (_uiState.value.deviceMemory.isLowMemory) "CRITICAL" else "NORMAL"
        )?.statsFlushIntervalMs ?: 350L
        filteredFlushJob = viewModelScope.launch {
            delay(flushMs.coerceIn(200L, 1500L))
            flushPendingFilteredCount()
        }
    }

    private fun flushPendingBlockedUpdates() {
        val tabDeltas: Map<Long, BlockedTabDelta>
        val siteDeltas: Map<String, Int>
        val dAds: Long
        val dTrackers: Long
        val dAnalytics: Long
        val dSocial: Long
        val dMiners: Long
        val dFp: Long
        val dMalv: Long
        val dBytes: Long
        synchronized(blockedLock) {
            if (pendingTabBlocked.isEmpty() && pendingStatBytes == 0L && pendingSiteCounts.isEmpty()) {
                return
            }
            tabDeltas = pendingTabBlocked.toMap()
            pendingTabBlocked.clear()
            siteDeltas = pendingSiteCounts.toMap()
            pendingSiteCounts.clear()
            dAds = pendingStatAds; pendingStatAds = 0L
            dTrackers = pendingStatTrackers; pendingStatTrackers = 0L
            dAnalytics = pendingStatAnalytics; pendingStatAnalytics = 0L
            dSocial = pendingStatSocial; pendingStatSocial = 0L
            dMiners = pendingStatMiners; pendingStatMiners = 0L
            dFp = pendingStatFp; pendingStatFp = 0L
            dMalv = pendingStatMalv; pendingStatMalv = 0L
            dBytes = pendingStatBytes; pendingStatBytes = 0L
        }
        val filteredDelta = pendingFilteredCount.getAndSet(0L)
        _uiState.update { st ->
            val updatedTabs = if (tabDeltas.isEmpty()) st.tabs else {
                st.tabs.map { tab ->
                    val d = tabDeltas[tab.id]
                    if (d != null) {
                        tab.copy(
                            blockedAds = tab.blockedAds + d.ads,
                            blockedTrackers = tab.blockedTrackers + d.trackers,
                            blockedRequests = tab.blockedRequests + d.total,
                            estimatedBytesSaved = tab.estimatedBytesSaved + d.bytes
                        )
                    } else tab
                }
            }
            val s = st.stats
            val nextStats = s.copy(
                totalRequestsFiltered = s.totalRequestsFiltered + filteredDelta,
                totalAdsBlocked = s.totalAdsBlocked + dAds,
                totalTrackersBlocked = s.totalTrackersBlocked + dTrackers,
                totalAnalyticsBlocked = s.totalAnalyticsBlocked + dAnalytics,
                totalSocialBlocked = s.totalSocialBlocked + dSocial,
                totalMinersBlocked = s.totalMinersBlocked + dMiners,
                totalFingerprintBlocked = s.totalFingerprintBlocked + dFp,
                totalMalvertisingBlocked = s.totalMalvertisingBlocked + dMalv,
                totalEstimatedBytesSaved = s.totalEstimatedBytesSaved + dBytes
            )
            val nextSiteCounts = if (siteDeltas.isEmpty()) st.protectedSiteCounts else {
                val merged = st.protectedSiteCounts.toMutableMap()
                siteDeltas.forEach { (host, count) ->
                    merged[host] = (merged[host] ?: 0) + count
                }
                if (merged.size > 64) {
                    merged.entries
                        .sortedByDescending { it.value }
                        .take(64)
                        .associate { it.key to it.value }
                } else {
                    merged
                }
            }
            st.copy(tabs = updatedTabs, stats = nextStats, protectedSiteCounts = nextSiteCounts)
        }
        scheduleStatsPersist()
    }

    @Synchronized
    private fun scheduleBlockedFlush() {
        if (blockedFlushJob?.isActive == true) return
        blockedFlushJob = viewModelScope.launch {
            delay(350L)
            flushPendingBlockedUpdates()
        }
    }

    fun showToast(msg: String) {
        _uiState.update { it.copy(statusMessage = msg) }
    }

    // === WebViewCallbacks ===

    override fun onPageStarted(tabId: Long, url: String) {
        val prevUrl = _uiState.value.tabs.firstOrNull { it.id == tabId }?.url
        if (prevUrl != url || _uiState.value.tabTranslations.containsKey(tabId)) {
            clearTranslationForTab(tabId)
        }
        _uiState.update { st ->
            st.copy(
                tabs = st.tabs.map {
                    if (it.id == tabId) it.copy(
                        url = url,
                        isLoading = true,
                        loadProgress = 12,
                        isHttps = url.startsWith("https://", true),
                        isReaderMode = false,
                        hasUnsavedForm = false,
                        lastActiveAt = System.currentTimeMillis()
                    ) else it
                }
            )
        }
    }

    override fun onPageFinished(tabId: Long, url: String, title: String, canBack: Boolean, canForward: Boolean) {
        flushPendingBlockedUpdates()
        val filteredDelta = pendingFilteredCount.getAndSet(0L)
        _uiState.update { st ->
            st.copy(
                tabs = st.tabs.map {
                    if (it.id == tabId) it.copy(
                        url = url,
                        title = title,
                        isLoading = false,
                        loadProgress = 100,
                        canGoBack = canBack,
                        canGoForward = canForward,
                        isHttps = url.startsWith("https://", true)
                    ) else it
                },
                stats = if (filteredDelta > 0L) {
                    st.stats.copy(totalRequestsFiltered = st.stats.totalRequestsFiltered + filteredDelta)
                } else st.stats
            )
        }
        persistNormalTabs()
    }

    override fun onNavigationStateChanged(
        tabId: Long,
        url: String,
        title: String,
        canBack: Boolean,
        canForward: Boolean
    ) {
        _uiState.update { st ->
            st.copy(
                tabs = st.tabs.map {
                    if (it.id == tabId) {
                        val nextUrl = if (url.isNotBlank() && !url.startsWith("about:")) url else it.url
                        it.copy(
                            url = nextUrl,
                            title = title.ifBlank { it.title },
                            canGoBack = canBack,
                            canGoForward = canForward,
                            isHttps = nextUrl.startsWith("https://", true)
                        )
                    } else it
                }
            )
        }
    }

    override fun onTitleChanged(tabId: Long, title: String) {
        _uiState.update { st ->
            val existing = st.tabs.firstOrNull { it.id == tabId }
            if (existing != null && existing.title == title) return@update st
            st.copy(tabs = st.tabs.map { if (it.id == tabId) it.copy(title = title) else it })
        }
    }

    override fun onProgressChanged(tabId: Long, progress: Int) {
        val current = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        val nextLoading = progress < 100
        if (progress in 16..99 && current.isLoading == nextLoading && kotlin.math.abs(progress - current.loadProgress) < 5) {
            return
        }
        _uiState.update { st ->
            st.copy(tabs = st.tabs.map { if (it.id == tabId) it.copy(loadProgress = progress, isLoading = nextLoading) else it })
        }
    }

    override fun onRequestFiltered(tabId: Long) {
        pendingFilteredCount.incrementAndGet()
        scheduleFilteredFlush()
    }

    override fun onDataSaved(tabId: Long, estimatedBytes: Long) {
        val filteredDelta = pendingFilteredCount.getAndSet(0L)
        _uiState.update { st ->
            val updatedTabs = st.tabs.map {
                if (it.id == tabId) {
                    it.copy(estimatedBytesSaved = it.estimatedBytesSaved + estimatedBytes)
                } else it
            }
            val s = st.stats
            st.copy(
                tabs = updatedTabs,
                stats = s.copy(
                    totalRequestsFiltered = s.totalRequestsFiltered + filteredDelta,
                    dataSaverRequestsSaved = s.dataSaverRequestsSaved + 1,
                    dataSaverEstimatedBytesSaved = s.dataSaverEstimatedBytesSaved + estimatedBytes,
                    totalEstimatedBytesSaved = s.totalEstimatedBytesSaved + estimatedBytes
                )
            )
        }
        scheduleStatsPersist()
    }

    override fun onRequestBlocked(tabId: Long, decision: FilterDecision) {
        val isAdLike = decision.category == FilterCategory.AD ||
            decision.category == FilterCategory.MALVERTISING ||
            decision.category == FilterCategory.MINER ||
            decision.category == FilterCategory.CUSTOM
        val blockedHost = webViewPool.getCurrentHost(tabId)
        synchronized(blockedLock) {
            val delta = pendingTabBlocked.getOrPut(tabId) { BlockedTabDelta() }
            if (isAdLike) delta.ads += 1 else delta.trackers += 1
            delta.total += 1
            delta.bytes += decision.estimatedBytesSaved
            when (decision.category) {
                FilterCategory.AD, FilterCategory.CUSTOM -> pendingStatAds++
                FilterCategory.TRACKER, FilterCategory.THIRD_PARTY -> pendingStatTrackers++
                FilterCategory.ANALYTICS -> pendingStatAnalytics++
                FilterCategory.SOCIAL -> pendingStatSocial++
                FilterCategory.MINER -> pendingStatMiners++
                FilterCategory.FINGERPRINT -> pendingStatFp++
                FilterCategory.MALVERTISING -> pendingStatMalv++
                FilterCategory.ALLOWED -> Unit
            }
            pendingStatBytes += decision.estimatedBytesSaved
            if (blockedHost.isNotBlank()) {
                pendingSiteCounts[blockedHost] = (pendingSiteCounts[blockedHost] ?: 0) + 1
            }
        }
        scheduleBlockedFlush()
    }

    override fun onParamsStripped(count: Int) {
        _uiState.update { st ->
            st.copy(stats = st.stats.copy(totalParamsStripped = st.stats.totalParamsStripped + count))
        }
        scheduleStatsPersist()
    }

    override fun onHttpsNavigation(upgraded: Boolean) {
        _uiState.update { st ->
            st.copy(
                stats = st.stats.copy(
                    httpsNavigations = st.stats.httpsNavigations + 1,
                    httpUpgrades = st.stats.httpUpgrades + if (upgraded) 1 else 0
                )
            )
        }
        scheduleStatsPersist()
    }

    override fun onSecurityWarning(warning: SecurityWarningState) {
        _uiState.update { it.copy(securityWarning = warning) }
    }

    private val recentInlineDownloads = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun isDuplicateInlineDownload(key: String): Boolean {
        val now = System.currentTimeMillis()
        val prev = recentInlineDownloads.put(key, now)
        if (recentInlineDownloads.size > 32) {
            recentInlineDownloads.entries.removeIf { now - it.value > 5_000L }
        }
        return prev != null && (now - prev) < 1_500L
    }

    override fun onBlobDownloadCaptured(
        tabId: Long,
        blobUrl: String,
        stagedFilePath: String,
        suggestedFileName: String,
        mimeType: String,
        sizeBytes: Long,
        referer: String?,
        isPrivate: Boolean
    ) {
        if (isDuplicateInlineDownload("blob:$tabId:${blobUrl.take(200)}:$suggestedFileName")) {
            runCatching { java.io.File(stagedFilePath).delete() }
            return
        }
        val activeTab = _uiState.value.activeTab
        val pageOriginUrl = referer?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
            ?: activeTab.url.takeIf { UrlSanitizer.isSafeWebUrl(it) }
            ?: blobUrl.removePrefix("blob:").removePrefix("BLOB:")
        val autoDownloadState = onSitePermissionState(
            tabId = tabId,
            originUrl = pageOriginUrl,
            category = SitePermissionCategory.AUTO_DOWNLOAD
        )
        if (autoDownloadState == PermissionState.BLOCK) {
            runCatching { java.io.File(stagedFilePath).delete() }
            val strings = appStringsFor(_uiState.value.settings.language)
            showToast(strings.permissionAutoDownloadBlocked)
            return
        }
        val shouldPromptLocation = when (autoDownloadState) {
            PermissionState.ALLOW -> false
            PermissionState.ASK -> true
            else -> _uiState.value.settings.askWhereToDownload
        }
        if (shouldPromptLocation) {
            val prevStaged = _uiState.value.pendingDownload?.stagedFilePath
            if (!prevStaged.isNullOrBlank() && prevStaged != stagedFilePath) {
                runCatching { java.io.File(prevStaged).delete() }
            }
            _uiState.update {
                it.copy(
                    pendingDownload = PendingDownloadPrompt(
                        url = blobUrl,
                        suggestedFileName = suggestedFileName,
                        contentDisposition = null,
                        mimeType = mimeType,
                        contentLengthBytes = sizeBytes.coerceAtLeast(0L),
                        referer = referer,
                        isPrivate = isPrivate,
                        stagedFilePath = stagedFilePath
                    )
                )
            }
        } else {
            val savedName = downloadManager.saveStagedFile(
                stagedFilePath = stagedFilePath,
                sourceUrl = blobUrl,
                fileName = suggestedFileName,
                mimeType = mimeType,
                targetDirPath = _uiState.value.settings.preferredDownloadStoragePath.ifBlank { null }
            )
            if (savedName != null) {
                showToast("Downloading $savedName")
            } else {
                val isIndo = _uiState.value.settings.language == AppLanguage.INDONESIAN
                showToast(if (isIndo) "Gagal menyimpan file unduhan" else "Failed to save downloaded file")
            }
        }
    }

    override fun onBlobDownloadFailed(tabId: Long, blobUrl: String, reason: String) {
        val isIndo = _uiState.value.settings.language == AppLanguage.INDONESIAN
        showToast(
            if (isIndo) "Gagal mengunduh file ($reason)" else "Download failed ($reason)"
        )
    }

    override fun onDownloadRequested(
        url: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
        userAgent: String?,
        referer: String?,
        isPrivate: Boolean
    ) {
        val isIndo = _uiState.value.settings.language == AppLanguage.INDONESIAN
        val isDataUrl = AppDownloadManager.isDataDownloadUrl(url)
        if (!AppDownloadManager.isAllowedDownloadUrl(url) && !isDataUrl) {
            val msg = when {
                url.startsWith("http://", true) || url.startsWith("blob:http://", true) -> {
                    if (isIndo) "Unduhan HTTP tidak terenkripsi diblokir (wajib HTTPS)"
                    else "Unencrypted HTTP downloads are blocked (HTTPS required)"
                }
                else -> if (isIndo) "Tautan unduhan tidak didukung" else "Unsupported download link"
            }
            showToast(msg)
            return
        }
        val activeTab = _uiState.value.activeTab
        if (isDataUrl && isDuplicateInlineDownload("data:${activeTab.id}:${url.hashCode()}:$mimeType")) {
            return
        }
        val suggested = downloadManager.guessFileName(url, contentDisposition, mimeType)
        if (!isDataUrl) {
            val risk = NativeBridge.analyzeDownloadRisk(url, suggested, mimeType.orEmpty())
            if (risk != null && (risk.riskLevel == "CRITICAL" || risk.riskLevel == "HIGH")) {
                NativeBridge.recordSecurityEvent(
                    "DOWNLOAD",
                    "risk=${risk.riskLevel} host=${UrlSanitizer.extractHost(url)} reason=${risk.reason}"
                )
                if (risk.riskLevel == "CRITICAL") {
                    showToast("Warning: unencrypted or risky file (${risk.reason})")
                }
            }
        }
        val pageOriginUrl = referer?.takeIf { UrlSanitizer.isSafeWebUrl(it) }
            ?: activeTab.url.takeIf { UrlSanitizer.isSafeWebUrl(it) }
            ?: url
        val autoDownloadState = onSitePermissionState(
            tabId = activeTab.id,
            originUrl = pageOriginUrl,
            category = SitePermissionCategory.AUTO_DOWNLOAD
        )
        if (autoDownloadState == PermissionState.BLOCK) {
            val strings = appStringsFor(_uiState.value.settings.language)
            showToast(strings.permissionAutoDownloadBlocked)
            return
        }
        val shouldPromptLocation = when (autoDownloadState) {
            PermissionState.ALLOW -> false
            PermissionState.ASK -> true
            else -> _uiState.value.settings.askWhereToDownload
        }
        if (shouldPromptLocation) {
            _uiState.update {
                it.copy(
                    pendingDownload = PendingDownloadPrompt(
                        url = url,
                        suggestedFileName = suggested,
                        contentDisposition = contentDisposition,
                        mimeType = mimeType,
                        contentLengthBytes = contentLength.coerceAtLeast(0L),
                        userAgent = userAgent,
                        referer = referer,
                        isPrivate = isPrivate
                    )
                )
            }
        } else {
            val savedName = if (isDataUrl) {
                downloadManager.saveDataUrl(
                    dataUrl = url,
                    contentDisposition = contentDisposition,
                    mimeType = mimeType,
                    targetDirPath = _uiState.value.settings.preferredDownloadStoragePath.ifBlank { null }
                )
            } else {
                downloadManager.enqueue(
                    url = url,
                    contentDisposition = contentDisposition,
                    mimeType = mimeType,
                    targetDirPath = _uiState.value.settings.preferredDownloadStoragePath.ifBlank { null },
                    estimatedSizeBytes = contentLength.coerceAtLeast(0L),
                    userAgent = userAgent,
                    referer = referer,
                    isPrivate = isPrivate
                )
            }
            if (savedName != null) {
                showToast("Downloading $savedName")
            } else if (isDataUrl) {
                showToast(if (isIndo) "Gagal memproses data unduhan" else "Failed to decode download data")
            }
        }
    }

    override fun onShowFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        fullscreenCallback = callback
        _fullscreenView.value = view
    }

    override fun onHideFullscreen() {
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
        _fullscreenView.value = null
    }

    override fun onRecordHistory(title: String, url: String) {
        viewModelScope.launch(Dispatchers.IO) { repository.recordHistory(title, url) }
    }

    override fun onSiteSettingsLookup(host: String): SiteSettingEntity? =
        _uiState.value.siteSettingsMap[UrlSanitizer.normalizeHost(host)]

    override fun onSitePermissionState(
        tabId: Long,
        originUrl: String,
        category: SitePermissionCategory
    ): PermissionState {
        val st = _uiState.value
        val originInfo = SitePermissionOriginValidator.canonicalize(originUrl)
        val isPrivate = st.tabs.firstOrNull { it.id == tabId }?.isPrivate ?: false
        val snapshot = if (originInfo != null) {
            if (isPrivate) {
                st.privateSessionPermissions[tabId]?.get(originInfo.origin)
                    ?: st.sitePermissionsMap[originInfo.origin]
            } else {
                st.sitePermissionsMap[originInfo.origin]
            }
        } else {
            null
        }
        val legacy = originInfo?.host?.let { st.siteSettingsMap[UrlSanitizer.normalizeHost(it)] }
        return SitePermissionPolicyEngine.effectiveStateFor(
            originInfo = originInfo,
            category = category,
            snapshot = snapshot,
            settings = st.settings,
            legacySiteSetting = legacy,
            isPrivate = isPrivate
        )
    }

    override fun onEvaluateSitePermission(
        tabId: Long,
        originUrl: String,
        permissionCode: String,
        androidRuntimeGranted: Boolean
    ): SitePermissionPolicyOutcome {
        val st = _uiState.value
        val originInfo = SitePermissionOriginValidator.canonicalize(originUrl)
        val isPrivate = st.tabs.firstOrNull { it.id == tabId }?.isPrivate ?: false
        val category = SitePermissionCategory.fromCode(permissionCode)
        val snapshot = if (originInfo != null) {
            if (isPrivate) {
                st.privateSessionPermissions[tabId]?.get(originInfo.origin)
                    ?: st.sitePermissionsMap[originInfo.origin]
            } else {
                st.sitePermissionsMap[originInfo.origin]
            }
        } else {
            null
        }
        val legacy = originInfo?.host?.let { st.siteSettingsMap[UrlSanitizer.normalizeHost(it)] }
        val explicit = when {
            category != null && snapshot?.stateFor(category) != null -> snapshot.stateFor(category)
            category == SitePermissionCategory.JAVASCRIPT && legacy != null ->
                if (legacy.javascriptAllowed) PermissionState.ALLOW else PermissionState.BLOCK
            else -> null
        }
        val defaultState = category?.let { SitePermissionPolicyEngine.defaultStateFor(it, st.settings) }
            ?: PermissionState.BLOCK
        return SitePermissionPolicyEngine.evaluate(
            originUrl = originUrl,
            permissionCode = permissionCode,
            siteState = explicit,
            defaultState = defaultState,
            isPrivate = isPrivate,
            androidRuntimeGranted = androidRuntimeGranted
        )
    }

    override fun onRequestWebPermissionPrompt(prompt: PendingWebPermissionPrompt) {
        _uiState.update { it.copy(pendingWebPermissionPrompt = prompt) }
    }

    override fun onDismissWebPermissionPrompt(requestId: Long) {
        _uiState.update { st ->
            st.copy(
                pendingWebPermissionPrompt = st.pendingWebPermissionPrompt?.takeUnless { it.requestId == requestId },
                pendingAndroidPermissionGrant = st.pendingAndroidPermissionGrant?.takeUnless { it.requestId == requestId }
            )
        }
    }

    override fun onRequestExternalAppLaunch(prompt: PendingExternalAppPrompt) {
        _uiState.update { it.copy(pendingExternalAppPrompt = prompt) }
    }

    override fun onNavigateFallbackUrl(tabId: Long, url: String) {
        val sanitized = UrlSanitizer.stripTrackingParams(url.trim()).first
        if (!UrlSanitizer.isSafeWebUrl(sanitized)) return
        val host = UrlSanitizer.extractHost(sanitized)
        if (host.isNotBlank() && adBlockEngine.isKnownThreatDomain(host)) {
            _uiState.update {
                it.copy(
                    securityWarning = SecurityWarningState(
                        url = sanitized,
                        host = host,
                        reason = "Blocked locally by Raswave Malvertising / Crypto-Miner list.",
                        isCertificateError = false
                    )
                )
            }
            return
        }
        val finalUrl = if (_uiState.value.settings.httpsFirst && sanitized.startsWith("http://", true)) {
            UrlSanitizer.upgradeToHttps(sanitized)
        } else {
            sanitized
        }
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.id == _uiState.value.activeTabId) {
            loadUrlInActiveTab(finalUrl)
        } else {
            val updated = tab.copy(
                url = finalUrl,
                title = host.ifBlank { finalUrl },
                isHttps = finalUrl.startsWith("https://", true),
                isLoading = true,
                loadProgress = 10
            )
            replaceTab(updated)
            webViewPool.getExisting(tabId)?.let { webViewPool.loadUrl(updated, finalUrl) }
        }
    }

    fun confirmExternalAppLaunch() {
        val prompt = _uiState.value.pendingExternalAppPrompt ?: return
        _uiState.update { it.copy(pendingExternalAppPrompt = null) }
        val launched = webViewPool.launchConfirmedExternalApp(prompt)
        if (!launched && prompt.fallbackUrl.isNullOrBlank()) {
            showToast("No app found to open ${prompt.scheme}: link")
        }
    }

    fun dismissExternalAppLaunch() {
        _uiState.update { it.copy(pendingExternalAppPrompt = null) }
    }

    override fun onPermissionDeniedNotice(
        tabId: Long,
        originUrl: String,
        categories: List<SitePermissionCategory>,
        reason: String
    ) {
        val strings = appStringsFor(_uiState.value.settings.language)
        when (reason) {
            "insecure_http_origin",
            "untrusted_punycode_origin",
            MicrophoneDiagnosticStatus.INSECURE_HTTP.code,
            MicrophoneDiagnosticStatus.UNTRUSTED_ORIGIN.code,
            MicrophoneDiagnosticStatus.INVALID_ORIGIN.code -> {
                showToast(strings.permissionInsecureOriginBlocked)
            }
            MicrophoneDiagnosticStatus.NO_HARDWARE.code,
            MicrophoneDiagnosticStatus.PRIVACY_CONTROLS_DISABLED.code,
            MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED.code,
            MicrophoneDiagnosticStatus.MIC_IN_USE.code -> {
                _uiState.update {
                    it.copy(
                        permissionDiagnosticAlert = PermissionDiagnosticAlert(
                            originUrl = originUrl,
                            statusCode = reason,
                            categories = categories,
                            shouldOpenAppSettings = reason == MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED.code
                        )
                    )
                }
            }
            else -> if (categories.isNotEmpty()) {
                showToast(strings.permissionBlockedNotice)
            }
        }
    }

    override fun onDiagnoseMicrophone(
        tabId: Long,
        originUrl: String,
        ownBrowserHasActiveMic: Boolean
    ): MicrophoneDiagnosticOutcome {
        val st = _uiState.value
        val originInfo = SitePermissionOriginValidator.canonicalize(originUrl)
        val isPrivate = st.tabs.firstOrNull { it.id == tabId }?.isPrivate ?: false
        val snapshot = if (originInfo != null) {
            if (isPrivate) {
                st.privateSessionPermissions[tabId]?.get(originInfo.origin)
                    ?: st.sitePermissionsMap[originInfo.origin]
            } else {
                st.sitePermissionsMap[originInfo.origin]
            }
        } else {
            null
        }
        val androidGranted = ContextCompat.checkSelfPermission(
            app,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        return SitePermissionPolicyEngine.diagnoseMicrophone(
            originUrl = originUrl,
            siteState = snapshot?.microphone,
            defaultState = st.settings.defaultPermMicrophone,
            isPrivate = isPrivate,
            hasMicHardware = MicrophoneEnvironmentInspector.hasMicrophoneHardware(app),
            androidPermGranted = androidGranted,
            androidPermPermanentlyDenied = false,
            androidPrivacyBlocked = MicrophoneEnvironmentInspector.isMicrophonePrivacySilenced(app),
            micInUseByOtherApp = MicrophoneEnvironmentInspector.isMicrophoneBusyByOtherApp(
                context = app,
                ownBrowserHasActiveMic = ownBrowserHasActiveMic
            )
        )
    }

    override fun getCurrentSettings(): BrowserSettings = _uiState.value.settings

    override fun isTabPrivate(tabId: Long): Boolean =
        _uiState.value.tabs.firstOrNull { it.id == tabId }?.isPrivate ?: false

    override fun onRenderProcessGone(tabId: Long, didCrash: Boolean) {
        NativeBridge.recordDiagnosticEvent("CRASH", "webview_renderer didCrash=$didCrash")
        _uiState.update { st ->
            st.copy(
                tabs = st.tabs.map {
                    if (it.id == tabId) {
                        it.copy(isSuspended = true, isLoading = false, loadProgress = 0)
                    } else it
                },
                statusMessage = if (didCrash) {
                    "Renderer restarted after a page crash. Tap reload to restore."
                } else {
                    "Tab paused by Android to reclaim memory. Tap reload to resume."
                }
            )
        }
        syncDeepFreezeAfterMutation()
        refreshMemorySnapshot()
    }

    override fun onOpenUrlInNewTab(sourceTabId: Long, url: String) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return
        val parentTab = _uiState.value.tabs.firstOrNull { it.id == sourceTabId }
        val isPriv = parentTab?.isPrivate ?: _uiState.value.activeTab.isPrivate
        val group = if (isPriv) "Private" else (parentTab?.groupName ?: "General")
        val host = UrlSanitizer.extractHost(url)
        if (adBlockEngine.isKnownThreatDomain(host)) {
            _uiState.update {
                it.copy(
                    securityWarning = SecurityWarningState(
                        url = url,
                        host = host,
                        reason = "Blocked locally by Raswave Malvertising / Crypto-Miner list.",
                        isCertificateError = false
                    )
                )
            }
            return
        }
        viewModelScope.launch(Dispatchers.Main) {
            if (parentTab != null && !parentTab.isHome && !parentTab.isSuspended && !parentTab.isPrivate) {
                webViewPool.saveLiveTabState(parentTab.id)
                webViewPool.captureThumbnail(parentTab.id)
            }
            createNewTab(
                url = url,
                isPrivate = isPriv,
                groupName = group,
                parentTabId = parentTab?.id
            )
        }
    }

    override fun onCreatePopupTab(sourceTabId: Long): TabItem? {
        val state = _uiState.value
        val parentTab = state.tabs.firstOrNull { it.id == sourceTabId }
        val isPriv = parentTab?.isPrivate ?: state.activeTab.isPrivate
        val group = if (isPriv) "Private" else (parentTab?.groupName ?: "General")
        if (parentTab != null && !parentTab.isHome && !parentTab.isSuspended && !parentTab.isPrivate) {
            val parentId = parentTab.id
            // Defer parent snapshot off Chromium's synchronous onCreateWindow stack.
            viewModelScope.launch(Dispatchers.Main) {
                if (_uiState.value.tabs.any { it.id == parentId && !it.isSuspended }) {
                    webViewPool.saveLiveTabState(parentId)
                    webViewPool.captureThumbnail(parentId)
                }
            }
        }
        val popupTab = TabItem(
            id = tabIdSeq.incrementAndGet(),
            url = "about:blank",
            title = if (state.settings.language == AppLanguage.INDONESIAN) "Memuat..." else "Loading...",
            isPrivate = isPriv,
            groupName = group,
            parentTabId = parentTab?.id,
            isLoading = true,
            loadProgress = 10,
            lastActiveAt = System.currentTimeMillis()
        )
        if (parentTab != null) {
            popupParents[popupTab.id] = parentTab.id
        }
        _uiState.update { st ->
            st.copy(
                tabs = st.tabs + popupTab,
                activeTabId = popupTab.id,
                currentRoute = ScreenRoute.BROWSER,
                menuSheetVisible = false,
                shieldSheetVisible = false
            )
        }
        return popupTab
    }

    override fun onAbortPopupTab(tabId: Long) {
        val preferredParent = popupParents.remove(tabId)
        popupParents.entries.removeIf { it.value == tabId }
        synchronized(blockedLock) { pendingTabBlocked.remove(tabId) }
        VisualCache.removeThumbnail(tabId)
        TabStateStore.delete(app, tabId)
        webViewPool.suspendTab(tabId)
        _uiState.update { state ->
            val remaining = state.tabs.filterNot { it.id == tabId }
            if (remaining.size == state.tabs.size) {
                return@update state
            }
            if (remaining.isEmpty()) {
                val replacement = TabItem(id = tabIdSeq.incrementAndGet(), title = "New Tab")
                state.copy(tabs = listOf(replacement), activeTabId = replacement.id)
            } else {
                val nextActive = if (state.activeTabId == tabId) {
                    if (preferredParent != null && remaining.any { it.id == preferredParent }) {
                        preferredParent
                    } else {
                        remaining.last().id
                    }
                } else {
                    state.activeTabId
                }
                state.copy(tabs = remaining, activeTabId = nextActive)
            }
        }
        syncDeepFreezeAfterMutation()
        refreshMemorySnapshot()
    }

    override fun onClosePopupTab(tabId: Long) {
        viewModelScope.launch(Dispatchers.Main.immediate) {
            if (_uiState.value.tabs.any { it.id == tabId }) {
                closeTab(tabId)
            } else {
                popupParents.remove(tabId)
            }
        }
    }

    override fun getEnabledExtensions(): List<BrowserExtension> =
        _uiState.value.extensions.filter { it.enabled }

    override fun onSwitchSearchEngineAndSearch(
        tabId: Long,
        engine: SearchEngine,
        query: String,
        setAsDefault: Boolean
    ) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return
        viewModelScope.launch(Dispatchers.Main.immediate) {
            if (setAsDefault) {
                updateSettings { it.copy(searchEngine = engine) }
                val isIndo = _uiState.value.settings.language == AppLanguage.INDONESIAN
                showToast(
                    if (isIndo) "Mesin pencari diubah ke ${engine.label}"
                    else "Default search engine set to ${engine.label}"
                )
            }
            val encoded = runCatching { java.net.URLEncoder.encode(cleanQuery, "UTF-8") }.getOrNull() ?: return@launch
            val searchUrl = engine.searchUrlTemplate.replace("%s", encoded)
            val targetTab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: _uiState.value.activeTab
            val host = UrlSanitizer.extractHost(searchUrl)
            val updated = targetTab.copy(
                url = searchUrl,
                title = host.ifBlank { searchUrl },
                isSuspended = false,
                isLoading = true,
                loadProgress = 10,
                lastActiveAt = System.currentTimeMillis(),
                isHttps = searchUrl.startsWith("https://", true),
                hasTlsError = false,
                hasUnsavedForm = false,
                isReaderMode = false
            )
            webViewPool.setPendingRestoreMode(updated.id, useSavedState = false)
            TabStateStore.delete(app, updated.id)
            replaceTab(updated)
            webViewPool.loadUrl(updated, searchUrl)
            persistNormalTabs()
        }
    }

    override fun onShowFileChooser(request: WebFileChooserRequest): Boolean {
        _uiState.update { it.copy(pendingFileChooserRequest = request) }
        return true
    }

    fun consumeFileChooserRequest() {
        _uiState.update { it.copy(pendingFileChooserRequest = null) }
    }

    fun deliverFileChooserResult(uris: Array<Uri>?) {
        _uiState.update { it.copy(pendingFileChooserRequest = null) }
        webViewPool.deliverFileChooserResult(uris)
    }

    fun cancelFileChooser() {
        _uiState.update { it.copy(pendingFileChooserRequest = null) }
        webViewPool.cancelPendingFileChooser()
    }

    override fun onWebContextMenu(request: WebContextMenuRequest) {
        _uiState.update { it.copy(pendingContextMenu = request) }
    }

    fun dismissWebContextMenu() {
        _uiState.update { it.copy(pendingContextMenu = null) }
    }

    fun openContextMenuUrlInNewTab(url: String, isPrivate: Boolean) {
        _uiState.update { it.copy(pendingContextMenu = null) }
        if (!UrlSanitizer.isSafeWebUrl(url)) return
        val group = if (isPrivate) "Private" else _uiState.value.activeTab.groupName
        createNewTab(url = url, isPrivate = isPrivate, groupName = group)
    }

    fun saveContextMenuImage(imageUrl: String) {
        _uiState.update { it.copy(pendingContextMenu = null) }
        if (!UrlSanitizer.isSafeWebUrl(imageUrl)) {
            showToast(
                if (_uiState.value.settings.language == AppLanguage.INDONESIAN) "URL gambar tidak didukung"
                else "Unsupported image URL"
            )
            return
        }
        val active = _uiState.value.activeTab
        onDownloadRequested(
            url = imageUrl,
            contentDisposition = null,
            mimeType = null,
            contentLength = 0L,
            referer = active.url.takeIf { it.startsWith("https://", true) },
            isPrivate = active.isPrivate
        )
    }

    fun addActiveTabToHomeScreen() {
        val active = _uiState.value.activeTab
        val url = active.url.trim()
        val isIndo = _uiState.value.settings.language == AppLanguage.INDONESIAN
        if (active.isHome || !UrlSanitizer.isSafeWebUrl(url)) {
            showToast(if (isIndo) "Halaman ini tidak dapat dijadikan shortcut" else "This page cannot be pinned")
            return
        }
        viewModelScope.launch {
            val result = HomeShortcutHelper.requestPinSiteShortcut(app, url, active.title)
            val strings = appStringsFor(_uiState.value.settings.language)
            val msg = when (result) {
                HomeShortcutResult.REQUESTED -> strings.shortcutAdded
                HomeShortcutResult.UNSUPPORTED_LAUNCHER -> strings.shortcutUnsupported
                HomeShortcutResult.INVALID_URL,
                HomeShortcutResult.FAILED -> strings.shortcutFailed
            }
            showToast(msg)
        }
    }

    override fun onCleared() {
        idleMonitorJob?.cancel()
        autoDeepFreezeJob?.cancel()
        statsPersistJob?.cancel()
        filteredFlushJob?.cancel()
        blockedFlushJob?.cancel()
        suggestJob?.cancel()
        translateJobs.values.forEach { it.cancel() }
        translateJobs.clear()
        dynamicTranslateJobs.values.forEach { it.cancel() }
        dynamicTranslateJobs.clear()
        translateGenerations.clear()
        fullscreenCallback = null
        _fullscreenView.value = null
        webViewPool.cancelPendingFileChooser()
        webViewPool.destroyAll()
        downloadManager.release()
        super.onCleared()
    }
}
