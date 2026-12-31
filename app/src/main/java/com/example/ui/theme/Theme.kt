package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.core.UiSurfaceStyle

val LocalUiSurfaceStyle = staticCompositionLocalOf { UiSurfaceStyle.STANDARD }

private val DarkColorScheme = darkColorScheme(
    primary = RustBlueDark,
    onPrimary = OnRustBlue,
    primaryContainer = RustBlueContainerDark,
    onPrimaryContainer = RustBlueDark,
    secondary = ShieldGreenDark,
    onSecondary = SafariDarkBg,
    secondaryContainer = ShieldGreenBgDark,
    onSecondaryContainer = ShieldGreenDark,
    tertiary = PrivateAccentDark,
    onTertiary = SafariDarkBg,
    tertiaryContainer = PrivatePillDark,
    onTertiaryContainer = PrivateAccentDark,
    background = SafariDarkBg,
    onBackground = SafariDarkTextPrimary,
    surface = SafariDarkSurface,
    onSurface = SafariDarkTextPrimary,
    surfaceVariant = SafariDarkSurfaceVariant,
    onSurfaceVariant = SafariDarkTextSecondary,
    surfaceContainerLowest = SafariDarkBg,
    surfaceContainerLow = SafariDarkSurface,
    surfaceContainer = SafariDarkSurfaceVariant,
    surfaceContainerHigh = SafariDarkSurfaceHigh,
    surfaceContainerHighest = SafariDarkSurfaceVariant,
    outline = SafariDarkOutline,
    outlineVariant = SafariDarkSeparator,
    error = ThreatRedDark,
    onError = SafariDarkBg,
    errorContainer = ThreatRedBgDark,
    onErrorContainer = ThreatRedDark
)

private val LightColorScheme = lightColorScheme(
    primary = RustBlueLight,
    onPrimary = OnRustBlue,
    primaryContainer = RustBlueContainerLight,
    onPrimaryContainer = RustBlueLight,
    secondary = ShieldGreenLight,
    onSecondary = SafariLightSurface,
    secondaryContainer = ShieldGreenBgLight,
    onSecondaryContainer = ShieldGreenLight,
    tertiary = PrivateAccentLight,
    onTertiary = SafariLightSurface,
    tertiaryContainer = PrivatePillLight,
    onTertiaryContainer = PrivateAccentLight,
    background = SafariLightBg,
    onBackground = SafariLightTextPrimary,
    surface = SafariLightSurface,
    onSurface = SafariLightTextPrimary,
    surfaceVariant = SafariLightSurfaceVariant,
    onSurfaceVariant = SafariLightTextSecondary,
    surfaceContainerLowest = SafariLightSurface,
    surfaceContainerLow = SafariLightBg,
    surfaceContainer = SafariLightSurfaceVariant,
    surfaceContainerHigh = SafariLightSurfaceHigh,
    surfaceContainerHighest = SafariLightSurfaceHigh,
    outline = SafariLightOutline,
    outlineVariant = SafariLightSeparator,
    error = ThreatRedLight,
    onError = SafariLightSurface,
    errorContainer = ThreatRedBgLight,
    onErrorContainer = ThreatRedLight
)

val RustLightShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun RustLightTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    uiSurfaceStyle: UiSurfaceStyle = UiSurfaceStyle.STANDARD,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    CompositionLocalProvider(LocalUiSurfaceStyle provides uiSurfaceStyle) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RustLightTypography,
            shapes = RustLightShapes,
            content = content
        )
    }
}
