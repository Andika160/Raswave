package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.UiSurfaceStyle
import com.example.core.UrlSanitizer
import com.example.core.VisualCache
import com.example.ui.theme.LocalUiSurfaceStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class FrostedSurfacePalette(
    val containerColor: Color,
    val sheenBrush: Brush,
    val borderColor: Color,
    val borderWidth: Dp,
    val isFrosted: Boolean
)

fun frostedSurfacePalette(
    style: UiSurfaceStyle,
    colorScheme: ColorScheme,
    onWallpaper: Boolean = false,
    isWallpaperLight: Boolean = colorScheme.background.luminance() >= 0.5f,
    adaptToWallpaperBrightness: Boolean = false
): FrostedSurfacePalette {
    val isDarkTheme = colorScheme.background.luminance() < 0.5f
    if (style != UiSurfaceStyle.FROSTED) {
        return FrostedSurfacePalette(
            containerColor = if (onWallpaper) colorScheme.surface.copy(alpha = 0.90f) else colorScheme.surface,
            sheenBrush = Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent)),
            borderColor = colorScheme.outlineVariant,
            borderWidth = 0.5.dp,
            isFrosted = false
        )
    }

    val useLightGlass = if (onWallpaper && adaptToWallpaperBrightness) isWallpaperLight else !isDarkTheme
    return if (useLightGlass) {
        FrostedSurfacePalette(
            containerColor = if (onWallpaper) {
                Color.White.copy(alpha = 0.48f)
            } else {
                Color.White.copy(alpha = 0.84f)
            },
            sheenBrush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (onWallpaper) 0.28f else 0.36f),
                    Color(0xFFE6EEF9).copy(alpha = if (onWallpaper) 0.08f else 0.14f)
                )
            ),
            borderColor = if (onWallpaper) {
                Color.White.copy(alpha = 0.76f)
            } else {
                Color(0xFFB5C4DA).copy(alpha = 0.72f)
            },
            borderWidth = 0.85.dp,
            isFrosted = true
        )
    } else {
        FrostedSurfacePalette(
            containerColor = if (onWallpaper) {
                Color(0xFF101520).copy(alpha = 0.44f)
            } else {
                Color(0xFF1F2430).copy(alpha = 0.84f)
            },
            sheenBrush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (onWallpaper) 0.13f else 0.08f),
                    Color(0xFF0A0D14).copy(alpha = if (onWallpaper) 0.14f else 0.10f)
                )
            ),
            borderColor = Color.White.copy(alpha = if (onWallpaper) 0.26f else 0.16f),
            borderWidth = 0.8.dp,
            isFrosted = true
        )
    }
}

@Composable
fun BoxScope.FrostedSheenLayer(
    palette: FrostedSurfacePalette,
    shape: Shape = RectangleShape,
    tintAlphaScale: Float = 1f
) {
    FrostedGlassBackdropLayer(
        palette = palette,
        shape = shape,
        tintAlphaScale = tintAlphaScale
    )
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

fun formatTimeShort(epochMs: Long): String {
    if (epochMs <= 0L) return "Never"
    return SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(epochMs))
}

@Composable
fun TopScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    trailing: @Composable () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("header_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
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
            trailing()
        }
    }
}

/**
 * Apple iOS-style grouped inset section container.
 */
@Composable
fun InsetGroupedSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    onWallpaper: Boolean = false,
    isWallpaperLight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val uiStyle = LocalUiSurfaceStyle.current
    val palette = frostedSurfacePalette(
        style = uiStyle,
        colorScheme = MaterialTheme.colorScheme,
        onWallpaper = onWallpaper,
        isWallpaperLight = isWallpaperLight
    )
    Column(modifier = modifier.fillMaxWidth()) {
        if (!header.isNullOrBlank()) {
            Text(
                text = header.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, bottom = 6.dp)
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = if (palette.isFrosted) Color.Transparent else palette.containerColor,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(palette.borderWidth, palette.borderColor)
        ) {
            if (palette.isFrosted) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    FrostedSheenLayer(palette, RoundedCornerShape(16.dp))
                    Column(modifier = Modifier.fillMaxWidth()) {
                        content()
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    content()
                }
            }
        }
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp)
            )
        }
    }
}

@Composable
fun GroupedSeparator(startPadding: Dp = 16.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startPadding),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

@Composable
fun GroupedNavRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    valueText: String? = null,
    onClick: () -> Unit,
    testTag: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(iconTint.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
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
        if (!valueText.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
fun raswaveSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    checkedBorderColor = MaterialTheme.colorScheme.primary,
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline,
    disabledUncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
    disabledUncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
    disabledUncheckedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
)

@Composable
fun SettingToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    horizontalPadding: Dp = 16.dp,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = raswaveSwitchColors(),
            modifier = Modifier.testTag(testTag)
        )
    }
}

internal fun bundledSiteLogoRes(host: String): Int? {
    val clean = UrlSanitizer.normalizeHost(host)
    if (clean.isBlank()) return null
    return when {
        clean == "facebook.com" || clean.endsWith(".facebook.com") || clean == "fb.com" -> R.drawable.ic_site_facebook
        clean == "gemini.google.com" -> R.drawable.ic_site_gemini
        clean == "google.com" || clean.endsWith(".google.com") || clean == "google.co.id" -> R.drawable.ic_site_google
        clean == "instagram.com" || clean.endsWith(".instagram.com") -> R.drawable.ic_site_instagram
        clean == "youtube.com" || clean.endsWith(".youtube.com") || clean == "youtu.be" -> R.drawable.ic_site_youtube
        clean == "x.com" || clean.endsWith(".x.com") || clean == "twitter.com" || clean.endsWith(".twitter.com") -> R.drawable.ic_site_x
        clean == "chatgpt.com" || clean.endsWith(".chatgpt.com") || clean == "chat.openai.com" || clean == "openai.com" -> R.drawable.ic_site_chatgpt
        clean == "claude.ai" || clean.endsWith(".claude.ai") || clean == "anthropic.com" -> R.drawable.ic_site_claude
        clean == "duckduckgo.com" || clean.endsWith(".duckduckgo.com") -> R.drawable.ic_site_duckduckgo
        clean == "wikipedia.org" || clean.endsWith(".wikipedia.org") -> R.drawable.ic_site_wikipedia
        clean == "github.com" || clean.endsWith(".github.com") -> R.drawable.ic_site_github
        clean == "developer.mozilla.org" || clean == "mozilla.org" || clean.endsWith(".mozilla.org") -> R.drawable.ic_site_mdn
        clean == "news.ycombinator.com" || clean == "ycombinator.com" || clean.endsWith(".ycombinator.com") -> R.drawable.ic_site_hackernews
        clean == "rust-lang.org" || clean.endsWith(".rust-lang.org") -> R.drawable.ic_site_rust
        clean == "eff.org" || clean.endsWith(".eff.org") -> R.drawable.ic_site_eff
        clean == "search.brave.com" || clean == "brave.com" || clean.endsWith(".brave.com") -> R.drawable.ic_site_brave
        clean == "bing.com" || clean.endsWith(".bing.com") -> R.drawable.ic_site_bing
        clean == "startpage.com" || clean.endsWith(".startpage.com") -> R.drawable.ic_site_startpage
        clean == "yahoo.com" || clean.endsWith(".yahoo.com") -> R.drawable.ic_site_yahoo
        clean == "yandex.com" || clean.endsWith(".yandex.com") || clean == "yandex.ru" || clean.endsWith(".yandex.ru") -> R.drawable.ic_site_yandex
        else -> null
    }
}

fun hasBundledSiteLogo(host: String): Boolean = bundledSiteLogoRes(host) != null

/**
 * Displays the authentic bundled logo for popular preset sites, the real cached
 * website favicon for visited or added sites, or a calm Safari-style monogram tile.
 */
@Composable
fun FaviconBadge(
    host: String,
    label: String,
    size: Dp = 52.dp,
    cornerRadius: Dp = 14.dp,
    autoFetch: Boolean = true
) {
    val context = LocalContext.current
    val logoRes = remember(host) { bundledSiteLogoRes(host) }
    val faviconVersion by VisualCache.faviconVersion.collectAsStateWithLifecycle()
    val bitmap = remember(host, faviconVersion, logoRes) {
        if (logoRes == null) VisualCache.getFavicon(context, host) else null
    }
    val cleanHost = remember(host) { UrlSanitizer.normalizeHost(host) }

    LaunchedEffect(cleanHost, logoRes, autoFetch) {
        if (autoFetch && logoRes == null && cleanHost.contains('.')) {
            VisualCache.ensureFavicon(context, cleanHost)
        }
    }

    val monogram = remember(label, host) {
        val base = label.trim().ifBlank { host }
        base.take(1).uppercase(Locale.US)
    }

    Surface(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius)),
        shape = RoundedCornerShape(cornerRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            when {
                logoRes != null -> {
                    Image(
                        painter = painterResource(id = logoRes),
                        contentDescription = label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                bitmap != null -> {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(size * 0.7f)
                            .clip(RoundedCornerShape((cornerRadius * 0.55f).coerceAtLeast(4.dp)))
                    )
                }

                else -> {
                    Text(
                        text = monogram,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    InsetGroupedSection(
        modifier = modifier,
        header = title,
        footer = subtitle
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
    caption: String? = null
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (caption != null) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    icon: ImageVector? = null
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(12.dp)
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun EmptyStatePanel(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
