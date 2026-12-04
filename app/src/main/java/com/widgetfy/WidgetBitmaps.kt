package com.widgetfy

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How a widget's captured image should be presented. */
data class WidgetAppearance(
    val invertColors: Boolean = false,
    /** Replace the page's own background with [backgroundColor]. */
    val overrideBackground: Boolean = false,
    /** Replacement colour; may be fully transparent. */
    val backgroundColor: Int = Color.TRANSPARENT
)

/**
 * Keeps widget bitmaps inside the RemoteViews memory ceiling, and applies the
 * widget's appearance settings.
 *
 * Android 17 (API 37) enforces the memory limit for apps that target it:
 * `system_server` adds up the image data carried by a `RemoteViews` payload and
 * throws `IllegalArgumentException` when it exceeds `6 * displayWidth *
 * displayHeight` bytes. Apps targeting API 36 or lower only got a log warning.
 *
 * Appearance is applied here, at render time, rather than when the capture is
 * saved. That keeps the stored capture faithful to the page and makes changing a
 * setting take effect immediately, without a new capture.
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

    /**
     * How far a pixel may differ from the detected background colour and still be
     * treated as background. Small enough not to eat anti-aliased text edges, large
     * enough to absorb the banding a page background often has.
     */
    private const val KEY_TOLERANCE = 10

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
     * large PNG on disk never becomes a large bitmap in memory, then applies
     * [appearance].
     */
    fun decodeForWidget(
        file: File,
        maxWidth: Int,
        maxHeight: Int,
        budgetBytes: Long,
        appearance: WidgetAppearance
    ): Bitmap? {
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
            prepare(decoded, maxWidth, maxHeight, budgetBytes, appearance)
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Fits [source] to the widget and applies [appearance].
     *
     * Returns [source] itself when nothing needs changing; otherwise a new bitmap.
     * The source is deliberately not recycled so callers cannot trip over a
     * use-after-recycle while the widget host still references the payload.
     */
    fun prepare(
        source: Bitmap,
        maxWidth: Int,
        maxHeight: Int,
        budgetBytes: Long,
        appearance: WidgetAppearance
    ): Bitmap {
        if (source.width <= 0 || source.height <= 0) return source

        val transform = appearance.invertColors || appearance.overrideBackground
        val needsAlpha = appearance.overrideBackground &&
            Color.alpha(appearance.backgroundColor) < 255

        // Anything that rewrites pixels needs a full alpha channel: an RGB_565
        // destination cannot hold transparency, and a colour filter on one clamps.
        val targetConfig = if (transform || needsAlpha) {
            Bitmap.Config.ARGB_8888
        } else {
            Bitmap.Config.RGB_565
        }
        val bytesPerPixel = if (targetConfig == Bitmap.Config.RGB_565) 2L else 4L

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

        val width = max(1, (source.width * scale).roundToInt())
        val height = max(1, (source.height * scale).roundToInt())
        if (scale >= 0.999f && !transform) return source

        return try {
            val target = Bitmap.createBitmap(width, height, targetConfig)
            val canvas = Canvas(target)
            // Plain downscale only. Both transformations are done per pixel below,
            // which keeps the result predictable and lets them share one pass.
            canvas.drawBitmap(source, null, Rect(0, 0, width, height), null)
            if (transform) applyAppearance(target, appearance)
            target
        } catch (t: Throwable) {
            source
        }
    }

    /**
     * Rewrites the pixels of an already-scaled bitmap.
     *
     * The background is keyed out first, on the page's own colours, so the user's
     * replacement is not itself inverted. Everything left is then inverted if asked
     * for, leaving alpha untouched so a transparent background stays transparent.
     */
    private fun applyAppearance(bitmap: Bitmap, appearance: WidgetAppearance) {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return

        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val key = if (appearance.overrideBackground) dominantColor(pixels) else 0
        val keyR = Color.red(key)
        val keyG = Color.green(key)
        val keyB = Color.blue(key)
        val replacement = appearance.backgroundColor
        val invert = appearance.invertColors

        for (i in pixels.indices) {
            val p = pixels[i]
            if (appearance.overrideBackground && Color.alpha(p) != 0) {
                if (abs(Color.red(p) - keyR) <= KEY_TOLERANCE &&
                    abs(Color.green(p) - keyG) <= KEY_TOLERANCE &&
                    abs(Color.blue(p) - keyB) <= KEY_TOLERANCE
                ) {
                    pixels[i] = replacement
                    continue
                }
            }
            if (invert) {
                pixels[i] = Color.argb(
                    Color.alpha(p),
                    255 - Color.red(p),
                    255 - Color.green(p),
                    255 - Color.blue(p)
                )
            }
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    /**
     * Most frequent colour, found through a quantised histogram so a photographic
     * page cannot blow up memory. Buckets are 5 bits per channel.
     */
    private fun dominantColor(pixels: IntArray): Int {
        val buckets = IntArray(1 shl 15)
        var best = 0
        var bestCount = 0
        for (p in pixels) {
            if (Color.alpha(p) == 0) continue
            val index = bucketOf(p)
            val count = ++buckets[index]
            if (count > bestCount) {
                bestCount = count
                best = index
            }
        }
        if (bestCount == 0) return Color.WHITE

        // Average the real colours in the winning bucket for an accurate key.
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var n = 0L
        for (p in pixels) {
            if (Color.alpha(p) == 0) continue
            if (bucketOf(p) == best) {
                sumR += Color.red(p)
                sumG += Color.green(p)
                sumB += Color.blue(p)
                n++
            }
        }
        if (n == 0L) return Color.WHITE
        return Color.rgb((sumR / n).toInt(), (sumG / n).toInt(), (sumB / n).toInt())
    }

    private fun bucketOf(color: Int): Int =
        ((Color.red(color) shr 3) shl 10) or
            ((Color.green(color) shr 3) shl 5) or
            (Color.blue(color) shr 3)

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
