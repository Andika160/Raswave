package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.BrowserViewModel
import com.example.core.ScreenRoute
import com.example.core.ThemeMode
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.BookmarksScreen
import com.example.ui.screens.BrowserMenuSheet
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.DownloadLocationDialog
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.ExtensionsScreen
import com.example.ui.screens.GithubReleaseUpdateDialog
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.MemorySaverScreen
import com.example.ui.screens.PrivacyDashboardScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ShieldsBottomSheet
import com.example.ui.screens.TabManagerScreen
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustLightTheme
import com.example.ui.theme.appStringsFor

class MainActivity : ComponentActivity() {

    private val viewModel: BrowserViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            viewModel.handleIncomingIntent(intent)
        }

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val fullscreenView by viewModel.fullscreenView.collectAsStateWithLifecycle()

            val darkTheme = when (state.settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }

            RustLightTheme(
                darkTheme = darkTheme,
                dynamicColor = state.settings.dynamicColor
            ) {
                CompositionLocalProvider(
                    LocalAppStrings provides appStringsFor(state.settings.language)
                ) {
                val context = LocalContext.current
                val snackbarHostState = remember { SnackbarHostState() }

                // Optional notification permission for download completion alerts on API 33+
                val notifLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                    onResult = {}
                )
                LaunchedEffect(state.pendingDownload != null, state.currentRoute == ScreenRoute.DOWNLOADS) {
                    if ((state.pendingDownload != null || state.currentRoute == ScreenRoute.DOWNLOADS) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            runCatching { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        }
                    }
                }

                LaunchedEffect(state.statusMessage) {
                    val msg = state.statusMessage ?: return@LaunchedEffect
                    snackbarHostState.showSnackbar(msg)
                    viewModel.clearStatusMessage()
                }

                // Back handling for secondary screens and in-browser history
                BackHandler(enabled = fullscreenView != null || state.currentRoute != ScreenRoute.BROWSER || state.findInPageVisible || state.activeTab.canGoBack || !state.activeTab.isHome) {
                    when {
                        fullscreenView != null -> viewModel.onHideFullscreen()
                        state.currentRoute != ScreenRoute.BROWSER -> viewModel.navigateTo(ScreenRoute.BROWSER)
                        state.findInPageVisible -> viewModel.setFindInPageVisible(false)
                        else -> viewModel.goBack()
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (fullscreenView != null) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                FrameLayout(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    val v = fullscreenView!!
                                    (v.parent as? ViewGroup)?.removeView(v)
                                    addView(v)
                                }
                            }
                        )
                    } else {
                        AnimatedContent(
                            targetState = state.currentRoute,
                            transitionSpec = {
                                if (state.settings.reduceMotion) {
                                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                } else {
                                    val enteringBrowser = targetState == ScreenRoute.BROWSER
                                    val leavingBrowser = initialState == ScreenRoute.BROWSER
                                    when {
                                        leavingBrowser -> {
                                            (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 6 } +
                                                fadeIn(tween(220))) togetherWith
                                                (slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 8 } +
                                                    fadeOut(tween(160)))
                                        }
                                        enteringBrowser -> {
                                            (slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it / 8 } +
                                                scaleIn(initialScale = 0.985f, animationSpec = tween(240)) +
                                                fadeIn(tween(200))) togetherWith
                                                (slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 6 } +
                                                    fadeOut(tween(150)))
                                        }
                                        else -> {
                                            fadeIn(tween(200)) togetherWith fadeOut(tween(140))
                                        }
                                    }
                                }
                            },
                            label = "screen_route_transition"
                        ) { route ->
                        when (route) {
                            ScreenRoute.BROWSER -> {
                                val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
                                val history by viewModel.history.collectAsStateWithLifecycle()
                                BrowserScreen(
                                    state = state,
                                    webViewPool = viewModel.webViewPool,
                                    bookmarks = bookmarks,
                                    history = history,
                                    onSubmitUrl = viewModel::submitOmnibox,
                                    onOmniboxQueryChange = viewModel::updateOmniboxQuery,
                                    onClearSuggestions = viewModel::clearSuggestions,
                                    onBack = viewModel::goBack,
                                    onForward = viewModel::goForward,
                                    onHome = viewModel::goHome,
                                    onReloadOrStop = viewModel::reloadOrStop,
                                    onSharePage = {
                                        val shareUrl = state.activeTab.url
                                        if (shareUrl.isNotBlank()) {
                                            val send = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareUrl)
                                                putExtra(Intent.EXTRA_SUBJECT, state.activeTab.title)
                                            }
                                            context.startActivity(Intent.createChooser(send, "Share link"))
                                        }
                                    },
                                    onOpenTabs = { viewModel.navigateTo(ScreenRoute.TABS) },
                                    onOpenMenu = { viewModel.setMenuSheetVisible(true) },
                                    onOpenShields = { viewModel.setShieldSheetVisible(true) },
                                    onOpenPrivacy = { viewModel.navigateTo(ScreenRoute.PRIVACY) },
                                    onFindQueryChange = viewModel::updateFindInPage,
                                    onFindNext = viewModel::findNext,
                                    onCloseFind = { viewModel.setFindInPageVisible(false) },
                                    onContinueSuspendedTab = viewModel::continueActiveTab,
                                    onReloadSuspendedTab = viewModel::reloadSuspendedTab,
                                    onExitPrivate = viewModel::exitPrivateMode,
                                    onAddFavorite = viewModel::addFavorite,
                                    onDeleteFavorite = viewModel::deleteBookmark,
                                    onUpdateSettings = viewModel::updateSettings,
                                    onPickCustomWallpaper = viewModel::setCustomWallpaperFromUri,
                                    onRemoveCustomWallpaper = viewModel::removeCustomWallpaper,
                                    onTranslatePage = { targetLang -> viewModel.translateActiveTab(targetLangCode = targetLang) },
                                    onUndoTranslation = { viewModel.undoTabTranslation() },
                                    onDismissTranslateBar = { viewModel.dismissTranslateBar() }
                                )
                            }

                            ScreenRoute.TABS -> TabManagerScreen(
                                state = state,
                                onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                onSelectTab = viewModel::selectTab,
                                onCloseTab = viewModel::closeTab,
                                onNewTab = { isPriv -> viewModel.createNewTab(isPrivate = isPriv) },
                                onDuplicateTab = viewModel::duplicateTab,
                                onPinTab = viewModel::togglePinTab,
                                onSuspendTab = viewModel::suspendTab,
                                onRestoreClosed = viewModel::restoreLastClosedTab,
                                onCloseAll = viewModel::closeAllTabs
                            )

                            ScreenRoute.PRIVACY -> {
                                val customRules by viewModel.customRules.collectAsStateWithLifecycle()
                                val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
                                PrivacyDashboardScreen(
                                    state = state,
                                    customRules = customRules,
                                    subscriptions = subscriptions,
                                    onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                    onSelectProtectionLevel = viewModel::applyProtectionLevel,
                                    onAddCustomRule = viewModel::addCustomRule,
                                    onToggleCustomRule = viewModel::toggleCustomRule,
                                    onDeleteCustomRule = viewModel::deleteCustomRule,
                                    onToggleSubscription = viewModel::toggleSubscription,
                                    onUpdateFilters = viewModel::updateFilterLists,
                                    onTestDoh = viewModel::testDohEndpoint,
                                    onClearDnsCache = viewModel::clearDnsCache,
                                    dnsCacheCount = viewModel.dohResolver.cacheSize()
                                )
                            }

                            ScreenRoute.MEMORY -> MemorySaverScreen(
                                state = state,
                                onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                onSelectMode = { mode -> viewModel.updateSettings { it.copy(memoryMode = mode) } },
                                onToggleLowRam = { low -> viewModel.updateSettings { it.copy(lowRamMode = low) } },
                                onOptimizeNow = viewModel::optimizeMemoryNow,
                                onRefresh = viewModel::refreshMemorySnapshot
                            )

                            ScreenRoute.BOOKMARKS -> {
                                val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
                                BookmarksScreen(
                                    bookmarks = bookmarks,
                                    onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                    onOpenUrl = { viewModel.loadUrlInActiveTab(it) },
                                    onAddBookmark = viewModel::addBookmark,
                                    onDeleteBookmark = viewModel::deleteBookmark
                                )
                            }

                            ScreenRoute.HISTORY -> {
                                val history by viewModel.history.collectAsStateWithLifecycle()
                                HistoryScreen(
                                    history = history,
                                    onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                    onOpenUrl = { viewModel.loadUrlInActiveTab(it) },
                                    onDeleteItem = viewModel::deleteHistoryItem,
                                    onClearAll = viewModel::clearHistory
                                )
                            }

                            ScreenRoute.DOWNLOADS -> {
                                val downloads by viewModel.downloads.collectAsStateWithLifecycle()
                                DownloadsScreen(
                                    downloads = downloads,
                                    onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                    onPause = viewModel.downloadManager::pause,
                                    onResume = viewModel.downloadManager::resume,
                                    onCancel = viewModel.downloadManager::cancel,
                                    onDelete = viewModel.downloadManager::delete,
                                    onClearFinished = viewModel::clearFinishedDownloads,
                                    onInstallApk = viewModel::installDownloadedApk,
                                    onOpenFile = { dl -> viewModel.openDownloadedFile(dl) }
                                )
                            }

                            ScreenRoute.SETTINGS -> SettingsScreen(
                                state = state,
                                onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                onUpdateSettings = viewModel::updateSettings,
                                onOpenMemory = { viewModel.navigateTo(ScreenRoute.MEMORY) },
                                onOpenExtensions = { viewModel.navigateTo(ScreenRoute.EXTENSIONS) },
                                onOpenDownloads = { viewModel.navigateTo(ScreenRoute.DOWNLOADS) },
                                onOpenPrivacyReport = { viewModel.navigateTo(ScreenRoute.PRIVACY) },
                                onOpenAbout = { viewModel.navigateTo(ScreenRoute.ABOUT) },
                                onClearAppCache = viewModel::clearAppCacheOnly,
                                onClearAllData = viewModel::clearBrowsingData
                            )

                            ScreenRoute.EXTENSIONS -> ExtensionsScreen(
                                state = state,
                                onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                onToggleExtension = viewModel::toggleExtension,
                                onInstallFromScript = viewModel::installExtensionFromScript,
                                onInstallFromUrl = viewModel::installExtensionFromUrl,
                                onDeleteExtension = viewModel::deleteExtension
                            )

                            ScreenRoute.ABOUT -> AboutScreen(
                                state = state,
                                onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                onOpenUpdates = viewModel::checkGithubUpdatesNow
                            )
                        }
                        }
                    }

                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 112.dp, start = 16.dp, end = 16.dp)
                    )
                }

                if (state.shieldSheetVisible) {
                    ShieldsBottomSheet(
                        state = state,
                        onDismiss = { viewModel.setShieldSheetVisible(false) },
                        onToggleSiteShields = viewModel::toggleSiteShields,
                        onToggleSiteJs = viewModel::toggleSiteJavascript,
                        onSelectLevel = viewModel::applyProtectionLevel,
                        onOpenPrivacyDashboard = { viewModel.navigateTo(ScreenRoute.PRIVACY) }
                    )
                }

                if (state.menuSheetVisible) {
                    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
                    val activeUrl = state.activeTab.url
                    val isCurrentBookmarked = bookmarks.any {
                        it.url == activeUrl && !it.folder.equals("Reading List", ignoreCase = true)
                    }
                    val isCurrentInReadingList = bookmarks.any {
                        it.url == activeUrl && it.folder.equals("Reading List", ignoreCase = true)
                    }
                    BrowserMenuSheet(
                        state = state,
                        isCurrentBookmarked = isCurrentBookmarked,
                        isCurrentInReadingList = isCurrentInReadingList,
                        onDismiss = { viewModel.setMenuSheetVisible(false) },
                        onNavigate = viewModel::navigateTo,
                        onNewTab = { isPriv -> viewModel.createNewTab(isPrivate = isPriv) },
                        onTogglePrivate = viewModel::togglePrivateMode,
                        onToggleDataSaver = viewModel::toggleDataSaver,
                        onBookmarkPage = viewModel::toggleBookmarkCurrentPage,
                        onAddToReadingList = viewModel::addToReadingList,
                        onReaderMode = viewModel::activateReaderMode,
                        onToggleDesktop = viewModel::toggleDesktopMode,
                        onFindInPage = viewModel::toggleFindInPage,
                        onTranslatePage = { viewModel.translateActiveTab() },
                        onDownloadPage = viewModel::downloadCurrentPage,
                        onOpenWebsiteSettings = { viewModel.setShieldSheetVisible(true) },
                        onSharePage = {
                            val shareUrl = state.activeTab.url
                            if (shareUrl.isNotBlank()) {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareUrl)
                                    putExtra(Intent.EXTRA_SUBJECT, state.activeTab.title)
                                }
                                context.startActivity(Intent.createChooser(send, "Share link"))
                            }
                        }
                    )
                }

                state.pendingDownload?.let { prompt ->
                    val storageOptions = remember(
                        prompt.url,
                        state.settings.customDownloadTreeUri,
                        state.settings.customDownloadFolderLabel
                    ) {
                        viewModel.availableStorageLocations()
                    }
                    DownloadLocationDialog(
                        prompt = prompt,
                        storageOptions = storageOptions,
                        preferredStoragePath = state.settings.preferredDownloadStoragePath,
                        onCustomFolderPicked = viewModel::saveCustomDownloadFolder,
                        onDismiss = viewModel::dismissPendingDownload,
                        onConfirm = viewModel::confirmDownload
                    )
                }

                if (state.updateState.visible) {
                    GithubReleaseUpdateDialog(
                        updateState = state.updateState,
                        onUpdate = viewModel::downloadAndInstallGithubUpdate,
                        onInstallReady = viewModel::installReadyUpdateApk,
                        onOpenInBrowser = viewModel::openGithubReleaseInBrowser,
                        onRetryCheck = viewModel::checkGithubUpdatesNow,
                        onLater = viewModel::dismissUpdateDialog
                    )
                }

                state.securityWarning?.let { warning ->
                    AlertDialog(
                        onDismissRequest = viewModel::dismissSecurityWarning,
                        title = { Text(if (warning.isCertificateError) "Connection Not Secure" else "Blocked Threat Domain") },
                        text = {
                            Text("${warning.host}\n\n${warning.reason}")
                        },
                        confirmButton = {
                            Button(onClick = viewModel::dismissSecurityWarning) {
                                Text("Go Back Safely")
                            }
                        }
                    )
                }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
    }

    override fun onPause() {
        viewModel.onAppPaused()
        super.onPause()
    }

    override fun onStop() {
        viewModel.saveSessionOnBackground()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        viewModel.onTrimMemory(level)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) {
            viewModel.onHideFullscreen()
        }
        super.onDestroy()
    }
}
