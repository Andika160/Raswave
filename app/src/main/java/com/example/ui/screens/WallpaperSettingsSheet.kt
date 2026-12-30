package com.example.ui.screens

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.BrowserSettings
import com.example.core.StartPageBackground
import com.example.core.WallpaperCatalog
import com.example.core.WallpaperCategory
import com.example.core.WallpaperConfig
import com.example.core.WallpaperItem
import com.example.core.WallpaperPosition
import com.example.core.WallpaperScaleMode
import com.example.core.WallpaperSourceType
import com.example.core.WallpaperStore
import com.example.ui.theme.LocalAppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class WallpaperStudioTab {
    LIBRARY,
    CUSTOM,
    ADJUST
}

/**
 * Shared zero-copy wallpaper renderer with live visual customization.
 * Applies brightness via ColorMatrix, GPU blur on API 31+ (translucent frosted scrim fallback on API < 31),
 * scaling, alignment, opacity, and vertical readability scrim without mutating the source bitmap.
 */
@Composable
fun WallpaperImageLayer(
    bitmap: Bitmap,
    config: WallpaperConfig,
    modifier: Modifier = Modifier
) {
    if (bitmap.isRecycled) return
    val brightnessFilter = remember(config.brightness) {
        val factor = config.brightness.coerceIn(WallpaperConfig.MIN_BRIGHTNESS, WallpaperConfig.MAX_BRIGHTNESS)
        if (kotlin.math.abs(factor - 1f) < 0.01f) {
            null
        } else {
            val matrix = ColorMatrix().apply { setToScale(factor, factor, factor, 1f) }
            ColorFilter.colorMatrix(matrix)
        }
    }
    val blurDp = config.blurDp.coerceIn(WallpaperConfig.MIN_BLUR_DP, WallpaperConfig.MAX_BLUR_DP)
    val useNativeBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurDp > 0.5f
    val imageModifier = Modifier
        .fillMaxSize()
        .alpha(config.opacity.coerceIn(WallpaperConfig.MIN_OPACITY, WallpaperConfig.MAX_OPACITY))
        .let { m -> if (useNativeBlur) m.blur(blurDp.dp) else m }

    Box(modifier = modifier.background(Color(0xFF0A0E16))) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = config.scaleMode.toContentScale(),
            alignment = config.position.toAlignment(),
            colorFilter = brightnessFilter,
            modifier = imageModifier
        )
        // Graceful frosted veil on API < 31 when user adjusts blur
        if (!useNativeBlur && blurDp > 0.5f) {
            val frostAlpha = (blurDp / WallpaperConfig.MAX_BLUR_DP * 0.42f).coerceIn(0f, 0.42f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0E131D).copy(alpha = frostAlpha))
            )
        }
        val overlay = config.overlayDarkness.coerceIn(WallpaperConfig.MIN_OVERLAY, WallpaperConfig.MAX_OVERLAY)
        if (overlay > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF080B12).copy(alpha = (overlay * 1.15f).coerceIn(0f, 0.88f)),
                                Color(0xFF080B12).copy(alpha = (overlay * 0.72f).coerceIn(0f, 0.78f)),
                                Color(0xFF06090F).copy(alpha = (overlay * 1.35f).coerceIn(0f, 0.92f))
                            )
                        )
                    )
            )
        }
    }
}

@Composable
internal fun wallpaperCategoryLabel(category: WallpaperCategory): String {
    val s = LocalAppStrings.current
    return when (category) {
        WallpaperCategory.ALL -> s.wallpaperCategoryAll
        WallpaperCategory.NATURE -> s.wallpaperCategoryNature
        WallpaperCategory.ABSTRACT -> s.wallpaperCategoryAbstract
        WallpaperCategory.NIGHT_SKY -> s.wallpaperCategoryNightSky
        WallpaperCategory.MINIMAL -> s.wallpaperCategoryMinimal
        WallpaperCategory.DARK_ART -> s.wallpaperCategoryDarkArt
    }
}

@Composable
internal fun WallpaperSummaryCard(
    settings: BrowserSettings,
    isDark: Boolean,
    onOpenStudio: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val config = remember(
        settings.wallpaperSource,
        settings.builtinWallpaperId,
        settings.customWallpaperPath
    ) {
        WallpaperCatalog.extractConfig(settings)
    }
    val builtinItem = remember(config.builtinId) { WallpaperCatalog.findById(config.builtinId) }

    val thumbBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = config.source,
        key2 = config.builtinId,
        key3 = settings.customWallpaperPath
    ) {
        value = withContext(Dispatchers.IO) {
            when (config.source) {
                WallpaperSourceType.BUILTIN -> WallpaperStore.loadBuiltinThumbnail(context, config.builtinId, 180)
                WallpaperSourceType.CUSTOM -> WallpaperStore.loadCustomThumbnail(settings.customWallpaperPath, 180)
                WallpaperSourceType.NONE -> null
            }
        }
    }

    val titleText = when (config.source) {
        WallpaperSourceType.BUILTIN -> builtinItem?.title ?: strings.wallpaperStudioTitle
        WallpaperSourceType.CUSTOM -> strings.customWallpaper
        WallpaperSourceType.NONE -> settings.startPageBackground.label
    }
    val subtitleText = when (config.source) {
        WallpaperSourceType.BUILTIN -> builtinItem?.let { wallpaperCategoryLabel(it.category) } ?: strings.wallpaperBuiltinCollection
        WallpaperSourceType.CUSTOM -> strings.wallpaperActiveLabel
        WallpaperSourceType.NONE -> strings.wallpaperDefaultGradients
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenStudio)
            .testTag("open_wallpaper_studio_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbBitmap
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val palette = startGradientPalette(settings.startPageBackground, isDark)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(palette.top, palette.glowPrimary.copy(alpha = 0.45f), palette.bottom)
                                )
                            )
                    )
                    Icon(
                        imageVector = Icons.Default.Wallpaper,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OutlinedButton(
                onClick = onOpenStudio,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("open_wallpaper_studio_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(strings.wallpaperCustomizeAction, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperSettingsSheet(
    settings: BrowserSettings,
    isDark: Boolean,
    isImportingCustom: Boolean,
    onDismiss: () -> Unit,
    onApply: (WallpaperConfig, StartPageBackground) -> Unit,
    onLaunchCustomPicker: () -> Unit,
    onRemoveCustomWallpaper: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Strictly non-negative offset so the sheet can never lift above its expanded anchor.
    val dismissDragOffsetPx = remember { Animatable(0f) }
    val dismissThresholdPx = remember(density) { with(density) { 112.dp.toPx() } }

    // Consume leftover vertical scroll/fling deltas at grid/list boundaries so overscroll
    // never bubbles into ModalBottomSheet and causes jumps or snapping.
    val verticalBoundaryScrollBlocker = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset = if (available.y != 0f) Offset(0f, available.y) else Offset.Zero

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity
            ): Velocity = if (available.y != 0f) Velocity(0f, available.y) else Velocity.Zero
        }
    }

    val headerDragToDismissModifier = Modifier.pointerInput(dismissThresholdPx) {
        detectVerticalDragGestures(
            onVerticalDrag = { change, dragAmount ->
                change.consume()
                val next = (dismissDragOffsetPx.value + dragAmount).coerceAtLeast(0f)
                scope.launch { dismissDragOffsetPx.snapTo(next) }
            },
            onDragEnd = {
                if (dismissDragOffsetPx.value >= dismissThresholdPx) {
                    scope.launch {
                        sheetState.hide()
                        onDismiss()
                    }
                } else {
                    scope.launch {
                        dismissDragOffsetPx.animateTo(0f, animationSpec = spring(dampingRatio = 0.85f))
                    }
                }
            },
            onDragCancel = {
                scope.launch {
                    dismissDragOffsetPx.animateTo(0f, animationSpec = spring(dampingRatio = 0.85f))
                }
            }
        )
    }

    var activeTab by remember { mutableStateOf(WallpaperStudioTab.LIBRARY) }
    var selectedCategory by remember { mutableStateOf(WallpaperCategory.ALL) }
    var draftGradient by remember(settings.startPageBackground) { mutableStateOf(settings.startPageBackground) }
    var draftConfig by remember(
        settings.wallpaperSource,
        settings.builtinWallpaperId,
        settings.customWallpaperPath,
        settings.wallpaperBlurDp,
        settings.wallpaperBrightness,
        settings.wallpaperOverlayDarkness,
        settings.wallpaperOpacity,
        settings.wallpaperScaleMode,
        settings.wallpaperPosition
    ) {
        mutableStateOf(WallpaperCatalog.extractConfig(settings))
    }
    var showFullscreenPreview by remember { mutableStateOf(false) }

    val hasCustomFile = settings.customWallpaperPath.isNotBlank()
    val previewMaxDim = remember(settings.lowRamMode) {
        val dm = context.resources.displayMetrics
        WallpaperCatalog.recommendMaxDimension(
            screenLongestPx = maxOf(dm.widthPixels, dm.heightPixels),
            isThumbnail = false,
            lowRamMode = settings.lowRamMode
        ).coerceAtMost(960)
    }

    val previewBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = draftConfig.source,
        key2 = draftConfig.builtinId,
        key3 = settings.customWallpaperPath
    ) {
        value = withContext(Dispatchers.IO) {
            when (draftConfig.source) {
                WallpaperSourceType.BUILTIN -> WallpaperStore.loadBuiltinWallpaperBitmap(context, draftConfig.builtinId, previewMaxDim)
                WallpaperSourceType.CUSTOM -> WallpaperStore.loadWallpaperBitmap(settings.customWallpaperPath, previewMaxDim)
                WallpaperSourceType.NONE -> null
            }
        }
    }

    val activeTitle = when (draftConfig.source) {
        WallpaperSourceType.BUILTIN -> WallpaperCatalog.findById(draftConfig.builtinId)?.title ?: strings.wallpaperStudioTitle
        WallpaperSourceType.CUSTOM -> strings.customWallpaper
        WallpaperSourceType.NONE -> draftGradient.label
    }
    val activeCategory = when (draftConfig.source) {
        WallpaperSourceType.BUILTIN -> WallpaperCatalog.findById(draftConfig.builtinId)?.let { wallpaperCategoryLabel(it.category) } ?: ""
        WallpaperSourceType.CUSTOM -> strings.wallpaperTabCustom
        WallpaperSourceType.NONE -> strings.wallpaperDefaultGradients
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier
            .statusBarsPadding()
            .graphicsLayer {
                translationY = dismissDragOffsetPx.value.coerceAtLeast(0f)
            },
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(headerDragToDismissModifier)
                    .padding(top = 12.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
            }
        }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .testTag("wallpaper_settings_sheet")
        ) {
            val previewHeight = when {
                maxHeight < 520.dp -> 104.dp
                maxHeight < 660.dp -> 132.dp
                else -> 168.dp
            }
            Column(modifier = Modifier.fillMaxSize()) {
            // Header (drag handle + header support smooth downward-only dismiss without moving on list overscroll)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(headerDragToDismissModifier)
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = strings.wallpaperStudioTitle,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("wallpaper_sheet_close_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = strings.closeLabel)
                }
            }

            // Live Preview Card (always visible at top so slider/selection feedback is instant)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(previewHeight)
                    .clip(RoundedCornerShape(20.dp))
                    .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                    .clickable { showFullscreenPreview = true }
                    .testTag("wallpaper_live_preview")
            ) {
                val bmp = previewBitmap
                if (bmp != null && !bmp.isRecycled && draftConfig.source != WallpaperSourceType.NONE) {
                    WallpaperImageLayer(
                        bitmap = bmp,
                        config = draftConfig,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val palette = startGradientPalette(draftGradient, isDark)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(listOf(palette.top, palette.mid, palette.bottom))
                            )
                    )
                }

                // Miniature Start Page readability overlay
                val overImage = bmp != null && draftConfig.source != WallpaperSourceType.NONE
                val previewFg = if (overImage) Color.White else MaterialTheme.colorScheme.onBackground
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = activeTitle,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = previewFg
                            )
                            Text(
                                text = activeCategory,
                                style = MaterialTheme.typography.labelSmall,
                                color = previewFg.copy(alpha = 0.78f)
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.36f),
                            modifier = Modifier.size(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Fullscreen,
                                    contentDescription = strings.wallpaperFullscreenPreview,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Mini favorites dots + faux search pill
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            repeat(4) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(
                                            if (overImage) Color.White.copy(alpha = 0.24f)
                                            else MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
                                        )
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.84f)
                                .height(26.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (overImage) Color.White.copy(alpha = 0.22f)
                                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
                                )
                                .border(
                                    0.5.dp,
                                    if (overImage) Color.White.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(999.dp)
                                ),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(start = 12.dp)
                                    .fillMaxWidth(0.45f)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(previewFg.copy(alpha = 0.55f))
                            )
                        }
                    }
                }

                if (isImportingCustom) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.52f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(26.dp)
                            )
                            Text(
                                text = strings.wallpaperProcessingLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Clean segmented tabs: Library / Custom / Adjust
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                StudioTabButton(
                    label = strings.wallpaperTabLibrary,
                    selected = activeTab == WallpaperStudioTab.LIBRARY,
                    onClick = { activeTab = WallpaperStudioTab.LIBRARY },
                    testTag = "wallpaper_tab_library",
                    modifier = Modifier.weight(1f)
                )
                StudioTabButton(
                    label = strings.wallpaperTabCustom,
                    selected = activeTab == WallpaperStudioTab.CUSTOM,
                    onClick = { activeTab = WallpaperStudioTab.CUSTOM },
                    testTag = "wallpaper_tab_custom",
                    modifier = Modifier.weight(1f)
                )
                StudioTabButton(
                    label = strings.wallpaperTabAdjust,
                    selected = activeTab == WallpaperStudioTab.ADJUST,
                    onClick = { activeTab = WallpaperStudioTab.ADJUST },
                    testTag = "wallpaper_tab_adjust",
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(10.dp))

            // Tab Body
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                modifier = Modifier
                    .weight(1f)
                    .clipToBounds()
                    .nestedScroll(verticalBoundaryScrollBlocker),
                label = "wallpaper_studio_tab_content"
            ) { tab ->
                when (tab) {
                    WallpaperStudioTab.LIBRARY -> {
                        WallpaperLibraryTab(
                            selectedCategory = selectedCategory,
                            draftConfig = draftConfig,
                            draftGradient = draftGradient,
                            isDark = isDark,
                            lowRamMode = settings.lowRamMode,
                            onSelectCategory = { selectedCategory = it },
                            onSelectGradient = { preset ->
                                draftGradient = preset
                                draftConfig = draftConfig.copy(source = WallpaperSourceType.NONE)
                            },
                            onSelectBuiltin = { item ->
                                draftConfig = draftConfig.copy(
                                    source = WallpaperSourceType.BUILTIN,
                                    builtinId = item.id
                                )
                            },
                            onFullscreenPreviewItem = { item ->
                                draftConfig = draftConfig.copy(
                                    source = WallpaperSourceType.BUILTIN,
                                    builtinId = item.id
                                )
                                showFullscreenPreview = true
                            }
                        )
                    }

                    WallpaperStudioTab.CUSTOM -> {
                        WallpaperCustomTab(
                            customPath = settings.customWallpaperPath,
                            isSelected = draftConfig.source == WallpaperSourceType.CUSTOM,
                            isImporting = isImportingCustom,
                            onImportClick = onLaunchCustomPicker,
                            onUseCustom = {
                                if (hasCustomFile) {
                                    draftConfig = draftConfig.copy(source = WallpaperSourceType.CUSTOM)
                                }
                            },
                            onPreviewCustom = {
                                if (hasCustomFile) {
                                    draftConfig = draftConfig.copy(source = WallpaperSourceType.CUSTOM)
                                    showFullscreenPreview = true
                                }
                            },
                            onRemoveCustom = {
                                onRemoveCustomWallpaper()
                                if (draftConfig.source == WallpaperSourceType.CUSTOM) {
                                    draftConfig = draftConfig.copy(source = WallpaperSourceType.NONE)
                                }
                            },
                            onRestoreDefault = {
                                draftConfig = WallpaperConfig.DEFAULT
                                draftGradient = StartPageBackground.CLEAN
                            }
                        )
                    }

                    WallpaperStudioTab.ADJUST -> {
                        WallpaperAdjustTab(
                            config = draftConfig,
                            onChange = { draftConfig = WallpaperCatalog.normalizeConfig(it) },
                            onResetAdjustments = {
                                draftConfig = draftConfig.copy(
                                    blurDp = WallpaperConfig.DEFAULT.blurDp,
                                    brightness = WallpaperConfig.DEFAULT.brightness,
                                    overlayDarkness = WallpaperConfig.DEFAULT.overlayDarkness,
                                    opacity = WallpaperConfig.DEFAULT.opacity,
                                    scaleMode = WallpaperConfig.DEFAULT.scaleMode,
                                    position = WallpaperConfig.DEFAULT.position
                                )
                            }
                        )
                    }
                }
            }

            // Sticky Action Footer: Reset + Apply
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        draftConfig = WallpaperConfig.DEFAULT
                        draftGradient = StartPageBackground.CLEAN
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .weight(0.42f)
                        .testTag("wallpaper_reset_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(strings.wallpaperResetLabel, maxLines = 1)
                }

                Button(
                    onClick = {
                        onApply(WallpaperCatalog.normalizeConfig(draftConfig), draftGradient)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(14.dp),
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .weight(0.58f)
                        .testTag("wallpaper_apply_button")
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = strings.wallpaperApplyLabel,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1
                    )
                }
            }
            }
        }
    }

    if (showFullscreenPreview) {
        FullscreenWallpaperPreviewDialog(
            title = activeTitle,
            subtitle = activeCategory,
            bitmap = previewBitmap,
            config = draftConfig,
            gradient = draftGradient,
            isDark = isDark,
            onDismiss = { showFullscreenPreview = false },
            onApply = {
                showFullscreenPreview = false
                onApply(WallpaperCatalog.normalizeConfig(draftConfig), draftGradient)
                onDismiss()
            }
        )
    }
}

@Composable
private fun StudioTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        tonalElevation = 0.dp
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WallpaperLibraryTab(
    selectedCategory: WallpaperCategory,
    draftConfig: WallpaperConfig,
    draftGradient: StartPageBackground,
    isDark: Boolean,
    lowRamMode: Boolean,
    onSelectCategory: (WallpaperCategory) -> Unit,
    onSelectGradient: (StartPageBackground) -> Unit,
    onSelectBuiltin: (WallpaperItem) -> Unit,
    onFullscreenPreviewItem: (WallpaperItem) -> Unit
) {
    val strings = LocalAppStrings.current
    val filteredItems = remember(selectedCategory) {
        WallpaperCatalog.filterByCategory(selectedCategory)
    }
    val thumbMaxDim = remember(lowRamMode) {
        WallpaperCatalog.recommendMaxDimension(1080, isThumbnail = true, lowRamMode = lowRamMode)
    }

    val gridState = rememberLazyGridState()

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(2),
        modifier = Modifier
            .fillMaxSize()
            .testTag("wallpaper_library_grid"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Default gradient swatches
        item(span = { GridItemSpan(2) }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.wallpaperDefaultGradients.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(StartPageBackground.entries, key = { it.name }) { preset ->
                        val palette = startGradientPalette(preset, isDark)
                        val isSelected = draftConfig.source == WallpaperSourceType.NONE && draftGradient == preset
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectGradient(preset) }
                                .padding(2.dp)
                                .testTag("start_bg_preset_${preset.name.lowercase()}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                palette.top,
                                                palette.glowPrimary.copy(alpha = if (isDark) 0.45f else 0.30f),
                                                palette.bottom
                                            )
                                        )
                                    )
                                    .border(
                                        width = if (isSelected) 2.5.dp else 0.75.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(12.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = strings.selected,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Category chips
        item(span = { GridItemSpan(2) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = strings.wallpaperBuiltinCollection.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WallpaperCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { onSelectCategory(cat) },
                            label = { Text(wallpaperCategoryLabel(cat), maxLines = 1) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wallpaper_cat_${cat.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // Lazy-decoded thumbnail grid
        items(filteredItems, key = { it.id }) { item ->
            val isSelected = draftConfig.source == WallpaperSourceType.BUILTIN && draftConfig.builtinId == item.id
            WallpaperThumbnailCard(
                item = item,
                isSelected = isSelected,
                thumbMaxDim = thumbMaxDim,
                onClick = { onSelectBuiltin(item) },
                onPreviewClick = { onFullscreenPreviewItem(item) }
            )
        }

        item(span = { GridItemSpan(2) }) {
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun WallpaperThumbnailCard(
    item: WallpaperItem,
    isSelected: Boolean,
    thumbMaxDim: Int,
    onClick: () -> Unit,
    onPreviewClick: () -> Unit
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val thumb by produceState<Bitmap?>(initialValue = null, key1 = item.id, key2 = thumbMaxDim) {
        value = withContext(Dispatchers.IO) {
            WallpaperStore.loadBuiltinThumbnail(context, item.id, thumbMaxDim)
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.76f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("wallpaper_item_${item.id}"),
        shape = RoundedCornerShape(16.dp),
        color = Color(item.accentHex).copy(alpha = 0.22f),
        border = BorderStroke(
            width = if (isSelected) 2.5.dp else 0.75.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val bmp = thumb
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(item.accentHex).copy(alpha = 0.35f), Color(0xFF141822))
                            )
                        )
                )
            }

            // Bottom readability gradient + label
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xCC06090F))
                        )
                    )
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Column {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = wallpaperCategoryLabel(item.category),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1
                    )
                }
            }

            // Top-right expand preview button
            IconButton(
                onClick = onPreviewClick,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .testTag("wallpaper_preview_${item.id}")
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.42f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Fullscreen,
                        contentDescription = strings.wallpaperFullscreenPreview,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // Active indicator badge
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = strings.selected,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun WallpaperCustomTab(
    customPath: String,
    isSelected: Boolean,
    isImporting: Boolean,
    onImportClick: () -> Unit,
    onUseCustom: () -> Unit,
    onPreviewCustom: () -> Unit,
    onRemoveCustom: () -> Unit,
    onRestoreDefault: () -> Unit
) {
    val strings = LocalAppStrings.current
    val hasCustom = customPath.isNotBlank()
    val customThumb by produceState<Bitmap?>(initialValue = null, key1 = customPath) {
        value = if (hasCustom) {
            withContext(Dispatchers.IO) { WallpaperStore.loadCustomThumbnail(customPath, 540) }
        } else {
            null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!hasCustom) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wallpaper_custom_empty_state")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Text(
                        text = strings.wallpaperCustomEmptyTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = strings.wallpaperCustomEmptyHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = strings.wallpaperCustomFormatsHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = onImportClick,
                        enabled = !isImporting,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .fillMaxWidth()
                            .testTag("choose_custom_wallpaper_button")
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(strings.wallpaperImportFromGallery)
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = if (isSelected) 2.dp else 0.75.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onUseCustom)
                    .testTag("wallpaper_custom_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(172.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        val bmp = customThumb
                        if (bmp != null && !bmp.isRecycled) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = strings.customWallpaper,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        if (isSelected) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = strings.wallpaperActiveLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onImportClick,
                            enabled = !isImporting,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .weight(1f)
                                .testTag("choose_custom_wallpaper_button")
                        ) {
                            Text(strings.wallpaperReplaceImage, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onPreviewCustom,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.Fullscreen, contentDescription = strings.wallpaperFullscreenPreview, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = onRemoveCustom,
                            modifier = Modifier.testTag("remove_custom_wallpaper_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = strings.removeWallpaper,
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        TextButton(
            onClick = onRestoreDefault,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("wallpaper_restore_default_button")
        ) {
            Text(strings.wallpaperRestoreDefault)
        }
    }
}

@Composable
private fun WallpaperAdjustTab(
    config: WallpaperConfig,
    onChange: (WallpaperConfig) -> Unit,
    onResetAdjustments: () -> Unit
) {
    val strings = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AdjustmentSliderCard(
            label = strings.wallpaperBlurLabel,
            valueLabel = "${config.blurDp.roundToInt()} dp",
            value = config.blurDp,
            range = WallpaperConfig.MIN_BLUR_DP..WallpaperConfig.MAX_BLUR_DP,
            onValueChange = { onChange(config.copy(blurDp = it)) },
            testTag = "wallpaper_slider_blur"
        )
        AdjustmentSliderCard(
            label = strings.wallpaperBrightnessLabel,
            valueLabel = "${(config.brightness * 100f).roundToInt()}%",
            value = config.brightness,
            range = WallpaperConfig.MIN_BRIGHTNESS..WallpaperConfig.MAX_BRIGHTNESS,
            onValueChange = { onChange(config.copy(brightness = it)) },
            testTag = "wallpaper_slider_brightness"
        )
        AdjustmentSliderCard(
            label = strings.wallpaperOverlayLabel,
            valueLabel = "${(config.overlayDarkness * 100f).roundToInt()}%",
            value = config.overlayDarkness,
            range = WallpaperConfig.MIN_OVERLAY..WallpaperConfig.MAX_OVERLAY,
            onValueChange = { onChange(config.copy(overlayDarkness = it)) },
            testTag = "wallpaper_slider_overlay"
        )
        AdjustmentSliderCard(
            label = strings.wallpaperOpacityLabel,
            valueLabel = "${(config.opacity * 100f).roundToInt()}%",
            value = config.opacity,
            range = WallpaperConfig.MIN_OPACITY..WallpaperConfig.MAX_OPACITY,
            onValueChange = { onChange(config.copy(opacity = it)) },
            testTag = "wallpaper_slider_opacity"
        )

        // Scaling selector
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.wallpaperScalingLabel.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = config.scaleMode == WallpaperScaleMode.COVER,
                    onClick = { onChange(config.copy(scaleMode = WallpaperScaleMode.COVER)) },
                    label = { Text(strings.wallpaperScaleCover) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wallpaper_scale_cover")
                )
                FilterChip(
                    selected = config.scaleMode == WallpaperScaleMode.CONTAIN,
                    onClick = { onChange(config.copy(scaleMode = WallpaperScaleMode.CONTAIN)) },
                    label = { Text(strings.wallpaperScaleContain) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wallpaper_scale_contain")
                )
            }
        }

        // Position selector
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.wallpaperPositionLabel.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    WallpaperPosition.TOP to strings.wallpaperPosTop,
                    WallpaperPosition.CENTER to strings.wallpaperPosCenter,
                    WallpaperPosition.BOTTOM to strings.wallpaperPosBottom,
                    WallpaperPosition.LEFT to strings.wallpaperPosLeft,
                    WallpaperPosition.RIGHT to strings.wallpaperPosRight
                ).forEach { (pos, label) ->
                    FilterChip(
                        selected = config.position == pos,
                        onClick = { onChange(config.copy(position = pos)) },
                        label = { Text(label, maxLines = 1) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wallpaper_pos_${pos.name.lowercase()}")
                    )
                }
            }
        }

        TextButton(
            onClick = onResetAdjustments,
            enabled = !config.isDefaultAdjustments,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .heightIn(min = 48.dp)
                .testTag("wallpaper_reset_adjustments_button")
        ) {
            Text(strings.wallpaperResetAdjustments)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun AdjustmentSliderCard(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                )
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onValueChange,
                valueRange = range,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(testTag)
            )
        }
    }
}

@Composable
private fun FullscreenWallpaperPreviewDialog(
    title: String,
    subtitle: String,
    bitmap: Bitmap?,
    config: WallpaperConfig,
    gradient: StartPageBackground,
    isDark: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit
) {
    val strings = LocalAppStrings.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(onClick = onDismiss)
                .testTag("wallpaper_fullscreen_dialog")
        ) {
            if (bitmap != null && !bitmap.isRecycled && config.source != WallpaperSourceType.NONE) {
                WallpaperImageLayer(
                    bitmap = bitmap,
                    config = config,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                val palette = startGradientPalette(gradient, isDark)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(palette.top, palette.mid, palette.bottom)))
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.45f)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White
                        )
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.8f)
                            )
                        }
                    }
                }
                IconButton(onClick = onDismiss) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Close, contentDescription = strings.closeLabel, tint = Color.White)
                    }
                }
            }

            Button(
                onClick = onApply,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 20.dp)
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("wallpaper_fullscreen_apply_button")
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(strings.wallpaperApplyLabel)
            }
        }
    }
}
