package com.widgetfy

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock

/** Periodic re-capture scheduling via AlarmManager. */
object RefreshScheduler {

    const val ACTION_RECAPTURE = "com.widgetfy.ACTION_RECAPTURE"

    fun schedule(context: Context, appWidgetId: Int, refreshMinutes: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intervalMs = refreshMinutes.coerceAtLeast(1) * 60_000L
        val pendingIntent = recaptureIntent(context, appWidgetId)
        alarmManager.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + intervalMs,
            intervalMs,
            pendingIntent
        )
    }

    fun cancel(context: Context, appWidgetId: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(recaptureIntent(context, appWidgetId))
    }

    fun cancelAll(context: Context) {
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val ids = appWidgetManager.getAppWidgetIds(ComponentName(context, WebClipWidgetProvider::class.java))
        for (id in ids) cancel(context, id)
    }

    private fun recaptureIntent(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, WebClipWidgetProvider::class.java).apply {
            action = ACTION_RECAPTURE
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        return PendingIntent.getBroadcast(
            context,
            appWidgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
