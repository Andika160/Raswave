package com.example.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import com.example.core.AppLanguage

interface AppStrings {
    // Common
    val onLabel: String
    val offLabel: String
    val cancel: String
    val save: String
    val delete: String
    val selected: String
    val add: String
    val reload: String
    val continueLabel: String

    // Omnibox & Start Page
    val searchOrEnterWebsite: String
    val searchPrivately: String
    val searchPrivatelyPlaceholder: String
    val searchOrEnterPlaceholder: String
    val favorites: String
    val frequentlyVisited: String
    val readingList: String
    val recentlyVisited: String
    val privacyReport: String
    val editStartPage: String
    val customizeStartPage: String
    val startPageBackground: String
    val startPageSections: String
    val privateBrowsingTitle: String
    val privateBrowsingSubtitle: String
    val turnOffPrivate: String
    val addFavoriteTitle: String
    val removeFavoriteTitle: String
    val removeFavoriteMessageFormat: String
    val restoreDefaultFavorites: String
    val favoriteNameLabel: String
    val favoriteUrlLabel: String
    val favoriteUrlError: String
    val favoriteWebIconMatched: String
    val favoriteWebIconChecking: String
    val favoriteWebIconDefault: String
    val favoriteWebIconWaiting: String
    val tabPaused: String
    val tabPausedSubtitle: String

    // Menu Sheet
    val newTab: String
    val privateMode: String
    val exitPrivate: String
    val bookmarks: String
    val history: String
    val addBookmark: String
    val removeBookmark: String
    val addReadingList: String
    val removeReadingList: String
    val findOnPage: String
    val closeFindOnPage: String
    val desktopMode: String
    val exitDesktopMode: String
    val readerMode: String
    val exitReaderMode: String
    val share: String
    val download: String
    val websiteSettings: String
    val extensions: String
    val dataSaver: String
    val dataSaverOn: String
    val memorySaver: String
    val downloads: String
    val settings: String
    val aboutRaswave: String
    val tapToTurnOff: String

    // Settings
    val settingsGeneral: String
    val settingsLanguage: String
    val settingsLanguageSubtitle: String
    val settingsSearch: String
    val settingsAppearance: String
    val settingsPrivacyProtectionHeader: String
    val settingsPrivacy: String
    val settingsSecurity: String
    val settingsAdBlock: String
    val settingsDns: String
    val settingsPerfSystemHeader: String
    val settingsAdvanced: String
    val clearHistoryData: String
    val restoreTabsTitle: String
    val restoreTabsSubtitle: String
    val askDownloadTitle: String
    val askDownloadSubtitle: String
    val crossSiteNewTabTitle: String
    val crossSiteNewTabSubtitle: String
    val customHomepageLabel: String
    val searchEngineHeader: String
    val autocompleteHeader: String
    val searchSuggestionsTitle: String
    val searchSuggestionsSubtitle: String
    val themeHeader: String
    val uiSurfaceStyleTitle: String
    val uiSurfaceStyleSubtitle: String
    val uiSurfaceStandardLabel: String
    val uiSurfaceFrostedLabel: String
    val dynamicColorTitle: String
    val dynamicColorSubtitle: String
    val reduceMotionTitle: String
    val reduceMotionSubtitle: String
    val pageTextScaling: String
    val enableDataSaverTitle: String
    val enableDataSaverSubtitle: String
    val blockFontsMediaTitle: String
    val blockFontsMediaSubtitle: String
    val preferCacheTitle: String
    val preferCacheSubtitle: String
    val blockImagesTitle: String
    val blockImagesSubtitle: String

    // Extensions Screen
    val extensionsSubtitle: String
    val extensionsInstallButton: String
    val extensionsActiveCount: String
    val extensionsBuiltInHeader: String
    val extensionsCustomHeader: String
    val extensionsEmptyCustom: String
    val extensionsAllSites: String
    val extensionsImportFile: String
    val extensionsInstallFromUrl: String
    val extensionsWriteScript: String
    val extensionsUrlHint: String
    val extensionsNameHint: String
    val extensionsCodeHint: String
    val extensionsViewScript: String

    // Download & App Updates
    val chooseWhereToDownload: String
    val sizeUnknown: String
    val enterFileNameError: String
    val chooseCustomFolder: String
    val dontShowAgainLabel: String
    val installApkLabel: String
    val openFileLabel: String
    val appUpdatesTitle: String
    val checkForUpdates: String
    val updateAvailableTitle: String
    val updatePopupSubtitle: String
    val updateNowButton: String
    val laterButton: String
    val changelogLabel: String
    val openInBrowserLabel: String
    val checkingUpdatesLabel: String
    val retryLabel: String
    val updateInstallReadyButton: String
    val updateUpToDate: String
    val currentVersionLabel: String

    // In-Page Translation
    val translatePage: String
    val translatingTo: String
    val pageTranslatedTo: String
    val undoLabel: String
    val translateLanguageTitle: String
    val sourceLanguageLabel: String
    val translateToConnector: String
    val translatePreparingLabel: String
    val translateDetectingLabel: String
    val translateApplyingLabel: String
    val translateCancelledLabel: String
    val translateAgainLabel: String
    val translateNowLabel: String
    val cancelLabel: String
    val rememberTargetLanguageLabel: String
    val translateEngineGoogleBadge: String
    val translateEngineBackupBadge: String
    val translateEngineCacheBadge: String
    val translatePartialIframesFormat: String
    val translatePartialTruncatedLabel: String
    val translateSameLanguageHint: String
    val translateNoTextLabel: String
    val translateErrorNetworkLabel: String
    val translateErrorRateLimitLabel: String
    val translateErrorTimeoutLabel: String
    val translateErrorUnsupportedLabel: String
    val translateErrorGenericLabel: String

    // About Licenses
    val openSourceLicensesTitle: String
    val tapLicenseHint: String

    // App Cache & Custom Wallpaper
    val clearAppCache: String
    val clearAppCacheSubtitle: String
    val appCacheClearedPrefix: String
    val customWallpaper: String
    val chooseWallpaper: String
    val removeWallpaper: String
    val wallpaperUpdated: String
    val wallpaperRemoved: String
    val wallpaperFailed: String

    // Long-press context menu
    val openInNewTab: String
    val openImageInNewTab: String
    val copyLink: String
    val saveImage: String
    val shareImageLink: String
    val linkCopied: String

    // Web dark mode
    val webDarkModeTitle: String
    val webDarkModeSubtitle: String
    val webDarkModeLightHint: String
    val webDarkModeUnsupported: String

    // Home screen shortcut
    val addToHomeScreen: String
    val shortcutAdded: String
    val shortcutUnsupported: String
    val shortcutFailed: String

    // Release channel updates
    val betaUpdatesTitle: String
    val betaUpdatesSubtitle: String
    val versionAvailableFormat: String
    val downloadingUpdatesLabel: String

    // Tab Manager, Downloads & Security localization
    val searchTabs: String
    val tabsSegmentLabel: String
    val privateSegmentLabel: String
    val tabGroupsTitle: String
    val tabsCountFormat: String
    val turnOffLabel: String
    val recentlyClosedFormat: String
    val recentlyClosedTitle: String
    val closeAllTabsDesc: String
    val closeTabDesc: String
    val clearTextDesc: String
    val doneLabel: String
    val newTabLabel: String
    val newPrivateTabLabel: String
    val noOpenTabsTitle: String
    val noOpenTabsMessage: String
    val privateModeEmptyMessage: String
    val tabGroupAll: String
    val tabGroupGeneral: String
    val tabPausedBadge: String
    val suspendTabDesc: String
    val unpinTabDesc: String
    val shareLinkTitle: String
    val connectionNotSecureTitle: String
    val blockedThreatDomainTitle: String
    val goBackSafelyLabel: String
    val proceedAnywayLabel: String
    val downloadsSubtitle: String
    val clearFinishedDesc: String
    val noDownloadsTitle: String
    val noDownloadsMessage: String
    val unknownSizeLabel: String
    val downloadCatAll: String
    val downloadCatApps: String
    val downloadCatDocuments: String
    val downloadCatMedia: String
    val downloadCatArchives: String
    val downloadCatOther: String
    val pauseDesc: String
    val resumeDesc: String
    val cancelDesc: String
    val deleteDownloadDesc: String
    val noDownloadsInCategory: String
    val pauseAllLabel: String
    val resumeAllLabel: String
    val retryFailedLabel: String
    val retryDesc: String
    val avgSpeedPrefix: String
    val retryingLabel: String
    val queuedLabel: String
    val connStatusSingle: String

    // Reader Mode controls
    val readerThemeLight: String
    val readerThemeSepia: String
    val readerThemeDark: String
    val readerFontSmallerDesc: String
    val readerFontLargerDesc: String
    val readerExitShort: String

    // Tab Group management & tab actions
    val newGroupLabel: String
    val renameGroupTitle: String
    val createGroupTitle: String
    val groupNameHint: String
    val moveToGroupTitle: String
    val duplicateTabLabel: String
    val pinTabDesc: String
    val tabActionsTitle: String

    // Clear data confirmation & About code licenses
    val agreeLabel: String
    val confirmClearAllDataTitle: String
    val confirmClearAllDataMessage: String
    val confirmClearHistoryTitle: String
    val confirmClearHistoryMessage: String
    val historySubtitle: String
    val searchHistoryHint: String
    val noHistoryTitle: String
    val noHistoryMessage: String
    val clearHistoryDesc: String
    val removeEntryDesc: String
    val licenseCodeUsedTitle: String
    val licenseFilesUsedTitle: String
    val copyCodeLabel: String
    val codeCopiedLabel: String
    val closeLabel: String
    val architectureTransparencyTitle: String
    val privateSearchBannerHint: String
    val quickAccessTitle: String
    val searchViaFormat: String
    val deepFreezeTitle: String
    val deepFreezeButtonLabel: String
    val deepFreezeActiveBadge: String
    val deepFreezeStandbyBadge: String
    val deepFreezeSoftBadge: String
    val deepFreezeRestoringBadge: String
    val deepFreezeSubtitle: String
    val memoryBreakdownHeader: String
    val appPssLabel: String
    val appRssLabel: String
    val javaHeapLabel: String
    val nativeHeapLabel: String
    val rendererMemoryLabel: String
    val rendererOsRestrictedLabel: String
    val activeWebViewsLabel: String
    val frozenTabsLabel: String
    val diskCacheLabel: String
    val bitmapCacheLabel: String
    val autoDeepFreezeHeader: String
    val autoDeepFreezeTitle: String
    val autoDeepFreezeSubtitle: String
    val autoDeepFreezeDelayLabel: String
    val autoDeepFreezeDelayChipFormat: String
    val autoDeepFreezeFooter: String
    val autoDeepFreezeStatusFormat: String
    val freezeAllTabsNowDesc: String
    val onboardingSkip: String
    val onboardingBack: String
    val onboardingContinue: String
    val onboardingGetStarted: String
    val onboardingStartBrowsing: String
    val onboardingStepFormat: String
    val onboardingWelcomeTitle: String
    val onboardingWelcomeSubtitle: String
    val onboardingFeaturePrivacy: String
    val onboardingFeatureMemory: String
    val onboardingFeatureRust: String
    val onboardingSearchTitle: String
    val onboardingSearchSubtitle: String
    val onboardingSearchPrivacyHint: String
    val onboardingThemeTitle: String
    val onboardingThemeSubtitle: String
    val onboardingThemeSystem: String
    val onboardingThemeLight: String
    val onboardingThemeDark: String
    val onboardingThemeSystemHint: String
    val onboardingThemeLightHint: String
    val onboardingThemeDarkHint: String
    val onboardingReadyTitle: String
    val onboardingReadySubtitle: String
    val onboardingSummaryHeader: String
    val onboardingChangeLabel: String
    val onboardingDefaultBrowserLabel: String
    val onboardingDefaultBrowserHint: String
    val onboardingDefaultBrowserSet: String
    val onboardingDefaultBrowserActive: String
    val restartOnboardingTitle: String
    val restartOnboardingSubtitle: String
    val wallpaperStudioTitle: String
    val wallpaperCustomizeAction: String
    val wallpaperTabLibrary: String
    val wallpaperTabCustom: String
    val wallpaperTabAdjust: String
    val wallpaperCategoryAll: String
    val wallpaperCategoryNature: String
    val wallpaperCategoryAbstract: String
    val wallpaperCategoryNightSky: String
    val wallpaperCategoryMinimal: String
    val wallpaperCategoryDarkArt: String
    val wallpaperDefaultGradients: String
    val wallpaperBuiltinCollection: String
    val wallpaperCustomEmptyTitle: String
    val wallpaperCustomEmptyHint: String
    val wallpaperCustomFormatsHint: String
    val wallpaperImportFromGallery: String
    val wallpaperReplaceImage: String
    val wallpaperRestoreDefault: String
    val wallpaperFullscreenPreview: String
    val wallpaperBlurLabel: String
    val wallpaperBrightnessLabel: String
    val wallpaperOverlayLabel: String
    val wallpaperOpacityLabel: String
    val wallpaperScalingLabel: String
    val wallpaperScaleCover: String
    val wallpaperScaleContain: String
    val wallpaperPositionLabel: String
    val wallpaperPosTop: String
    val wallpaperPosCenter: String
    val wallpaperPosBottom: String
    val wallpaperPosLeft: String
    val wallpaperPosRight: String
    val wallpaperResetLabel: String
    val wallpaperResetAdjustments: String
    val wallpaperApplyLabel: String
    val wallpaperProcessingLabel: String
    val wallpaperActiveLabel: String
    // Start Page Voice & Visual Search
    val voiceSearchLabel: String
    val voiceSearchPrompt: String
    val voiceSearchListening: String
    val voiceSearchNoMatch: String
    val voiceSearchPermissionDenied: String
    val voiceSearchRetry: String
    val voiceSearchTypeInstead: String
    val voiceSearchUnavailable: String
    val imageSearchLabel: String
    val imageSearchSheetTitle: String
    val imageSearchTakePhoto: String
    val imageSearchTakePhotoSubtitle: String
    val imageSearchFromGallery: String
    val imageSearchFromGallerySubtitle: String
    val imageSearchCameraUnavailable: String
    val imageSearchCameraPermissionDenied: String
    val imageSearchFallbackNote: String

    // Site Permissions Manager & Quick Site Settings
    val siteSettingsTitle: String
    val siteSettingsSubtitle: String
    val siteSettingsAllSitesButton: String
    val siteSettingsAllSitesHeader: String
    val siteSettingsDefaultsHeader: String
    val siteSettingsDevicePermsHeader: String
    val siteSettingsBehaviorPermsHeader: String
    val siteSettingsEmptySitesTitle: String
    val siteSettingsEmptySitesMessage: String
    val siteSettingsSearchHint: String
    val siteSettingsResetOrigin: String
    val siteSettingsDeleteData: String
    val siteSettingsClearAll: String
    val siteSettingsClearAllConfirmTitle: String
    val siteSettingsClearAllConfirmMessage: String
    val siteSettingsFilterAll: String
    val siteSettingsFilterCustom: String
    val siteSettingsCustomCountFormat: String
    val siteSettingsDefaultLabel: String
    val siteSettingsUseDefaultLabel: String
    val siteSettingsPrivateSessionNote: String
    val siteSettingsInsecureHttpNote: String
    val permStatusAllow: String
    val permStatusBlock: String
    val permStatusAsk: String
    val permStatusNotSupported: String
    val permCameraTitle: String
    val permMicrophoneTitle: String
    val permLocationTitle: String
    val permNotificationsTitle: String
    val permClipboardTitle: String
    val permPopupsTitle: String
    val permAutoDownloadTitle: String
    val permAutoplayTitle: String
    val permJavascriptTitle: String
    val permCookiesTitle: String
    val permSiteStorageTitle: String
    val permFileAccessTitle: String
    val permNotificationsPartialNote: String
    val permClipboardPartialNote: String
    val permCookiesGlobalNote: String
    val permWebPromptAllowAlways: String
    val permWebPromptAllowOnce: String
    val permWebPromptBlock: String
    val permWebPromptTitleCameraMic: String
    val permWebPromptTitleCamera: String
    val permWebPromptTitleMic: String
    val permWebPromptTitleLocation: String
    val permWebPromptTitleNotifications: String
    val permWebPromptTitleFileAccess: String
    val permWebPromptSubtitleFormat: String
    val permWebPromptOsRequiredHint: String
    val permQuickSecureHttps: String
    val permQuickInsecureHttp: String
    val permQuickLocalPage: String
    val sitePermissionsResetDone: String
    val siteDataDeletedDone: String
    val permissionBlockedNotice: String
    val permissionInsecureOriginBlocked: String
    val permissionOsDeniedNotice: String
    val permissionAutoDownloadBlocked: String
    val permWebPromptRememberChoice: String
    val permWebPromptOsReadyHint: String
    val permWebPromptPurposeMic: String
    val permWebPromptPurposeCamera: String
    val permWebPromptPurposeCameraMic: String
    val permWebPromptPurposeLocation: String
    val permWebPromptPurposeNotifications: String
    val permWebPromptPurposeFileAccess: String
    val permWebPromptPurposeClipboard: String
    val permMicrophoneBridgeNote: String
    val permOpenAppSettingsButton: String
    val permDiagCloseButton: String
    val permDiagPermanentDeniedTitle: String
    val permDiagPermanentDeniedMessage: String
    val permDiagNoHardwareTitle: String
    val permDiagNoHardwareMessage: String
    val permDiagPrivacyOffTitle: String
    val permDiagPrivacyOffMessage: String
    val permDiagMicBusyTitle: String
    val permDiagMicBusyMessage: String
}

object EnglishStrings : AppStrings {
    override val onLabel = "On"
    override val offLabel = "Off"
    override val cancel = "Cancel"
    override val save = "Save"
    override val delete = "Delete"
    override val selected = "Selected"
    override val add = "Add"
    override val reload = "Reload"
    override val continueLabel = "Continue"
    override val searchOrEnterWebsite = "Search or enter website"
    override val searchPrivately = "Search privately"
    override val searchPrivatelyPlaceholder = "Search privately or URL"
    override val searchOrEnterPlaceholder = "Search or enter URL"
    override val favorites = "Favorites"
    override val frequentlyVisited = "Frequently Visited"
    override val readingList = "Reading List"
    override val recentlyVisited = "Recently Visited"
    override val privacyReport = "Privacy Report"
    override val editStartPage = "Edit Start Page"
    override val customizeStartPage = "Customize Start Page"
    override val startPageBackground = "Background"
    override val startPageSections = "Start Page Sections"
    override val privateBrowsingTitle = "Private Browsing"
    override val privateBrowsingSubtitle = "Pages aren't saved to history, cookies isolate per session, and browsing data is cleared when closed."
    override val turnOffPrivate = "Turn Off Private Mode"
    override val addFavoriteTitle = "Add Favorite"
    override val removeFavoriteTitle = "Remove Favorite"
    override val removeFavoriteMessageFormat = "Remove \"%s\" from your Start Page favorites?"
    override val restoreDefaultFavorites = "Restore Default Favorites"
    override val favoriteNameLabel = "Name (optional)"
    override val favoriteUrlLabel = "Website URL"
    override val favoriteUrlError = "Enter a valid website address (e.g. example.com)"
    override val favoriteWebIconMatched = "Website icon matched to URL"
    override val favoriteWebIconChecking = "Fetching website icon..."
    override val favoriteWebIconDefault = "Default monogram icon (no site icon found)"
    override val favoriteWebIconWaiting = "Enter a URL to preview its website icon"
    override val tabPaused = "Tab Paused"
    override val tabPausedSubtitle = "Paused to keep memory light. Tap Lanjutkan to keep your previous progress, or Reload for a fresh page."
    override val newTab = "New Tab"
    override val privateMode = "Private"
    override val exitPrivate = "Exit Private"
    override val bookmarks = "Bookmarks"
    override val history = "History"
    override val addBookmark = "Add Bookmark"
    override val removeBookmark = "Remove Bookmark"
    override val addReadingList = "Add to Reading List"
    override val removeReadingList = "Remove from Reading List"
    override val findOnPage = "Find on Page"
    override val closeFindOnPage = "Close Find on Page"
    override val desktopMode = "Request Desktop Website"
    override val exitDesktopMode = "Exit Desktop Mode"
    override val readerMode = "Reader Mode"
    override val exitReaderMode = "Exit Reader Mode"
    override val share = "Share"
    override val download = "Download"
    override val websiteSettings = "Website Settings"
    override val extensions = "Extensions"
    override val dataSaver = "Data Saver"
    override val dataSaverOn = "Data Saver (On)"
    override val memorySaver = "Memory Saver"
    override val downloads = "Downloads"
    override val settings = "Settings"
    override val aboutRaswave = "About Raswave"
    override val tapToTurnOff = "Tap to turn off"
    override val settingsGeneral = "General"
    override val settingsLanguage = "Language"
    override val settingsLanguageSubtitle = "Choose interface and web preference language"
    override val settingsSearch = "Search"
    override val settingsAppearance = "Appearance"
    override val settingsPrivacyProtectionHeader = "Privacy & Protection"
    override val settingsPrivacy = "Privacy"
    override val settingsSecurity = "Security"
    override val settingsAdBlock = "AdBlock"
    override val settingsDns = "DNS Protection"
    override val settingsPerfSystemHeader = "Performance & System"
    override val settingsAdvanced = "Advanced"
    override val clearHistoryData = "Clear History and Website Data"
    override val restoreTabsTitle = "Restore Tabs on Startup"
    override val restoreTabsSubtitle = "Reloads saved tabs lazily to keep RAM low"
    override val askDownloadTitle = "Ask Where to Save Files"
    override val askDownloadSubtitle = "Shows filename and folder popup before downloading"
    override val crossSiteNewTabTitle = "Open Cross-Site Links in New Tab"
    override val crossSiteNewTabSubtitle = "Opens external site jumps (e.g. shorteners to MediaFire) in a new tab"
    override val customHomepageLabel = "Custom Homepage URL (optional)"
    override val searchEngineHeader = "Search Engine"
    override val autocompleteHeader = "Autocomplete"
    override val searchSuggestionsTitle = "Search Suggestions"
    override val searchSuggestionsSubtitle = "Show live search hints as you type"
    override val themeHeader = "Theme"
    override val uiSurfaceStyleTitle = "UI Element Style"
    override val uiSurfaceStyleSubtitle = "Choose standard surfaces or lightweight frosted blur synced to your theme"
    override val uiSurfaceStandardLabel = "Standard"
    override val uiSurfaceFrostedLabel = "Frosted Blur"
    override val dynamicColorTitle = "Dynamic Color (Android 12+)"
    override val dynamicColorSubtitle = "Use wallpaper accent colors"
    override val reduceMotionTitle = "Reduce Motion"
    override val reduceMotionSubtitle = "Minimize transitions and screen animations"
    override val pageTextScaling = "Page Text Scaling"
    override val enableDataSaverTitle = "Enable Data Saver"
    override val enableDataSaverSubtitle = "Reduces transfer size across websites"
    override val blockFontsMediaTitle = "Block Web Fonts & Media"
    override val blockFontsMediaSubtitle = "Skips heavy .woff2, .mp4, and .mp3 downloads"
    override val preferCacheTitle = "Prefer Cached Resources"
    override val preferCacheSubtitle = "Reuses cached files before downloading over network"
    override val blockImagesTitle = "Block Webpage Images"
    override val blockImagesSubtitle = "Maximum savings; hides automatic images on pages"
    override val extensionsSubtitle = "Manage built-in add-ons & .user.js scripts"
    override val extensionsInstallButton = "Install"
    override val extensionsActiveCount = "active"
    override val extensionsBuiltInHeader = "Built-in Extensions"
    override val extensionsCustomHeader = "Installed Userscripts"
    override val extensionsEmptyCustom = "No custom extensions yet. Import a .user.js file, install from URL, or write your own script."
    override val extensionsAllSites = "All Sites"
    override val extensionsImportFile = "Import .js / .user.js File"
    override val extensionsInstallFromUrl = "Install from URL"
    override val extensionsWriteScript = "Write / Paste Script"
    override val extensionsUrlHint = "https://example.com/script.user.js"
    override val extensionsNameHint = "Extension Name"
    override val extensionsCodeHint = "// ==UserScript==\n// @name My Script\n// @match *://*/*\n// ==/UserScript==\n"
    override val extensionsViewScript = "View Script"
    override val chooseWhereToDownload = "Choose where to download"
    override val sizeUnknown = "Size unknown"
    override val enterFileNameError = "Enter a file name"
    override val chooseCustomFolder = "Choose Custom Folder..."
    override val dontShowAgainLabel = "Don't show again"
    override val installApkLabel = "Install / Update"
    override val openFileLabel = "Open"
    override val appUpdatesTitle = "App Updates"
    override val checkForUpdates = "Check GitHub Updates"
    override val updateAvailableTitle = "Update Available"
    override val updatePopupSubtitle = "Update Raswave directly without uninstalling—your tabs, bookmarks, and settings stay intact."
    override val updateNowButton = "Update"
    override val laterButton = "Later"
    override val changelogLabel = "What's New"
    override val openInBrowserLabel = "Open in Browser"
    override val checkingUpdatesLabel = "Checking GitHub Releases..."
    override val retryLabel = "Retry"
    override val updateInstallReadyButton = "Install Update Now"
    override val updateUpToDate = "You are on the latest version"
    override val currentVersionLabel = "Current Version"
    override val translatePage = "Translate..."
    override val translatingTo = "Translating to"
    override val pageTranslatedTo = "Page translated to"
    override val undoLabel = "Show original"
    override val translateLanguageTitle = "Translate page"
    override val sourceLanguageLabel = "Source language"
    override val translateToConnector = "to"
    override val translatePreparingLabel = "Preparing translation..."
    override val translateDetectingLabel = "Detecting language..."
    override val translateApplyingLabel = "Applying translation..."
    override val translateCancelledLabel = "Translation cancelled"
    override val translateAgainLabel = "Translate again"
    override val translateNowLabel = "Translate"
    override val cancelLabel = "Cancel"
    override val rememberTargetLanguageLabel = "Remember last target language"
    override val translateEngineGoogleBadge = "Online · Google"
    override val translateEngineBackupBadge = "Online · MyMemory"
    override val translateEngineCacheBadge = "Cached"
    override val translatePartialIframesFormat = "%d cross-origin iframe(s) couldn't be translated"
    override val translatePartialTruncatedLabel = "Long page partially translated"
    override val translateSameLanguageHint = "This page is already in the selected language"
    override val translateNoTextLabel = "No translatable text found on this page"
    override val translateErrorNetworkLabel = "No internet connection for online translation"
    override val translateErrorRateLimitLabel = "Online translation temporarily rate-limited"
    override val translateErrorTimeoutLabel = "Translation timed out. Please retry."
    override val translateErrorUnsupportedLabel = "Language pair is not supported"
    override val translateErrorGenericLabel = "Could not translate this page"
    override val openSourceLicensesTitle = "Open-Source & Third-Party Licenses"
    override val tapLicenseHint = "Tap any item to view full license & attribution"
    override val clearAppCache = "Clear App Cache"
    override val clearAppCacheSubtitle = "Frees WebView, favicon, and preview caches without deleting bookmarks, history, or logins"
    override val appCacheClearedPrefix = "App cache cleared:"
    override val customWallpaper = "Custom Wallpaper"
    override val chooseWallpaper = "Choose Photo"
    override val removeWallpaper = "Remove"
    override val wallpaperUpdated = "Start page wallpaper updated"
    override val wallpaperRemoved = "Custom wallpaper removed"
    override val wallpaperFailed = "Couldn't load selected image"
    override val openInNewTab = "Open in new tab"
    override val openImageInNewTab = "Open image in new tab"
    override val copyLink = "Copy link"
    override val saveImage = "Save image"
    override val shareImageLink = "Share image link"
    override val linkCopied = "Link copied"
    override val webDarkModeTitle = "Web page dark mode"
    override val webDarkModeSubtitle = "Automatically darkens web pages when the app uses a dark theme (algorithmic darkening)"
    override val webDarkModeLightHint = "Switch app theme to Dark to activate algorithmic darkening on pages"
    override val webDarkModeUnsupported = "Not supported on this device or WebView version"
    override val addToHomeScreen = "Add to Home screen"
    override val shortcutAdded = "Shortcut request sent to Home screen"
    override val shortcutUnsupported = "This launcher doesn't support Home screen shortcuts"
    override val shortcutFailed = "Couldn't create shortcut for this page"
    override val betaUpdatesTitle = "Include Beta updates"
    override val betaUpdatesSubtitle = "Beta versions may be unstable. Turning this off does not downgrade your installed version."
    override val versionAvailableFormat = "Version %s is available"
    override val downloadingUpdatesLabel = "Downloading..."
    override val searchTabs = "Search Tabs"
    override val tabsSegmentLabel = "Tabs"
    override val privateSegmentLabel = "Private"
    override val tabGroupsTitle = "Tab Groups"
    override val tabsCountFormat = "%d Tabs"
    override val turnOffLabel = "Turn Off"
    override val recentlyClosedFormat = "%d recently closed"
    override val recentlyClosedTitle = "Recently closed tabs"
    override val closeAllTabsDesc = "Close all tabs"
    override val closeTabDesc = "Close tab"
    override val clearTextDesc = "Clear"
    override val doneLabel = "Done"
    override val newTabLabel = "New tab"
    override val newPrivateTabLabel = "New private tab"
    override val noOpenTabsTitle = "No open tabs"
    override val noOpenTabsMessage = "Tap + below to open a new tab."
    override val privateModeEmptyMessage = "Private tabs clear session data when closed and never appear in History."
    override val tabGroupAll = "All"
    override val tabGroupGeneral = "General"
    override val tabPausedBadge = "Paused"
    override val suspendTabDesc = "Suspend tab"
    override val unpinTabDesc = "Unpin"
    override val shareLinkTitle = "Share link"
    override val connectionNotSecureTitle = "Connection Not Secure"
    override val blockedThreatDomainTitle = "Blocked Threat Domain"
    override val goBackSafelyLabel = "Go Back Safely"
    override val proceedAnywayLabel = "Proceed Anyway"
    override val downloadsSubtitle = "Pause/resume & SHA-256 verification"
    override val clearFinishedDesc = "Clear finished"
    override val noDownloadsTitle = "No downloads"
    override val noDownloadsMessage = "Files downloaded while browsing appear here."
    override val unknownSizeLabel = "Unknown"
    override val downloadCatAll = "All"
    override val downloadCatApps = "Apps"
    override val downloadCatDocuments = "Docs"
    override val downloadCatMedia = "Media"
    override val downloadCatArchives = "Archives"
    override val downloadCatOther = "Other"
    override val pauseDesc = "Pause"
    override val resumeDesc = "Resume"
    override val cancelDesc = "Cancel"
    override val deleteDownloadDesc = "Delete download"
    override val noDownloadsInCategory = "No files in this category."
    override val pauseAllLabel = "Pause All"
    override val resumeAllLabel = "Resume All"
    override val retryFailedLabel = "Retry Failed"
    override val retryDesc = "Retry"
    override val avgSpeedPrefix = "avg"
    override val retryingLabel = "Retrying"
    override val queuedLabel = "Queued"
    override val connStatusSingle = "Single"
    override val readerThemeLight = "Light"
    override val readerThemeSepia = "Sepia"
    override val readerThemeDark = "Dark"
    override val readerFontSmallerDesc = "Decrease font size"
    override val readerFontLargerDesc = "Increase font size"
    override val readerExitShort = "Exit"
    override val newGroupLabel = "New group"
    override val renameGroupTitle = "Rename group"
    override val createGroupTitle = "Create tab group"
    override val groupNameHint = "Group name"
    override val moveToGroupTitle = "Move to group"
    override val duplicateTabLabel = "Duplicate tab"
    override val pinTabDesc = "Pin tab"
    override val tabActionsTitle = "Tab actions"
    override val agreeLabel = "Agree"
    override val confirmClearAllDataTitle = "Clear History & Website Data?"
    override val confirmClearAllDataMessage = "This will permanently delete all browsing history, cookies, website storage, cache, favicons, and saved tab states. Bookmarks and settings will remain intact."
    override val confirmClearHistoryTitle = "Clear All History?"
    override val confirmClearHistoryMessage = "All visited websites recorded in History will be permanently removed. Bookmarks and settings will remain intact."
    override val historySubtitle = "Private sessions are never recorded"
    override val searchHistoryHint = "Search History"
    override val noHistoryTitle = "No history"
    override val noHistoryMessage = "Websites you visit outside Private mode appear here."
    override val clearHistoryDesc = "Clear history"
    override val removeEntryDesc = "Remove entry"
    override val licenseCodeUsedTitle = "Code & Dependencies Used"
    override val licenseFilesUsedTitle = "Used in Project"
    override val copyCodeLabel = "Copy code"
    override val codeCopiedLabel = "Code copied"
    override val closeLabel = "Close"
    override val architectureTransparencyTitle = "Architecture Transparency"
    override val privateSearchBannerHint = "Searches, cookies, and sites aren't saved to History."
    override val quickAccessTitle = "Quick Access"
    override val searchViaFormat = "Search via %s"
    override val deepFreezeTitle = "Deep Freeze Mode"
    override val deepFreezeButtonLabel = "Deep Freeze All Tabs"
    override val deepFreezeActiveBadge = "DEEP FROZEN · 0 WEBVIEWS"
    override val deepFreezeStandbyBadge = "ACTIVE BROWSING"
    override val deepFreezeSoftBadge = "SOFT SUSPENDED"
    override val deepFreezeRestoringBadge = "RESTORING TAB"
    override val deepFreezeSubtitle = "Destroys all idle WebViews and trims unused bitmaps & background jobs while keeping tabs, history, and scroll positions intact."
    override val memoryBreakdownHeader = "Process & Cache Telemetry"
    override val appPssLabel = "App Process PSS"
    override val appRssLabel = "App Process RSS"
    override val javaHeapLabel = "Java Heap (used / max)"
    override val nativeHeapLabel = "Native Heap"
    override val rendererMemoryLabel = "WebView Renderer PSS / RSS"
    override val rendererOsRestrictedLabel = "OS-sandboxed (unavailable)"
    override val activeWebViewsLabel = "Active WebViews"
    override val frozenTabsLabel = "Frozen Tabs"
    override val diskCacheLabel = "Disk Cache (storage)"
    override val bitmapCacheLabel = "Bitmap Cache (RAM)"
    override val autoDeepFreezeHeader = "Automatic Deep Freeze"
    override val autoDeepFreezeTitle = "Auto-Freeze Idle Chromium"
    override val autoDeepFreezeSubtitle = "Destroys all WebViews 30–60s after leaving active web tabs so Chromium does not stay in RAM."
    override val autoDeepFreezeDelayLabel = "Idle Delay Before Freeze"
    override val autoDeepFreezeDelayChipFormat = "%ds"
    override val autoDeepFreezeFooter = "Timer resets immediately if you return to a web tab. Tabs, history, and scroll positions are preserved."
    override val autoDeepFreezeStatusFormat = "Auto Deep Freeze: %ds when not browsing"
    override val freezeAllTabsNowDesc = "Freeze all tabs now"
    override val onboardingSkip = "Skip"
    override val onboardingBack = "Back"
    override val onboardingContinue = "Continue"
    override val onboardingGetStarted = "Get Started"
    override val onboardingStartBrowsing = "Start Browsing"
    override val onboardingStepFormat = "Step %d of %d"
    override val onboardingWelcomeTitle = "Welcome to Raswave"
    override val onboardingWelcomeSubtitle = "A quiet, fast browser engineered to stay light on memory."
    override val onboardingFeaturePrivacy = "Built-in ad and tracker blocking"
    override val onboardingFeatureMemory = "Deep Freeze releases idle Chromium memory"
    override val onboardingFeatureRust = "Powered by a lightweight Rust core"
    override val onboardingSearchTitle = "Choose your search engine"
    override val onboardingSearchSubtitle = "Pick your default for the address bar. You can change this anytime in Settings."
    override val onboardingSearchPrivacyHint = "Privacy-first default"
    override val onboardingThemeTitle = "Make it yours"
    override val onboardingThemeSubtitle = "Select your appearance. Changes preview live right away."
    override val onboardingThemeSystem = "System"
    override val onboardingThemeLight = "Light"
    override val onboardingThemeDark = "Dark"
    override val onboardingThemeSystemHint = "Matches device"
    override val onboardingThemeLightHint = "Bright paper"
    override val onboardingThemeDarkHint = "True dark"
    override val onboardingReadyTitle = "Ready to browse"
    override val onboardingReadySubtitle = "Your preferences are saved. Enjoy a faster, cleaner web."
    override val onboardingSummaryHeader = "Your Setup"
    override val onboardingChangeLabel = "Change"
    override val onboardingDefaultBrowserLabel = "Default browser"
    override val onboardingDefaultBrowserHint = "Open web links in Raswave"
    override val onboardingDefaultBrowserSet = "Set"
    override val onboardingDefaultBrowserActive = "Active"
    override val restartOnboardingTitle = "Restart Onboarding"
    override val restartOnboardingSubtitle = "Revisit the welcome setup screens"
    override val wallpaperStudioTitle = "Wallpaper & Background"
    override val wallpaperCustomizeAction = "Customize"
    override val wallpaperTabLibrary = "Library"
    override val wallpaperTabCustom = "Custom"
    override val wallpaperTabAdjust = "Adjust"
    override val wallpaperCategoryAll = "All"
    override val wallpaperCategoryNature = "Nature"
    override val wallpaperCategoryAbstract = "Abstract"
    override val wallpaperCategoryNightSky = "Night Sky"
    override val wallpaperCategoryMinimal = "Minimal"
    override val wallpaperCategoryDarkArt = "Dark Art"
    override val wallpaperDefaultGradients = "Default Gradients"
    override val wallpaperBuiltinCollection = "Curated Collection"
    override val wallpaperCustomEmptyTitle = "No custom wallpaper yet"
    override val wallpaperCustomEmptyHint = "Choose a photo from your device. Stored privately on-device."
    override val wallpaperCustomFormatsHint = "Supports JPG, PNG, WebP, and AVIF"
    override val wallpaperImportFromGallery = "Import from Gallery"
    override val wallpaperReplaceImage = "Replace"
    override val wallpaperRestoreDefault = "Restore Default"
    override val wallpaperFullscreenPreview = "Full Preview"
    override val wallpaperBlurLabel = "Background Blur"
    override val wallpaperBrightnessLabel = "Brightness"
    override val wallpaperOverlayLabel = "Overlay Darkness"
    override val wallpaperOpacityLabel = "Opacity"
    override val wallpaperScalingLabel = "Image Scaling"
    override val wallpaperScaleCover = "Cover"
    override val wallpaperScaleContain = "Contain"
    override val wallpaperPositionLabel = "Image Position"
    override val wallpaperPosTop = "Top"
    override val wallpaperPosCenter = "Center"
    override val wallpaperPosBottom = "Bottom"
    override val wallpaperPosLeft = "Left"
    override val wallpaperPosRight = "Right"
    override val wallpaperResetLabel = "Reset"
    override val wallpaperResetAdjustments = "Reset Adjustments"
    override val wallpaperApplyLabel = "Apply"
    override val wallpaperProcessingLabel = "Processing image..."
    override val wallpaperActiveLabel = "Active"
    override val voiceSearchLabel = "Voice search"
    override val voiceSearchPrompt = "Speak to search"
    override val voiceSearchListening = "Listening..."
    override val voiceSearchNoMatch = "Didn't catch that. Tap mic to try again."
    override val voiceSearchPermissionDenied = "Microphone permission is needed for voice search"
    override val voiceSearchRetry = "Try again"
    override val voiceSearchTypeInstead = "Type instead"
    override val voiceSearchUnavailable = "Voice search unavailable — use keyboard mic or type"
    override val imageSearchLabel = "Search by image"
    override val imageSearchSheetTitle = "Search by image"
    override val imageSearchTakePhoto = "Take a photo"
    override val imageSearchTakePhotoSubtitle = "Use your camera to capture and search"
    override val imageSearchFromGallery = "Choose from gallery"
    override val imageSearchFromGallerySubtitle = "Pick an existing image from your device"
    override val imageSearchCameraUnavailable = "No camera app available on this device"
    override val imageSearchCameraPermissionDenied = "Camera permission is needed to take a photo"
    override val imageSearchFallbackNote = "Opening visual search page directly"
    override val siteSettingsTitle = "Site Settings"
    override val siteSettingsSubtitle = "Manage permissions & behavior per origin"
    override val siteSettingsAllSitesButton = "All site settings"
    override val siteSettingsAllSitesHeader = "Sites with custom permissions"
    override val siteSettingsDefaultsHeader = "Default rules for all websites"
    override val siteSettingsDevicePermsHeader = "Device permissions"
    override val siteSettingsBehaviorPermsHeader = "Website permissions & behavior"
    override val siteSettingsEmptySitesTitle = "No customized sites yet"
    override val siteSettingsEmptySitesMessage = "Sites appear here after you grant, block, or customize permissions for their origin."
    override val siteSettingsSearchHint = "Search domain or origin"
    override val siteSettingsResetOrigin = "Reset permissions"
    override val siteSettingsDeleteData = "Clear permission & site data"
    override val siteSettingsClearAll = "Reset all site permissions"
    override val siteSettingsClearAllConfirmTitle = "Reset all site permissions?"
    override val siteSettingsClearAllConfirmMessage = "All per-origin permissions and location grants will return to your default settings."
    override val siteSettingsFilterAll = "All"
    override val siteSettingsFilterCustom = "Customized"
    override val siteSettingsCustomCountFormat = "%d custom rule(s)"
    override val siteSettingsDefaultLabel = "Default"
    override val siteSettingsUseDefaultLabel = "Use default"
    override val siteSettingsPrivateSessionNote = "Private Tab: changes apply to this session only and are never saved to disk."
    override val siteSettingsInsecureHttpNote = "Device permissions (Camera, Mic, Location, Notifications, Clipboard) are blocked on unencrypted http:// sites."
    override val permStatusAllow = "Allowed"
    override val permStatusBlock = "Blocked"
    override val permStatusAsk = "Ask every time"
    override val permStatusNotSupported = "Not supported"
    override val permCameraTitle = "Camera"
    override val permMicrophoneTitle = "Microphone"
    override val permLocationTitle = "Location"
    override val permNotificationsTitle = "Notifications"
    override val permClipboardTitle = "Clipboard"
    override val permPopupsTitle = "Pop-ups and redirects"
    override val permAutoDownloadTitle = "Automatic downloads"
    override val permAutoplayTitle = "Autoplay sound"
    override val permJavascriptTitle = "JavaScript"
    override val permCookiesTitle = "Cookies"
    override val permSiteStorageTitle = "Site storage"
    override val permFileAccessTitle = "File access"
    override val permNotificationsPartialNote = "Active while tabs are open via Notification API (background Web Push requires full Chromium)."
    override val permClipboardPartialNote = "Managed via JavaScript guard for navigator.clipboard on compatible pages."
    override val permCookiesGlobalNote = "Controlled via WebView CookieManager (third-party cookie blocking applies across tabs)."
    override val permWebPromptAllowAlways = "Allow"
    override val permWebPromptAllowOnce = "Allow this time"
    override val permWebPromptBlock = "Block"
    override val permWebPromptTitleCameraMic = "Camera & Microphone Access"
    override val permWebPromptTitleCamera = "Camera Access"
    override val permWebPromptTitleMic = "Microphone Access"
    override val permWebPromptTitleLocation = "Location Access"
    override val permWebPromptTitleNotifications = "Notifications"
    override val permWebPromptTitleFileAccess = "File Picker Access"
    override val permWebPromptSubtitleFormat = "%s wants to use this permission."
    override val permWebPromptOsRequiredHint = "Android will also ask to confirm this hardware permission."
    override val permQuickSecureHttps = "Secure HTTPS connection"
    override val permQuickInsecureHttp = "Unencrypted HTTP · Sensitive hardware blocked"
    override val permQuickLocalPage = "Raswave Start Page"
    override val sitePermissionsResetDone = "Site permissions reset to default"
    override val siteDataDeletedDone = "Site permissions & storage cleared"
    override val permissionBlockedNotice = "Blocked by site permission settings"
    override val permissionInsecureOriginBlocked = "Permission denied: HTTPS is required for device access"
    override val permissionOsDeniedNotice = "Android permission denied by user"
    override val permissionAutoDownloadBlocked = "Automatic downloads blocked for this site"
    override val permWebPromptRememberChoice = "Remember my choice"
    override val permWebPromptOsReadyHint = "Android permission ready"
    override val permWebPromptPurposeMic = "Allows this website to capture audio from your microphone only while you use voice features."
    override val permWebPromptPurposeCamera = "Allows this website to access your camera only while this page is active."
    override val permWebPromptPurposeCameraMic = "Allows this website to access your camera and microphone only while this page is active."
    override val permWebPromptPurposeLocation = "Allows this website to read your approximate or precise location while open."
    override val permWebPromptPurposeNotifications = "Allows this website to show notifications while its tab is open."
    override val permWebPromptPurposeFileAccess = "Allows this website to open the Android file picker."
    override val permWebPromptPurposeClipboard = "Allows this website to read or write your clipboard."
    override val permMicrophoneBridgeNote = "Supports HTTPS microphone capture (getUserMedia). Keyboard voice dictation uses your Android Keyboard directly."
    override val permOpenAppSettingsButton = "Open App Settings"
    override val permDiagCloseButton = "Close"
    override val permDiagPermanentDeniedTitle = "Microphone Permission Disabled"
    override val permDiagPermanentDeniedMessage = "Microphone access was permanently denied in Android. Open Raswave App Settings, enable Microphone under Permissions, then return and try again."
    override val permDiagNoHardwareTitle = "Microphone Unavailable"
    override val permDiagNoHardwareMessage = "No working microphone input hardware was detected on this device."
    override val permDiagPrivacyOffTitle = "Blocked by Android Privacy Controls"
    override val permDiagPrivacyOffMessage = "Android system privacy controls are currently muting or blocking the microphone. Enable Microphone access in Android Quick Settings or Privacy settings."
    override val permDiagMicBusyTitle = "Microphone Busy"
    override val permDiagMicBusyMessage = "Another app or active phone call is currently using the microphone. Close or end that session, then try again."
}

object IndonesianStrings : AppStrings {
    override val onLabel = "Aktif"
    override val offLabel = "Mati"
    override val cancel = "Batal"
    override val save = "Simpan"
    override val delete = "Hapus"
    override val selected = "Dipilih"
    override val add = "Tambah"
    override val reload = "Reload"
    override val continueLabel = "Lanjutkan"
    override val searchOrEnterWebsite = "Cari atau masukkan situs web"
    override val searchPrivately = "Cari secara privat"
    override val searchPrivatelyPlaceholder = "Cari privat atau ketik URL"
    override val searchOrEnterPlaceholder = "Cari atau ketik URL"
    override val favorites = "Favorit"
    override val frequentlyVisited = "Sering Dikunjungi"
    override val readingList = "Daftar Bacaan"
    override val recentlyVisited = "Baru Dikunjungi"
    override val privacyReport = "Laporan Privasi"
    override val editStartPage = "Edit Beranda"
    override val customizeStartPage = "Atur Tampilan Beranda"
    override val startPageBackground = "Latar Belakang"
    override val startPageSections = "Bagian Beranda"
    override val privateBrowsingTitle = "Mode Privat"
    override val privateBrowsingSubtitle = "Riwayat tidak disimpan, cookie terisolasi per sesi, dan data penjelajahan dihapus saat ditutup."
    override val turnOffPrivate = "Matikan Mode Privat"
    override val addFavoriteTitle = "Tambah Favorit"
    override val removeFavoriteTitle = "Hapus Favorit"
    override val removeFavoriteMessageFormat = "Hapus \"%s\" dari favorit Beranda Anda?"
    override val restoreDefaultFavorites = "Pulihkan Favorit Bawaan"
    override val favoriteNameLabel = "Nama (opsional)"
    override val favoriteUrlLabel = "URL Situs Web"
    override val favoriteUrlError = "Masukkan alamat situs yang valid (misal contoh.com)"
    override val favoriteWebIconMatched = "Ikon web sesuai dengan URL"
    override val favoriteWebIconChecking = "Mencari ikon situs web..."
    override val favoriteWebIconDefault = "Ikon inisial (ikon situs tidak tersedia)"
    override val favoriteWebIconWaiting = "Masukkan URL untuk pratinjau ikon situs"
    override val tabPaused = "Tab Dijeda"
    override val tabPausedSubtitle = "Dijeda agar memori tetap ringan. Ketuk Lanjutkan agar progres sebelumnya tidak hilang, atau Reload untuk muat ulang."
    override val newTab = "Tab Baru"
    override val privateMode = "Privat"
    override val exitPrivate = "Matikan Privat"
    override val bookmarks = "Markah"
    override val history = "Riwayat"
    override val addBookmark = "Tambah Markah"
    override val removeBookmark = "Hapus Markah"
    override val addReadingList = "Simpan ke Daftar Bacaan"
    override val removeReadingList = "Hapus dari Daftar Bacaan"
    override val findOnPage = "Cari di Halaman"
    override val closeFindOnPage = "Tutup Cari di Halaman"
    override val desktopMode = "Situs Desktop"
    override val exitDesktopMode = "Keluar Mode Desktop"
    override val readerMode = "Mode Baca"
    override val exitReaderMode = "Tutup Mode Baca"
    override val share = "Bagikan"
    override val download = "Unduh"
    override val websiteSettings = "Pengaturan Situs"
    override val extensions = "Ekstensi"
    override val dataSaver = "Penghemat Data"
    override val dataSaverOn = "Penghemat Data (Aktif)"
    override val memorySaver = "Penghemat Memori"
    override val downloads = "Unduhan"
    override val settings = "Pengaturan"
    override val aboutRaswave = "Tentang Raswave"
    override val tapToTurnOff = "Ketuk untuk matikan"
    override val settingsGeneral = "Umum"
    override val settingsLanguage = "Bahasa"
    override val settingsLanguageSubtitle = "Pilih bahasa antarmuka aplikasi dan preferensi web"
    override val settingsSearch = "Pencarian"
    override val settingsAppearance = "Tampilan"
    override val settingsPrivacyProtectionHeader = "Privasi & Perlindungan"
    override val settingsPrivacy = "Privasi"
    override val settingsSecurity = "Keamanan"
    override val settingsAdBlock = "Pemblokir Iklan"
    override val settingsDns = "Proteksi DNS"
    override val settingsPerfSystemHeader = "Performa & Sistem"
    override val settingsAdvanced = "Lanjutan"
    override val clearHistoryData = "Hapus Riwayat & Data Situs"
    override val restoreTabsTitle = "Pulihkan Tab Saat Dibuka"
    override val restoreTabsSubtitle = "Memuat tab secara hemat RAM saat aplikasi dibuka"
    override val askDownloadTitle = "Tanyakan Lokasi Simpan File"
    override val askDownloadSubtitle = "Tampilkan popup nama file dan folder sebelum mengunduh"
    override val crossSiteNewTabTitle = "Buka Tautan Lintas Situs di Tab Baru"
    override val crossSiteNewTabSubtitle = "Membuka perpindahan situs (misal Safelinku ke MediaFire) di tab baru"
    override val customHomepageLabel = "URL Beranda Kustom (opsional)"
    override val searchEngineHeader = "Mesin Pencari"
    override val autocompleteHeader = "Saran Pencarian"
    override val searchSuggestionsTitle = "Hint Pencarian"
    override val searchSuggestionsSubtitle = "Tampilkan saran kata kunci saat mengetik"
    override val themeHeader = "Tema"
    override val uiSurfaceStyleTitle = "Gaya Elemen UI"
    override val uiSurfaceStyleSubtitle = "Pilih tampilan biasa atau frosted blur ringan yang menyesuaikan tema"
    override val uiSurfaceStandardLabel = "Biasa"
    override val uiSurfaceFrostedLabel = "Frosted Blur"
    override val dynamicColorTitle = "Warna Dinamis (Android 12+)"
    override val dynamicColorSubtitle = "Gunakan warna aksen wallpaper perangkat"
    override val reduceMotionTitle = "Kurangi Animasi"
    override val reduceMotionSubtitle = "Meminimalkan transisi dan animasi layar"
    override val pageTextScaling = "Skala Teks Halaman"
    override val enableDataSaverTitle = "Aktifkan Penghemat Data"
    override val enableDataSaverSubtitle = "Mengurangi pemakaian kuota internet di semua situs"
    override val blockFontsMediaTitle = "Blokir Font Web & Media"
    override val blockFontsMediaSubtitle = "Melewati unduhan berat .woff2, .mp4, dan .mp3"
    override val preferCacheTitle = "Utamakan Cache Lokal"
    override val preferCacheSubtitle = "Memakai file cache sebelum mengunduh dari jaringan"
    override val blockImagesTitle = "Blokir Gambar Halaman"
    override val blockImagesSubtitle = "Penghematan maksimal; sembunyikan gambar otomatis"
    override val extensionsSubtitle = "Kelola ekstensi bawaan & skrip .user.js"
    override val extensionsInstallButton = "Pasang"
    override val extensionsActiveCount = "aktif"
    override val extensionsBuiltInHeader = "Ekstensi Bawaan"
    override val extensionsCustomHeader = "Userscript Terpasang"
    override val extensionsEmptyCustom = "Belum ada ekstensi kustom. Impor file .user.js, pasang dari URL, atau tulis skrip sendiri."
    override val extensionsAllSites = "Semua Situs"
    override val extensionsImportFile = "Impor File .js / .user.js"
    override val extensionsInstallFromUrl = "Pasang dari URL"
    override val extensionsWriteScript = "Tulis / Tempel Skrip"
    override val extensionsUrlHint = "https://contoh.com/skrip.user.js"
    override val extensionsNameHint = "Nama Ekstensi"
    override val extensionsCodeHint = "// ==UserScript==\n// @name Skrip Saya\n// @match *://*/*\n// ==/UserScript==\n"
    override val extensionsViewScript = "Lihat Skrip"
    override val chooseWhereToDownload = "Pilih lokasi unduhan"
    override val sizeUnknown = "Ukuran tidak diketahui"
    override val enterFileNameError = "Masukkan nama file"
    override val chooseCustomFolder = "Pilih Folder Kustom..."
    override val dontShowAgainLabel = "Jangan tampilkan lagi"
    override val installApkLabel = "Pasang / Update"
    override val openFileLabel = "Buka"
    override val appUpdatesTitle = "Pembaruan Aplikasi"
    override val checkForUpdates = "Cek Pembaruan GitHub"
    override val updateAvailableTitle = "Pembaruan Tersedia"
    override val updatePopupSubtitle = "Perbarui Raswave langsung tanpa menghapus aplikasi—tab, markah, dan pengaturan tetap tersimpan."
    override val updateNowButton = "Perbarui"
    override val laterButton = "Nanti"
    override val changelogLabel = "Catatan Pembaruan"
    override val openInBrowserLabel = "Buka di Browser"
    override val checkingUpdatesLabel = "Memeriksa rilis GitHub..."
    override val retryLabel = "Coba Lagi"
    override val updateInstallReadyButton = "Pasang Update Sekarang"
    override val updateUpToDate = "Sudah menggunakan versi terbaru"
    override val currentVersionLabel = "Versi Saat Ini"
    override val translatePage = "Terjemahkan..."
    override val translatingTo = "Menerjemahkan ke"
    override val pageTranslatedTo = "Halaman diterjemahkan ke"
    override val undoLabel = "Tampilkan Asli"
    override val translateLanguageTitle = "Terjemahkan halaman"
    override val sourceLanguageLabel = "Bahasa sumber"
    override val translateToConnector = "ke"
    override val translatePreparingLabel = "Menyiapkan terjemahan..."
    override val translateDetectingLabel = "Mendeteksi bahasa..."
    override val translateApplyingLabel = "Menerapkan terjemahan..."
    override val translateCancelledLabel = "Terjemahan dibatalkan"
    override val translateAgainLabel = "Terjemahkan lagi"
    override val translateNowLabel = "Terjemahkan"
    override val cancelLabel = "Batal"
    override val rememberTargetLanguageLabel = "Ingat bahasa tujuan terakhir"
    override val translateEngineGoogleBadge = "Online · Google"
    override val translateEngineBackupBadge = "Online · MyMemory"
    override val translateEngineCacheBadge = "Dari cache"
    override val translatePartialIframesFormat = "%d iframe lintas origin tidak dapat diterjemahkan"
    override val translatePartialTruncatedLabel = "Halaman panjang diterjemahkan sebagian"
    override val translateSameLanguageHint = "Halaman ini sudah dalam bahasa tujuan"
    override val translateNoTextLabel = "Tidak ada teks yang dapat diterjemahkan di halaman ini"
    override val translateErrorNetworkLabel = "Tidak ada koneksi internet untuk terjemahan online"
    override val translateErrorRateLimitLabel = "Layanan terjemahan online sedang dibatasi sementara"
    override val translateErrorTimeoutLabel = "Waktu penerjemahan habis. Silakan coba lagi."
    override val translateErrorUnsupportedLabel = "Pasangan bahasa belum didukung"
    override val translateErrorGenericLabel = "Gagal menerjemahkan halaman"
    override val openSourceLicensesTitle = "Lisensi Open-Source & Pihak Ketiga"
    override val tapLicenseHint = "Ketuk item untuk melihat lisensi & atribusi lengkap"
    override val clearAppCache = "Hapus Cache Aplikasi"
    override val clearAppCacheSubtitle = "Membersihkan cache WebView, ikon situs, dan pratinjau tanpa menghapus markah, riwayat, atau login"
    override val appCacheClearedPrefix = "Cache aplikasi dibersihkan:"
    override val customWallpaper = "Wallpaper Kustom"
    override val chooseWallpaper = "Pilih Foto"
    override val removeWallpaper = "Hapus"
    override val wallpaperUpdated = "Wallpaper halaman awal diperbarui"
    override val wallpaperRemoved = "Wallpaper kustom dihapus"
    override val wallpaperFailed = "Gagal memuat gambar yang dipilih"
    override val openInNewTab = "Buka di tab baru"
    override val openImageInNewTab = "Buka gambar di tab baru"
    override val copyLink = "Salin link"
    override val saveImage = "Simpan gambar"
    override val shareImageLink = "Bagikan link gambar"
    override val linkCopied = "Link disalin"
    override val webDarkModeTitle = "Mode gelap halaman web"
    override val webDarkModeSubtitle = "Otomatis menggelapkan halaman web saat tema aplikasi gelap (algorithmic darkening)"
    override val webDarkModeLightHint = "Gunakan tema Gelap agar mode gelap halaman web aktif"
    override val webDarkModeUnsupported = "Tidak didukung pada perangkat atau versi WebView ini"
    override val addToHomeScreen = "Tambahkan ke layar utama"
    override val shortcutAdded = "Permintaan shortcut dikirim ke layar utama"
    override val shortcutUnsupported = "Launcher ini tidak mendukung shortcut layar utama"
    override val shortcutFailed = "Gagal membuat shortcut untuk halaman ini"
    override val betaUpdatesTitle = "Ikut update Beta"
    override val betaUpdatesSubtitle = "Versi Beta mungkin belum stabil. Mematikan pilihan ini tidak menurunkan versi yang sudah terpasang."
    override val versionAvailableFormat = "Versi %s tersedia"
    override val downloadingUpdatesLabel = "Mengunduh..."
    override val searchTabs = "Cari Tab"
    override val tabsSegmentLabel = "Tab"
    override val privateSegmentLabel = "Privat"
    override val tabGroupsTitle = "Grup Tab"
    override val tabsCountFormat = "%d Tab"
    override val turnOffLabel = "Matikan"
    override val recentlyClosedFormat = "%d baru ditutup"
    override val recentlyClosedTitle = "Tab yang baru ditutup"
    override val closeAllTabsDesc = "Tutup semua tab"
    override val closeTabDesc = "Tutup tab"
    override val clearTextDesc = "Hapus"
    override val doneLabel = "Selesai"
    override val newTabLabel = "Tab baru"
    override val newPrivateTabLabel = "Tab privat baru"
    override val noOpenTabsTitle = "Tidak ada tab terbuka"
    override val noOpenTabsMessage = "Ketuk + di bawah untuk membuka tab baru."
    override val privateModeEmptyMessage = "Tab privat menghapus data sesi saat ditutup dan tidak dicatat di Riwayat."
    override val tabGroupAll = "Semua"
    override val tabGroupGeneral = "Umum"
    override val tabPausedBadge = "Dijeda"
    override val suspendTabDesc = "Bekukan tab"
    override val unpinTabDesc = "Lepas sematan"
    override val shareLinkTitle = "Bagikan tautan"
    override val connectionNotSecureTitle = "Koneksi Tidak Aman"
    override val blockedThreatDomainTitle = "Domain Berbahaya Diblokir"
    override val goBackSafelyLabel = "Kembali dengan Aman"
    override val proceedAnywayLabel = "Lanjutkan Tetap"
    override val downloadsSubtitle = "Jeda/lanjutkan & verifikasi SHA-256"
    override val clearFinishedDesc = "Bersihkan selesai"
    override val noDownloadsTitle = "Belum ada unduhan"
    override val noDownloadsMessage = "File yang diunduh saat menjelajah akan tampil di sini."
    override val unknownSizeLabel = "Tidak diketahui"
    override val downloadCatAll = "Semua"
    override val downloadCatApps = "Aplikasi"
    override val downloadCatDocuments = "Dokumen"
    override val downloadCatMedia = "Media"
    override val downloadCatArchives = "Arsip"
    override val downloadCatOther = "Lainnya"
    override val pauseDesc = "Jeda"
    override val resumeDesc = "Lanjutkan"
    override val cancelDesc = "Batal"
    override val deleteDownloadDesc = "Hapus unduhan"
    override val noDownloadsInCategory = "Tidak ada file di kategori ini."
    override val pauseAllLabel = "Jeda Semua"
    override val resumeAllLabel = "Lanjutkan Semua"
    override val retryFailedLabel = "Ulangi Gagal"
    override val retryDesc = "Ulangi"
    override val avgSpeedPrefix = "rata2"
    override val retryingLabel = "Mencoba ulang"
    override val queuedLabel = "Antre"
    override val connStatusSingle = "Tunggal"
    override val readerThemeLight = "Terang"
    override val readerThemeSepia = "Sepia"
    override val readerThemeDark = "Gelap"
    override val readerFontSmallerDesc = "Perkecil huruf"
    override val readerFontLargerDesc = "Perbesar huruf"
    override val readerExitShort = "Keluar"
    override val newGroupLabel = "Grup baru"
    override val renameGroupTitle = "Ganti nama grup"
    override val createGroupTitle = "Buat grup tab"
    override val groupNameHint = "Nama grup"
    override val moveToGroupTitle = "Pindah ke grup"
    override val duplicateTabLabel = "Duplikat tab"
    override val pinTabDesc = "Sematkan tab"
    override val tabActionsTitle = "Aksi tab"
    override val agreeLabel = "Setuju"
    override val confirmClearAllDataTitle = "Hapus Riwayat & Data Situs?"
    override val confirmClearAllDataMessage = "Tindakan ini akan menghapus seluruh riwayat penjelajahan, cookie, penyimpanan situs, cache, favicon, dan status tab tersimpan secara permanen. Markah dan pengaturan tetap aman."
    override val confirmClearHistoryTitle = "Hapus Semua Riwayat?"
    override val confirmClearHistoryMessage = "Semua catatan situs yang dikunjungi di Riwayat akan dihapus permanen. Markah dan pengaturan tetap dipertahankan."
    override val historySubtitle = "Sesi privat tidak pernah dicatat"
    override val searchHistoryHint = "Cari Riwayat"
    override val noHistoryTitle = "Belum ada riwayat"
    override val noHistoryMessage = "Situs yang dikunjungi di luar Mode Privat akan tampil di sini."
    override val clearHistoryDesc = "Hapus riwayat"
    override val removeEntryDesc = "Hapus entri"
    override val licenseCodeUsedTitle = "Kode & Dependensi yang Digunakan"
    override val licenseFilesUsedTitle = "Lokasi di Proyek"
    override val copyCodeLabel = "Salin kode"
    override val codeCopiedLabel = "Kode disalin"
    override val closeLabel = "Tutup"
    override val architectureTransparencyTitle = "Transparansi Arsitektur"
    override val privateSearchBannerHint = "Pencarian, cookie, dan situs tidak disimpan ke Riwayat."
    override val quickAccessTitle = "Akses Cepat"
    override val searchViaFormat = "Cari lewat %s"
    override val deepFreezeTitle = "Mode Deep Freeze"
    override val deepFreezeButtonLabel = "Deep Freeze Semua Tab"
    override val deepFreezeActiveBadge = "DEEP FROZEN · 0 WEBVIEW"
    override val deepFreezeStandbyBadge = "AKTIF MENJELAJAH"
    override val deepFreezeSoftBadge = "TERJEDA SEBAGIAN"
    override val deepFreezeRestoringBadge = "MEMULIHKAN TAB"
    override val deepFreezeSubtitle = "Menghancurkan seluruh WebView idle serta melepas bitmap & job latar tanpa menghapus tab, riwayat, atau posisi scroll."
    override val memoryBreakdownHeader = "Telemetri Proses & Cache"
    override val appPssLabel = "PSS Proses Aplikasi"
    override val appRssLabel = "RSS Proses Aplikasi"
    override val javaHeapLabel = "Java Heap (pakai / maks)"
    override val nativeHeapLabel = "Native Heap"
    override val rendererMemoryLabel = "Renderer WebView PSS / RSS"
    override val rendererOsRestrictedLabel = "Dibatasi sandbox OS"
    override val activeWebViewsLabel = "WebView Aktif"
    override val frozenTabsLabel = "Tab Frozen"
    override val diskCacheLabel = "Cache Disk (penyimpanan)"
    override val bitmapCacheLabel = "Cache Bitmap (RAM)"
    override val autoDeepFreezeHeader = "Deep Freeze Otomatis"
    override val autoDeepFreezeTitle = "Bekukan Chromium Otomatis"
    override val autoDeepFreezeSubtitle = "Menghancurkan semua WebView 30–60 detik setelah tidak ada tab web aktif agar Chromium tidak bertahan di RAM."
    override val autoDeepFreezeDelayLabel = "Jeda Idle Sebelum Beku"
    override val autoDeepFreezeDelayChipFormat = "%d dtk"
    override val autoDeepFreezeFooter = "Timer langsung dibatalkan jika Anda kembali membuka tab web. Tab, riwayat, dan posisi scroll tetap aman."
    override val autoDeepFreezeStatusFormat = "Deep Freeze Otomatis: %d dtk saat tidak browsing"
    override val freezeAllTabsNowDesc = "Bekukan semua tab sekarang"
    override val onboardingSkip = "Lewati"
    override val onboardingBack = "Kembali"
    override val onboardingContinue = "Lanjutkan"
    override val onboardingGetStarted = "Mulai"
    override val onboardingStartBrowsing = "Mulai Menjelajah"
    override val onboardingStepFormat = "Langkah %d dari %d"
    override val onboardingWelcomeTitle = "Selamat datang di Raswave"
    override val onboardingWelcomeSubtitle = "Browser cepat dan tenang yang dirancang hemat memori."
    override val onboardingFeaturePrivacy = "Pemblokir iklan & pelacak bawaan"
    override val onboardingFeatureMemory = "Deep Freeze melepas memori Chromium saat idle"
    override val onboardingFeatureRust = "Didukung inti Rust yang ringan"
    override val onboardingSearchTitle = "Pilih mesin pencari"
    override val onboardingSearchSubtitle = "Tentukan pilihan default untuk bilah alamat. Bisa diubah kapan saja di Pengaturan."
    override val onboardingSearchPrivacyHint = "Default ramah privasi"
    override val onboardingThemeTitle = "Sesuaikan tampilan"
    override val onboardingThemeSubtitle = "Pilih tema yang paling nyaman. Perubahan langsung terlihat."
    override val onboardingThemeSystem = "Sistem"
    override val onboardingThemeLight = "Terang"
    override val onboardingThemeDark = "Gelap"
    override val onboardingThemeSystemHint = "Ikuti perangkat"
    override val onboardingThemeLightHint = "Kertas terang"
    override val onboardingThemeDarkHint = "Gelap pekat"
    override val onboardingReadyTitle = "Siap menjelajah"
    override val onboardingReadySubtitle = "Preferensi Anda telah tersimpan. Nikmati web yang lebih cepat dan bersih."
    override val onboardingSummaryHeader = "Pengaturan Anda"
    override val onboardingChangeLabel = "Ubah"
    override val onboardingDefaultBrowserLabel = "Browser default"
    override val onboardingDefaultBrowserHint = "Buka tautan web dengan Raswave"
    override val onboardingDefaultBrowserSet = "Atur"
    override val onboardingDefaultBrowserActive = "Aktif"
    override val restartOnboardingTitle = "Ulangi Onboarding"
    override val restartOnboardingSubtitle = "Tampilkan kembali panduan awal browser"
    override val wallpaperStudioTitle = "Wallpaper & Latar"
    override val wallpaperCustomizeAction = "Kustomisasi"
    override val wallpaperTabLibrary = "Galeri"
    override val wallpaperTabCustom = "Kustom"
    override val wallpaperTabAdjust = "Sesuaikan"
    override val wallpaperCategoryAll = "Semua"
    override val wallpaperCategoryNature = "Alam"
    override val wallpaperCategoryAbstract = "Abstrak"
    override val wallpaperCategoryNightSky = "Langit Malam"
    override val wallpaperCategoryMinimal = "Minimal"
    override val wallpaperCategoryDarkArt = "Gelap"
    override val wallpaperDefaultGradients = "Gradien Default"
    override val wallpaperBuiltinCollection = "Koleksi Bawaan"
    override val wallpaperCustomEmptyTitle = "Belum ada wallpaper kustom"
    override val wallpaperCustomEmptyHint = "Pilih foto dari perangkat. Disimpan secara privat di perangkat Anda."
    override val wallpaperCustomFormatsHint = "Mendukung JPG, PNG, WebP, dan AVIF"
    override val wallpaperImportFromGallery = "Pilih dari Galeri"
    override val wallpaperReplaceImage = "Ganti"
    override val wallpaperRestoreDefault = "Kembali ke Default"
    override val wallpaperFullscreenPreview = "Pratinjau Penuh"
    override val wallpaperBlurLabel = "Blur Latar"
    override val wallpaperBrightnessLabel = "Kecerahan"
    override val wallpaperOverlayLabel = "Gelap Overlay"
    override val wallpaperOpacityLabel = "Opasitas"
    override val wallpaperScalingLabel = "Skala Gambar"
    override val wallpaperScaleCover = "Cover"
    override val wallpaperScaleContain = "Contain"
    override val wallpaperPositionLabel = "Posisi Gambar"
    override val wallpaperPosTop = "Atas"
    override val wallpaperPosCenter = "Tengah"
    override val wallpaperPosBottom = "Bawah"
    override val wallpaperPosLeft = "Kiri"
    override val wallpaperPosRight = "Kanan"
    override val wallpaperResetLabel = "Reset"
    override val wallpaperResetAdjustments = "Reset Penyesuaian"
    override val wallpaperApplyLabel = "Terapkan"
    override val wallpaperProcessingLabel = "Memproses gambar..."
    override val wallpaperActiveLabel = "Aktif"
    override val voiceSearchLabel = "Pencarian suara"
    override val voiceSearchPrompt = "Ucapkan yang ingin dicari"
    override val voiceSearchListening = "Mendengarkan..."
    override val voiceSearchNoMatch = "Suara kurang jelas. Ketuk mikrofon untuk ulangi."
    override val voiceSearchRetry = "Coba lagi"
    override val voiceSearchPermissionDenied = "Izin mikrofon diperlukan untuk pencarian suara"
    override val voiceSearchTypeInstead = "Ketik saja"
    override val voiceSearchUnavailable = "Pencarian suara tidak tersedia — ketik atau pakai mic keyboard"
    override val imageSearchLabel = "Cari dengan gambar"
    override val imageSearchSheetTitle = "Cari dengan gambar"
    override val imageSearchTakePhoto = "Ambil foto"
    override val imageSearchTakePhotoSubtitle = "Gunakan kamera untuk memotret dan mencari"
    override val imageSearchFromGallery = "Pilih dari galeri"
    override val imageSearchFromGallerySubtitle = "Pilih gambar yang sudah ada di perangkat"
    override val imageSearchCameraUnavailable = "Aplikasi kamera tidak tersedia di perangkat ini"
    override val imageSearchCameraPermissionDenied = "Izin kamera diperlukan untuk mengambil foto"
    override val imageSearchFallbackNote = "Membuka halaman pencarian gambar secara langsung"
    override val siteSettingsTitle = "Pengaturan Situs"
    override val siteSettingsSubtitle = "Kontrol izin & perilaku per origin"
    override val siteSettingsAllSitesButton = "Semua pengaturan situs"
    override val siteSettingsAllSitesHeader = "Situs dengan izin khusus"
    override val siteSettingsDefaultsHeader = "Izin default untuk semua website"
    override val siteSettingsDevicePermsHeader = "Izin perangkat"
    override val siteSettingsBehaviorPermsHeader = "Izin dan perilaku website"
    override val siteSettingsEmptySitesTitle = "Belum ada situs tersimpan"
    override val siteSettingsEmptySitesMessage = "Situs akan muncul di sini setelah Anda mengizinkan, memblokir, atau mengubah izin per origin."
    override val siteSettingsSearchHint = "Cari domain atau origin"
    override val siteSettingsResetOrigin = "Atur ulang izin situs"
    override val siteSettingsDeleteData = "Hapus data izin & situs"
    override val siteSettingsClearAll = "Reset semua izin situs"
    override val siteSettingsClearAllConfirmTitle = "Reset semua izin situs?"
    override val siteSettingsClearAllConfirmMessage = "Semua izin per origin dan izin lokasi yang tersimpan akan dikembalikan ke default."
    override val siteSettingsFilterAll = "Semua"
    override val siteSettingsFilterCustom = "Kustom"
    override val siteSettingsCustomCountFormat = "%d izin diatur"
    override val siteSettingsDefaultLabel = "Default"
    override val siteSettingsUseDefaultLabel = "Ikuti default"
    override val siteSettingsPrivateSessionNote = "Tab Privat: perubahan hanya berlaku untuk sesi ini dan tidak disimpan ke penyimpanan."
    override val siteSettingsInsecureHttpNote = "Izin perangkat (Kamera, Mikrofon, Lokasi, Clipboard) diblokir pada situs http:// tidak terenkripsi."
    override val permStatusAllow = "Diizinkan"
    override val permStatusBlock = "Diblokir"
    override val permStatusAsk = "Tanya setiap kali"
    override val permStatusNotSupported = "Tidak tersedia / tidak didukung"
    override val permCameraTitle = "Kamera"
    override val permMicrophoneTitle = "Mikrofon"
    override val permLocationTitle = "Lokasi"
    override val permNotificationsTitle = "Notifikasi"
    override val permClipboardTitle = "Clipboard"
    override val permPopupsTitle = "Pop-up dan pengalihan"
    override val permAutoDownloadTitle = "Download otomatis"
    override val permAutoplayTitle = "Pemutaran suara otomatis"
    override val permJavascriptTitle = "JavaScript"
    override val permCookiesTitle = "Cookie"
    override val permSiteStorageTitle = "Penyimpanan situs"
    override val permFileAccessTitle = "Akses file"
    override val permNotificationsPartialNote = "Aktif saat tab terbuka melalui Notification API (push latar belakang belum didukung WebView)."
    override val permClipboardPartialNote = "Diterapkan melalui proteksi JavaScript pada navigator.clipboard."
    override val permCookiesGlobalNote = "Dikelola lewat CookieManager WebView (blokir cookie pihak ketiga berlaku global)."
    override val permWebPromptAllowAlways = "Izinkan"
    override val permWebPromptAllowOnce = "Izinkan kali ini"
    override val permWebPromptBlock = "Blokir"
    override val permWebPromptTitleCameraMic = "Akses Kamera & Mikrofon"
    override val permWebPromptTitleCamera = "Akses Kamera"
    override val permWebPromptTitleMic = "Akses Mikrofon"
    override val permWebPromptTitleLocation = "Akses Lokasi"
    override val permWebPromptTitleNotifications = "Izin Notifikasi"
    override val permWebPromptTitleFileAccess = "Akses Pemilih File"
    override val permWebPromptSubtitleFormat = "%s meminta izin penggunaan fitur ini."
    override val permWebPromptOsRequiredHint = "Android akan meminta konfirmasi izin perangkat setelah Anda setuju."
    override val permQuickSecureHttps = "Koneksi HTTPS aman"
    override val permQuickInsecureHttp = "Koneksi HTTP tidak terenkripsi · Perangkat diblokir"
    override val permQuickLocalPage = "Halaman Awal Raswave"
    override val sitePermissionsResetDone = "Izin situs dikembalikan ke default"
    override val siteDataDeletedDone = "Data izin & penyimpanan situs dihapus"
    override val permissionBlockedNotice = "Diblokir oleh pengaturan izin situs"
    override val permissionInsecureOriginBlocked = "Izin ditolak: akses perangkat wajib HTTPS"
    override val permissionOsDeniedNotice = "Izin Android ditolak oleh pengguna"
    override val permissionAutoDownloadBlocked = "Download otomatis diblokir untuk situs ini"
    override val permWebPromptRememberChoice = "Ingat pilihan saya"
    override val permWebPromptOsReadyHint = "Izin Android siap"
    override val permWebPromptPurposeMic = "Mengizinkan situs ini merekam audio dari mikrofon perangkat hanya saat fitur suara aktif."
    override val permWebPromptPurposeCamera = "Mengizinkan situs ini mengakses kamera hanya saat halaman aktif."
    override val permWebPromptPurposeCameraMic = "Mengizinkan situs ini mengakses kamera dan mikrofon hanya saat halaman aktif."
    override val permWebPromptPurposeLocation = "Mengizinkan situs ini membaca lokasi Anda saat halaman terbuka."
    override val permWebPromptPurposeNotifications = "Mengizinkan situs ini menampilkan notifikasi selama tab terbuka."
    override val permWebPromptPurposeFileAccess = "Mengizinkan situs ini membuka pemilih file Android."
    override val permWebPromptPurposeClipboard = "Mengizinkan situs ini membaca atau menyalin ke clipboard."
    override val permMicrophoneBridgeNote = "Mendukung situs HTTPS dengan akses mikrofon (getUserMedia). Dikte suara keyboard dikontrol langsung oleh keyboard Android."
    override val permOpenAppSettingsButton = "Buka Pengaturan Aplikasi"
    override val permDiagCloseButton = "Tutup"
    override val permDiagPermanentDeniedTitle = "Izin Mikrofon Dinonaktifkan"
    override val permDiagPermanentDeniedMessage = "Akses mikrofon ditolak permanen oleh Android. Buka Pengaturan Aplikasi Raswave, aktifkan izin Mikrofon di menu Izin, lalu coba lagi."
    override val permDiagNoHardwareTitle = "Mikrofon Tidak Tersedia"
    override val permDiagNoHardwareMessage = "Perangkat tidak mendeteksi perangkat keras input mikrofon yang dapat digunakan."
    override val permDiagPrivacyOffTitle = "Diblokir Privasi Sistem Android"
    override val permDiagPrivacyOffMessage = "Kontrol privasi sistem Android sedang membisukan atau memblokir mikrofon. Aktifkan sakelar Akses Mikrofon di Setelan Cepat atau Privasi Android."
    override val permDiagMicBusyTitle = "Mikrofon Sedang Digunakan"
    override val permDiagMicBusyMessage = "Aplikasi lain atau panggilan aktif sedang memakai mikrofon. Tutup sesi tersebut terlebih dahulu, lalu coba lagi."
}

fun appStringsFor(language: AppLanguage): AppStrings = when (language) {
    AppLanguage.ENGLISH -> EnglishStrings
    AppLanguage.INDONESIAN -> IndonesianStrings
}

val LocalAppStrings = staticCompositionLocalOf<AppStrings> { EnglishStrings }
