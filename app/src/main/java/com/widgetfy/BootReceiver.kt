package com.widgetfy

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Re-arms periodic refresh after the system drops it.
 *
 * Alarms do not survive a reboot, and both alarms and jobs are cleared when the app
 * is updated. Handling only BOOT_COMPLETED left widgets refreshing once and then
 * going stale after every app update.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val appWidgetManager = AppWidgetManager.getInstance(context)
        val componentName = ComponentName(context, WebClipWidgetProvider::class.java)
        for (id in appWidgetManager.getAppWidgetIds(componentName)) {
            WebClipWidgetProvider.render(context, appWidgetManager, id)
            WebClipWidgetProvider.armRefresh(context, id)
            if (WebClipPrefs.load(context, id).url.isNotBlank()) {
                CaptureJobService.schedule(context, id)
            }
        }
    }
}
