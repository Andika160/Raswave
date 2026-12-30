package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream

/**
 * Memory-safe wallpaper storage, downsampled decoding (JPG/PNG/WebP/AVIF on supported Android),
 * and bounded LRU caches for gallery thumbnails and active Start Page rendering.
 *
 * - User custom wallpapers live under filesDir/wallpaper so app cache clearing never deletes them.
 * - Gallery thumbnails are capped to a 2 MB RGB_565 LruCache.
 * - Display bitmaps are bounded to 1 active entry and cleared on background/Deep Freeze/trimMemory.
 */
object WallpaperStore {
    private const val WALLPAPER_DIR = "wallpaper"
    const val DEFAULT_MAX_DIMENSION = 1280
    const val DEFAULT_THUMB_DIMENSION = 360

    // 2 MB KB-bounded LRU cache for gallery thumbnails (RGB_565 ~90-140 KB each)
    private val thumbnailCache: LruCache<String, Bitmap> by lazy {
        object : LruCache<String, Bitmap>(2048) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    // Single-slot LRU for the active Start Page / preview display bitmap (evicts previous immediately)
    private val displayLock = Any()
    private var activeDisplayKey: String = ""
    private var activeDisplayBitmap: Bitmap? = null

    fun calculateInSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Int {
        if (rawWidth <= 0 || rawHeight <= 0 || maxDimension <= 0) return 1
        NativeBridge.calcWallpaperSampleSize(rawWidth, rawHeight, maxDimension)?.let { return it }
        var sample = 1
        while ((rawWidth / sample) > maxDimension || (rawHeight / sample) > maxDimension) {
            sample *= 2
            if (sample >= 64) break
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
        // Invalidate caches referencing old custom file path
        evictCustomCaches()
        return targetFile.absolutePath
    }

    fun loadWallpaperBitmap(
        path: String,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Bitmap? {
        if (path.isBlank()) return null
        val cacheKey = "custom:$path:$maxDimension"
        getCachedDisplay(cacheKey)?.let { return it }

        val file = File(path)
        if (!file.exists() || !file.isFile) return null
        val bmp = decodeDownsampledFromFile(file, maxDimension) ?: return null
        return putCachedDisplay(cacheKey, bmp)
    }

    fun loadBuiltinWallpaperBitmap(
        context: Context,
        wallpaperId: String,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Bitmap? {
        val item = WallpaperCatalog.findById(wallpaperId) ?: return null
        val cacheKey = "builtin:${item.id}:$maxDimension"
        getCachedDisplay(cacheKey)?.let { return it }

        val bmp = decodeDownsampledFromAsset(context.applicationContext, item.assetPath, maxDimension) ?: return null
        return putCachedDisplay(cacheKey, bmp)
    }

    fun loadBuiltinThumbnail(
        context: Context,
        wallpaperId: String,
        maxDimension: Int = DEFAULT_THUMB_DIMENSION
    ): Bitmap? {
        val item = WallpaperCatalog.findById(wallpaperId) ?: return null
        val cacheKey = "thumb:builtin:${item.id}:$maxDimension"
        thumbnailCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val bmp = decodeDownsampledFromAsset(context.applicationContext, item.assetPath, maxDimension) ?: return null
        thumbnailCache.put(cacheKey, bmp)
        return bmp
    }

    fun loadCustomThumbnail(
        path: String,
        maxDimension: Int = DEFAULT_THUMB_DIMENSION
    ): Bitmap? {
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists() || !file.isFile) return null
        val cacheKey = "thumb:custom:$path:${file.lastModified()}:$maxDimension"
        thumbnailCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val bmp = decodeDownsampledFromFile(file, maxDimension) ?: return null
        thumbnailCache.put(cacheKey, bmp)
        return bmp
    }

    fun loadActiveWallpaperBitmap(
        context: Context,
        source: WallpaperSourceType,
        builtinId: String,
        customPath: String,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Bitmap? = when (source) {
        WallpaperSourceType.BUILTIN -> loadBuiltinWallpaperBitmap(context, builtinId, maxDimension)
        WallpaperSourceType.CUSTOM -> loadWallpaperBitmap(customPath, maxDimension)
        WallpaperSourceType.NONE -> {
            if (customPath.isNotBlank()) loadWallpaperBitmap(customPath, maxDimension) else null
        }
    }

    fun clearCustomWallpaper(context: Context, currentPath: String = "") {
        evictCustomCaches()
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

    fun clearThumbnailCache() {
        thumbnailCache.evictAll()
    }

    fun releaseActiveDisplayBitmap() {
        synchronized(displayLock) {
            activeDisplayKey = ""
            activeDisplayBitmap = null
        }
    }

    fun trimMemoryCaches(clearDisplay: Boolean = false) {
        thumbnailCache.evictAll()
        if (clearDisplay) {
            releaseActiveDisplayBitmap()
        }
    }

    fun estimatedRamCacheBytes(): Long {
        var total = thumbnailCache.size().toLong() * 1024L
        synchronized(displayLock) {
            val bmp = activeDisplayBitmap
            if (bmp != null && !bmp.isRecycled) {
                total += bmp.allocationByteCount.toLong()
            }
        }
        return total
    }

    private fun evictCustomCaches() {
        synchronized(displayLock) {
            if (activeDisplayKey.startsWith("custom:")) {
                activeDisplayKey = ""
                activeDisplayBitmap = null
            }
        }
        val snapshot = thumbnailCache.snapshot()
        snapshot.keys.forEach { key ->
            if (key.startsWith("thumb:custom:")) {
                thumbnailCache.remove(key)
            }
        }
    }

    private fun getCachedDisplay(key: String): Bitmap? = synchronized(displayLock) {
        val current = activeDisplayBitmap
        if (activeDisplayKey == key && current != null && !current.isRecycled) current else null
    }

    private fun putCachedDisplay(key: String, bitmap: Bitmap): Bitmap = synchronized(displayLock) {
        activeDisplayKey = key
        activeDisplayBitmap = bitmap
        bitmap
    }

    private fun decodeDownsampledFromFile(file: File, maxDimension: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(file)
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
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

    private fun decodeDownsampledFromAsset(
        context: Context,
        assetPath: String,
        maxDimension: Int
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(context.assets, assetPath)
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
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }.getOrNull()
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
