package com.example.core

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light")
}

enum class UiSurfaceStyle(val label: String) {
    STANDARD("Standard"),
    FROSTED("Frosted Blur")
}

enum class ReaderTheme(val code: String) {
    LIGHT("LIGHT"),
    SEPIA("SEPIA"),
    DARK("DARK")
}

enum class ProtectionLevel(val label: String, val subtitle: String) {
    STANDARD("Standard", "Blocks ads, trackers, miners, and malicious domains with high site compatibility."),
    STRICT("Strict", "Adds third-party script/pixel blocking, strict HTTPS-first, and stronger fingerprinting mitigation."),
    CUSTOM("Custom", "Uses your individual filter, cookie, referrer, and script controls.")
}

enum class MemoryMode(
    val label: String,
    val maxActiveTabs: Int,
    val suspendAfterSecs: Long,
    val autoClearCacheMb: Long,
    val summary: String
) {
    BALANCED("Balanced", 3, 180L, 96L, "Ideal for 3 GB RAM devices. Suspends idle tabs after 3 min."),
    PERFORMANCE("Performance", 6, 600L, 160L, "Keeps up to 6 live tabs ready for instant switching."),
    ULTRA_SAVER("Ultra Saver", 1, 45L, 48L, "Aggressive 2 GB RAM optimization. Only 1 active WebView kept live.")
}

enum class DohProvider(val label: String, val endpoint: String, val blocksThreats: Boolean) {
    CLOUDFLARE("Cloudflare", "https://cloudflare-dns.com/dns-query", false),
    CLOUDFLARE_SECURITY("Cloudflare Security", "https://security.cloudflare-dns.com/dns-query", true),
    QUAD9("Quad9 (Malware Block)", "https://dns.quad9.net:5053/dns-query", true),
    ADGUARD("AdGuard DNS (Ad Block)", "https://dns.adguard-dns.com/resolve", true),
    GOOGLE("Google DoH", "https://dns.google/resolve", false),
    CUSTOM("Custom Endpoint", "", false)
}

enum class SearchEngine(val label: String, val searchUrlTemplate: String, val homeUrl: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com"),
    BRAVE("Brave Search", "https://search.brave.com/search?q=%s", "https://search.brave.com"),
    BING("Bing", "https://www.bing.com/search?q=%s", "https://www.bing.com"),
    GOOGLE("Google", "https://www.google.com/search?q=%s", "https://www.google.com"),
    STARTPAGE("Startpage", "https://www.startpage.com/do/search?query=%s", "https://www.startpage.com"),
    YAHOO("Yahoo!", "https://search.yahoo.com/search?p=%s", "https://search.yahoo.com"),
    YANDEX("Yandex", "https://yandex.com/search/?text=%s", "https://yandex.com")
}

enum class FilterCategory(val code: String, val label: String) {
    AD("AD", "Ads"),
    TRACKER("TRACKER", "Trackers"),
    ANALYTICS("ANALYTICS", "Analytics"),
    SOCIAL("SOCIAL", "Social"),
    MINER("MINER", "Crypto Miners"),
    FINGERPRINT("FINGERPRINT", "Fingerprinting"),
    MALVERTISING("MALVERTISING", "Malvertising"),
    THIRD_PARTY("THIRD_PARTY", "Third-Party"),
    CUSTOM("CUSTOM", "Custom Rules"),
    ALLOWED("ALLOWED", "Allowed");

    companion object {
        fun fromCode(code: String): FilterCategory =
            entries.firstOrNull { it.code == code } ?: AD
    }
}

enum class AppLanguage(
    val code: String,
    val label: String,
    val acceptLanguageHeader: String
) {
    ENGLISH("en", "English", "en-US,en;q=0.9"),
    INDONESIAN("id", "Bahasa Indonesia", "id-ID,id;q=0.9,en-US;q=0.8")
}

enum class ScreenRoute {
    BROWSER,
    TABS,
    PRIVACY,
    BOOKMARKS,
    HISTORY,
    DOWNLOADS,
    MEMORY,
    EXTENSIONS,
    SETTINGS,
    SITE_SETTINGS,
    ABOUT,
    ONBOARDING
}

data class FilterDecision(
    val blocked: Boolean,
    val category: FilterCategory,
    val matchedRule: String,
    val estimatedBytesSaved: Long
)

data class TabItem(
    val id: Long,
    val url: String = "",
    val title: String = "New Tab",
    val isPrivate: Boolean = false,
    val isPinned: Boolean = false,
    val isSuspended: Boolean = false,
    val desktopMode: Boolean = false,
    val groupName: String = "General",
    val lastActiveAt: Long = System.currentTimeMillis(),
    val blockedAds: Int = 0,
    val blockedTrackers: Int = 0,
    val blockedRequests: Int = 0,
    val estimatedBytesSaved: Long = 0L,
    val isLoading: Boolean = false,
    val loadProgress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isHttps: Boolean = false,
    val hasTlsError: Boolean = false,
    val hasUnsavedForm: Boolean = false,
    val isReaderMode: Boolean = false,
    val parentTabId: Long? = null
) {
    val isHome: Boolean get() = url.isBlank()
    val host: String get() = UrlSanitizer.extractHost(url)
    val estimatedRamMb: Double
        get() = when {
            isHome -> 2.5
            isSuspended -> 0.4
            else -> 42.0
        }
}

enum class StartPageBackground(val label: String) {
    CLEAN("Clean"),
    MIST("Mist"),
    SAND("Sand"),
    SLATE("Slate"),
    DUSK("Dusk"),
    OCEAN("Ocean")
}

data class BrowserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val uiSurfaceStyle: UiSurfaceStyle = UiSurfaceStyle.STANDARD,
    val dynamicColor: Boolean = false,
    val protectionLevel: ProtectionLevel = ProtectionLevel.STANDARD,
    val adBlockEnabled: Boolean = true,
    val antiTrackingEnabled: Boolean = true,
    val blockThirdPartyScripts: Boolean = false,
    val blockThirdPartyCookies: Boolean = true,
    val stripTrackingParams: Boolean = true,
    val sendDoNotTrack: Boolean = true,
    val referrerPolicyStrict: Boolean = true,
    val fingerprintProtectionEnabled: Boolean = true,
    val httpsFirst: Boolean = true,
    val blockPopups: Boolean = true,
    val safeBrowsingEnabled: Boolean = true,
    val dohEnabled: Boolean = true,
    val dohProvider: DohProvider = DohProvider.CLOUDFLARE_SECURITY,
    val customDohEndpoint: String = "",
    val memoryMode: MemoryMode = MemoryMode.BALANCED,
    val lowRamMode: Boolean = false,
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val customHomepage: String = "",
    val textZoomPercent: Int = 100,
    val restoreTabsOnStartup: Boolean = true,
    val javascriptEnabled: Boolean = true,
    val showFavorites: Boolean = true,
    val showFrequentlyVisited: Boolean = true,
    val showRecentlyVisited: Boolean = true,
    val showReadingList: Boolean = true,
    val showPrivacyReport: Boolean = true,
    val hiddenDefaultFavorites: Set<String> = emptySet(),
    val startPageBackground: StartPageBackground = StartPageBackground.CLEAN,
    val customWallpaperPath: String = "",
    val wallpaperSource: WallpaperSourceType = WallpaperSourceType.NONE,
    val builtinWallpaperId: String = "",
    val wallpaperBlurDp: Float = 0f,
    val wallpaperBrightness: Float = 1.0f,
    val wallpaperOverlayDarkness: Float = 0.35f,
    val wallpaperOpacity: Float = 1.0f,
    val wallpaperScaleMode: WallpaperScaleMode = WallpaperScaleMode.COVER,
    val wallpaperPosition: WallpaperPosition = WallpaperPosition.CENTER,
    val reduceMotion: Boolean = false,
    val dataSaverEnabled: Boolean = false,
    val dataSaverBlockImages: Boolean = false,
    val dataSaverBlockFontsAndMedia: Boolean = true,
    val dataSaverPreferCache: Boolean = true,
    val askWhereToDownload: Boolean = true,
    val searchSuggestionsEnabled: Boolean = true,
    val openCrossSiteLinksInNewTab: Boolean = true,
    val language: AppLanguage = AppLanguage.ENGLISH,
    val customDownloadTreeUri: String = "",
    val customDownloadFolderLabel: String = "",
    val preferredDownloadStoragePath: String = "",
    val webDarkModeEnabled: Boolean = false,
    val betaUpdatesEnabled: Boolean = false,
    val readerTheme: ReaderTheme = ReaderTheme.DARK,
    val readerFontSizeSp: Int = 18,
    val autoDeepFreezeEnabled: Boolean = true,
    val autoDeepFreezeDelaySecs: Long = 45L,
    val defaultPermCamera: PermissionState = PermissionState.ASK,
    val defaultPermMicrophone: PermissionState = PermissionState.ASK,
    val defaultPermLocation: PermissionState = PermissionState.ASK,
    val defaultPermNotifications: PermissionState = PermissionState.ASK,
    val defaultPermClipboard: PermissionState = PermissionState.ASK,
    val defaultPermAutoDownload: PermissionState = PermissionState.ASK,
    val defaultPermAutoplay: PermissionState = PermissionState.BLOCK,
    val defaultPermCookies: PermissionState = PermissionState.ALLOW,
    val defaultPermSiteStorage: PermissionState = PermissionState.ALLOW,
    val defaultPermFileAccess: PermissionState = PermissionState.ASK,
    val rememberTranslateTargetLang: Boolean = true,
    val lastTranslateTargetLang: String = ""
)

data class DownloadStorageOption(
    val id: String,
    val label: String,
    val freeSpaceLabel: String,
    val path: String
)

data class PendingDownloadPrompt(
    val url: String,
    val suggestedFileName: String,
    val contentDisposition: String?,
    val mimeType: String?,
    val contentLengthBytes: Long,
    val userAgent: String? = null,
    val referer: String? = null,
    val isPrivate: Boolean = false,
    val stagedFilePath: String? = null
)

data class PrivacyStatsSnapshot(
    val totalAdsBlocked: Long = 0L,
    val totalTrackersBlocked: Long = 0L,
    val totalAnalyticsBlocked: Long = 0L,
    val totalSocialBlocked: Long = 0L,
    val totalMinersBlocked: Long = 0L,
    val totalFingerprintBlocked: Long = 0L,
    val totalMalvertisingBlocked: Long = 0L,
    val totalRequestsFiltered: Long = 0L,
    val totalParamsStripped: Long = 0L,
    val totalEstimatedBytesSaved: Long = 0L,
    val httpsNavigations: Long = 0L,
    val httpUpgrades: Long = 0L,
    val dnsQueries: Long = 0L,
    val dnsBlocked: Long = 0L,
    val dnsCacheHits: Long = 0L,
    val loadedRuleCount: Int = 0,
    val dataSaverRequestsSaved: Long = 0L,
    val dataSaverEstimatedBytesSaved: Long = 0L
)

enum class DeepFreezeState(val code: String) {
    ACTIVE("ACTIVE"),
    SOFT_SUSPENDED("SOFT_SUSPENDED"),
    DEEP_FROZEN("DEEP_FROZEN"),
    RESTORING("RESTORING");

    companion object {
        fun fromCode(code: String): DeepFreezeState =
            entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: ACTIVE
    }
}

data class DeviceMemorySnapshot(
    val totalRamMb: Long = 0L,
    val availableRamMb: Long = 0L,
    val isLowMemory: Boolean = false,
    val appProcessPssMb: Double = 0.0,
    val appProcessRssMb: Double = 0.0,
    val appHeapUsedMb: Double = 0.0,
    val appHeapMaxMb: Double = 0.0,
    val nativeHeapAllocatedMb: Double = 0.0,
    val rendererProcessPssMb: Double = 0.0,
    val rendererProcessRssMb: Double = 0.0,
    val rendererProcessCount: Int = 0,
    val rendererMeasurementAvailable: Boolean = false,
    val activeWebViewCount: Int = 0,
    val liveTabCount: Int = 0,
    val suspendedTabCount: Int = 0,
    val frozenTabCount: Int = 0,
    val deepFreezeActive: Boolean = false,
    val deepFreezeState: DeepFreezeState = DeepFreezeState.ACTIVE,
    val deepFreezeReason: String = "",
    val diskCacheMb: Double = 0.0,
    val bitmapCacheMb: Double = 0.0
) {
    val webViewCacheMb: Double get() = diskCacheMb
}

data class SitePermissionEntry(
    val host: String,
    val shieldsEnabled: Boolean = true,
    val javascriptAllowed: Boolean = true,
    val desktopMode: Boolean = false
)

data class WebApiAuditItem(
    val capability: String,
    val status: AuditStatus,
    val detail: String
)

enum class AuditStatus(val label: String) {
    ENFORCED("Enforced"),
    PARTIAL("Partial (JS)"),
    UNSUPPORTED("WebView Limit")
}

data class SecurityWarningState(
    val url: String,
    val host: String,
    val reason: String,
    val isCertificateError: Boolean
)

enum class ReleaseChannel(val storageKey: String, val label: String) {
    STABLE("stable", "Stable"),
    BETA("beta", "Beta");

    companion object {
        fun fromStorageKey(raw: String?): ReleaseChannel? = when (raw?.trim()?.lowercase()) {
            "stable" -> STABLE
            "beta" -> BETA
            else -> null
        }
    }
}

data class GithubReleaseInfo(
    val tagName: String,
    val name: String,
    val body: String,
    val versionCode: Int,
    val apkDownloadUrl: String,
    val isPrerelease: Boolean = false
)

sealed class GithubReleaseCheckResult {
    data class UpdateAvailable(val release: GithubReleaseInfo) : GithubReleaseCheckResult()
    data class UpToDate(val latestTag: String) : GithubReleaseCheckResult()
    data class Error(val message: String) : GithubReleaseCheckResult()
}

data class AppUpdateUiState(
    val visible: Boolean = false,
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val downloadProgress: Int = 0,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val release: GithubReleaseInfo? = null,
    val readyApkPath: String? = null
)
