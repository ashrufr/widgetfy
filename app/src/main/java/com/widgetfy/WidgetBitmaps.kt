package com.widgetfy

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Keeps widget bitmaps inside the RemoteViews memory ceiling.
 *
 * Android 17 (API 37) enforces this limit for apps that target it: `system_server`
 * adds up the image data carried by a `RemoteViews` payload and throws
 * `IllegalArgumentException` when it exceeds `6 * displayWidth * displayHeight`
 * bytes. Apps targeting API 36 or lower only got a log warning, so an oversized
 * capture used to fail silently.
 *
 * Everything here is about producing a bitmap that is no larger than the widget can
 * actually display, so the payload never approaches the ceiling.
 */
object WidgetBitmaps {

    /** Used when the active window bounds cannot be read. */
    private const val FALLBACK_CEILING_BYTES = 15_000_000L

    /**
     * Share of the system ceiling a single widget bitmap may use. The ceiling covers
     * every image in the payload across all size buckets, and the widget host can
     * still hold the previous payload, so we stay well clear of the edge.
     */
    private const val BUDGET_FRACTION = 0.4

    /** Widget size used when the host has not reported options yet. */
    private const val FALLBACK_SIZE_DP = 320

    /** The system ceiling: `6 * width * height` for the active display configuration. */
    fun memoryCeilingBytes(context: Context): Long {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowManager = context.getSystemService(WindowManager::class.java)
            if (windowManager != null) {
                // displayMetrics can report an inactive display on foldables.
                val bounds = windowManager.currentWindowMetrics.bounds
                val bytes = 6L * bounds.width().toLong() * bounds.height().toLong()
                if (bytes > 0L) return bytes
            }
        }
        val metrics = context.resources.displayMetrics
        val bytes = 6L * metrics.widthPixels.toLong() * metrics.heightPixels.toLong()
        return if (bytes > 0L) bytes else FALLBACK_CEILING_BYTES
    }

    fun budgetBytes(context: Context): Long =
        (memoryCeilingBytes(context) * BUDGET_FRACTION).toLong().coerceAtLeast(1L)

    /** Largest on-screen size the widget can be drawn at, in pixels. */
    fun maxSizePx(context: Context, appWidgetId: Int): Pair<Int, Int> {
        val density = context.resources.displayMetrics.density
        val options: Bundle? = try {
            AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)
        } catch (t: Throwable) {
            null
        }

        fun dpToPx(key: String): Int {
            val dp = options?.getInt(key, 0) ?: 0
            return if (dp > 0) (dp * density).roundToInt() else 0
        }

        var width = dpToPx(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        if (width <= 0) width = dpToPx(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        var height = dpToPx(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        if (height <= 0) height = dpToPx(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)

        // Only fall back when the host reported nothing at all. Using the fallback as a
        // floor would make a small widget capture far more pixels than it can display.
        val fallback = (FALLBACK_SIZE_DP * density).roundToInt()
        return Pair(
            if (width > 0) width else fallback,
            if (height > 0) height else fallback
        )
    }

    /**
     * Decodes a saved capture straight to roughly the size the widget displays, so a
     * large PNG on disk never becomes a large bitmap in memory.
     */
    fun decodeForWidget(file: File, maxWidth: Int, maxHeight: Int, budgetBytes: Long): Bitmap? {
        if (!file.exists()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxWidth, maxHeight)
                // Captures are opaque, so 2 bytes per pixel costs nothing visually.
                // BitmapFactory falls back to ARGB_8888 if the image does have alpha.
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
            fit(decoded, maxWidth, maxHeight, budgetBytes)
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Shrinks [source] so it fits the widget and the memory budget. Never upscales.
     *
     * Returns [source] itself when it already fits; otherwise a new, smaller bitmap.
     * The source is deliberately not recycled so callers cannot trip over a
     * use-after-recycle while the widget host still references the payload.
     */
    fun fit(source: Bitmap, maxWidth: Int, maxHeight: Int, budgetBytes: Long): Bitmap {
        if (source.width <= 0 || source.height <= 0) return source

        val bytesPerPixel = if (source.config == Bitmap.Config.RGB_565) 2L else 4L
        val maxPixels = (budgetBytes / bytesPerPixel).coerceAtLeast(1L).toDouble()
        val pixels = source.width.toDouble() * source.height.toDouble()

        var scale = minOf(
            1f,
            maxWidth.toFloat() / source.width.toFloat(),
            maxHeight.toFloat() / source.height.toFloat()
        )
        if (pixels * scale * scale > maxPixels) {
            scale = minOf(scale, sqrt(maxPixels / pixels).toFloat())
        }
        if (scale >= 0.999f) return source

        val width = max(1, (source.width * scale).roundToInt())
        val height = max(1, (source.height * scale).roundToInt())
        return try {
            Bitmap.createScaledBitmap(source, width, height, true)
        } catch (t: Throwable) {
            source
        }
    }

    /** Largest power-of-two downsample that still covers the target size. */
    private fun sampleSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Int {
        var sample = 1
        if (height > maxHeight || width > maxWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / sample >= maxHeight && halfWidth / sample >= maxWidth) {
                sample *= 2
            }
        }
        return sample
    }
}
