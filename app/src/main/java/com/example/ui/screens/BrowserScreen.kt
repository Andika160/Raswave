package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.core.AppLanguage
import com.example.core.BookmarkEntity
import com.example.core.BrowserSettings
import com.example.core.BrowserUiState
import com.example.core.HistoryEntity
import com.example.core.PageTranslator
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.PullAwareWebView
import com.example.core.ReaderTheme
import com.example.core.ScreenRoute
import com.example.core.StartPageBackground
import com.example.core.StartPageClockFormatter
import com.example.core.TabItem
import com.example.core.TabTranslationState
import com.example.core.ThemeMode
import com.example.core.TranslateStatus
import com.example.core.UiSurfaceStyle
import com.example.core.UrlSanitizer
import com.example.core.VisualCache
import com.example.core.VisualSearchHelper
import com.example.core.WallpaperCatalog
import com.example.core.WallpaperConfig
import com.example.core.WallpaperSourceType
import com.example.core.WallpaperStore
import com.example.core.WebViewPool
import com.example.ui.components.FaviconBadge
import com.example.ui.components.FrostedBackdropState
import com.example.ui.components.FrostedSheenLayer
import com.example.ui.components.GroupedSeparator
import com.example.ui.components.InsetGroupedSection
import com.example.ui.components.LocalFrostedBackdrop
import com.example.ui.components.SettingToggleRow
import com.example.ui.components.StartPageClockHeader
import com.example.ui.components.StartPageSearchBar
import com.example.ui.components.VisualSearchSourceSheet
import com.example.ui.components.VoiceSearchDialog
import com.example.ui.components.createBlurredBackdropImage
import com.example.ui.components.formatBytes
import com.example.ui.components.formatTimeShort
import com.example.ui.components.frostedSurfacePalette
import com.example.ui.components.hasBundledSiteLogo
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalUiSurfaceStyle
import com.example.ui.theme.PrivateAccentDark
import com.example.ui.theme.PrivatePillDark
import com.example.ui.theme.ShieldGreenDark
import com.example.ui.theme.ShieldGreenLight
import com.example.ui.theme.StartBgCleanBottomDark
import com.example.ui.theme.StartBgCleanBottomLight
import com.example.ui.theme.StartBgCleanGlowDark
import com.example.ui.theme.StartBgCleanGlowLight
import com.example.ui.theme.StartBgCleanMidDark
import com.example.ui.theme.StartBgCleanMidLight
import com.example.ui.theme.StartBgCleanTopDark
import com.example.ui.theme.StartBgCleanTopLight
import com.example.ui.theme.StartBgDuskBottomDark
import com.example.ui.theme.StartBgDuskBottomLight
import com.example.ui.theme.StartBgDuskDark
import com.example.ui.theme.StartBgDuskGlowDark
import com.example.ui.theme.StartBgDuskGlowLight
import com.example.ui.theme.StartBgDuskLight
import com.example.ui.theme.StartBgMistBottomDark
import com.example.ui.theme.StartBgMistBottomLight
import com.example.ui.theme.StartBgMistDark
import com.example.ui.theme.StartBgMistGlowDark
import com.example.ui.theme.StartBgMistGlowLight
import com.example.ui.theme.StartBgMistLight
import com.example.ui.theme.StartBgOceanBottomDark
import com.example.ui.theme.StartBgOceanBottomLight
import com.example.ui.theme.StartBgOceanDark
import com.example.ui.theme.StartBgOceanGlowDark
import com.example.ui.theme.StartBgOceanGlowLight
import com.example.ui.theme.StartBgOceanLight
import com.example.ui.theme.StartBgSandBottomDark
import com.example.ui.theme.StartBgSandBottomLight
import com.example.ui.theme.StartBgSandDark
import com.example.ui.theme.StartBgSandGlowDark
import com.example.ui.theme.StartBgSandGlowLight
import com.example.ui.theme.StartBgSandLight
import com.example.ui.theme.StartBgSlateBottomDark
import com.example.ui.theme.StartBgSlateBottomLight
import com.example.ui.theme.StartBgSlateDark
import com.example.ui.theme.StartBgSlateGlowDark
import com.example.ui.theme.StartBgSlateGlowLight
import com.example.ui.theme.StartBgSlateLight
import com.example.ui.theme.WarnAmberDark

internal data class FavoritePreset(val label: String, val url: String, val bookmarkId: Long? = null)

internal val DefaultFavorites = listOf(
    FavoritePreset("Facebook", "https://www.facebook.com"),
    FavoritePreset("Google", "https://www.google.com"),
    FavoritePreset("Instagram", "https://www.instagram.com"),
    FavoritePreset("YouTube", "https://www.youtube.com"),
    FavoritePreset("X", "https://x.com"),
    FavoritePreset("ChatGPT", "https://chatgpt.com"),
    FavoritePreset("Claude", "https://claude.ai"),
    FavoritePreset("Gemini", "https://gemini.google.com")
)

internal fun normalizeFavKey(url: String): String =
    url.trim().trimEnd('/').lowercase().replace("://www.", "://")

internal val DefaultFavoriteKeys: Set<String> =
    DefaultFavorites.map { normalizeFavKey(it.url) }.toSet()

internal fun favoriteTileTag(url: String): String =
    "favorite_tile_" + normalizeFavKey(url).replace(Regex("[^a-z0-9]+"), "_").trim('_')

@Composable
fun BrowserScreen(
    state: BrowserUiState,
    webViewPool: WebViewPool,
    bookmarks: List<BookmarkEntity>,
    history: List<HistoryEntity>,
    onSubmitUrl: (String) -> Unit,
    onOmniboxQueryChange: (String) -> Unit,
    onClearSuggestions: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onHome: () -> Unit,
    onReloadOrStop: () -> Unit,
    onSharePage: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenMenu: () -> Unit,
    onOpenShields: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onFindQueryChange: (String) -> Unit,
    onFindNext: (Boolean) -> Unit,
    onCloseFind: () -> Unit,
    onContinueSuspendedTab: () -> Unit,
    onReloadSuspendedTab: () -> Unit,
    onExitPrivate: () -> Unit,
    onAddFavorite: (String, String) -> Unit,
    onDeleteFavorite: (Long) -> Unit,
    onUpdateSettings: ((BrowserSettings) -> BrowserSettings) -> Unit,
    onPickCustomWallpaper: (Uri) -> Unit,
    onRemoveCustomWallpaper: () -> Unit,
    onTranslatePage: (targetLangCode: String?) -> Unit,
    onUndoTranslation: () -> Unit,
    onDismissTranslateBar: () -> Unit,
    onCancelTranslation: () -> Unit = {},
    onToggleRememberTranslateLang: (Boolean) -> Unit = {},
    onSelectReaderTheme: (ReaderTheme) -> Unit = {},
    onAdjustReaderFontSize: (Int) -> Unit = {},
    onExitReaderMode: () -> Unit = {}
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val activeTab = state.activeTab
    val focusManager = LocalFocusManager.current
    var isEditing by remember { mutableStateOf(false) }
    var searchInput by remember { mutableStateOf("") }
    var showEditStartPage by remember { mutableStateOf(false) }
    var showWallpaperStudio by remember { mutableStateOf(false) }
    var isImportingWallpaper by remember { mutableStateOf(false) }
    var showTranslateLanguageSheet by remember { mutableStateOf(false) }
    var showVisualSearchSheet by remember { mutableStateOf(false) }
    var showVoiceSearchDialog by remember { mutableStateOf(false) }
    var isUploadingVisualSearch by remember { mutableStateOf(false) }
    var pendingVisualCameraUri by remember { mutableStateOf<Uri?>(null) }
    var pendingVisualCameraPath by remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val searchFocusRequester = remember { FocusRequester() }

    LaunchedEffect(state.settings.customWallpaperPath) {
        if (isImportingWallpaper) isImportingWallpaper = false
    }
    LaunchedEffect(isImportingWallpaper) {
        if (isImportingWallpaper) {
            delay(8_000L)
            isImportingWallpaper = false
        }
    }

    var lastPhotoPickerLaunchMs by remember { mutableStateOf(0L) }
    val openImageDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isImportingWallpaper = true
            onPickCustomWallpaper(uri)
        }
    }
    val getImageContentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            isImportingWallpaper = true
            onPickCustomWallpaper(uri)
        }
    }
    val launchDocumentOrContentPicker: () -> Unit = {
        val openedDoc = runCatching {
            openImageDocumentLauncher.launch(arrayOf("image/*"))
        }.isSuccess
        if (!openedDoc) {
            val openedContent = runCatching {
                getImageContentLauncher.launch("image/*")
            }.isSuccess
            if (!openedContent) {
                Toast.makeText(context, strings.wallpaperFailed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val pickVisualMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            isImportingWallpaper = true
            onPickCustomWallpaper(uri)
        } else {
            val elapsedMs = System.currentTimeMillis() - lastPhotoPickerLaunchMs
            if (lastPhotoPickerLaunchMs > 0L && elapsedMs in 0L..250L) {
                lastPhotoPickerLaunchMs = 0L
                launchDocumentOrContentPicker()
            }
        }
    }
    val launchWallpaperPicker: () -> Unit = {
        val canUsePhotoPicker = runCatching {
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context) &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    context.packageManager.resolveActivity(
                        Intent(MediaStore.ACTION_PICK_IMAGES).apply { type = "image/*" },
                        0
                    ) != null)
        }.getOrDefault(false)

        if (canUsePhotoPicker) {
            lastPhotoPickerLaunchMs = System.currentTimeMillis()
            val launched = runCatching {
                pickVisualMediaLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }.isSuccess
            if (!launched) {
                lastPhotoPickerLaunchMs = 0L
                launchDocumentOrContentPicker()
            }
        } else {
            launchDocumentOrContentPicker()
        }
    }

    val voiceSearchLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull { it.isNotBlank() }?.trim()
            if (!spoken.isNullOrBlank()) {
                onSubmitUrl(spoken)
            }
        }
    }
    val launchExternalSpeechActivity: () -> Boolean = {
        val localeTag = if (state.settings.language == AppLanguage.INDONESIAN) "id-ID" else "en-US"
        val primaryIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PROMPT, strings.voiceSearchPrompt)
        }
        val handsFreeIntent = Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PROMPT, strings.voiceSearchPrompt)
        }
        runCatching {
            voiceSearchLauncher.launch(primaryIntent)
            true
        }.getOrElse {
            runCatching {
                voiceSearchLauncher.launch(handsFreeIntent)
                true
            }.getOrDefault(false)
        }
    }
    val openOmniboxForFallback: () -> Unit = {
        searchInput = ""
        isEditing = true
    }
    val voicePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showVoiceSearchDialog = true
        } else if (!launchExternalSpeechActivity()) {
            Toast.makeText(context, strings.voiceSearchPermissionDenied, Toast.LENGTH_SHORT).show()
            openOmniboxForFallback()
        }
    }
    val launchVoiceSearch: () -> Unit = {
        val hasRecognizerService = runCatching {
            SpeechRecognizer.isRecognitionAvailable(context)
        }.getOrDefault(false)
        if (hasRecognizerService) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                showVoiceSearchDialog = true
            } else {
                val requested = runCatching {
                    voicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }.isSuccess
                if (!requested && !launchExternalSpeechActivity()) {
                    Toast.makeText(context, strings.voiceSearchUnavailable, Toast.LENGTH_SHORT).show()
                    openOmniboxForFallback()
                }
            }
        } else if (!launchExternalSpeechActivity()) {
            Toast.makeText(context, strings.voiceSearchUnavailable, Toast.LENGTH_SHORT).show()
            openOmniboxForFallback()
        }
    }

    val submitVisualSearchImage: (Uri, String?) -> Unit = { uri, tempPath ->
        if (!isUploadingVisualSearch) {
            isUploadingVisualSearch = true
            val searchEngine = state.settings.searchEngine
            val appLang = state.settings.language
            val tabPrivate = activeTab.isPrivate
            coroutineScope.launch {
                val result = withContext(Dispatchers.IO) {
                    VisualSearchHelper.uploadAndResolveSearchUrl(
                        context = context,
                        uri = uri,
                        engine = searchEngine,
                        language = appLang,
                        isPrivate = tabPrivate,
                        tempCameraFilePath = tempPath
                    )
                }
                isUploadingVisualSearch = false
                if (!result.uploaded) {
                    Toast.makeText(context, strings.imageSearchFallbackNote, Toast.LENGTH_SHORT).show()
                }
                onSubmitUrl(result.url)
            }
        } else if (!tempPath.isNullOrBlank()) {
            runCatching { File(tempPath).delete() }
        }
    }

    val clearPendingVisualCamera: () -> Unit = {
        val path = pendingVisualCameraPath
        pendingVisualCameraPath = null
        pendingVisualCameraUri = null
        if (!path.isNullOrBlank()) {
            runCatching { File(path).delete() }
        }
    }

    val visualSearchDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            submitVisualSearchImage(uri, null)
        }
    }
    val visualSearchGetContentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            submitVisualSearchImage(uri, null)
        }
    }
    var lastVisualPickerLaunchMs by remember { mutableStateOf(0L) }
    val launchVisualDocOrContentPicker: () -> Unit = {
        val openedDoc = runCatching { visualSearchDocLauncher.launch(arrayOf("image/*")) }.isSuccess
        if (!openedDoc) {
            runCatching { visualSearchGetContentLauncher.launch("image/*") }
        }
    }
    val visualSearchPhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            submitVisualSearchImage(uri, null)
        } else {
            val elapsedMs = System.currentTimeMillis() - lastVisualPickerLaunchMs
            if (lastVisualPickerLaunchMs > 0L && elapsedMs in 0L..250L) {
                lastVisualPickerLaunchMs = 0L
                launchVisualDocOrContentPicker()
            }
        }
    }
    val launchVisualGalleryPicker: () -> Unit = {
        val canUsePhotoPicker = runCatching {
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context) &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    context.packageManager.resolveActivity(
                        Intent(MediaStore.ACTION_PICK_IMAGES).apply { type = "image/*" },
                        0
                    ) != null)
        }.getOrDefault(false)
        if (canUsePhotoPicker) {
            lastVisualPickerLaunchMs = System.currentTimeMillis()
            val launched = runCatching {
                visualSearchPhotoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }.isSuccess
            if (!launched) {
                lastVisualPickerLaunchMs = 0L
                launchVisualDocOrContentPicker()
            }
        } else {
            launchVisualDocOrContentPicker()
        }
    }

    val visualCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingVisualCameraUri
        val path = pendingVisualCameraPath
        pendingVisualCameraUri = null
        pendingVisualCameraPath = null
        if (success && uri != null && path != null && File(path).let { it.exists() && it.length() > 0L }) {
            submitVisualSearchImage(uri, path)
        } else if (!path.isNullOrBlank()) {
            runCatching { File(path).delete() }
        }
    }
    val launchVisualCameraCapture: () -> Unit = {
        clearPendingVisualCamera()
        val photoPair = runCatching {
            val captureDir = File(context.cacheDir, "camera_uploads").apply { mkdirs() }
            val photoFile = File.createTempFile("vsearch_", ".jpg", captureDir)
            val photoUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                photoFile
            )
            photoFile.absolutePath to photoUri
        }.getOrNull()
        if (photoPair == null) {
            Toast.makeText(context, strings.imageSearchCameraUnavailable, Toast.LENGTH_SHORT).show()
        } else {
            val (path, uri) = photoPair
            pendingVisualCameraPath = path
            pendingVisualCameraUri = uri
            val launched = runCatching {
                visualCameraLauncher.launch(uri)
            }.isSuccess
            if (!launched) {
                clearPendingVisualCamera()
                Toast.makeText(context, strings.imageSearchCameraUnavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val visualCameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchVisualCameraCapture()
        } else {
            Toast.makeText(context, strings.imageSearchCameraPermissionDenied, Toast.LENGTH_SHORT).show()
        }
    }
    val requestVisualCamera: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchVisualCameraCapture()
        } else {
            val launched = runCatching {
                visualCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }.isSuccess
            if (!launched) {
                Toast.makeText(context, strings.imageSearchCameraUnavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val animDuration = if (state.settings.reduceMotion) 0 else 180
    val isDark = when (state.settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isAppStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isAppStarted = true
                Lifecycle.Event.ON_STOP -> isAppStarted = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val wallpaperMaxDim = remember(context, state.settings.lowRamMode) {
        val dm = context.resources.displayMetrics
        WallpaperCatalog.recommendMaxDimension(
            screenLongestPx = maxOf(dm.widthPixels, dm.heightPixels),
            isThumbnail = false,
            lowRamMode = state.settings.lowRamMode
        )
    }
    val wallpaperConfig = remember(
        state.settings.wallpaperSource,
        state.settings.builtinWallpaperId,
        state.settings.customWallpaperPath,
        state.settings.wallpaperBlurDp,
        state.settings.wallpaperBrightness,
        state.settings.wallpaperOverlayDarkness,
        state.settings.wallpaperOpacity,
        state.settings.wallpaperScaleMode,
        state.settings.wallpaperPosition
    ) {
        WallpaperCatalog.extractConfig(state.settings)
    }
    val shouldLoadWallpaper = activeTab.isHome &&
        state.currentRoute == ScreenRoute.BROWSER &&
        isAppStarted &&
        !activeTab.isSuspended &&
        wallpaperConfig.source != WallpaperSourceType.NONE

    val wallpaperBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = wallpaperConfig.source,
        key2 = wallpaperConfig.builtinId,
        key3 = "${state.settings.customWallpaperPath}|$shouldLoadWallpaper|$wallpaperMaxDim"
    ) {
        if (!shouldLoadWallpaper) {
            value = null
        } else {
            val loaded = withContext(Dispatchers.IO) {
                WallpaperStore.loadActiveWallpaperBitmap(
                    context = context,
                    source = wallpaperConfig.source,
                    builtinId = wallpaperConfig.builtinId,
                    customPath = state.settings.customWallpaperPath,
                    maxDimension = wallpaperMaxDim
                )
            }
            value = loaded
        }
        awaitDispose {
            value = null
        }
    }
    val uiStyle = LocalUiSurfaceStyle.current
    val hasCustomWallpaper = shouldLoadWallpaper && wallpaperBitmap != null && !wallpaperBitmap!!.isRecycled
    val blurredBackdrop by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = wallpaperBitmap,
        key2 = hasCustomWallpaper,
        key3 = uiStyle
    ) {
        val bmp = wallpaperBitmap
        value = if (hasCustomWallpaper && uiStyle == UiSurfaceStyle.FROSTED && bmp != null && !bmp.isRecycled) {
            withContext(Dispatchers.Default) {
                createBlurredBackdropImage(bmp)
            }
        } else {
            null
        }
        awaitDispose {
            value = null
        }
    }
    val isWallpaperLight by produceState(
        initialValue = !isDark,
        key1 = wallpaperBitmap,
        key2 = "${wallpaperConfig.brightness}|${wallpaperConfig.overlayDarkness}|${wallpaperConfig.opacity}|$isDark"
    ) {
        val bmp = wallpaperBitmap
        value = if (bmp != null && !bmp.isRecycled && wallpaperConfig.source != WallpaperSourceType.NONE) {
            withContext(Dispatchers.IO) {
                val lum = StartPageClockFormatter.estimateTopRegionLuminance(
                    bitmap = bmp,
                    brightness = wallpaperConfig.brightness,
                    overlayDarkness = wallpaperConfig.overlayDarkness,
                    opacity = wallpaperConfig.opacity,
                    baseBackgroundLuminance = if (isDark) 0.08f else 0.94f
                )
                StartPageClockFormatter.isLightBackdrop(lum)
            }
        } else {
            !isDark
        }
    }

    LaunchedEffect(isEditing) {
        if (isEditing) {
            searchInput = if (activeTab.url.startsWith("about:", ignoreCase = true)) "" else activeTab.url
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    BackHandler(enabled = isEditing) {
        isEditing = false
        focusManager.clearFocus()
        onClearSuggestions()
    }

    var rootPosInRoot by remember { mutableStateOf(Offset.Zero) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    val gradientPalette = remember(state.settings.startPageBackground, isDark) {
        startGradientPalette(state.settings.startPageBackground, isDark)
    }
    val backdropState = remember(
        activeTab.isHome,
        uiStyle,
        rootPosInRoot,
        rootSize,
        blurredBackdrop,
        wallpaperConfig,
        gradientPalette,
        isDark
    ) {
        if (activeTab.isHome && uiStyle == UiSurfaceStyle.FROSTED) {
            FrostedBackdropState(
                rootPosInRoot = rootPosInRoot,
                rootSize = rootSize,
                blurredWallpaper = blurredBackdrop,
                wallpaperConfig = wallpaperConfig,
                gradientTop = gradientPalette.top,
                gradientMid = gradientPalette.mid,
                gradientBottom = gradientPalette.bottom,
                glowPrimary = gradientPalette.glowPrimary,
                glowSecondary = gradientPalette.glowSecondary,
                isDark = isDark
            )
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onGloballyPositioned { coords ->
                val nextPos = coords.positionInRoot()
                if ((nextPos - rootPosInRoot).getDistanceSquared() > 0.25f) {
                    rootPosInRoot = nextPos
                }
                if (coords.size != rootSize) {
                    rootSize = coords.size
                }
            }
            .imePadding()
    ) {
        if (activeTab.isHome) {
            StartPageBackdrop(
                preset = state.settings.startPageBackground,
                isDark = isDark,
                wallpaperBitmap = wallpaperBitmap,
                wallpaperConfig = wallpaperConfig,
                modifier = Modifier.fillMaxSize()
            )
        }

        CompositionLocalProvider(LocalFrostedBackdrop provides backdropState) {
            Column(modifier = Modifier.fillMaxSize()) {
            // Subtle top status & display cutout safe area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        when {
                            isEditing -> MaterialTheme.colorScheme.background
                            activeTab.isHome -> Color.Transparent
                            else -> MaterialTheme.colorScheme.surface
                        }
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            )

            // Find on Page bar when active
            AnimatedVisibility(
                visible = state.findInPageVisible,
                enter = fadeIn(tween(animDuration)),
                exit = fadeOut(tween(animDuration))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = state.findInPageQuery,
                        onValueChange = onFindQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("find_in_page_input")
                    )
                    IconButton(onClick = { onFindNext(false) }) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match")
                    }
                    IconButton(onClick = { onFindNext(true) }) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match")
                    }
                    IconButton(onClick = onCloseFind) {
                        Icon(Icons.Default.Close, contentDescription = "Close find bar")
                    }
                }
            }

            // Main Viewport: Start Page, Recovery Panel, or Full-Bleed WebView
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    activeTab.isHome -> SafariStartPage(
                        state = state,
                        activeTab = activeTab,
                        bookmarks = bookmarks,
                        history = history,
                        isDark = isDark,
                        hasCustomWallpaper = hasCustomWallpaper,
                        isWallpaperLight = isWallpaperLight,
                        isClockActive = activeTab.isHome && state.currentRoute == ScreenRoute.BROWSER && isAppStarted && !isEditing,
                        isUploadingImage = isUploadingVisualSearch,
                        onOpenUrl = { onSubmitUrl(it) },
                        onOpenPrivacy = onOpenPrivacy,
                        onEditStartPage = { showEditStartPage = true },
                        onExitPrivate = onExitPrivate,
                        onAddFavorite = onAddFavorite,
                        onDeleteFavorite = onDeleteFavorite,
                        onHideDefaultFavorite = { favKey ->
                            onUpdateSettings { st ->
                                if (favKey in st.hiddenDefaultFavorites) st
                                else st.copy(hiddenDefaultFavorites = st.hiddenDefaultFavorites + favKey)
                            }
                        },
                        onSearchBarClick = { isEditing = true },
                        onVoiceSearchClick = launchVoiceSearch,
                        onImageSearchClick = { showVisualSearchSheet = true }
                    )

                    activeTab.isSuspended -> SuspendedTabRecoveryPanel(
                        tab = activeTab,
                        onContinue = onContinueSuspendedTab,
                        onReload = onReloadSuspendedTab
                    )

                    else -> key(activeTab.id, activeTab.isSuspended) {
                        var pullOffsetPx by remember(activeTab.id) { mutableStateOf(0f) }
                        var pullThresholdPx by remember(activeTab.id) { mutableStateOf(1f) }
                        var pullTriggeredRefresh by remember(activeTab.id) { mutableStateOf(false) }

                        LaunchedEffect(activeTab.isLoading) {
                            if (!activeTab.isLoading && pullTriggeredRefresh) {
                                pullTriggeredRefresh = false
                                pullOffsetPx = 0f
                            }
                        }
                        LaunchedEffect(pullTriggeredRefresh) {
                            if (pullTriggeredRefresh) {
                                delay(1_200L)
                                if (!activeTab.isLoading) {
                                    pullTriggeredRefresh = false
                                    pullOffsetPx = 0f
                                }
                            }
                        }

                        androidx.compose.runtime.DisposableEffect(activeTab.id) {
                            onDispose {
                                val existing = webViewPool.getExisting(activeTab.id)
                                (existing as? PullAwareWebView)?.clearPullListeners()
                                (existing?.parent as? ViewGroup)?.removeView(existing)
                                webViewPool.detachHostContext(activeTab.id)
                            }
                        }
                        Box(modifier = Modifier.fillMaxSize()) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { activityCtx ->
                                    val wv = webViewPool.getOrCreate(activeTab, activityCtx)
                                    (wv.parent as? ViewGroup)?.removeView(wv)
                                    (wv as? PullAwareWebView)?.apply {
                                        pullToRefreshEnabled = !isEditing
                                        isRefreshing = activeTab.isLoading && pullTriggeredRefresh
                                        onPullProgressListener = { progressPx, thresholdPx ->
                                            pullThresholdPx = thresholdPx.coerceAtLeast(1f)
                                            pullOffsetPx = progressPx
                                        }
                                        onPullRefreshListener = {
                                            pullTriggeredRefresh = true
                                            pullOffsetPx = 0f
                                            reload()
                                        }
                                    }
                                    if (wv.url.isNullOrBlank() && activeTab.url.isNotBlank() && activeTab.url != "about:blank") {
                                        webViewPool.restoreOrLoadTab(activeTab, activityCtx)
                                    }
                                    wv
                                },
                                update = { wv ->
                                    (wv as? PullAwareWebView)?.apply {
                                        pullToRefreshEnabled = !isEditing
                                        isRefreshing = activeTab.isLoading && pullTriggeredRefresh
                                    }
                                },
                                onRelease = { wv ->
                                    (wv as? PullAwareWebView)?.clearPullListeners()
                                    (wv.parent as? ViewGroup)?.removeView(wv)
                                }
                            )

                            val density = LocalDensity.current
                            val showIndicator = (pullOffsetPx > 6f || pullTriggeredRefresh) && !isEditing
                            if (showIndicator) {
                                val fraction = (pullOffsetPx / pullThresholdPx).coerceIn(0f, 1.3f)
                                val readyToRefresh = fraction >= 1f
                                val baseOffsetPx = with(density) { 12.dp.toPx() }
                                val targetOffsetPx = if (pullTriggeredRefresh) {
                                    with(density) { 20.dp.toPx() }
                                } else {
                                    (pullOffsetPx * 0.85f).coerceAtMost(with(density) { 68.dp.toPx() })
                                }
                                Surface(
                                    shape = CircleShape,
                                    tonalElevation = 6.dp,
                                    shadowElevation = 6.dp,
                                    color = if (readyToRefresh && !pullTriggeredRefresh) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .graphicsLayer {
                                            translationY = baseOffsetPx + targetOffsetPx
                                            alpha = if (pullTriggeredRefresh) 1f else fraction.coerceIn(0.25f, 1f)
                                            val scale = if (pullTriggeredRefresh) 1f else (0.78f + 0.22f * fraction.coerceAtMost(1f))
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                        .size(40.dp)
                                        .testTag("pull_to_refresh_indicator")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (pullTriggeredRefresh) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.2.dp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.Refresh,
                                                contentDescription = "Pull to refresh",
                                                tint = if (readyToRefresh) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .graphicsLayer {
                                                        rotationZ = fraction * 270f
                                                    }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Focused Search Interface Overlay (100% opaque, clean context banner + suggestions/quick access)
                androidx.compose.animation.AnimatedVisibility(
                    visible = isEditing,
                    enter = fadeIn(tween(animDuration)),
                    exit = fadeOut(tween(animDuration))
                ) {
                    val overlayInteraction = remember { MutableInteractionSource() }
                    val quickAccessItems = remember(bookmarks, state.settings.hiddenDefaultFavorites) {
                        val userItems = bookmarks
                            .filterNot { it.folder.equals("Reading List", ignoreCase = true) }
                            .map { FavoritePreset(it.title, it.url, bookmarkId = it.id) }
                        val visibleDefaults = DefaultFavorites.filterNot {
                            normalizeFavKey(it.url) in state.settings.hiddenDefaultFavorites
                        }
                        (userItems + visibleDefaults)
                            .distinctBy { normalizeFavKey(it.url) }
                            .take(4)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .then(
                                if (activeTab.isPrivate) {
                                    Modifier.background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                PrivateAccentDark.copy(alpha = if (isDark) 0.14f else 0.08f),
                                                Color.Transparent
                                            )
                                        )
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .clickable(
                                interactionSource = overlayInteraction,
                                indication = null
                            ) {
                                isEditing = false
                                focusManager.clearFocus()
                                onClearSuggestions()
                            }
                            .testTag("focused_search_overlay")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (activeTab.isPrivate) {
                                    PrivateAccentDark.copy(alpha = if (isDark) 0.18f else 0.10f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    width = 0.5.dp,
                                    color = if (activeTab.isPrivate) {
                                        PrivateAccentDark.copy(alpha = 0.45f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("focused_search_context_banner")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (activeTab.isPrivate) {
                                                    PrivateAccentDark.copy(alpha = 0.22f)
                                                } else {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                                }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (activeTab.isPrivate) Icons.Default.VisibilityOff else Icons.Default.Search,
                                            contentDescription = null,
                                            tint = if (activeTab.isPrivate) PrivateAccentDark else MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (activeTab.isPrivate) {
                                                strings.privateBrowsingTitle
                                            } else {
                                                String.format(strings.searchViaFormat, state.settings.searchEngine.label)
                                            },
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val subtitleText = when {
                                            activeTab.isPrivate -> strings.privateSearchBannerHint
                                            !activeTab.isHome && !activeTab.url.startsWith("about:", ignoreCase = true) && activeTab.host.isNotBlank() -> activeTab.host
                                            else -> strings.searchOrEnterWebsite
                                        }
                                        Text(
                                            text = subtitleText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (activeTab.isPrivate) {
                                            PrivateAccentDark.copy(alpha = 0.20f)
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                        }
                                    ) {
                                        Text(
                                            text = state.settings.searchEngine.label,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (activeTab.isPrivate) PrivateAccentDark else MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            ) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .align(Alignment.BottomCenter)
                                        .padding(top = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    reverseLayout = false
                                ) {
                                    val trimmedQuery = searchInput.trim()
                                    val bmMatches = if (trimmedQuery.length >= 2) {
                                        bookmarks.filter {
                                            it.title.contains(trimmedQuery, true) || it.url.contains(trimmedQuery, true)
                                        }.take(3)
                                    } else emptyList()

                                    if (trimmedQuery.isEmpty() && quickAccessItems.isNotEmpty()) {
                                        item {
                                            Text(
                                                text = strings.quickAccessTitle.uppercase(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                        items(quickAccessItems, key = { "qa_${it.url}" }) { fav ->
                                            SuggestionRow(
                                                icon = Icons.Default.Public,
                                                title = fav.label,
                                                subtitle = UrlSanitizer.extractHost(fav.url).ifBlank { fav.url },
                                                onClick = {
                                                    isEditing = false
                                                    focusManager.clearFocus()
                                                    onClearSuggestions()
                                                    onSubmitUrl(fav.url)
                                                }
                                            )
                                        }
                                    }

                                    if (state.omniboxSuggestions.isNotEmpty()) {
                                        item {
                                            Text(
                                                "HISTORY",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                        items(state.omniboxSuggestions.take(4), key = { "hi_${it.id}" }) { item ->
                                            SuggestionRow(
                                                icon = Icons.Outlined.History,
                                                title = item.title,
                                                subtitle = item.url,
                                                onClick = {
                                                    isEditing = false
                                                    focusManager.clearFocus()
                                                    onClearSuggestions()
                                                    onSubmitUrl(item.url)
                                                },
                                                onFillQuery = {
                                                    searchInput = item.url
                                                    onOmniboxQueryChange(item.url)
                                                }
                                            )
                                        }
                                    }

                                    if (bmMatches.isNotEmpty()) {
                                        item {
                                            Text(
                                                "BOOKMARKS",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                        items(bmMatches, key = { "bm_${it.id}" }) { bm ->
                                            SuggestionRow(
                                                icon = Icons.Default.Bookmark,
                                                title = bm.title,
                                                subtitle = bm.url,
                                                onClick = {
                                                    isEditing = false
                                                    focusManager.clearFocus()
                                                    onClearSuggestions()
                                                    onSubmitUrl(bm.url)
                                                }
                                            )
                                        }
                                    }

                                    if (state.searchHints.isNotEmpty()) {
                                        item {
                                            Text(
                                                "SUGGESTIONS",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                        items(state.searchHints, key = { "hint_$it" }) { hint ->
                                            SuggestionRow(
                                                icon = Icons.Default.Search,
                                                title = hint,
                                                subtitle = null,
                                                onClick = {
                                                    isEditing = false
                                                    focusManager.clearFocus()
                                                    onClearSuggestions()
                                                    onSubmitUrl(hint)
                                                },
                                                onFillQuery = {
                                                    searchInput = hint
                                                    onOmniboxQueryChange(hint)
                                                }
                                            )
                                        }
                                    }

                                    if (trimmedQuery.isNotEmpty()) {
                                        val isUrlLike = trimmedQuery.startsWith("http://", true) ||
                                            trimmedQuery.startsWith("https://", true) ||
                                            (!trimmedQuery.contains(' ') && trimmedQuery.contains('.'))
                                        item(key = "direct_query_hint") {
                                            SuggestionRow(
                                                icon = if (isUrlLike) Icons.Default.Public else Icons.Default.Search,
                                                title = if (isUrlLike) "Go to $trimmedQuery" else "Search for \"$trimmedQuery\"",
                                                subtitle = if (isUrlLike) "Open website" else state.settings.searchEngine.label,
                                                highlight = true,
                                                onClick = {
                                                    isEditing = false
                                                    focusManager.clearFocus()
                                                    onClearSuggestions()
                                                    onSubmitUrl(trimmedQuery)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Chrome-style floating Translate pill & Reader Mode bar docked cleanly above the bottom address bar
                val translationState = state.activeTranslation
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isEditing && !activeTab.isHome && !activeTab.isSuspended && activeTab.isReaderMode,
                        enter = fadeIn(tween(animDuration)),
                        exit = fadeOut(tween(animDuration))
                    ) {
                        ReaderControlBar(
                            currentTheme = state.settings.readerTheme,
                            fontSizeSp = state.settings.readerFontSizeSp,
                            onSelectTheme = onSelectReaderTheme,
                            onAdjustFontSize = onAdjustReaderFontSize,
                            onExitReaderMode = onExitReaderMode
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isEditing && !activeTab.isHome && !activeTab.isSuspended && translationState.barVisible,
                        enter = fadeIn(tween(animDuration)),
                        exit = fadeOut(tween(animDuration))
                    ) {
                        ChromeTranslateBar(
                            translation = translationState,
                            appLanguage = state.settings.language,
                            onOpenLanguagePicker = { showTranslateLanguageSheet = true },
                            onUndo = onUndoTranslation,
                            onRetry = { onTranslatePage(translationState.targetLangCode) },
                            onCancel = onCancelTranslation,
                            onDismiss = onDismissTranslateBar
                        )
                    }
                }
            }

            // === Floating Bottom Address Bar + Compact Safari Toolbar ===
            val isFrosted = uiStyle == UiSurfaceStyle.FROSTED
            val toolbarPalette = frostedSurfacePalette(
                style = uiStyle,
                colorScheme = MaterialTheme.colorScheme,
                onWallpaper = activeTab.isHome && hasCustomWallpaper,
                isWallpaperLight = isWallpaperLight
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                if (activeTab.isHome && isFrosted && !isEditing) {
                    FrostedSheenLayer(
                        palette = toolbarPalette,
                        shape = RectangleShape,
                        tintAlphaScale = 0.85f
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            when {
                                isEditing -> MaterialTheme.colorScheme.background
                                activeTab.isHome && isFrosted -> Color.Transparent
                                activeTab.isHome -> Color.Transparent
                                isFrosted -> toolbarPalette.containerColor.copy(alpha = 0.86f)
                                else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)
                            }
                        )
                        .windowInsetsPadding(WindowInsets.navigationBars)
                ) {
                    if (isFrosted && !isEditing) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = toolbarPalette.borderColor.copy(alpha = 0.55f)
                        )
                    }

                    // Bottom search bar & page loading indicator are hidden on New Page when not editing
                    if (!activeTab.isHome || isEditing) {
                        // Hairline loading progress bar right above the search bar
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp)
                        ) {
                            if (activeTab.isLoading) {
                                LinearProgressIndicator(
                                    progress = { (activeTab.loadProgress / 100f).coerceIn(0.06f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.5.dp)
                                        .testTag("page_loading_bar"),
                                    color = if (activeTab.isPrivate) PrivateAccentDark else MaterialTheme.colorScheme.primary,
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                )
                            }
                        }

                        // Floating Pill Address Bar
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val pillBg = when {
                                activeTab.isPrivate && isDark -> PrivatePillDark
                                activeTab.isPrivate -> Color(0xFFECEBF8)
                                isFrosted && !isEditing -> Color.Transparent
                                hasCustomWallpaper -> MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                                else -> MaterialTheme.colorScheme.surface
                            }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 620.dp)
                                    .height(48.dp)
                                    .shadow(
                                        elevation = if (isDark || isFrosted) 2.dp else 5.dp,
                                        shape = RoundedCornerShape(24.dp),
                                        ambientColor = Color.Black.copy(alpha = 0.08f),
                                        spotColor = Color.Black.copy(alpha = 0.10f)
                                    )
                                    .clickable(enabled = !isEditing) { isEditing = true }
                                    .testTag("omnibox_pill"),
                                shape = RoundedCornerShape(24.dp),
                                color = pillBg,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                border = BorderStroke(
                                    width = when {
                                        isEditing -> 1.5.dp
                                        isFrosted && !activeTab.isPrivate -> toolbarPalette.borderWidth
                                        else -> 0.5.dp
                                    },
                                    color = when {
                                        isEditing -> MaterialTheme.colorScheme.primary
                                        isFrosted && !activeTab.isPrivate -> toolbarPalette.borderColor
                                        else -> MaterialTheme.colorScheme.outlineVariant
                                    }
                                )
                            ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                if (isFrosted && !isEditing && !activeTab.isPrivate) {
                                    FrostedSheenLayer(toolbarPalette, RoundedCornerShape(24.dp))
                                }
                        if (isEditing) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(start = 14.dp, end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(modifier = Modifier.weight(1f)) {
                                    if (searchInput.isEmpty()) {
                                        Text(
                                            text = if (activeTab.isPrivate) strings.searchPrivatelyPlaceholder else strings.searchOrEnterPlaceholder,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    BasicTextField(
                                        value = searchInput,
                                        onValueChange = {
                                            searchInput = it
                                            onOmniboxQueryChange(it)
                                        },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                        keyboardActions = KeyboardActions(
                                            onGo = {
                                                isEditing = false
                                                focusManager.clearFocus()
                                                onClearSuggestions()
                                                onSubmitUrl(searchInput)
                                            }
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(searchFocusRequester)
                                            .testTag("omnibox_input")
                                    )
                                }
                                if (searchInput.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            searchInput = ""
                                            onClearSuggestions()
                                        },
                                        modifier = Modifier.testTag("omnibox_clear_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Clear",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        isEditing = false
                                        focusManager.clearFocus()
                                        onClearSuggestions()
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("omnibox_cancel_button")
                                ) {
                                    Text(
                                        text = strings.cancel,
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        } else {
                            // Collapsed Safari-style Address Pill
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = onOpenShields,
                                    modifier = Modifier.testTag("shields_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        val isAboutBlank = activeTab.url.startsWith("about:", ignoreCase = true)
                                        Icon(
                                            imageVector = when {
                                                activeTab.isPrivate -> Icons.Default.VisibilityOff
                                                activeTab.isHome -> Icons.Default.Shield
                                                isAboutBlank -> Icons.Default.Public
                                                activeTab.isHttps -> Icons.Default.Lock
                                                else -> Icons.Default.LockOpen
                                            },
                                            contentDescription = "Website security & shields",
                                            tint = when {
                                                activeTab.isPrivate -> PrivateAccentDark
                                                activeTab.isHome -> MaterialTheme.colorScheme.primary
                                                isAboutBlank -> MaterialTheme.colorScheme.onSurfaceVariant
                                                activeTab.isHttps -> if (isDark) ShieldGreenDark else ShieldGreenLight
                                                else -> WarnAmberDark
                                            },
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                // Centered domain / placeholder
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val isAboutBlank = activeTab.url.startsWith("about:", ignoreCase = true)
                                    Text(
                                        text = when {
                                            activeTab.isHome && activeTab.isPrivate -> strings.searchPrivately
                                            activeTab.isHome -> strings.searchOrEnterWebsite
                                            isAboutBlank -> activeTab.title.ifBlank {
                                                if (state.settings.language == AppLanguage.INDONESIAN) "Memuat..." else "Loading..."
                                            }
                                            else -> activeTab.host.ifBlank { activeTab.url }
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (activeTab.isHome) FontWeight.Normal else FontWeight.Medium
                                        ),
                                        color = if (activeTab.isHome) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                    if (activeTab.blockedRequests > 0) {
                                        Spacer(Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primaryContainer)
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                text = activeTab.blockedRequests.coerceAtMost(99).toString(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }

                                    if (activeTab.isHome) {
                                        Spacer(Modifier.width(48.dp))
                                    } else {
                                        IconButton(
                                            onClick = onReloadOrStop,
                                            modifier = Modifier.testTag("omnibox_reload_button")
                                        ) {
                                            Icon(
                                                imageVector = if (activeTab.isLoading) Icons.Default.Close else Icons.Default.Refresh,
                                                contentDescription = if (activeTab.isLoading) "Stop" else "Reload",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            }
                        }
                    }
                }

                // Compact Safari-Inspired Bottom Toolbar (hidden while typing to maximize screen)
                if (!isEditing) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        val iconColor = when {
                            activeTab.isPrivate -> PrivateAccentDark
                            activeTab.isHome && hasCustomWallpaper && isWallpaperLight -> Color(0xFF111827)
                            activeTab.isHome && hasCustomWallpaper -> Color.White
                            else -> MaterialTheme.colorScheme.primary
                        }
                        val disabledColor = when {
                            activeTab.isHome && hasCustomWallpaper && isWallpaperLight -> Color(0xFF111827).copy(alpha = 0.35f)
                            activeTab.isHome && hasCustomWallpaper -> Color.White.copy(alpha = 0.42f)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        }

                        IconButton(
                            onClick = onBack,
                            enabled = activeTab.canGoBack || !activeTab.isHome,
                            modifier = Modifier.testTag("bottom_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = if (activeTab.canGoBack || !activeTab.isHome) iconColor else disabledColor,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(
                            onClick = onForward,
                            enabled = activeTab.canGoForward,
                            modifier = Modifier.testTag("bottom_forward_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Forward",
                                tint = if (activeTab.canGoForward) iconColor else disabledColor,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(
                            onClick = onHome,
                            enabled = !activeTab.isHome || state.settings.customHomepage.isNotBlank(),
                            modifier = Modifier.testTag("bottom_home_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Home,
                                contentDescription = "Home",
                                tint = if (!activeTab.isHome || state.settings.customHomepage.isNotBlank()) iconColor else disabledColor,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                        IconButton(
                            onClick = onOpenTabs,
                            modifier = Modifier.testTag("bottom_tabs_button")
                        ) {
                            // Clean Safari-inspired overlapping tabs icon with count
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .border(1.6.dp, iconColor, RoundedCornerShape(6.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = state.tabs.size.coerceAtMost(99).toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = iconColor
                                )
                            }
                        }
                        IconButton(
                            onClick = onOpenMenu,
                            modifier = Modifier.testTag("bottom_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreHoriz,
                                contentDescription = "Page menu",
                                tint = iconColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
            }
        }
    }
    }

    if (showEditStartPage) {
        EditStartPageSheet(
            settings = state.settings,
            isDark = isDark,
            onDismiss = { showEditStartPage = false },
            onUpdateSettings = onUpdateSettings,
            onOpenWallpaperStudio = {
                showEditStartPage = false
                showWallpaperStudio = true
            }
        )
    }

    if (showWallpaperStudio) {
        WallpaperSettingsSheet(
            settings = state.settings,
            isDark = isDark,
            isImportingCustom = isImportingWallpaper,
            onDismiss = { showWallpaperStudio = false },
            onApply = { appliedConfig, appliedGradient ->
                val norm = WallpaperCatalog.normalizeConfig(appliedConfig)
                onUpdateSettings {
                    it.copy(
                        startPageBackground = appliedGradient,
                        wallpaperSource = norm.source,
                        builtinWallpaperId = norm.builtinId,
                        wallpaperBlurDp = norm.blurDp,
                        wallpaperBrightness = norm.brightness,
                        wallpaperOverlayDarkness = norm.overlayDarkness,
                        wallpaperOpacity = norm.opacity,
                        wallpaperScaleMode = norm.scaleMode,
                        wallpaperPosition = norm.position
                    )
                }
            },
            onLaunchCustomPicker = launchWallpaperPicker,
            onRemoveCustomWallpaper = onRemoveCustomWallpaper
        )
    }

    if (showTranslateLanguageSheet) {
        TranslateLanguageSheet(
            translation = state.activeTranslation,
            appLanguage = state.settings.language,
            rememberTargetLang = state.settings.rememberTranslateTargetLang,
            onSelectTargetLanguage = { langCode -> onTranslatePage(langCode) },
            onCancel = onCancelTranslation,
            onToggleRememberTarget = onToggleRememberTranslateLang,
            onUndo = onUndoTranslation,
            onDismiss = { showTranslateLanguageSheet = false }
        )
    }

    if (showVisualSearchSheet) {
        VisualSearchSourceSheet(
            onDismiss = { showVisualSearchSheet = false },
            onTakePhoto = requestVisualCamera,
            onChooseFromGallery = launchVisualGalleryPicker
        )
    }

    if (showVoiceSearchDialog) {
        VoiceSearchDialog(
            language = state.settings.language,
            reduceMotion = state.settings.reduceMotion,
            onResult = { spoken ->
                showVoiceSearchDialog = false
                onSubmitUrl(spoken)
            },
            onTypeInstead = {
                showVoiceSearchDialog = false
                openOmniboxForFallback()
            },
            onDismiss = { showVoiceSearchDialog = false }
        )
    }
}

@Composable
private fun SuggestionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String?,
    highlight: Boolean = false,
    onClick: () -> Unit,
    onFillQuery: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        color = if (highlight) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = if (onFillQuery != null) 4.dp else 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 5.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (highlight) FontWeight.Medium else FontWeight.Normal
                    ),
                    color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (onFillQuery != null) {
                IconButton(onClick = onFillQuery) {
                    Icon(
                        imageVector = Icons.Default.NorthWest,
                        contentDescription = "Insert into search bar",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SafariStartPage(
    state: BrowserUiState,
    activeTab: TabItem,
    bookmarks: List<BookmarkEntity>,
    history: List<HistoryEntity>,
    isDark: Boolean,
    hasCustomWallpaper: Boolean,
    isWallpaperLight: Boolean = !isDark,
    isClockActive: Boolean = true,
    isUploadingImage: Boolean = false,
    onOpenUrl: (String) -> Unit,
    onOpenPrivacy: () -> Unit,
    onEditStartPage: () -> Unit,
    onExitPrivate: () -> Unit,
    onAddFavorite: (String, String) -> Unit,
    onDeleteFavorite: (Long) -> Unit,
    onHideDefaultFavorite: (String) -> Unit = {},
    onSearchBarClick: () -> Unit = {},
    onVoiceSearchClick: () -> Unit = {},
    onImageSearchClick: () -> Unit = {}
) {
    val strings = LocalAppStrings.current
    val uiStyle = LocalUiSurfaceStyle.current
    var showAddFavorite by remember { mutableStateOf(false) }
    var pendingDeleteFav by remember { mutableStateOf<FavoritePreset?>(null) }
    val s = state.settings
    val stats = state.stats
    val backdropTextShadow = when {
        hasCustomWallpaper && isWallpaperLight ->
            Shadow(color = Color.White.copy(alpha = 0.50f), offset = Offset(0f, 1f), blurRadius = 4f)
        hasCustomWallpaper ->
            Shadow(color = Color.Black.copy(alpha = 0.48f), offset = Offset(0f, 1.5f), blurRadius = 6f)
        else -> null
    }
    val backdropPrimaryColor = when {
        hasCustomWallpaper && isWallpaperLight -> Color(0xFF111827)
        hasCustomWallpaper -> Color.White
        else -> MaterialTheme.colorScheme.onBackground
    }
    val backdropSecondaryColor = when {
        hasCustomWallpaper && isWallpaperLight -> Color(0xFF1F2937).copy(alpha = 0.82f)
        hasCustomWallpaper -> Color.White.copy(alpha = 0.86f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val cardPalette = frostedSurfacePalette(
        style = uiStyle,
        colorScheme = MaterialTheme.colorScheme,
        onWallpaper = hasCustomWallpaper,
        isWallpaperLight = isWallpaperLight
    )
    val totalBlocked = stats.totalAdsBlocked +
        stats.totalTrackersBlocked +
        stats.totalAnalyticsBlocked +
        stats.totalSocialBlocked +
        stats.totalMinersBlocked +
        stats.totalFingerprintBlocked +
        stats.totalMalvertisingBlocked

    val readingList = remember(bookmarks) {
        bookmarks.filter { it.folder.equals("Reading List", ignoreCase = true) }
    }
    val favoriteBookmarks = remember(bookmarks) {
        bookmarks.filterNot { it.folder.equals("Reading List", ignoreCase = true) }
    }
    val frequentlyVisited = remember(history) {
        history
            .groupBy { UrlSanitizer.extractHost(it.url) }
            .filter { it.key.isNotBlank() }
            .entries
            .sortedByDescending { it.value.size }
            .take(6)
            .map { it.value.first() }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 660.dp)
                .testTag("start_page_list"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // Compact Private Mode indicator + exit control (kept above clock only in Private mode)
            if (activeTab.isPrivate) {
                item(key = "private_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(PrivateAccentDark),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.VisibilityOff,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.privateBrowsingTitle,
                                style = MaterialTheme.typography.titleSmall.copy(shadow = backdropTextShadow),
                                color = backdropPrimaryColor
                            )
                            Text(
                                text = strings.privateBrowsingSubtitle,
                                style = MaterialTheme.typography.bodySmall.copy(shadow = backdropTextShadow),
                                color = backdropSecondaryColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            onClick = onExitPrivate,
                            shape = RoundedCornerShape(999.dp),
                            color = PrivateAccentDark.copy(alpha = 0.16f),
                            border = BorderStroke(0.8.dp, PrivateAccentDark.copy(alpha = 0.5f)),
                            modifier = Modifier.testTag("exit_private_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Visibility,
                                    contentDescription = strings.turnOffPrivate,
                                    tint = PrivateAccentDark,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = strings.turnOffPrivate,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = PrivateAccentDark
                                )
                            }
                        }
                    }
                }
            }

            // 1. Digital Clock & Full Localized Date (above search bar and FavWeb)
            item(key = "clock_date_header") {
                StartPageClockHeader(
                    language = s.language,
                    isActive = isClockActive,
                    primaryColor = backdropPrimaryColor,
                    secondaryColor = backdropSecondaryColor,
                    textShadow = backdropTextShadow
                )
            }

            // 2. Search Bar with Voice Search and Image Search (gallery / camera)
            item(key = "start_page_search_bar") {
                StartPageSearchBar(
                    placeholder = if (activeTab.isPrivate) strings.searchPrivatelyPlaceholder else strings.searchOrEnterPlaceholder,
                    isDark = isDark,
                    hasCustomWallpaper = hasCustomWallpaper,
                    isWallpaperLight = isWallpaperLight,
                    isUploadingImage = isUploadingImage,
                    onSearchClick = onSearchBarClick,
                    onVoiceSearchClick = onVoiceSearchClick,
                    onImageSearchClick = onImageSearchClick
                )
            }

            // Favorites Grid (Safari style with authentic brand logos + add/remove custom)
            if (s.showFavorites) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = strings.favorites,
                            style = MaterialTheme.typography.titleMedium.copy(shadow = backdropTextShadow),
                            color = backdropPrimaryColor
                        )
                        val favs = remember(favoriteBookmarks, s.hiddenDefaultFavorites) {
                            val userFavs = favoriteBookmarks.map {
                                FavoritePreset(it.title, it.url, bookmarkId = it.id)
                            }
                            val userByKey = userFavs.associateBy { normalizeFavKey(it.url) }
                            val mergedDefaults = DefaultFavorites
                                .filterNot { normalizeFavKey(it.url) in s.hiddenDefaultFavorites }
                                .map { def -> userByKey[normalizeFavKey(def.url)] ?: def }
                            (mergedDefaults + userFavs).distinctBy { normalizeFavKey(it.url) }
                        }
                        val gridEntries: List<FavoritePreset?> = remember(favs) { favs + null }
                        val rows = remember(gridEntries) { gridEntries.chunked(4) }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            rows.forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    rowItems.forEach { fav ->
                                        if (fav != null) {
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .combinedClickable(
                                                        onClick = { onOpenUrl(fav.url) },
                                                        onLongClick = { pendingDeleteFav = fav }
                                                    )
                                                    .padding(vertical = 2.dp)
                                                    .testTag(favoriteTileTag(fav.url)),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                FaviconBadge(
                                                    host = UrlSanitizer.extractHost(fav.url),
                                                    label = fav.label,
                                                    size = 56.dp,
                                                    cornerRadius = 15.dp
                                                )
                                                Spacer(Modifier.height(6.dp))
                                                Text(
                                                    text = fav.label,
                                                    style = MaterialTheme.typography.bodySmall.copy(shadow = backdropTextShadow),
                                                    color = backdropPrimaryColor,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center
                                                )
                                            }
                                        } else {
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable { showAddFavorite = true }
                                                    .padding(vertical = 2.dp)
                                                    .testTag("add_favorite_tile"),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(56.dp)
                                                        .clip(RoundedCornerShape(15.dp))
                                                        .background(
                                                            when {
                                                                uiStyle == UiSurfaceStyle.FROSTED -> Color.Transparent
                                                                hasCustomWallpaper && isWallpaperLight -> Color.Black.copy(alpha = 0.12f)
                                                                hasCustomWallpaper -> Color.White.copy(alpha = 0.20f)
                                                                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                                            }
                                                        )
                                                        .border(
                                                            width = if (uiStyle == UiSurfaceStyle.FROSTED) cardPalette.borderWidth else 1.dp,
                                                            color = when {
                                                                uiStyle == UiSurfaceStyle.FROSTED -> cardPalette.borderColor
                                                                hasCustomWallpaper && isWallpaperLight -> Color.Black.copy(alpha = 0.22f)
                                                                hasCustomWallpaper -> Color.White.copy(alpha = 0.35f)
                                                                else -> MaterialTheme.colorScheme.outlineVariant
                                                            },
                                                            shape = RoundedCornerShape(15.dp)
                                                        ),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (uiStyle == UiSurfaceStyle.FROSTED) {
                                                        FrostedSheenLayer(cardPalette, RoundedCornerShape(15.dp))
                                                    }
                                                    Icon(
                                                        imageVector = Icons.Default.Add,
                                                        contentDescription = "Add custom favorite",
                                                        tint = when {
                                                            uiStyle == UiSurfaceStyle.FROSTED -> MaterialTheme.colorScheme.onSurface
                                                            hasCustomWallpaper && isWallpaperLight -> Color(0xFF111827)
                                                            hasCustomWallpaper -> Color.White
                                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        modifier = Modifier.size(24.dp)
                                                    )
                                                }
                                                Spacer(Modifier.height(6.dp))
                                                Text(
                                                    text = strings.add,
                                                    style = MaterialTheme.typography.bodySmall.copy(shadow = backdropTextShadow),
                                                    color = backdropSecondaryColor,
                                                    maxLines = 1,
                                                    textAlign = TextAlign.Center
                                                )
                                            }
                                        }
                                    }
                                    repeat(4 - rowItems.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Privacy Report Minimal Editorial Card (Safari style)
            if (s.showPrivacyReport) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = strings.privacyReport,
                            style = MaterialTheme.typography.titleMedium.copy(shadow = backdropTextShadow),
                            color = backdropPrimaryColor
                        )
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenPrivacy() },
                            shape = RoundedCornerShape(18.dp),
                            color = if (cardPalette.isFrosted) Color.Transparent else cardPalette.containerColor,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            border = BorderStroke(cardPalette.borderWidth, cardPalette.borderColor)
                        ) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                FrostedSheenLayer(cardPalette, RoundedCornerShape(18.dp))
                                Row(
                                    modifier = Modifier.padding(18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Shield,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (totalBlocked == 0L) "Shields Ready" else "$totalBlocked Trackers & Ads Blocked",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        val baseSummary = if (stats.loadedRuleCount > 0) {
                                            "${stats.loadedRuleCount} filter rules · ${if (s.dohEnabled) "DoH active" else "DoH off"}"
                                        } else {
                                            "Real-time request filtering active"
                                        }
                                        val dataSaverSummary = when {
                                            stats.dataSaverEstimatedBytesSaved > 0L -> " · Data Saver: ${formatBytes(stats.dataSaverEstimatedBytesSaved)} saved*"
                                            s.dataSaverEnabled -> " · Data Saver on"
                                            else -> ""
                                        }
                                        Text(
                                            text = baseSummary + dataSaverSummary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Frequently Visited (strictly from real history)
            if (s.showFrequentlyVisited && frequentlyVisited.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = strings.frequentlyVisited,
                            style = MaterialTheme.typography.titleMedium.copy(shadow = backdropTextShadow),
                            color = backdropPrimaryColor
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(frequentlyVisited, key = { "freq_${it.id}" }) { item ->
                                val host = UrlSanitizer.extractHost(item.url)
                                Surface(
                                    modifier = Modifier
                                        .width(120.dp)
                                        .clickable { onOpenUrl(item.url) },
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (cardPalette.isFrosted) Color.Transparent else cardPalette.containerColor,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    border = BorderStroke(cardPalette.borderWidth, cardPalette.borderColor)
                                ) {
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        FrostedSheenLayer(cardPalette, RoundedCornerShape(16.dp))
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FaviconBadge(host = host, label = item.title, size = 32.dp, cornerRadius = 8.dp)
                                            Text(
                                                text = item.title.ifBlank { host },
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = host,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Reading List (real bookmarks in "Reading List" folder)
            if (s.showReadingList && readingList.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = strings.readingList,
                            style = MaterialTheme.typography.titleMedium.copy(shadow = backdropTextShadow),
                            color = backdropPrimaryColor
                        )
                        InsetGroupedSection(
                            onWallpaper = hasCustomWallpaper,
                            isWallpaperLight = isWallpaperLight
                        ) {
                            readingList.take(4).forEachIndexed { idx, item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenUrl(item.url) }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.MenuBook,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(UrlSanitizer.extractHost(item.url), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                }
                                if (idx < readingList.take(4).lastIndex) GroupedSeparator(startPadding = 46.dp)
                            }
                        }
                    }
                }
            }

            // Recently Visited
            if (s.showRecentlyVisited && history.isNotEmpty() && !activeTab.isPrivate) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = strings.recentlyVisited,
                            style = MaterialTheme.typography.titleMedium.copy(shadow = backdropTextShadow),
                            color = backdropPrimaryColor
                        )
                        InsetGroupedSection(
                            onWallpaper = hasCustomWallpaper,
                            isWallpaperLight = isWallpaperLight
                        ) {
                            history.take(4).forEachIndexed { idx, item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenUrl(item.url) }
                                        .padding(horizontal = 16.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FaviconBadge(host = UrlSanitizer.extractHost(item.url), label = item.title, size = 28.dp, cornerRadius = 7.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(formatTimeShort(item.visitedAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (idx < history.take(4).lastIndex) GroupedSeparator(startPadding = 56.dp)
                            }
                        }
                    }
                }
            }

            // Edit Start Page Pill Button (Safari signature footer)
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        onClick = onEditStartPage,
                        shape = RoundedCornerShape(999.dp),
                        color = if (cardPalette.isFrosted) Color.Transparent else cardPalette.containerColor,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(cardPalette.borderWidth, cardPalette.borderColor),
                        modifier = Modifier.testTag("edit_start_page_button")
                    ) {
                        Box {
                            FrostedSheenLayer(cardPalette, RoundedCornerShape(999.dp))
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = strings.editStartPage,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddFavorite) {
        val context = LocalContext.current
        var nameInput by remember { mutableStateOf("") }
        var urlInput by remember { mutableStateOf("") }
        var urlError by remember { mutableStateOf<String?>(null) }
        var isCheckingIcon by remember { mutableStateOf(false) }

        val trimmedUrl = urlInput.trim()
        val normalizedUrl = if (trimmedUrl.contains("://")) trimmedUrl else "https://$trimmedUrl"
        val previewHost = if (trimmedUrl.isNotBlank()) UrlSanitizer.extractHost(normalizedUrl) else ""
        val hasValidDomain = previewHost.contains('.') && previewHost.substringAfterLast('.').length >= 2

        val faviconVersion by VisualCache.faviconVersion.collectAsStateWithLifecycle()
        val hasBundled = remember(previewHost) { hasValidDomain && hasBundledSiteLogo(previewHost) }
        val hasCachedIcon = remember(previewHost, faviconVersion) {
            hasValidDomain && !hasBundled && VisualCache.getFavicon(context, previewHost) != null
        }

        LaunchedEffect(previewHost, hasValidDomain, hasBundled) {
            if (!hasValidDomain || hasBundled) {
                isCheckingIcon = false
                return@LaunchedEffect
            }
            if (VisualCache.getFavicon(context, previewHost) != null) {
                isCheckingIcon = false
                return@LaunchedEffect
            }
            isCheckingIcon = true
            delay(400)
            VisualCache.ensureFavicon(context, normalizedUrl, forceRetry = true)
            isCheckingIcon = false
        }

        AlertDialog(
            onDismissRequest = { showAddFavorite = false },
            title = { Text(strings.addFavoriteTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (hasValidDomain) {
                                FaviconBadge(
                                    host = previewHost,
                                    label = nameInput.ifBlank { previewHost },
                                    size = 46.dp,
                                    cornerRadius = 12.dp,
                                    autoFetch = false
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surface),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Public,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = nameInput.trim().ifBlank {
                                        if (hasValidDomain) previewHost else strings.favoriteUrlLabel
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isCheckingIcon) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(12.dp),
                                            strokeWidth = 1.6.dp
                                        )
                                    }
                                    Text(
                                        text = when {
                                            !hasValidDomain -> strings.favoriteWebIconWaiting
                                            hasBundled || hasCachedIcon -> strings.favoriteWebIconMatched
                                            isCheckingIcon -> strings.favoriteWebIconChecking
                                            else -> strings.favoriteWebIconDefault
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (hasBundled || hasCachedIcon) {
                                            ShieldGreenDark
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 2
                                    )
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text(strings.favoriteNameLabel) },
                        placeholder = { Text("e.g. Tokopedia") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("favorite_name_input")
                    )
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = {
                            urlInput = it
                            urlError = null
                        },
                        label = { Text(strings.favoriteUrlLabel) },
                        placeholder = { Text("example.com") },
                        isError = urlError != null,
                        supportingText = urlError?.let { msg -> { Text(msg) } },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("favorite_url_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (trimmedUrl.isNotBlank() && hasValidDomain) {
                            onAddFavorite(nameInput.trim(), normalizedUrl)
                            showAddFavorite = false
                        } else {
                            urlError = strings.favoriteUrlError
                        }
                    },
                    modifier = Modifier.testTag("save_favorite_button")
                ) {
                    Text(strings.add)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddFavorite = false }) { Text(strings.cancel) }
            }
        )
    }

    pendingDeleteFav?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteFav = null },
            title = { Text(strings.removeFavoriteTitle) },
            text = { Text(strings.removeFavoriteMessageFormat.format(target.label)) },
            confirmButton = {
                Button(
                    onClick = {
                        target.bookmarkId?.let(onDeleteFavorite)
                        val favKey = normalizeFavKey(target.url)
                        if (favKey in DefaultFavoriteKeys) {
                            onHideDefaultFavorite(favKey)
                        }
                        pendingDeleteFav = null
                    },
                    modifier = Modifier.testTag("confirm_delete_favorite_button")
                ) {
                    Text(strings.delete)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFav = null }) { Text(strings.cancel) }
            }
        )
    }
}

internal data class StartGradientPalette(
    val top: Color,
    val mid: Color,
    val bottom: Color,
    val glowPrimary: Color,
    val glowSecondary: Color
)

internal fun startGradientPalette(
    preset: StartPageBackground,
    isDark: Boolean
): StartGradientPalette = when (preset) {
    StartPageBackground.CLEAN -> if (isDark) {
        StartGradientPalette(
            top = StartBgCleanTopDark,
            mid = StartBgCleanMidDark,
            bottom = StartBgCleanBottomDark,
            glowPrimary = StartBgCleanGlowDark,
            glowSecondary = StartBgDuskGlowDark
        )
    } else {
        StartGradientPalette(
            top = StartBgCleanTopLight,
            mid = StartBgCleanMidLight,
            bottom = StartBgCleanBottomLight,
            glowPrimary = StartBgCleanGlowLight,
            glowSecondary = StartBgMistGlowLight
        )
    }
    StartPageBackground.MIST -> if (isDark) {
        StartGradientPalette(
            top = StartBgMistDark,
            mid = StartBgMistDark.copy(alpha = 0.92f),
            bottom = StartBgMistBottomDark,
            glowPrimary = StartBgMistGlowDark,
            glowSecondary = StartBgOceanGlowDark
        )
    } else {
        StartGradientPalette(
            top = StartBgMistLight,
            mid = StartBgMistLight.copy(alpha = 0.95f),
            bottom = StartBgMistBottomLight,
            glowPrimary = StartBgMistGlowLight,
            glowSecondary = StartBgOceanGlowLight
        )
    }
    StartPageBackground.SAND -> if (isDark) {
        StartGradientPalette(
            top = StartBgSandDark,
            mid = StartBgSandDark.copy(alpha = 0.92f),
            bottom = StartBgSandBottomDark,
            glowPrimary = StartBgSandGlowDark,
            glowSecondary = StartBgCleanGlowDark
        )
    } else {
        StartGradientPalette(
            top = StartBgSandLight,
            mid = StartBgSandLight.copy(alpha = 0.95f),
            bottom = StartBgSandBottomLight,
            glowPrimary = StartBgSandGlowLight,
            glowSecondary = StartBgMistGlowLight
        )
    }
    StartPageBackground.SLATE -> if (isDark) {
        StartGradientPalette(
            top = StartBgSlateDark,
            mid = StartBgSlateDark.copy(alpha = 0.94f),
            bottom = StartBgSlateBottomDark,
            glowPrimary = StartBgSlateGlowDark,
            glowSecondary = StartBgMistGlowDark
        )
    } else {
        StartGradientPalette(
            top = StartBgSlateLight,
            mid = StartBgSlateLight.copy(alpha = 0.96f),
            bottom = StartBgSlateBottomLight,
            glowPrimary = StartBgSlateGlowLight,
            glowSecondary = StartBgMistGlowLight
        )
    }
    StartPageBackground.DUSK -> if (isDark) {
        StartGradientPalette(
            top = StartBgDuskDark,
            mid = StartBgDuskDark.copy(alpha = 0.92f),
            bottom = StartBgDuskBottomDark,
            glowPrimary = StartBgDuskGlowDark,
            glowSecondary = StartBgMistGlowDark
        )
    } else {
        StartGradientPalette(
            top = StartBgDuskLight,
            mid = StartBgDuskLight.copy(alpha = 0.95f),
            bottom = StartBgDuskBottomLight,
            glowPrimary = StartBgDuskGlowLight,
            glowSecondary = StartBgMistGlowLight
        )
    }
    StartPageBackground.OCEAN -> if (isDark) {
        StartGradientPalette(
            top = StartBgOceanDark,
            mid = StartBgOceanDark.copy(alpha = 0.92f),
            bottom = StartBgOceanBottomDark,
            glowPrimary = StartBgOceanGlowDark,
            glowSecondary = StartBgMistGlowDark
        )
    } else {
        StartGradientPalette(
            top = StartBgOceanLight,
            mid = StartBgOceanLight.copy(alpha = 0.95f),
            bottom = StartBgOceanBottomLight,
            glowPrimary = StartBgOceanGlowLight,
            glowSecondary = StartBgMistGlowLight
        )
    }
}

@Composable
private fun StartPageBackdrop(
    preset: StartPageBackground,
    isDark: Boolean,
    wallpaperBitmap: Bitmap?,
    wallpaperConfig: WallpaperConfig = WallpaperConfig.DEFAULT,
    modifier: Modifier = Modifier
) {
    if (wallpaperBitmap != null && !wallpaperBitmap.isRecycled && wallpaperConfig.source != WallpaperSourceType.NONE) {
        WallpaperImageLayer(
            bitmap = wallpaperBitmap,
            config = wallpaperConfig,
            modifier = modifier
        )
        return
    }

    val palette = remember(preset, isDark) { startGradientPalette(preset, isDark) }
    val primaryGlowAlpha = if (isDark) 0.20f else 0.14f
    val secondaryGlowAlpha = if (isDark) 0.12f else 0.09f

    Box(
        modifier = modifier.background(
            Brush.verticalGradient(
                colors = listOf(palette.top, palette.mid, palette.bottom)
            )
        )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val topCenter = Offset(size.width * 0.85f, size.height * 0.10f)
            val topRadius = size.maxDimension * 0.56f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.glowPrimary.copy(alpha = primaryGlowAlpha),
                        Color.Transparent
                    ),
                    center = topCenter,
                    radius = topRadius
                ),
                radius = topRadius,
                center = topCenter
            )

            val bottomCenter = Offset(size.width * 0.12f, size.height * 0.78f)
            val bottomRadius = size.maxDimension * 0.48f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.glowSecondary.copy(alpha = secondaryGlowAlpha),
                        Color.Transparent
                    ),
                    center = bottomCenter,
                    radius = bottomRadius
                ),
                radius = bottomRadius,
                center = bottomCenter
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditStartPageSheet(
    settings: BrowserSettings,
    isDark: Boolean,
    onDismiss: () -> Unit,
    onUpdateSettings: ((BrowserSettings) -> BrowserSettings) -> Unit,
    onOpenWallpaperStudio: () -> Unit
) {
    val strings = LocalAppStrings.current
    val uiStyle = LocalUiSurfaceStyle.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (uiStyle == UiSurfaceStyle.FROSTED) {
            MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
        } else {
            MaterialTheme.colorScheme.background
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(strings.customizeStartPage, style = MaterialTheme.typography.headlineSmall)

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = strings.wallpaperStudioTitle.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp)
                )
                WallpaperSummaryCard(
                    settings = settings,
                    isDark = isDark,
                    onOpenStudio = onOpenWallpaperStudio
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = strings.startPageSections.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp)
                )
                InsetGroupedSection {
                    SettingToggleRow(strings.favorites, null, settings.showFavorites, { v -> onUpdateSettings { it.copy(showFavorites = v) } }, "sp_favs")
                    GroupedSeparator()
                    SettingToggleRow(strings.privacyReport, null, settings.showPrivacyReport, { v -> onUpdateSettings { it.copy(showPrivacyReport = v) } }, "sp_privacy")
                    GroupedSeparator()
                    SettingToggleRow(strings.frequentlyVisited, null, settings.showFrequentlyVisited, { v -> onUpdateSettings { it.copy(showFrequentlyVisited = v) } }, "sp_freq")
                    GroupedSeparator()
                    SettingToggleRow(strings.readingList, null, settings.showReadingList, { v -> onUpdateSettings { it.copy(showReadingList = v) } }, "sp_reading")
                    GroupedSeparator()
                    SettingToggleRow(strings.recentlyVisited, null, settings.showRecentlyVisited, { v -> onUpdateSettings { it.copy(showRecentlyVisited = v) } }, "sp_recent")
                    if (settings.hiddenDefaultFavorites.isNotEmpty()) {
                        GroupedSeparator()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    onUpdateSettings { it.copy(hiddenDefaultFavorites = emptySet()) }
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("restore_default_favorites_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = strings.restoreDefaultFavorites,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}


