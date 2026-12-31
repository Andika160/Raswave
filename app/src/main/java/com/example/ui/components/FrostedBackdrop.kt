package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.core.WallpaperConfig
import com.example.core.WallpaperPosition
import com.example.core.WallpaperScaleMode
import com.example.core.WallpaperSourceType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared immutable-snapshot + layout-position frame for Start Page real-time frosted backdrop blur.
 * Uses a single ~160px downscaled blurred ImageBitmap (~90 KB RAM) only while Start Page is visible
 * in Frosted Blur mode — zero per-card bitmaps and zero recomposition during scrolling.
 */
data class FrostedBackdropState(
    val rootPosInRoot: Offset = Offset.Zero,
    val rootSize: IntSize = IntSize.Zero,
    val blurredWallpaper: ImageBitmap? = null,
    val wallpaperConfig: WallpaperConfig = WallpaperConfig.DEFAULT,
    val gradientTop: Color = Color.Transparent,
    val gradientMid: Color = Color.Transparent,
    val gradientBottom: Color = Color.Transparent,
    val glowPrimary: Color = Color.Transparent,
    val glowSecondary: Color = Color.Transparent,
    val isDark: Boolean = false
)

val LocalFrostedBackdrop = staticCompositionLocalOf<FrostedBackdropState?> { null }

/**
 * Builds a compact (~160px max edge, ~90 KB) smoothly blurred copy of [source] using a fast
 * 2-pass separable box blur. Safe on all Android API levels (24–37+).
 */
fun createBlurredBackdropImage(
    source: Bitmap,
    maxDimension: Int = 160,
    blurRadius: Int = 10
): ImageBitmap? {
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
    val maxSide = max(source.width, source.height)
    val scale = (maxDimension.toFloat() / maxSide.toFloat()).coerceAtMost(1f)
    val targetW = (source.width * scale).roundToInt().coerceIn(16, maxDimension)
    val targetH = (source.height * scale).roundToInt().coerceIn(16, maxDimension)

    val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
    val working = if (scaled.config == Bitmap.Config.ARGB_8888 && scaled.isMutable) {
        scaled
    } else {
        scaled.copy(Bitmap.Config.ARGB_8888, true).also {
            if (scaled !== source) scaled.recycle()
        }
    }

    val radius = blurRadius.coerceIn(2, min(targetW, targetH) / 2)
    if (radius >= 2) {
        val count = targetW * targetH
        val srcPixels = IntArray(count)
        val tmpPixels = IntArray(count)
        working.getPixels(srcPixels, 0, targetW, 0, 0, targetW, targetH)

        // Two separable passes approximate a Gaussian frosted glass blur with zero allocation churn
        boxBlurPass(srcPixels, tmpPixels, targetW, targetH, radius)
        boxBlurPass(tmpPixels, srcPixels, targetW, targetH, max(2, (radius * 0.85f).roundToInt()))

        working.setPixels(srcPixels, 0, targetW, 0, 0, targetW, targetH)
    }

    return working.asImageBitmap()
}

private fun boxBlurPass(
    src: IntArray,
    dst: IntArray,
    width: Int,
    height: Int,
    radius: Int
) {
    val horiz = IntArray(width * height)
    val window = radius * 2 + 1

    // Horizontal pass
    for (y in 0 until height) {
        val rowOffset = y * width
        var sumA = 0
        var sumR = 0
        var sumG = 0
        var sumB = 0
        for (i in -radius..radius) {
            val px = src[rowOffset + i.coerceIn(0, width - 1)]
            sumA += (px ushr 24) and 0xFF
            sumR += (px ushr 16) and 0xFF
            sumG += (px ushr 8) and 0xFF
            sumB += px and 0xFF
        }
        for (x in 0 until width) {
            horiz[rowOffset + x] =
                ((sumA / window) shl 24) or
                    ((sumR / window) shl 16) or
                    ((sumG / window) shl 8) or
                    (sumB / window)

            val removeX = (x - radius).coerceIn(0, width - 1)
            val addX = (x + radius + 1).coerceIn(0, width - 1)
            val oldPx = src[rowOffset + removeX]
            val newPx = src[rowOffset + addX]
            sumA += ((newPx ushr 24) and 0xFF) - ((oldPx ushr 24) and 0xFF)
            sumR += ((newPx ushr 16) and 0xFF) - ((oldPx ushr 16) and 0xFF)
            sumG += ((newPx ushr 8) and 0xFF) - ((oldPx ushr 8) and 0xFF)
            sumB += (newPx and 0xFF) - (oldPx and 0xFF)
        }
    }

    // Vertical pass
    for (x in 0 until width) {
        var sumA = 0
        var sumR = 0
        var sumG = 0
        var sumB = 0
        for (i in -radius..radius) {
            val py = horiz[i.coerceIn(0, height - 1) * width + x]
            sumA += (py ushr 24) and 0xFF
            sumR += (py ushr 16) and 0xFF
            sumG += (py ushr 8) and 0xFF
            sumB += py and 0xFF
        }
        for (y in 0 until height) {
            dst[y * width + x] =
                ((sumA / window) shl 24) or
                    ((sumR / window) shl 16) or
                    ((sumG / window) shl 8) or
                    (sumB / window)

            val removeY = (y - radius).coerceIn(0, height - 1)
            val addY = (y + radius + 1).coerceIn(0, height - 1)
            val oldPy = horiz[removeY * width + x]
            val newPy = horiz[addY * width + x]
            sumA += ((newPy ushr 24) and 0xFF) - ((oldPy ushr 24) and 0xFF)
            sumR += ((newPy ushr 16) and 0xFF) - ((oldPy ushr 16) and 0xFF)
            sumG += ((newPy ushr 8) and 0xFF) - ((oldPy ushr 8) and 0xFF)
            sumB += (newPy and 0xFF) - (oldPy and 0xFF)
        }
    }
}

/**
 * Renders an aligned blurred slice of the active Start Page backdrop (wallpaper or gradient),
 * followed by the translucent glass tint and specular sheen, strictly in the Draw phase so
 * scrolling triggers zero recompositions.
 */
@Composable
fun BoxScope.FrostedGlassBackdropLayer(
    palette: FrostedSurfacePalette,
    shape: Shape = RectangleShape,
    tintAlphaScale: Float = 1f
) {
    if (!palette.isFrosted) return
    val backdrop = LocalFrostedBackdrop.current
    val cardPosInRoot = remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .matchParentSize()
            .clip(shape)
            .onGloballyPositioned { coords ->
                val next = coords.positionInRoot()
                if ((next - cardPosInRoot.value).getDistanceSquared() > 0.25f) {
                    cardPosInRoot.value = next
                }
            }
            .drawBehind {
                if (backdrop != null && backdrop.rootSize.width > 0 && backdrop.rootSize.height > 0) {
                    val relX = cardPosInRoot.value.x - backdrop.rootPosInRoot.x
                    val relY = cardPosInRoot.value.y - backdrop.rootPosInRoot.y
                    val rootW = backdrop.rootSize.width.toFloat()
                    val rootH = backdrop.rootSize.height.toFloat()
                    val blurredImg = backdrop.blurredWallpaper
                    val cfg = backdrop.wallpaperConfig

                    if (blurredImg != null && cfg.source != WallpaperSourceType.NONE) {
                        val bmpW = blurredImg.width.toFloat().coerceAtLeast(1f)
                        val bmpH = blurredImg.height.toFloat().coerceAtLeast(1f)
                        val scale = when (cfg.scaleMode) {
                            WallpaperScaleMode.COVER -> max(rootW / bmpW, rootH / bmpH)
                            WallpaperScaleMode.CONTAIN -> min(rootW / bmpW, rootH / bmpH)
                        }
                        val dstW = bmpW * scale
                        val dstH = bmpH * scale
                        val dstX = when (cfg.position) {
                            WallpaperPosition.LEFT -> 0f
                            WallpaperPosition.RIGHT -> rootW - dstW
                            else -> (rootW - dstW) / 2f
                        }
                        val dstY = when (cfg.position) {
                            WallpaperPosition.TOP -> 0f
                            WallpaperPosition.BOTTOM -> rootH - dstH
                            else -> (rootH - dstH) / 2f
                        }
                        val factor = cfg.brightness.coerceIn(
                            WallpaperConfig.MIN_BRIGHTNESS,
                            WallpaperConfig.MAX_BRIGHTNESS
                        )
                        val brightnessFilter = if (abs(factor - 1f) < 0.01f) {
                            null
                        } else {
                            ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(factor, factor, factor, 1f) })
                        }
                        drawRect(color = Color(0xFF0A0E16))
                        drawImage(
                            image = blurredImg,
                            dstOffset = IntOffset((dstX - relX).roundToInt(), (dstY - relY).roundToInt()),
                            dstSize = IntSize(
                                dstW.roundToInt().coerceAtLeast(1),
                                dstH.roundToInt().coerceAtLeast(1)
                            ),
                            alpha = cfg.opacity.coerceIn(WallpaperConfig.MIN_OPACITY, WallpaperConfig.MAX_OPACITY),
                            colorFilter = brightnessFilter
                        )
                        val overlay = cfg.overlayDarkness.coerceIn(
                            WallpaperConfig.MIN_OVERLAY,
                            WallpaperConfig.MAX_OVERLAY
                        )
                        if (overlay > 0.01f) {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color(0xFF080B12).copy(alpha = (overlay * 1.15f).coerceIn(0f, 0.88f)),
                                        Color(0xFF080B12).copy(alpha = (overlay * 0.72f).coerceIn(0f, 0.78f)),
                                        Color(0xFF06090F).copy(alpha = (overlay * 1.35f).coerceIn(0f, 0.92f))
                                    ),
                                    startY = -relY,
                                    endY = rootH - relY
                                )
                            )
                        }
                    } else {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(backdrop.gradientTop, backdrop.gradientMid, backdrop.gradientBottom),
                                startY = -relY,
                                endY = rootH - relY
                            )
                        )
                        val topCenter = Offset(rootW * 0.85f - relX, rootH * 0.10f - relY)
                        val topRadius = max(rootW, rootH) * 0.56f
                        if (topRadius > 1f) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        backdrop.glowPrimary.copy(alpha = if (backdrop.isDark) 0.24f else 0.16f),
                                        Color.Transparent
                                    ),
                                    center = topCenter,
                                    radius = topRadius
                                ),
                                radius = topRadius,
                                center = topCenter
                            )
                        }
                    }
                }
                val tinted = if (tintAlphaScale in 0f..0.99f) {
                    palette.containerColor.copy(alpha = (palette.containerColor.alpha * tintAlphaScale).coerceIn(0f, 1f))
                } else {
                    palette.containerColor
                }
                drawRect(color = tinted)
                drawRect(brush = palette.sheenBrush)
            }
    )
}
