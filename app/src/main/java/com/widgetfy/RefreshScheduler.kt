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

    /** Re-renders a widget, clearing the mark a tap left while it waited for a capture. */
    const val ACTION_RESTORE = "com.widgetfy.ACTION_RESTORE"

    /**
     * How long the update mark may stay lit before the widget is re-rendered regardless.
     *
     * A capture that succeeds or fails clears it by publishing, but a job the system
     * defers, or one stopped before publishing, would otherwise leave it lit.
     */
    private const val RESTORE_DELAY_MS = 90_000L

    /** Keeps the restore intent clear of the repeating recapture intent. */
    private const val RESTORE_REQUEST_OFFSET = 2_000_000

    /**
     * Arms the repeating alarm for one widget.
     *
     * This is deliberately *not* called every time a capture happens: the alarm
     * already repeats on its own, so re-arming it on each tick would restart the
     * interval from "now" and let the effective period drift by however long each
     * capture took.
     */
    fun schedule(context: Context, appWidgetId: Int, refreshMinutes: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intervalMs = refreshMinutes.coerceAtLeast(WebClipPrefs.MIN_REFRESH_MINUTES) * 60_000L
        val pendingIntent = recaptureIntent(context, appWidgetId)
        // Cancel first so a changed interval actually takes effect.
        alarmManager.cancel(pendingIntent)
        alarmManager.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + intervalMs,
            intervalMs,
            pendingIntent
        )
    }

    /** Arms the one-off re-render that clears the update mark if no capture arrives. */
    fun scheduleRestore(context: Context, appWidgetId: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = restoreIntent(context, appWidgetId)
        alarmManager.cancel(pendingIntent)
        alarmManager.set(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + RESTORE_DELAY_MS,
            pendingIntent
        )
    }

    fun cancelRestore(context: Context, appWidgetId: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(restoreIntent(context, appWidgetId))
    }

    fun cancel(context: Context, appWidgetId: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(recaptureIntent(context, appWidgetId))
        alarmManager.cancel(restoreIntent(context, appWidgetId))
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

    private fun restoreIntent(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, WebClipWidgetProvider::class.java).apply {
            action = ACTION_RESTORE
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        return PendingIntent.getBroadcast(
            context,
            RESTORE_REQUEST_OFFSET + appWidgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
