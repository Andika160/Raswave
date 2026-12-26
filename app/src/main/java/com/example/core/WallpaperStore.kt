package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileOutputStream

/**
 * Memory-safe storage and downsampled decoding for custom Start Page wallpapers.
 * Stores optimized JPEGs under filesDir/wallpaper so app cache clearing never deletes user wallpapers.
 */
object WallpaperStore {
    private const val WALLPAPER_DIR = "wallpaper"
    const val DEFAULT_MAX_DIMENSION = 1280

    fun calculateInSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Int {
        if (rawWidth <= 0 || rawHeight <= 0 || maxDimension <= 0) return 1
        var sample = 1
        while ((rawWidth / sample) > maxDimension || (rawHeight / sample) > maxDimension) {
            sample *= 2
        }
        return sample
    }

    fun calculateTargetDimensions(
        rawWidth: Int,
        rawHeight: Int,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Pair<Int, Int> {
        if (rawWidth <= 0 || rawHeight <= 0 || maxDimension <= 0) return 1 to 1
        val longest = maxOf(rawWidth, rawHeight)
        if (longest <= maxDimension) return rawWidth to rawHeight
        val scale = maxDimension.toFloat() / longest.toFloat()
        val w = (rawWidth * scale).toInt().coerceAtLeast(1)
        val h = (rawHeight * scale).toInt().coerceAtLeast(1)
        return w to h
    }

    fun saveCustomWallpaper(
        context: Context,
        sourceUri: Uri,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): String? {
        val appContext = context.applicationContext
        val decoded = decodeDownsampledFromUri(appContext, sourceUri, maxDimension) ?: return null
        val dir = File(appContext.filesDir, WALLPAPER_DIR).apply { mkdirs() }
        val targetFile = File(dir, "start_bg_${System.currentTimeMillis()}.jpg")

        val saved = runCatching {
            FileOutputStream(targetFile).use { out ->
                decoded.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            dir.listFiles()?.forEach { old ->
                if (old.isFile && old.name != targetFile.name) {
                    old.delete()
                }
            }
            true
        }.getOrDefault(false)

        if (!decoded.isRecycled) {
            decoded.recycle()
        }
        if (!saved) {
            targetFile.delete()
            return null
        }
        return targetFile.absolutePath
    }

    fun loadWallpaperBitmap(
        path: String,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Bitmap? {
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

    fun clearCustomWallpaper(context: Context, currentPath: String = "") {
        runCatching {
            if (currentPath.isNotBlank()) {
                File(currentPath).takeIf { it.exists() && it.isFile }?.delete()
            }
            val dir = File(context.applicationContext.filesDir, WALLPAPER_DIR)
            if (dir.exists() && dir.isDirectory) {
                dir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private fun decodeDownsampledFromUri(
        context: Context,
        uri: Uri,
        maxDimension: Int
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setMemorySizePolicy(ImageDecoder.MEMORY_POLICY_LOW_RAM)
                    val (w, h) = calculateTargetDimensions(info.size.width, info.size.height, maxDimension)
                    decoder.setTargetSize(w, h)
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }.getOrNull()
    }
}
