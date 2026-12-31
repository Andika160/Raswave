package com.example.core

import android.graphics.Bitmap
import android.graphics.Color
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class ClockDisplay(
    val timeText: String,
    val dateText: String,
    val epochMinute: Long,
    val dayKey: Int
)

/**
 * Pure, API 24+ compatible clock and date formatter for the Raswave New Page.
 * Uses local device time and timezone without network access.
 */
object StartPageClockFormatter {

    fun localeFor(language: AppLanguage): Locale = when (language) {
        AppLanguage.INDONESIAN -> Locale("id", "ID")
        AppLanguage.ENGLISH -> Locale.ENGLISH
    }

    fun format(
        timeMillis: Long,
        language: AppLanguage,
        timeZone: TimeZone = TimeZone.getDefault()
    ): ClockDisplay {
        val locale = localeFor(language)
        val cal = Calendar.getInstance(timeZone, locale).apply {
            this.timeInMillis = timeMillis
        }
        val timeFmt = SimpleDateFormat("HH:mm", locale).apply {
            this.timeZone = timeZone
        }
        val dateFmt = SimpleDateFormat("EEEE, d MMMM yyyy", locale).apply {
            this.timeZone = timeZone
        }
        val rawDate = dateFmt.format(cal.time)
        val formattedDate = rawDate.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
        }
        val dayKey = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        return ClockDisplay(
            timeText = timeFmt.format(cal.time),
            dateText = formattedDate,
            epochMinute = timeMillis / 60_000L,
            dayKey = dayKey
        )
    }

    /**
     * Estimates perceived luminance (0f = pure black, 1f = pure white) of the upper region
     * of a wallpaper bitmap where the clock, date, and search bar sit.
     * Accounts for brightness, black overlay darkness, and wallpaper opacity over theme background.
     */
    fun estimateTopRegionLuminance(
        bitmap: Bitmap,
        brightness: Float,
        overlayDarkness: Float,
        opacity: Float,
        baseBackgroundLuminance: Float
    ): Float {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return baseBackgroundLuminance
        }
        val cols = 12
        val rows = 8
        val sampleMaxY = (bitmap.height * 0.42f).toInt().coerceAtLeast(1)
        val brightFactor = brightness.coerceIn(0.4f, 1.5f)
        val overlayAlpha = overlayDarkness.coerceIn(0f, 0.85f)
        val imgAlpha = opacity.coerceIn(0.1f, 1f)

        var sum = 0f
        var count = 0
        for (ry in 0 until rows) {
            val y = ((ry + 0.5f) / rows * sampleMaxY).toInt().coerceIn(0, bitmap.height - 1)
            for (rx in 0 until cols) {
                val x = ((rx + 0.5f) / cols * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
                val px = bitmap.getPixel(x, y)
                val r = ((Color.red(px) / 255f) * brightFactor).coerceIn(0f, 1f)
                val g = ((Color.green(px) / 255f) * brightFactor).coerceIn(0f, 1f)
                val b = ((Color.blue(px) / 255f) * brightFactor).coerceIn(0f, 1f)
                val rawLum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val afterOverlay = rawLum * (1f - overlayAlpha)
                val composited = afterOverlay * imgAlpha + baseBackgroundLuminance * (1f - imgAlpha)
                sum += composited
                count++
            }
        }
        return if (count == 0) baseBackgroundLuminance else (sum / count).coerceIn(0f, 1f)
    }

    fun isLightBackdrop(luminance: Float): Boolean = luminance > 0.56f
}
