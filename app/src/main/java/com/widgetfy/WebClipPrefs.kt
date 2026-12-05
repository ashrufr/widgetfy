package com.widgetfy

import android.content.Context
import android.graphics.Rect

/** Per-widget settings for a webpage-region widget, keyed by appWidgetId. */
data class WebClipPrefs(
    val url: String = "",
    val region: Rect = Rect(0, 0, 0, 0),
    val viewportWidthPx: Int = DEFAULT_VIEWPORT_WIDTH_PX,
    val refreshMinutes: Int = DEFAULT_REFRESH_MINUTES,
    val title: String = "",
    val invertColors: Boolean = false,
    val transparentFrame: Boolean = false,
    val overrideBackground: Boolean = false,
    val backgroundColor: Int = DEFAULT_BACKGROUND_COLOR,
    val desktopView: Boolean = false,
    /**
     * True when [region] is in the page's own document pixels, as saved since the
     * selection view allowed zooming. False for regions saved before that, which are in
     * the capture view's pixels.
     */
    val regionInDocumentPx: Boolean = false
) {
    companion object {
        const val DEFAULT_VIEWPORT_WIDTH_PX = 1080
        const val DEFAULT_REFRESH_MINUTES = 30

        /**
         * AlarmManager does not honour inexact repeating alarms faster than this, so a
         * lower value would refresh far less often than the configuration screen says.
         * The stored value is clamped to this floor.
         */
        const val MIN_REFRESH_MINUTES = 15

        /** Used when the page's own background is being replaced. */
        const val DEFAULT_BACKGROUND_COLOR = 0x00000000

        private const val PREFS_NAME = "webclip_widget_prefs"

        private fun kUrl(id: Int) = "url_$id"
        private fun kLeft(id: Int) = "left_$id"
        private fun kTop(id: Int) = "top_$id"
        private fun kRight(id: Int) = "right_$id"
        private fun kBottom(id: Int) = "bottom_$id"
        private fun kViewport(id: Int) = "viewport_$id"
        private fun kRefresh(id: Int) = "refresh_$id"
        private fun kTitle(id: Int) = "title_$id"
        private fun kInvert(id: Int) = "invert_$id"
        private fun kTransparentFrame(id: Int) = "transparent_frame_$id"
        private fun kOverrideBackground(id: Int) = "override_bg_$id"
        private fun kBackgroundColor(id: Int) = "bg_color_$id"
        private fun kDesktopView(id: Int) = "desktop_$id"
        private fun kRegionDocumentPx(id: Int) = "region_document_px_$id"

        fun load(context: Context, appWidgetId: Int): WebClipPrefs {
            val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val left = p.getInt(kLeft(appWidgetId), 0)
            val top = p.getInt(kTop(appWidgetId), 0)
            val right = p.getInt(kRight(appWidgetId), 0)
            val bottom = p.getInt(kBottom(appWidgetId), 0)
            return WebClipPrefs(
                url = p.getString(kUrl(appWidgetId), "") ?: "",
                region = Rect(left, top, right, bottom),
                viewportWidthPx = p.getInt(kViewport(appWidgetId), DEFAULT_VIEWPORT_WIDTH_PX),
                refreshMinutes = p.getInt(kRefresh(appWidgetId), DEFAULT_REFRESH_MINUTES)
                    .coerceAtLeast(MIN_REFRESH_MINUTES),
                title = p.getString(kTitle(appWidgetId), "") ?: "",
                invertColors = p.getBoolean(kInvert(appWidgetId), false),
                transparentFrame = p.getBoolean(kTransparentFrame(appWidgetId), false),
                overrideBackground = p.getBoolean(kOverrideBackground(appWidgetId), false),
                backgroundColor = p.getInt(kBackgroundColor(appWidgetId), DEFAULT_BACKGROUND_COLOR),
                desktopView = p.getBoolean(kDesktopView(appWidgetId), false),
                regionInDocumentPx = p.getBoolean(kRegionDocumentPx(appWidgetId), false)
            )
        }

        fun save(context: Context, appWidgetId: Int, prefs: WebClipPrefs) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(kUrl(appWidgetId), prefs.url)
                .putInt(kLeft(appWidgetId), prefs.region.left)
                .putInt(kTop(appWidgetId), prefs.region.top)
                .putInt(kRight(appWidgetId), prefs.region.right)
                .putInt(kBottom(appWidgetId), prefs.region.bottom)
                .putInt(kViewport(appWidgetId), prefs.viewportWidthPx)
                .putInt(kRefresh(appWidgetId), prefs.refreshMinutes.coerceAtLeast(MIN_REFRESH_MINUTES))
                .putString(kTitle(appWidgetId), prefs.title)
                .putBoolean(kInvert(appWidgetId), prefs.invertColors)
                .putBoolean(kTransparentFrame(appWidgetId), prefs.transparentFrame)
                .putBoolean(kOverrideBackground(appWidgetId), prefs.overrideBackground)
                .putInt(kBackgroundColor(appWidgetId), prefs.backgroundColor)
                .putBoolean(kDesktopView(appWidgetId), prefs.desktopView)
                .putBoolean(kRegionDocumentPx(appWidgetId), prefs.regionInDocumentPx)
                .apply()
        }

        fun clear(context: Context, appWidgetId: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .remove(kUrl(appWidgetId))
                .remove(kLeft(appWidgetId))
                .remove(kTop(appWidgetId))
                .remove(kRight(appWidgetId))
                .remove(kBottom(appWidgetId))
                .remove(kViewport(appWidgetId))
                .remove(kRefresh(appWidgetId))
                .remove(kTitle(appWidgetId))
                .remove(kInvert(appWidgetId))
                .remove(kTransparentFrame(appWidgetId))
                .remove(kOverrideBackground(appWidgetId))
                .remove(kBackgroundColor(appWidgetId))
                .remove(kDesktopView(appWidgetId))
                .remove(kRegionDocumentPx(appWidgetId))
                .apply()
        }

        /**
         * Moves settings to a new appWidgetId. The system hands out fresh ids when a
         * widget is restored from a backup, so without this the restored widget would
         * come back unconfigured.
         */
        fun remap(context: Context, oldId: Int, newId: Int) {
            if (oldId == newId) return
            val existing = load(context, oldId)
            val hasContent = existing.url.isNotBlank() ||
                existing.title.isNotBlank() ||
                !existing.region.isEmpty
            if (hasContent) save(context, newId, existing)
            clear(context, oldId)
        }
    }
}
