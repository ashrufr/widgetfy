package com.widgetfy

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
            val image = CaptureService.imageFile(context, appWidgetId)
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
            "android.appwidget.action.APPWIDGET_RECONFIGURE" -> {
                val id = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val configure = Intent(context, WebClipConfigureActivity::class.java).apply {
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(configure)
                }
            }
        }
    }

    private fun recapture(context: Context, appWidgetId: Int) {
        val prefs = WebClipPrefs.load(context, appWidgetId)
        if (prefs.url.isBlank()) return
        RefreshScheduler.schedule(context, appWidgetId, prefs.refreshMinutes)
        CaptureService.start(context, appWidgetId)
    }

    companion object {
        fun render(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            val views = buildViews(context, appWidgetId, null)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun updateWidget(context: Context, appWidgetId: Int, bitmap: Bitmap?) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val views = buildViews(context, appWidgetId, bitmap)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun buildViews(context: Context, appWidgetId: Int, bitmap: Bitmap?): RemoteViews {
            val prefs = WebClipPrefs.load(context, appWidgetId)
            val views = RemoteViews(context.packageName, R.layout.widget_webclip)

            val title = prefs.title.ifBlank { prefs.url.ifBlank { context.getString(R.string.webclip_placeholder) } }
            views.setTextViewText(R.id.widget_title, title)
            views.setViewVisibility(R.id.widget_title, android.view.View.VISIBLE)

            val displayBitmap = bitmap ?: loadSavedBitmap(context, appWidgetId)
            if (displayBitmap != null) {
                views.setImageViewBitmap(R.id.widget_image, displayBitmap)
            } else {
                views.setImageViewResource(R.id.widget_image, R.drawable.ic_webclip_placeholder)
            }

            // Tapping opens configuration.
            val configureIntent = Intent(context, WebClipConfigureActivity::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId,
                configureIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

            return views
        }

        private fun loadSavedBitmap(context: Context, appWidgetId: Int): Bitmap? {
            val file: File = CaptureService.imageFile(context, appWidgetId)
            if (!file.exists()) return null
            return try {
                BitmapFactory.decodeFile(file.absolutePath)
            } catch (t: Throwable) {
                null
            }
        }
    }
}
