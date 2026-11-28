package com.widgetfy

import android.app.PendingIntent
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import android.widget.RemoteViews
import java.io.File

class WebClipWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            render(context, appWidgetManager, appWidgetId)
            recapture(context, appWidgetId)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        render(context, appWidgetManager, appWidgetId)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            WebClipPrefs.clear(context, appWidgetId)
            RefreshScheduler.cancel(context, appWidgetId)
            val image = CaptureJobService.imageFile(context, appWidgetId)
            if (image.exists()) image.delete()
        }
    }

    override fun onDisabled(context: Context) {
        RefreshScheduler.cancelAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            RefreshScheduler.ACTION_RECAPTURE -> {
                val id = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (id != AppWidgetManager.INVALID_APPWIDGET_ID) recapture(context, id)
            }
            ACTION_WIDGET_TAP -> {
                val id = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (id != AppWidgetManager.INVALID_APPWIDGET_ID) handleTap(context, id)
            }
            "android.appwidget.action.APPWIDGET_RECONFIGURE" -> {
                val id = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (id != AppWidgetManager.INVALID_APPWIDGET_ID) openConfigure(context, id)
            }
        }
    }

    private fun handleTap(context: Context, appWidgetId: Int) {
        val taps = context.getSharedPreferences(TAPS_PREFS, Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val lastId = taps.getInt(KEY_LAST_TAP_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val lastAt = taps.getLong(KEY_LAST_TAP_AT, 0L)
        taps.edit()
            .putInt(KEY_LAST_TAP_ID, appWidgetId)
            .putLong(KEY_LAST_TAP_AT, now)
            .apply()

        if (appWidgetId == lastId && now - lastAt <= DOUBLE_TAP_MS) {
            taps.edit().putLong(KEY_LAST_TAP_AT, 0L).apply()
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            scheduler.cancel(appWidgetId)
            render(context, AppWidgetManager.getInstance(context), appWidgetId)
            openConfigure(context, appWidgetId)
            return
        }
        showUpdating(context, appWidgetId)
        recapture(context, appWidgetId)
    }

    private fun openConfigure(context: Context, appWidgetId: Int) {
        val configure = Intent(context, WebClipConfigureActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(configure)
    }

    private fun recapture(context: Context, appWidgetId: Int) {
        val prefs = WebClipPrefs.load(context, appWidgetId)
        if (prefs.url.isBlank()) return
        RefreshScheduler.schedule(context, appWidgetId, prefs.refreshMinutes)
        CaptureJobService.schedule(context, appWidgetId)
    }

    companion object {
        private const val ACTION_WIDGET_TAP = "com.widgetfy.ACTION_WIDGET_TAP"
        private const val DOUBLE_TAP_MS = 800L
        private const val TAPS_PREFS = "widgetfy_taps"
        private const val KEY_LAST_TAP_ID = "last_tap_id"
        private const val KEY_LAST_TAP_AT = "last_tap_at"

        fun render(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            val views = buildViews(context, appWidgetId, null)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun showUpdating(context: Context, appWidgetId: Int) {
            val views = buildViews(context, appWidgetId, null, context.getString(R.string.webclip_updating))
            AppWidgetManager.getInstance(context).updateAppWidget(appWidgetId, views)
        }

        fun updateWidget(context: Context, appWidgetId: Int, bitmap: Bitmap?) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val views = buildViews(context, appWidgetId, bitmap)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun buildViews(
            context: Context,
            appWidgetId: Int,
            bitmap: Bitmap?,
            status: String? = null
        ): RemoteViews {
            val prefs = WebClipPrefs.load(context, appWidgetId)
            val views = RemoteViews(context.packageName, R.layout.widget_webclip)

            val title = status ?: prefs.title.trim()
            views.setTextViewText(R.id.widget_title, title)
            views.setViewVisibility(R.id.widget_title, if (title.isEmpty()) View.GONE else View.VISIBLE)

            val displayBitmap = bitmap ?: loadSavedBitmap(context, appWidgetId)
            if (displayBitmap != null) {
                views.setImageViewBitmap(R.id.widget_image, displayBitmap)
            } else {
                views.setImageViewResource(R.id.widget_image, R.drawable.ic_webclip_placeholder)
            }

            val tapIntent = Intent(context, WebClipWidgetProvider::class.java).apply {
                action = ACTION_WIDGET_TAP
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val tapPendingIntent = PendingIntent.getBroadcast(
                context,
                appWidgetId,
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, tapPendingIntent)

            return views
        }

        private fun loadSavedBitmap(context: Context, appWidgetId: Int): Bitmap? {
            val file: File = CaptureJobService.imageFile(context, appWidgetId)
            if (!file.exists()) return null
            return try {
                BitmapFactory.decodeFile(file.absolutePath)
            } catch (t: Throwable) {
                null
            }
        }
    }
}
