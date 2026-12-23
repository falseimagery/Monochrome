package com.monochrome.launcher.icons

import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import com.monochrome.launcher.model.AppEntry
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Universal Adaptive Surface Monochrome Icon Engine.
 * Converts 100% of installed app icons into pure OLED black & white circular badges
 * and caches results in a bounded memory LRU + version-keyed disk cache.
 */
class MonochromeIconEngine(context: Context) {

    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)
    private val density = appContext.resources.displayMetrics.density
    private val iconSizePx = (ICON_SIZE_DP * density).toInt().coerceAtLeast(96)
    private val cacheDir = File(appContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val executor: ExecutorService = Executors.newFixedThreadPool(2) { runnable ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            runnable.run()
        }, "mono-icon-worker").apply { isDaemon = true }
    }

    private val memoryCache: LruCache<String, Bitmap> = run {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L / 14L).toInt().coerceIn(4096, 12288)
        object : LruCache<String, Bitmap>(maxKb) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount / 1024
        }
    }

    val placeholderBitmap: Bitmap by lazy { createAdaptiveSurfaceBase(iconSizePx) }

    fun getCached(entry: AppEntry): Bitmap? = memoryCache.get(cacheKey(entry))

    fun loadAsync(entry: AppEntry, onLoaded: (Bitmap) -> Unit) {
        val key = cacheKey(entry)
        memoryCache.get(key)?.let {
            onLoaded(it)
            return
        }
        executor.execute {
            val bitmap = loadOrGenerate(entry, key)
            mainHandler.post { onLoaded(bitmap) }
        }
    }

    fun clearObsoleteDiskCache(activeEntries: List<AppEntry>) {
        val validNames = activeEntries.map { "${diskFileName(cacheKey(it))}.png" }.toSet()
        executor.execute {
            cacheDir.listFiles()?.forEach { file ->
                if (file.name !in validNames) file.delete()
            }
        }
    }

    fun clearAllCachesSync() {
        memoryCache.evictAll()
        cacheDir.listFiles()?.forEach { it.delete() }
    }

    fun shutdown() {
        executor.shutdownNow()
    }

    private fun cacheKey(entry: AppEntry): String = "${entry.cacheKey}_$iconSizePx"

    private fun diskFileName(key: String): String =
        key.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    private fun loadOrGenerate(entry: AppEntry, key: String): Bitmap {
        memoryCache.get(key)?.let { return it }

        val diskFile = File(cacheDir, "${diskFileName(key)}.png")
        if (diskFile.exists()) {
            BitmapFactory.decodeFile(diskFile.absolutePath)?.let { decoded ->
                memoryCache.put(key, decoded)
                return decoded
            }
        }

        val rawDrawable = resolveRawIcon(entry)
        val generated = if (rawDrawable != null) {
            renderAdaptiveSurfaceIcon(rawDrawable, iconSizePx)
        } else {
            placeholderBitmap
        }

        memoryCache.put(key, generated)
        saveToDisk(diskFile, generated)
        return generated
    }

    private fun resolveRawIcon(entry: AppEntry): Drawable? {
        return try {
            val info = launcherApps.resolveActivity(
                android.content.Intent().setComponent(entry.componentName),
                entry.userHandle
            )
            info?.getBadgedIcon(appContext.resources.displayMetrics.densityDpi)
                ?: appContext.packageManager.getActivityIcon(entry.componentName)
        } catch (_: Throwable) {
            try {
                appContext.packageManager.getApplicationIcon(entry.packageName)
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun renderAdaptiveSurfaceIcon(sourceDrawable: Drawable, size: Int): Bitmap {
        val drawable = sourceDrawable.constantState?.newDrawable()?.mutate() ?: sourceDrawable
        val output = createAdaptiveSurfaceBase(size)
        val canvas = Canvas(output)

        // Tier 1: Native Android 13+ Adaptive Monochrome Layer
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && drawable is AdaptiveIconDrawable) {
            val monoLayer = drawable.monochrome
            if (monoLayer != null) {
                val glyph = rasterizeAdaptiveLayer(monoLayer, size)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
                }
                clipToInnerCircle(canvas, size, 0.90f) {
                    canvas.drawBitmap(glyph, 0f, 0f, paint)
                }
                glyph.recycle()
                drawSurfaceRim(canvas, size)
                return output
            }
        }

        // Tier 2: Adaptive Icon Foreground Extraction & Monochrome Normalization
        if (drawable is AdaptiveIconDrawable) {
            val fg = drawable.foreground
            if (fg != null) {
                val fgBitmap = rasterizeAdaptiveLayer(fg, size)
                val pixels = IntArray(size * size)
                fgBitmap.getPixels(pixels, 0, size, 0, 0, size, size)
                val strategy = MonochromePixelProcessor.processPixels(
                    pixels = pixels,
                    width = size,
                    height = size,
                    preferCutout = true
                )
                if (strategy != MonochromePixelProcessor.Strategy.EMPTY) {
                    fgBitmap.setPixels(pixels, 0, size, 0, 0, size, size)
                    val clipRatio = if (strategy == MonochromePixelProcessor.Strategy.FULL_BLEED_MONOCHROME) {
                        0.76f
                    } else {
                        0.90f
                    }
                    clipToInnerCircle(canvas, size, clipRatio) {
                        if (strategy == MonochromePixelProcessor.Strategy.FULL_BLEED_MONOCHROME) {
                            val inset = size * 0.12f
                            val dst = android.graphics.RectF(inset, inset, size - inset, size - inset)
                            canvas.drawBitmap(fgBitmap, null, dst, BITMAP_PAINT)
                        } else {
                            canvas.drawBitmap(fgBitmap, 0f, 0f, BITMAP_PAINT)
                        }
                    }
                    fgBitmap.recycle()
                    drawSurfaceRim(canvas, size)
                    return output
                }
                fgBitmap.recycle()
            }
        }

        // Tier 3: Legacy / Full-Bleed Universal Monochrome Normalization
        val innerSize = (size * 0.74f).toInt().coerceAtLeast(32)
        val rawBitmap = createBitmap(innerSize, innerSize)
        val rawCanvas = Canvas(rawBitmap)
        drawable.setBounds(0, 0, innerSize, innerSize)
        drawable.draw(rawCanvas)

        val pixels = IntArray(innerSize * innerSize)
        rawBitmap.getPixels(pixels, 0, innerSize, 0, 0, innerSize, innerSize)
        MonochromePixelProcessor.processPixels(
            pixels = pixels,
            width = innerSize,
            height = innerSize,
            preferCutout = false
        )
        rawBitmap.setPixels(pixels, 0, innerSize, 0, 0, innerSize, innerSize)

        val offset = (size - innerSize) * 0.5f
        clipToInnerCircle(canvas, size, 0.78f) {
            canvas.drawBitmap(rawBitmap, offset, offset, BITMAP_PAINT)
        }
        rawBitmap.recycle()
        drawSurfaceRim(canvas, size)
        return output
    }

    private fun rasterizeAdaptiveLayer(layer: Drawable, size: Int): Bitmap {
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        // AdaptiveIconDrawable layers live on a 108dp canvas with a 72dp visible viewport (1.5x scale).
        val expanded = (size * 1.46f).toInt()
        val offset = (size - expanded) / 2
        layer.setBounds(offset, offset, offset + expanded, offset + expanded)
        layer.draw(canvas)
        return bitmap
    }

    private fun createAdaptiveSurfaceBase(size: Int): Bitmap {
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val radius = size * 0.5f - density
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SURFACE_COLOR
            style = Paint.Style.FILL
        }
        canvas.drawCircle(size * 0.5f, size * 0.5f, radius, fillPaint)
        drawSurfaceRim(canvas, size)
        return bitmap
    }

    private fun drawSurfaceRim(canvas: Canvas, size: Int) {
        val strokeWidth = (1f * density).coerceAtLeast(1.5f)
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BORDER_COLOR
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
        }
        canvas.drawCircle(size * 0.5f, size * 0.5f, size * 0.5f - strokeWidth, rimPaint)
    }

    private inline fun clipToInnerCircle(
        canvas: Canvas,
        size: Int,
        diameterFraction: Float,
        block: () -> Unit
    ) {
        canvas.withSave {
            val path = Path().apply {
                addCircle(size * 0.5f, size * 0.5f, size * 0.5f * diameterFraction, Path.Direction.CW)
            }
            clipPath(path)
            block()
        }
    }

    private fun saveToDisk(file: File, bitmap: Bitmap) {
        try {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } catch (_: Throwable) {
            // Disk cache failure is non-fatal; memory cache remains valid.
        }
    }

    companion object {
        private const val ICON_SIZE_DP = 54f
        private const val SURFACE_COLOR = 0xFF141414.toInt()
        private const val BORDER_COLOR = 0xFF262626.toInt()
        private const val CACHE_DIR_NAME = "mono_icons_v1"

        private val BITMAP_PAINT = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }
}
