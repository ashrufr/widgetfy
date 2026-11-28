package com.widgetfy

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val appWidgetManager = AppWidgetManager.getInstance(context)
        val componentName = ComponentName(context, WebClipWidgetProvider::class.java)
        for (id in appWidgetManager.getAppWidgetIds(componentName)) {
            WebClipWidgetProvider.render(context, appWidgetManager, id)
            val prefs = WebClipPrefs.load(context, id)
            if (prefs.url.isNotBlank()) {
                RefreshScheduler.schedule(context, id, prefs.refreshMinutes)
                CaptureJobService.schedule(context, id)
            }
        }
    }
}
