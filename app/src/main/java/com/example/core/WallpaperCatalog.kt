package com.example.core

import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale

enum class WallpaperSourceType {
    NONE,
    BUILTIN,
    CUSTOM
}

enum class WallpaperCategory {
    ALL,
    NATURE,
    ABSTRACT,
    NIGHT_SKY,
    MINIMAL,
    DARK_ART
}

enum class WallpaperScaleMode {
    COVER,
    CONTAIN;

    fun toContentScale(): ContentScale = when (this) {
        COVER -> ContentScale.Crop
        CONTAIN -> ContentScale.Fit
    }
}

enum class WallpaperPosition {
    CENTER,
    TOP,
    BOTTOM,
    LEFT,
    RIGHT;

    fun toAlignment(): Alignment = when (this) {
        CENTER -> Alignment.Center
        TOP -> Alignment.TopCenter
        BOTTOM -> Alignment.BottomCenter
        LEFT -> Alignment.CenterStart
        RIGHT -> Alignment.CenterEnd
    }
}

data class WallpaperItem(
    val id: String,
    val title: String,
    val category: WallpaperCategory,
    val assetPath: String,
    val accentHex: Long,
    val prefersDarkOverlay: Boolean = true
)

data class WallpaperConfig(
    val source: WallpaperSourceType = WallpaperSourceType.NONE,
    val builtinId: String = "",
    val blurDp: Float = 0f,
    val brightness: Float = 1.0f,
    val overlayDarkness: Float = 0.35f,
    val opacity: Float = 1.0f,
    val scaleMode: WallpaperScaleMode = WallpaperScaleMode.COVER,
    val position: WallpaperPosition = WallpaperPosition.CENTER
) {
    companion object {
        val DEFAULT = WallpaperConfig()
        const val MIN_BLUR_DP = 0f
        const val MAX_BLUR_DP = 24f
        const val MIN_BRIGHTNESS = 0.4f
        const val MAX_BRIGHTNESS = 1.6f
        const val MIN_OVERLAY = 0.0f
        const val MAX_OVERLAY = 0.8f
        const val MIN_OPACITY = 0.2f
        const val MAX_OPACITY = 1.0f
    }

    val isDefaultAdjustments: Boolean
        get() = blurDp <= 0.01f &&
            kotlin.math.abs(brightness - 1.0f) <= 0.01f &&
            kotlin.math.abs(overlayDarkness - 0.35f) <= 0.01f &&
            kotlin.math.abs(opacity - 1.0f) <= 0.01f &&
            scaleMode == WallpaperScaleMode.COVER &&
            position == WallpaperPosition.CENTER
}

/**
 * Built-in curated wallpaper catalog bundled under assets/wallpapers/ (~1.5 MB total).
 * All validation, clamping, and decode-budget decisions prefer the Rust core via NativeBridge
 * with identical Kotlin fallback semantics.
 */
object WallpaperCatalog {

    val items: List<WallpaperItem> = listOf(
        WallpaperItem(
            id = "mountain_lake_dawn",
            title = "Mountain Lake Dawn",
            category = WallpaperCategory.NATURE,
            assetPath = "wallpapers/mountain_lake_dawn.webp",
            accentHex = 0xFFE8A27A,
            prefersDarkOverlay = true
        ),
        WallpaperItem(
            id = "electric_blue_flow",
            title = "Electric Blue Flow",
            category = WallpaperCategory.ABSTRACT,
            assetPath = "wallpapers/electric_blue_flow.webp",
            accentHex = 0xFF1A8BFF,
            prefersDarkOverlay = true
        ),
        WallpaperItem(
            id = "blue_purple_waves",
            title = "Blue Purple Wave",
            category = WallpaperCategory.ABSTRACT,
            assetPath = "wallpapers/blue_purple_waves.webp",
            accentHex = 0xFF7B5CFF,
            prefersDarkOverlay = true
        ),
        WallpaperItem(
            id = "milky_way_lake",
            title = "Milky Way Lake",
            category = WallpaperCategory.NIGHT_SKY,
            assetPath = "wallpapers/milky_way_lake.webp",
            accentHex = 0xFF8B7AE8,
            prefersDarkOverlay = true
        ),
        WallpaperItem(
            id = "minimal_sunset",
            title = "Minimal Sunset",
            category = WallpaperCategory.MINIMAL,
            assetPath = "wallpapers/minimal_sunset.webp",
            accentHex = 0xFFF2C6A0,
            prefersDarkOverlay = true
        ),
        WallpaperItem(
            id = "cloudscape",
            title = "Cloudscape",
            category = WallpaperCategory.NATURE,
            assetPath = "wallpapers/cloudscape.webp",
            accentHex = 0xFF5FA2E3,
            prefersDarkOverlay = true
        ),
        WallpaperItem(
            id = "golden_abstract",
            title = "Golden Abstract",
            category = WallpaperCategory.ABSTRACT,
            assetPath = "wallpapers/golden_abstract.webp",
            accentHex = 0xFFE8B468,
            prefersDarkOverlay = true
        ),
        WallpaperItem(
            id = "ocean_sunset",
            title = "Ocean Sunset",
            category = WallpaperCategory.NATURE,
            assetPath = "wallpapers/ocean_sunset.webp",
            accentHex = 0xFFFF964F,
            prefersDarkOverlay = true
        ),
        WallpaperItem(
            id = "midnight_flower",
            title = "Midnight Flower",
            category = WallpaperCategory.DARK_ART,
            assetPath = "wallpapers/midnight_flower.webp",
            accentHex = 0xFF8EA5D8,
            prefersDarkOverlay = true
        ),
        WallpaperItem(
            id = "aurora_mountains",
            title = "Aurora Mountains",
            category = WallpaperCategory.NIGHT_SKY,
            assetPath = "wallpapers/aurora_mountains.webp",
            accentHex = 0xFF2BE0B8,
            prefersDarkOverlay = true
        )
    )

    private val byId: Map<String, WallpaperItem> = items.associateBy { it.id }

    fun findById(id: String): WallpaperItem? = byId[id.trim().lowercase()]

    fun filterByCategory(category: WallpaperCategory): List<WallpaperItem> =
        if (category == WallpaperCategory.ALL) items else items.filter { it.category == category }

    fun normalizeConfig(config: WallpaperConfig): WallpaperConfig {
        val native = NativeBridge.normalizeWallpaperConfig(
            sourceCode = config.source.name,
            builtinId = config.builtinId,
            blurDp = config.blurDp,
            brightness = config.brightness,
            overlayDarkness = config.overlayDarkness,
            opacity = config.opacity,
            scaleCode = config.scaleMode.name,
            positionCode = config.position.name
        )
        if (native != null) {
            return WallpaperConfig(
                source = runCatching { WallpaperSourceType.valueOf(native.sourceCode) }.getOrDefault(WallpaperSourceType.NONE),
                builtinId = native.builtinId,
                blurDp = native.blurDp,
                brightness = native.brightness,
                overlayDarkness = native.overlayDarkness,
                opacity = native.opacity,
                scaleMode = runCatching { WallpaperScaleMode.valueOf(native.scaleCode) }.getOrDefault(WallpaperScaleMode.COVER),
                position = runCatching { WallpaperPosition.valueOf(native.positionCode) }.getOrDefault(WallpaperPosition.CENTER)
            )
        }
        return normalizeConfigFallback(config)
    }

    internal fun normalizeConfigFallback(config: WallpaperConfig): WallpaperConfig {
        val cleanId = config.builtinId.trim().lowercase()
        val validId = if (byId.containsKey(cleanId)) cleanId else ""
        val resolvedSource = if (config.source == WallpaperSourceType.BUILTIN && validId.isEmpty()) {
            WallpaperSourceType.NONE
        } else {
            config.source
        }
        return WallpaperConfig(
            source = resolvedSource,
            builtinId = validId,
            blurDp = if (config.blurDp.isFinite()) config.blurDp.coerceIn(WallpaperConfig.MIN_BLUR_DP, WallpaperConfig.MAX_BLUR_DP) else 0f,
            brightness = if (config.brightness.isFinite()) config.brightness.coerceIn(WallpaperConfig.MIN_BRIGHTNESS, WallpaperConfig.MAX_BRIGHTNESS) else 1.0f,
            overlayDarkness = if (config.overlayDarkness.isFinite()) config.overlayDarkness.coerceIn(WallpaperConfig.MIN_OVERLAY, WallpaperConfig.MAX_OVERLAY) else 0.35f,
            opacity = if (config.opacity.isFinite()) config.opacity.coerceIn(WallpaperConfig.MIN_OPACITY, WallpaperConfig.MAX_OPACITY) else 1.0f,
            scaleMode = config.scaleMode,
            position = config.position
        )
    }

    fun recommendMaxDimension(screenLongestPx: Int, isThumbnail: Boolean, lowRamMode: Boolean): Int {
        NativeBridge.recommendWallpaperMaxDim(screenLongestPx, isThumbnail, lowRamMode)?.let { return it }
        if (isThumbnail) return if (lowRamMode) 280 else 360
        val cap = if (lowRamMode) 1080 else 1440
        return screenLongestPx.coerceIn(512, cap)
    }

    fun extractConfig(settings: BrowserSettings): WallpaperConfig {
        val effectiveSource = when {
            settings.wallpaperSource == WallpaperSourceType.CUSTOM && settings.customWallpaperPath.isNotBlank() -> WallpaperSourceType.CUSTOM
            settings.wallpaperSource == WallpaperSourceType.BUILTIN && findById(settings.builtinWallpaperId) != null -> WallpaperSourceType.BUILTIN
            settings.customWallpaperPath.isNotBlank() -> WallpaperSourceType.CUSTOM
            else -> WallpaperSourceType.NONE
        }
        return normalizeConfig(
            WallpaperConfig(
                source = effectiveSource,
                builtinId = settings.builtinWallpaperId,
                blurDp = settings.wallpaperBlurDp,
                brightness = settings.wallpaperBrightness,
                overlayDarkness = settings.wallpaperOverlayDarkness,
                opacity = settings.wallpaperOpacity,
                scaleMode = settings.wallpaperScaleMode,
                position = settings.wallpaperPosition
            )
        )
    }
}
