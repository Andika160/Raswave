package com.example.core

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

enum class HomeShortcutResult {
    REQUESTED,
    UNSUPPORTED_LAUNCHER,
    INVALID_URL,
    FAILED
}

/**
 * Helper to pin website shortcuts to the Android launcher using [ShortcutManagerCompat].
 * Reuses cached/fetched site favicons cleanly on a crisp adaptive background.
 */
object HomeShortcutHelper {
    const val EXTRA_FROM_HOME_SHORTCUT = "from_home_shortcut"

    fun normalizeShortcutTitle(rawTitle: String, url: String): String {
        val cleaned = rawTitle.trim().replace(Regex("\\s+"), " ")
        val candidate = if (cleaned.isNotBlank() && !cleaned.equals("New Tab", ignoreCase = true)) {
            cleaned
        } else {
            UrlSanitizer.extractHost(url).ifBlank { url.trim() }
        }
        return if (candidate.length > 32) {
            candidate.take(31).trimEnd() + "…"
        } else {
            candidate.ifBlank { "Raswave" }
        }
    }

    fun buildShortcutId(url: String): String {
        val normalized = url.trim().lowercase()
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        val hex = buildString(16) {
            for (i in 0 until 8) {
                append(String.format("%02x", digest[i]))
            }
        }
        return "site_$hex"
    }

    fun buildLaunchIntent(context: Context, safeUrl: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(safeUrl)
            putExtra(EXTRA_FROM_HOME_SHORTCUT, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    suspend fun requestPinSiteShortcut(
        context: Context,
        rawUrl: String,
        rawTitle: String
    ): HomeShortcutResult {
        val safeUrl = rawUrl.trim()
        if (!UrlSanitizer.isSafeWebUrl(safeUrl)) {
            return HomeShortcutResult.INVALID_URL
        }
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            return HomeShortcutResult.UNSUPPORTED_LAUNCHER
        }

        val label = normalizeShortcutTitle(rawTitle, safeUrl)
        val shortcutId = buildShortcutId(safeUrl)
        val iconCompat = withContext(Dispatchers.IO) {
            val host = UrlSanitizer.extractHost(safeUrl)
            val favicon = VisualCache.getFavicon(context, host)
                ?: runCatching { VisualCache.ensureFavicon(context, safeUrl) }.getOrNull()
            buildLauncherIcon(context, favicon)
        }

        return try {
            val shortcut = ShortcutInfoCompat.Builder(context, shortcutId)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(iconCompat)
                .setIntent(buildLaunchIntent(context, safeUrl))
                .build()
            val ok = ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
            if (ok) HomeShortcutResult.REQUESTED else HomeShortcutResult.FAILED
        } catch (_: Throwable) {
            HomeShortcutResult.FAILED
        }
    }

    private fun buildLauncherIcon(context: Context, favicon: Bitmap?): IconCompat {
        if (favicon == null || favicon.isRecycled) {
            return IconCompat.createWithResource(context, R.mipmap.ic_launcher)
        }
        return runCatching {
            val size = 128
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val corner = size * 0.24f
            canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), corner, corner, bgPaint)

            val pad = (size * 0.18f).toInt()
            val dest = Rect(pad, pad, size - pad, size - pad)
            val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(favicon, null, dest, imgPaint)
            IconCompat.createWithBitmap(out)
        }.getOrElse {
            IconCompat.createWithResource(context, R.mipmap.ic_launcher)
        }
    }
}
