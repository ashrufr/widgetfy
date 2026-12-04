package com.widgetfy

import android.content.Context
import android.graphics.Rect

/** Per-widget settings for a webpage-region widget, keyed by appWidgetId. */
data class WebClipPrefs(
    val url: String = "",
    val region: Rect = Rect(0, 0, 0, 0),
    val viewportWidthPx: Int = DEFAULT_VIEWPORT_WIDTH_PX,
    val refreshMinutes: Int = DEFAULT_REFRESH_MINUTES,
    val title: String = ""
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

        private const val PREFS_NAME = "webclip_widget_prefs"

        private fun kUrl(id: Int) = "url_$id"
        private fun kLeft(id: Int) = "left_$id"
        private fun kTop(id: Int) = "top_$id"
        private fun kRight(id: Int) = "right_$id"
        private fun kBottom(id: Int) = "bottom_$id"
        private fun kViewport(id: Int) = "viewport_$id"
        private fun kRefresh(id: Int) = "refresh_$id"
        private fun kTitle(id: Int) = "title_$id"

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
                title = p.getString(kTitle(appWidgetId), "") ?: ""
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
