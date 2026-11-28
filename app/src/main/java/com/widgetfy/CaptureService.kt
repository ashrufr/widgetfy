package com.widgetfy

import android.app.Service
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.IBinder
import java.io.File
import java.io.FileOutputStream

/** Foreground-free service that captures a webpage region offscreen and updates a widget. */
class CaptureService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val prefs = WebClipPrefs.load(this, appWidgetId)
        if (prefs.url.isBlank()) {
            WebClipWidgetProvider.updateWidget(this, appWidgetId, null)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        CaptureEngine.captureRegion(
            context = this,
            url = prefs.url,
            region = prefs.region,
            viewportWidthPx = prefs.viewportWidthPx
        ) { bitmap ->
            try {
                if (bitmap != null) {
                    saveBitmap(this, appWidgetId, bitmap)
                }
                WebClipWidgetProvider.updateWidget(this, appWidgetId, bitmap)
            } catch (ignored: Throwable) {
                WebClipWidgetProvider.updateWidget(this, appWidgetId, null)
            } finally {
                stopSelf(startId)
            }
        }

        return START_NOT_STICKY
    }

    companion object {
        fun start(context: Context, appWidgetId: Int) {
            val intent = Intent(context, CaptureService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            context.startService(intent)
        }

        fun imageFile(context: Context, appWidgetId: Int): File =
            File(context.filesDir, "webclip_$appWidgetId.png")

        private fun saveBitmap(context: Context, appWidgetId: Int, bitmap: Bitmap) {
            val file = imageFile(context, appWidgetId)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
    }
}
