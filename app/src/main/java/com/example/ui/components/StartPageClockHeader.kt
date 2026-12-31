package com.example.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.AppLanguage
import com.example.core.StartPageClockFormatter
import com.example.core.UiSurfaceStyle
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalUiSurfaceStyle
import java.util.TimeZone

/**
 * Minimalist editorial digital clock and full localized date header for the New Page.
 * Driven strictly by system time broadcasts (TIME_TICK / TIME_CHANGED / TIMEZONE_CHANGED / DATE_CHANGED)
 * and ON_RESUME while active — zero background polling timers when inactive or backgrounded.
 */
@Composable
fun StartPageClockHeader(
    language: AppLanguage,
    isActive: Boolean,
    primaryColor: Color,
    secondaryColor: Color,
    textShadow: Shadow?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var clock by remember(language) {
        mutableStateOf(
            StartPageClockFormatter.format(
                timeMillis = System.currentTimeMillis(),
                language = language,
                timeZone = TimeZone.getDefault()
            )
        )
    }

    val refreshClock: () -> Unit = {
        val next = StartPageClockFormatter.format(
            timeMillis = System.currentTimeMillis(),
            language = language,
            timeZone = TimeZone.getDefault()
        )
        if (next != clock) {
            clock = next
        }
    }

    DisposableEffect(context, lifecycleOwner, language, isActive) {
        if (!isActive) {
            return@DisposableEffect onDispose {}
        }
        refreshClock()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                refreshClock()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_START) {
                refreshClock()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val timeFontSize = when {
            maxWidth < 330.dp -> 50.sp
            maxWidth < 400.dp -> 62.sp
            else -> 70.sp
        }
        val dateFontSize = when {
            maxWidth < 330.dp -> 13.5.sp
            else -> 15.sp
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = clock.timeText,
                style = MaterialTheme.typography.displayLarge.copy(
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = timeFontSize,
                    lineHeight = (timeFontSize.value + 4f).sp,
                    letterSpacing = (-2.2).sp,
                    fontFeatureSettings = "tnum",
                    shadow = textShadow
                ),
                color = primaryColor,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .semantics { contentDescription = "Clock ${clock.timeText}" }
                    .testTag("start_page_clock_time")
            )
            Text(
                text = clock.dateText,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = dateFontSize,
                    lineHeight = (dateFontSize.value + 5f).sp,
                    letterSpacing = 0.1.sp,
                    shadow = textShadow ?: Shadow(
                        color = Color.Transparent,
                        offset = Offset.Zero,
                        blurRadius = 0f
                    )
                ),
                color = secondaryColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("start_page_clock_date")
            )
        }
    }
}

/**
 * Adaptive translucent search bar placed below the clock/date and above FavWeb.
 * Includes direct access to text search, voice search, and visual image search (gallery / camera).
 */
@Composable
fun StartPageSearchBar(
    placeholder: String,
    isDark: Boolean,
    hasCustomWallpaper: Boolean,
    isWallpaperLight: Boolean,
    isUploadingImage: Boolean,
    onSearchClick: () -> Unit,
    onVoiceSearchClick: () -> Unit,
    onImageSearchClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val uiStyle = LocalUiSurfaceStyle.current
    val frosted = frostedSurfacePalette(
        style = uiStyle,
        colorScheme = MaterialTheme.colorScheme,
        onWallpaper = hasCustomWallpaper,
        isWallpaperLight = isWallpaperLight,
        adaptToWallpaperBrightness = true
    )
    val surfaceColor = when {
        uiStyle == UiSurfaceStyle.FROSTED -> frosted.containerColor
        hasCustomWallpaper && isWallpaperLight -> Color.White.copy(alpha = 0.78f)
        hasCustomWallpaper -> Color(0xFF101318).copy(alpha = 0.52f)
        else -> MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.86f else 0.94f)
    }
    val borderColor = when {
        uiStyle == UiSurfaceStyle.FROSTED -> frosted.borderColor
        hasCustomWallpaper && isWallpaperLight -> Color.Black.copy(alpha = 0.12f)
        hasCustomWallpaper -> Color.White.copy(alpha = 0.24f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val borderWidth = if (uiStyle == UiSurfaceStyle.FROSTED) frosted.borderWidth else 0.8.dp
    val contentColor = when {
        hasCustomWallpaper && isWallpaperLight -> Color(0xFF111827)
        hasCustomWallpaper -> Color.White
        else -> MaterialTheme.colorScheme.onSurface
    }
    val hintColor = when {
        hasCustomWallpaper && isWallpaperLight -> Color(0xFF4B5563)
        hasCustomWallpaper -> Color.White.copy(alpha = 0.80f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("start_page_search_bar"),
        shape = RoundedCornerShape(28.dp),
        color = if (uiStyle == UiSurfaceStyle.FROSTED) Color.Transparent else surfaceColor,
        contentColor = contentColor,
        border = BorderStroke(borderWidth, borderColor),
        tonalElevation = if (hasCustomWallpaper || uiStyle == UiSurfaceStyle.FROSTED) 0.dp else 2.dp
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            FrostedSheenLayer(frosted, RoundedCornerShape(28.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onSearchClick)
                        .padding(end = 6.dp)
                        .testTag("start_page_search_input_trigger"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = hintColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                        color = hintColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onVoiceSearchClick,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("start_page_voice_search_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = strings.voiceSearchLabel,
                        tint = contentColor,
                        modifier = Modifier.size(21.dp)
                    )
                }

                IconButton(
                    onClick = onImageSearchClick,
                    enabled = !isUploadingImage,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("start_page_image_search_button")
                ) {
                    if (isUploadingImage) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = contentColor
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.CenterFocusWeak,
                            contentDescription = strings.imageSearchLabel,
                            tint = contentColor,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VisualSearchSourceSheet(
    onDismiss: () -> Unit,
    onTakePhoto: () -> Unit,
    onChooseFromGallery: () -> Unit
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
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = strings.imageSearchSheetTitle,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            InsetGroupedSection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable {
                            onDismiss()
                            onTakePhoto()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("visual_search_camera_option"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoCamera,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.imageSearchTakePhoto,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = strings.imageSearchTakePhotoSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                GroupedSeparator(startPadding = 52.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable {
                            onDismiss()
                            onChooseFromGallery()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("visual_search_gallery_option"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.imageSearchFromGallery,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = strings.imageSearchFromGallerySubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
