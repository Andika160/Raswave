package com.example

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import java.io.File
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.AppLanguage
import com.example.core.BrowserViewModel
import com.example.core.DefaultBrowserHelper
import com.example.core.MicrophoneEnvironmentInspector
import com.example.core.ScreenRoute
import com.example.core.ThemeMode
import com.example.core.WebFileChooserRequest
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
import com.example.ui.screens.PermissionDiagnosticDialog
import com.example.ui.screens.PrivacyDashboardScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ShieldsBottomSheet
import com.example.ui.screens.SiteSettingsScreen
import com.example.ui.screens.TabManagerScreen
import com.example.ui.screens.WebContextMenuBottomSheet
import com.example.ui.screens.WebPermissionPromptOverlay
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustLightTheme
import com.example.ui.theme.appStringsFor

class MainActivity : ComponentActivity() {

    private val viewModel: BrowserViewModel by viewModels()
    private var pendingCameraFilePath: String? = null
    private var pendingCameraUri: Uri? = null
    private var pendingChooserRequest: WebFileChooserRequest? = null

    private fun isCameraPermissionDeclaredInManifest(): Boolean = runCatching {
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        }
        pkgInfo.requestedPermissions?.contains(Manifest.permission.CAMERA) == true
    }.getOrDefault(false)

    private fun cleanupPendingCameraFile() {
        val path = pendingCameraFilePath
        pendingCameraFilePath = null
        pendingCameraUri = null
        if (!path.isNullOrBlank()) {
            runCatching { File(path).delete() }
        }
    }

    private fun createCameraCaptureIntent(): Intent? {
        val probe = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        val hasCameraApp = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.resolveActivity(
                    probe,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                ) != null
            } else {
                @Suppress("DEPRECATION")
                packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY) != null
            }
        }.getOrDefault(false)
        if (!hasCameraApp) return null

        return runCatching {
            val captureDir = File(cacheDir, "camera_uploads").apply { mkdirs() }
            val photoFile = File.createTempFile("capture_", ".jpg", captureDir)
            val photoUri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                photoFile
            )
            pendingCameraFilePath = photoFile.absolutePath
            pendingCameraUri = photoUri
            Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                clipData = ClipData.newUri(contentResolver, "camera_capture", photoUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }.getOrElse {
            cleanupPendingCameraFile()
            null
        }
    }

    private fun launchFileChooserIntent(
        request: WebFileChooserRequest,
        includeCamera: Boolean,
        chooserLauncher: ActivityResultLauncher<Intent>,
        chooserTitle: String
    ) {
        cleanupPendingCameraFile()
        try {
            val acceptsImage = request.acceptTypes.isEmpty() ||
                request.acceptTypes.any { it == "*/*" || it.startsWith("image/") }
            val fileIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                when {
                    request.acceptTypes.isEmpty() -> type = "*/*"
                    request.acceptTypes.size == 1 -> type = request.acceptTypes.first()
                    else -> {
                        type = "*/*"
                        putExtra(Intent.EXTRA_MIME_TYPES, request.acceptTypes.toTypedArray())
                    }
                }
                if (request.allowMultiple) {
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }
            val cameraIntent = if (includeCamera && (acceptsImage || request.captureEnabled)) {
                createCameraCaptureIntent()
            } else {
                null
            }
            val chooserIntent = when {
                request.prefersCamera && !request.allowMultiple && cameraIntent != null -> {
                    Intent.createChooser(cameraIntent, chooserTitle).apply {
                        putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(fileIntent))
                    }
                }
                cameraIntent != null -> {
                    Intent.createChooser(fileIntent, chooserTitle).apply {
                        putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
                    }
                }
                else -> Intent.createChooser(fileIntent, chooserTitle)
            }
            chooserLauncher.launch(chooserIntent)
        } catch (_: Throwable) {
            cleanupPendingCameraFile()
            viewModel.deliverFileChooserResult(null)
        }
    }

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
                dynamicColor = state.settings.dynamicColor,
                uiSurfaceStyle = state.settings.uiSurfaceStyle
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

                val chooserTitle = if (state.settings.language == AppLanguage.INDONESIAN) "Pilih file" else "Choose file"
                val fileChooserLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    try {
                        val cameraUri = pendingCameraUri
                        val cameraPath = pendingCameraFilePath
                        if (result.resultCode == Activity.RESULT_OK) {
                            val data = result.data
                            val clipData = data?.clipData
                            val uris: Array<Uri>? = when {
                                clipData != null && clipData.itemCount > 0 -> {
                                    val list = ArrayList<Uri>(clipData.itemCount)
                                    for (i in 0 until clipData.itemCount) {
                                        clipData.getItemAt(i)?.uri?.let { list.add(it) }
                                    }
                                    cleanupPendingCameraFile()
                                    if (list.isNotEmpty()) list.toTypedArray() else null
                                }
                                data?.data != null -> {
                                    cleanupPendingCameraFile()
                                    arrayOf(data.data!!)
                                }
                                cameraUri != null && cameraPath != null &&
                                    File(cameraPath).let { it.exists() && it.length() > 0L } -> {
                                    pendingCameraFilePath = null
                                    pendingCameraUri = null
                                    arrayOf(cameraUri)
                                }
                                else -> {
                                    cleanupPendingCameraFile()
                                    null
                                }
                            }
                            viewModel.deliverFileChooserResult(uris)
                        } else {
                            cleanupPendingCameraFile()
                            viewModel.deliverFileChooserResult(null)
                        }
                    } catch (_: Throwable) {
                        cleanupPendingCameraFile()
                        viewModel.deliverFileChooserResult(null)
                    }
                }

                val cameraPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    val req = pendingChooserRequest
                    pendingChooserRequest = null
                    if (req != null) {
                        launchFileChooserIntent(
                            request = req,
                            includeCamera = granted,
                            chooserLauncher = fileChooserLauncher,
                            chooserTitle = chooserTitle
                        )
                    } else {
                        viewModel.deliverFileChooserResult(null)
                    }
                }

                LaunchedEffect(state.pendingFileChooserRequest) {
                    val req = state.pendingFileChooserRequest ?: return@LaunchedEffect
                    viewModel.consumeFileChooserRequest()
                    val acceptsImage = req.acceptTypes.isEmpty() ||
                        req.acceptTypes.any { it == "*/*" || it.startsWith("image/") }
                    val wantsCamera = acceptsImage || req.captureEnabled
                    val cameraDeclared = isCameraPermissionDeclaredInManifest()
                    if (wantsCamera && cameraDeclared) {
                        val hasCameraPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasCameraPerm) {
                            launchFileChooserIntent(req, includeCamera = true, fileChooserLauncher, chooserTitle)
                        } else {
                            pendingChooserRequest = req
                            runCatching {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }.onFailure {
                                pendingChooserRequest = null
                                launchFileChooserIntent(req, includeCamera = false, fileChooserLauncher, chooserTitle)
                            }
                        }
                    } else {
                        launchFileChooserIntent(req, includeCamera = false, fileChooserLauncher, chooserTitle)
                    }
                }

                val siteAndroidPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { grantedMap ->
                    val permanentlyDenied = grantedMap.entries
                        .filter { (perm, granted) ->
                            !granted &&
                                ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED &&
                                MicrophoneEnvironmentInspector.isRuntimePermissionPermanentlyDenied(
                                    activity = this@MainActivity,
                                    context = context,
                                    permission = perm
                                )
                        }
                        .map { it.key }
                        .toSet()
                    viewModel.onAndroidPermissionsResultForPrompt(
                        grantedMap = grantedMap,
                        permanentlyDeniedPermissions = permanentlyDenied
                    )
                }

                LaunchedEffect(state.pendingAndroidPermissionGrant) {
                    val grant = state.pendingAndroidPermissionGrant ?: return@LaunchedEffect
                    grant.requiredAndroidPermissions.forEach { perm ->
                        MicrophoneEnvironmentInspector.markRuntimePermissionRequested(context, perm)
                    }
                    runCatching {
                        siteAndroidPermissionLauncher.launch(grant.requiredAndroidPermissions.toTypedArray())
                    }.onFailure {
                        viewModel.onAndroidPermissionsResultForPrompt(emptyMap())
                    }
                }

                LaunchedEffect(state.statusMessage) {
                    val msg = state.statusMessage ?: return@LaunchedEffect
                    snackbarHostState.showSnackbar(msg)
                    viewModel.clearStatusMessage()
                }

                // Back handling for onboarding, secondary screens, and in-browser history
                BackHandler(
                    enabled = fullscreenView != null ||
                        state.currentRoute != ScreenRoute.BROWSER ||
                        state.findInPageVisible ||
                        state.activeTab.canGoBack ||
                        !state.activeTab.isHome
                ) {
                    when {
                        fullscreenView != null -> viewModel.onHideFullscreen()
                        state.currentRoute == ScreenRoute.ONBOARDING -> {
                            if (state.onboardingStep.canGoBack || state.onboardingFromSettings) {
                                viewModel.onboardingBack()
                            }
                        }
                        state.currentRoute != ScreenRoute.BROWSER -> viewModel.navigateTo(ScreenRoute.BROWSER)
                        state.findInPageVisible -> viewModel.setFindInPageVisible(false)
                        else -> viewModel.goBack()
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    if (!state.onboardingInitialized) {
                        Box(modifier = Modifier.fillMaxSize())
                    } else if (fullscreenView != null) {
                        val activeFullscreen = fullscreenView!!
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                FrameLayout(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                }
                            },
                            update = { container ->
                                if (container.childCount != 1 || container.getChildAt(0) !== activeFullscreen) {
                                    container.removeAllViews()
                                    (activeFullscreen.parent as? ViewGroup)?.removeView(activeFullscreen)
                                    container.addView(
                                        activeFullscreen,
                                        FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                    )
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
                                    onDismissTranslateBar = { viewModel.dismissTranslateBar() },
                                    onCancelTranslation = { viewModel.cancelTranslation() },
                                    onToggleRememberTranslateLang = viewModel::setRememberTranslateTargetLang,
                                    onSelectReaderTheme = viewModel::setReaderTheme,
                                    onAdjustReaderFontSize = viewModel::adjustReaderFontSize,
                                    onExitReaderMode = viewModel::activateReaderMode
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
                                onCloseAll = viewModel::closeAllTabs,
                                onRestoreClosedById = viewModel::restoreClosedTabById,
                                onMoveTabToGroup = viewModel::moveTabToGroup,
                                onRenameTabGroup = viewModel::renameTabGroup,
                                onNewTabInGroup = viewModel::createNewTabInGroup,
                                onDeepFreezeAll = { viewModel.triggerDeepFreezeNow(true) }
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
                                onDeepFreezeNow = { viewModel.triggerDeepFreezeNow(true) },
                                onToggleAutoDeepFreeze = { enabled ->
                                    viewModel.updateSettings { it.copy(autoDeepFreezeEnabled = enabled) }
                                },
                                onSelectAutoDeepFreezeDelay = { secs ->
                                    viewModel.updateSettings { it.copy(autoDeepFreezeDelaySecs = secs.coerceIn(30L, 60L)) }
                                },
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
                                val downloadMetrics by viewModel.downloadManager.downloadMetrics.collectAsStateWithLifecycle()
                                DownloadsScreen(
                                    downloads = downloads,
                                    downloadMetrics = downloadMetrics,
                                    appLanguage = state.settings.language,
                                    onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                    onPause = viewModel.downloadManager::pause,
                                    onResume = viewModel.downloadManager::resume,
                                    onCancel = viewModel.downloadManager::cancel,
                                    onDelete = viewModel.downloadManager::delete,
                                    onClearFinished = viewModel::clearFinishedDownloads,
                                    onInstallApk = viewModel::installDownloadedApk,
                                    onOpenFile = { dl -> viewModel.openDownloadedFile(dl) },
                                    onRetry = viewModel.downloadManager::retry,
                                    onPauseAll = viewModel.downloadManager::pauseAll,
                                    onResumeAll = { viewModel.downloadManager.resumeAll(downloads) },
                                    onRetryFailed = { viewModel.downloadManager.retryFailed(downloads) }
                                )
                            }

                            ScreenRoute.SETTINGS -> {
                                SettingsScreen(
                                    state = state,
                                    onBack = { viewModel.navigateTo(ScreenRoute.BROWSER) },
                                    onUpdateSettings = viewModel::updateSettings,
                                    onOpenMemory = { viewModel.navigateTo(ScreenRoute.MEMORY) },
                                    onOpenExtensions = { viewModel.navigateTo(ScreenRoute.EXTENSIONS) },
                                    onOpenDownloads = { viewModel.navigateTo(ScreenRoute.DOWNLOADS) },
                                    onOpenPrivacyReport = { viewModel.navigateTo(ScreenRoute.PRIVACY) },
                                    onOpenAbout = { viewModel.navigateTo(ScreenRoute.ABOUT) },
                                    onClearAppCache = viewModel::clearAppCacheOnly,
                                    onClearAllData = viewModel::clearBrowsingData,
                                    onRestartOnboarding = viewModel::restartOnboarding,
                                    onOpenSiteSettings = { viewModel.openSiteSettings(null) }
                                )
                            }

                            ScreenRoute.SITE_SETTINGS -> SiteSettingsScreen(
                                state = state,
                                onBack = { viewModel.navigateTo(ScreenRoute.SETTINGS) },
                                onSelectOrigin = viewModel::selectSitePermissionOrigin,
                                onSetSitePermission = viewModel::setSitePermissionState,
                                onUpdateDefaultPermission = viewModel::updateDefaultPermission,
                                onResetOriginPermissions = viewModel::resetSitePermissions,
                                onDeleteOriginData = viewModel::clearSitePermissionData,
                                onClearAllPermissions = viewModel::clearAllSitePermissions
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

                            ScreenRoute.ONBOARDING -> {
                                val lifecycleOwner = LocalLifecycleOwner.current
                                var isDefaultBrowser by remember {
                                    mutableStateOf(DefaultBrowserHelper.isDefaultBrowser(context))
                                }
                                val defaultBrowserLauncher = rememberLauncherForActivityResult(
                                    contract = ActivityResultContracts.StartActivityForResult()
                                ) {
                                    isDefaultBrowser = DefaultBrowserHelper.isDefaultBrowser(context)
                                }
                                DisposableEffect(lifecycleOwner, context) {
                                    val observer = LifecycleEventObserver { _, event ->
                                        if (event == Lifecycle.Event.ON_RESUME) {
                                            isDefaultBrowser = DefaultBrowserHelper.isDefaultBrowser(context)
                                        }
                                    }
                                    lifecycleOwner.lifecycle.addObserver(observer)
                                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                                }
                                com.example.ui.screens.OnboardingScreen(
                                    currentStep = state.onboardingStep,
                                    selectedSearchEngine = state.settings.searchEngine,
                                    selectedThemeMode = state.settings.themeMode,
                                    reduceMotion = state.settings.reduceMotion,
                                    canExitBackOnWelcome = state.onboardingFromSettings,
                                    isDefaultBrowser = isDefaultBrowser,
                                    onRequestDefaultBrowser = {
                                        val intent = DefaultBrowserHelper.createRequestIntent(context)
                                        if (intent != null) {
                                            runCatching { defaultBrowserLauncher.launch(intent) }
                                        }
                                    },
                                    onBack = viewModel::onboardingBack,
                                    onNext = viewModel::onboardingNext,
                                    onSkip = viewModel::onboardingSkip,
                                    onSelectSearchEngine = viewModel::onboardingSelectSearchEngine,
                                    onSelectThemeMode = viewModel::onboardingSelectTheme,
                                    onJumpToStep = viewModel::onboardingGoToStep,
                                    onStartBrowsing = viewModel::completeOnboarding
                                )
                            }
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
                        onOpenPrivacyDashboard = { viewModel.navigateTo(ScreenRoute.PRIVACY) },
                        onSetSitePermission = viewModel::setSitePermissionState,
                        onOpenAllSiteSettings = { origin -> viewModel.openSiteSettings(origin) }
                    )
                }

                state.pendingWebPermissionPrompt?.let { prompt ->
                    WebPermissionPromptOverlay(
                        prompt = prompt,
                        onRespond = viewModel::respondToWebPermissionPrompt
                    )
                }

                state.permissionDiagnosticAlert?.let { alert ->
                    PermissionDiagnosticDialog(
                        alert = alert,
                        onOpenAppSettings = {
                            viewModel.dismissPermissionDiagnosticAlert()
                            runCatching {
                                startActivity(MicrophoneEnvironmentInspector.createAppSettingsIntent(this@MainActivity))
                            }
                        },
                        onDismiss = viewModel::dismissPermissionDiagnosticAlert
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
                        onAddToHomeScreen = viewModel::addActiveTabToHomeScreen,
                        onSharePage = {
                            val shareUrl = state.activeTab.url
                            if (shareUrl.isNotBlank()) {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareUrl)
                                    putExtra(Intent.EXTRA_SUBJECT, state.activeTab.title)
                                }
                                context.startActivity(Intent.createChooser(send, appStringsFor(state.settings.language).shareLinkTitle))
                            }
                        }
                    )
                }

                state.pendingContextMenu?.let { ctxMenu ->
                    val strings = LocalAppStrings.current
                    WebContextMenuBottomSheet(
                        request = ctxMenu,
                        onDismiss = viewModel::dismissWebContextMenu,
                        onOpenInNewTab = viewModel::openContextMenuUrlInNewTab,
                        onCopyLink = { url ->
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("url", url))
                            viewModel.showToast(strings.linkCopied)
                        },
                        onShareUrl = { url ->
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, url)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(send, strings.share))
                            }
                        },
                        onSaveImage = viewModel::saveContextMenuImage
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
                    val strings = LocalAppStrings.current
                    AlertDialog(
                        modifier = Modifier.testTag("security_warning_dialog"),
                        onDismissRequest = viewModel::dismissSecurityWarning,
                        title = {
                            Text(
                                if (warning.isCertificateError) strings.connectionNotSecureTitle else strings.blockedThreatDomainTitle
                            )
                        },
                        text = {
                            Text("${warning.host}\n\n${warning.reason}")
                        },
                        confirmButton = {
                            Button(
                                onClick = viewModel::dismissSecurityWarning,
                                modifier = Modifier.testTag("security_warning_go_back_button")
                            ) {
                                Text(strings.goBackSafelyLabel)
                            }
                        },
                        dismissButton = if (!warning.isCertificateError && com.example.core.UrlSanitizer.isSafeWebUrl(warning.url)) {
                            {
                                TextButton(
                                    onClick = viewModel::proceedAnywayFromSecurityWarning,
                                    modifier = Modifier.testTag("security_warning_proceed_button")
                                ) {
                                    Text(strings.proceedAnywayLabel)
                                }
                            }
                        } else {
                            null
                        }
                    )
                }

                state.pendingExternalAppPrompt?.let { prompt ->
                    val isId = state.settings.language == AppLanguage.INDONESIAN
                    val displayTarget = prompt.targetLabel.ifBlank { "${prompt.scheme}://" }
                    AlertDialog(
                        modifier = Modifier.testTag("external_app_dialog"),
                        onDismissRequest = viewModel::dismissExternalAppLaunch,
                        title = {
                            Text(if (isId) "Buka aplikasi lain?" else "Open external app?")
                        },
                        text = {
                            Text(
                                if (isId) {
                                    "Halaman ini ingin membuka tautan $displayTarget (${prompt.scheme}:) di luar Raswave. Lanjutkan hanya jika Anda memercayai sumber ini."
                                } else {
                                    "This page wants to open $displayTarget (${prompt.scheme}:) outside Raswave. Continue only if you trust this source."
                                }
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = viewModel::confirmExternalAppLaunch,
                                modifier = Modifier.testTag("external_app_open_button")
                            ) {
                                Text(if (isId) "Buka" else "Open")
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = viewModel::dismissExternalAppLaunch,
                                modifier = Modifier.testTag("external_app_cancel_button")
                            ) {
                                Text(if (isId) "Batal" else "Cancel")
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
            pendingChooserRequest = null
            cleanupPendingCameraFile()
            viewModel.cancelFileChooser()
            viewModel.onHideFullscreen()
        }
        super.onDestroy()
    }
}
