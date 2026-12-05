package com.widgetfy

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Matches a widget's size to the region the user selected.
 *
 * A widget's frame belongs to its host. There is no public API for a provider to resize
 * one, so [requestSizeForRegion] can only ask: hosts that honour the request resize the
 * widget to the selection, the rest keep whatever size the user gave it and the capture
 * is stretched to fill that instead.
 *
 * The chrome the widget layout adds around the image — the frame padding and the
 * optional title row — is accounted for, so it is the image area, not the frame, that
 * ends up the size of the selection.
 */
object WidgetSizing {

    private const val TAG = "WidgetfySizing"

    /** Root padding of `widget_webclip.xml`, per side, in dp. */
    const val FRAME_PADDING_DP = 6

    /** Height the single-line 11sp title row takes when a title is set, in dp. */
    const val TITLE_ROW_DP = 16

    /** Never ask for less than this, in dp. Matches `minResizeWidth`/`minResizeHeight`. */
    private const val MIN_REQUEST_DP = 70

    /**
     * Largest size the image can be drawn at inside the widget's frame, in pixels.
     *
     * This is what a capture is rendered and stretched to, so a widget whose frame
     * matches the selection ends up showing it without distortion.
     */
    fun imageAreaPx(context: Context, appWidgetId: Int, hasTitle: Boolean): Pair<Int, Int> {
        val (frameWidth, frameHeight) = WidgetBitmaps.maxSizePx(context, appWidgetId)
        val density = context.resources.displayMetrics.density
        val padding = (2 * FRAME_PADDING_DP * density).roundToInt()
        val title = if (hasTitle) (TITLE_ROW_DP * density).roundToInt() else 0
        return Pair(
            max(1, frameWidth - padding),
            max(1, frameHeight - padding - title)
        )
    }

    /**
     * Asks the host for a frame whose image area is [region] at the size the capture
     * renders it.
     *
     * [region] is in the page's document pixels and [pageScale] is the scale the page is
     * rendered at without the user's zoom, in pixels per document pixel — the same scale
     * the capture draws at. Together they turn the region into a size on screen; a
     * zoomed selection is sized by the unzoomed page, not by how far it was magnified.
     */
    fun requestSizeForRegion(
        context: Context,
        appWidgetId: Int,
        region: Rect,
        hasTitle: Boolean,
        pageScale: Float
    ) {
        val density = context.resources.displayMetrics.density
        if (density <= 0f || pageScale <= 0f) return

        val regionWidthDp = region.width() * pageScale / density
        val regionHeightDp = region.height() * pageScale / density
        if (regionWidthDp <= 0f || regionHeightDp <= 0f) return

        var widthDp = regionWidthDp + 2 * FRAME_PADDING_DP
        var heightDp = regionHeightDp + 2 * FRAME_PADDING_DP + if (hasTitle) TITLE_ROW_DP else 0

        // A region taller than the screen cannot be a widget, so both sides shrink by
        // the same factor and the selection keeps its proportions.
        val (displayWidthDp, displayHeightDp) = displaySizeDp(context)
        val fit = min(1f, min(displayWidthDp / widthDp, displayHeightDp / heightDp))
        widthDp *= fit
        heightDp *= fit

        val width = widthDp.roundToInt().coerceAtLeast(MIN_REQUEST_DP)
        val height = heightDp.roundToInt().coerceAtLeast(MIN_REQUEST_DP)

        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
        }

        try {
            AppWidgetManager.getInstance(context).updateAppWidgetOptions(appWidgetId, options)
            Log.i(TAG, "Requested ${width}x${height}dp for widget $appWidgetId")
        } catch (t: Throwable) {
            Log.w(TAG, "Could not request a size for widget $appWidgetId", t)
        }
    }

    /** Size of the active display in dp, used to bound a size request. */
    private fun displaySizeDp(context: Context): Pair<Float, Float> {
        val density = context.resources.displayMetrics.density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowManager = context.getSystemService(WindowManager::class.java)
            if (windowManager != null) {
                // displayMetrics can report an inactive display on foldables.
                val bounds = windowManager.currentWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return Pair(bounds.width() / density, bounds.height() / density)
                }
            }
        }
        val metrics = context.resources.displayMetrics
        return Pair(
            max(1f, metrics.widthPixels / density),
            max(1f, metrics.heightPixels / density)
        )
    }
}
