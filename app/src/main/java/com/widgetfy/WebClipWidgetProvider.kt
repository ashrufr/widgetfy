package com.widgetfy

import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class WebClipWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            render(context, appWidgetManager, appWidgetId)
            armRefresh(context, appWidgetId)
            recapture(context, appWidgetId)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        // Re-render so the stored capture is decoded at the widget's new size. A new
        // capture is not needed: the selected region is stored in page coordinates and
        // does not change when the widget is resized.
        render(context, appWidgetManager, appWidgetId)
    }

    /**
     * The system issues new ids when widgets are restored from a backup. Without this
     * the restored widget would come back unconfigured and blank.
     */
    override fun onRestored(context: Context, oldWidgetIds: IntArray, newWidgetIds: IntArray) {
        val count = minOf(oldWidgetIds.size, newWidgetIds.size)
        for (i in 0 until count) {
            val oldId = oldWidgetIds[i]
            val newId = newWidgetIds[i]
            WebClipPrefs.remap(context, oldId, newId)

            val oldImage = CaptureJobService.imageFile(context, oldId)
            if (oldImage.exists()) {
                val newImage = CaptureJobService.imageFile(context, newId)
                if (!oldImage.renameTo(newImage)) {
                    oldImage.copyTo(newImage, overwrite = true)
                    oldImage.delete()
                }
            }
        }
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
            RefreshScheduler.ACTION_RESTORE -> {
                val id = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    // A capture that never arrived: clear the mark and put the widget back.
                    render(context, AppWidgetManager.getInstance(context), id)
                }
            }
            ACTION_WIDGET_TAP -> {
                val id = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                // The blink is timed work, so the receiver stays alive until it is done.
                if (id != AppWidgetManager.INVALID_APPWIDGET_ID) handleTap(context, id, goAsync())
            }
        }
    }

    private fun handleTap(
        context: Context,
        appWidgetId: Int,
        pending: BroadcastReceiver.PendingResult
    ) {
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
            // Drop any in-flight capture so it cannot publish over the new settings.
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE)
                as android.app.job.JobScheduler
            scheduler.cancel(appWidgetId)
            // Rendering cancels the first tap's blink, so it cannot flash over the
            // configuration screen that is about to open.
            render(context, AppWidgetManager.getInstance(context), appWidgetId)
            openConfigure(context, appWidgetId)
            pending.finish()
            return
        }
        // Blink first, then recapture, so the capture cannot land mid-blink and flicker
        // over it.
        flashUpdate(context, appWidgetId) {
            pending.finish()
            recapture(context, appWidgetId)
            // A capture that never arrives must not leave the red mark lit.
            RefreshScheduler.scheduleRestore(context, appWidgetId)
        }
    }

    /**
     * Opens the configuration screen from a widget tap.
     *
     * Android 17 extends background activity launch restrictions to IntentSender, so
     * this goes through a PendingIntent with the privileges explicitly granted on both
     * the creator and sender side rather than calling startActivity() from a receiver.
     */
    private fun openConfigure(context: Context, appWidgetId: Int) {
        val intent = Intent(context, WebClipConfigureActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val createOptions = ActivityOptions.makeBasic()
        val sendOptions = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            // API 36+: ALLOW_ALWAYS is the supported replacement for the deprecated
            // ALLOWED constant. The launch is a direct result of a widget tap, which
            // is one of the cases the platform still permits from the background.
            createOptions.pendingIntentCreatorBackgroundActivityStartMode =
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
            sendOptions.pendingIntentBackgroundActivityStartMode =
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            createOptions.pendingIntentCreatorBackgroundActivityStartMode =
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            @Suppress("DEPRECATION")
            sendOptions.pendingIntentBackgroundActivityStartMode =
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            CONFIGURE_REQUEST_OFFSET + appWidgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            createOptions.toBundle()
        )

        try {
            pendingIntent.send(context, 0, null, null, null, null, sendOptions.toBundle())
        } catch (e: PendingIntent.CanceledException) {
            Log.w(TAG, "Configure PendingIntent was cancelled for widget $appWidgetId", e)
        }
    }

    private fun recapture(context: Context, appWidgetId: Int) {
        val prefs = WebClipPrefs.load(context, appWidgetId)
        if (prefs.url.isBlank()) return
        // Deliberately does not touch the alarm: the repeating alarm re-arms itself,
        // and rescheduling here would restart the interval on every tick.
        CaptureJobService.schedule(context, appWidgetId)
    }

    companion object {
        private const val TAG = "WidgetfyProvider"
        private const val ACTION_WIDGET_TAP = "com.widgetfy.ACTION_WIDGET_TAP"
        private const val DOUBLE_TAP_MS = 800L
        private const val TAPS_PREFS = "widgetfy_taps"
        private const val KEY_LAST_TAP_ID = "last_tap_id"
        private const val KEY_LAST_TAP_AT = "last_tap_at"

        /** Keeps the activity PendingIntent clear of the broadcast request codes. */
        private const val CONFIGURE_REQUEST_OFFSET = 1_000_000

        /** One step of a tap's blink; two flashes take four steps. */
        private const val BLINK_MS = 130L
        private const val BLINK_STEPS = 4

        /** Bumped per widget to stop a blink that is still running. */
        private val blinkTokens = ConcurrentHashMap<Int, Int>()

        private fun nextBlinkToken(appWidgetId: Int): Int {
            val token = (blinkTokens[appWidgetId] ?: 0) + 1
            blinkTokens[appWidgetId] = token
            return token
        }

        /** Arms the periodic alarm for a widget that has a URL configured. */
        fun armRefresh(context: Context, appWidgetId: Int) {
            val prefs = WebClipPrefs.load(context, appWidgetId)
            if (prefs.url.isBlank()) return
            RefreshScheduler.schedule(context, appWidgetId, prefs.refreshMinutes)
        }

        fun render(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            cancelBlink(appWidgetId)
            val views = buildViews(context, appWidgetId, null)
            applyUpdate(appWidgetManager, context, appWidgetId, views, false, false)
        }

        /**
         * Blinks the widget twice — inverted, normal, inverted, normal — the way a
         * classic Mac menu item acknowledges a click, and leaves it as it was for the
         * capture that follows.
         *
         * The capture is decoded once per appearance and the two are alternated, so the
         * blink costs two decodes rather than one per step. [onDone] runs when the last
         * step has been published, or as soon as the blink is cancelled.
         *
         * A small red dot stays in the top-right corner for the whole update, and is
         * cleared when a fresh capture is published.
         */
        fun flashUpdate(context: Context, appWidgetId: Int, onDone: () -> Unit) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val handler = Handler(Looper.getMainLooper())
            val normal = buildViews(context, appWidgetId, null, updating = true)
            val inverted = buildViews(context, appWidgetId, null, flash = true, updating = true)
            val token = nextBlinkToken(appWidgetId)

            fun step(index: Int) {
                if (index == BLINK_STEPS || blinkTokens[appWidgetId] != token) {
                    onDone()
                    return
                }
                // Even steps are the flashes, so the blink starts and ends as the widget was.
                val flash = index % 2 == 0
                applyUpdate(
                    appWidgetManager,
                    context,
                    appWidgetId,
                    if (flash) inverted else normal,
                    flash,
                    true
                )
                handler.postDelayed({ step(index + 1) }, BLINK_MS)
            }
            step(0)
        }

        /** Stops a blink in progress, so a fresh capture is never flashed over. */
        fun cancelBlink(appWidgetId: Int) {
            nextBlinkToken(appWidgetId)
        }

        fun updateWidget(context: Context, appWidgetId: Int, bitmap: Bitmap?) {
            cancelBlink(appWidgetId)
            val fitted = bitmap?.let { prepareBitmap(context, appWidgetId, it) }
            val views = buildViews(context, appWidgetId, fitted)
            applyUpdate(AppWidgetManager.getInstance(context), context, appWidgetId, views, false, false)
            // The update has arrived; anything still pending is redundant.
            RefreshScheduler.cancelRestore(context, appWidgetId)
        }

        /** Stretches a capture over the widget's image area and applies its appearance. */
        private fun prepareBitmap(
            context: Context,
            appWidgetId: Int,
            bitmap: Bitmap
        ): Bitmap {
            val prefs = WebClipPrefs.load(context, appWidgetId)
            val (maxWidth, maxHeight) = WidgetSizing.imageAreaPx(
                context,
                appWidgetId,
                prefs.title.isNotBlank()
            )
            return WidgetBitmaps.prepare(
                bitmap,
                maxWidth,
                maxHeight,
                WidgetBitmaps.budgetBytes(context),
                appearanceOf(prefs)
            )
        }
        /**
         * Appearance for a render.
         *
         * [flash] inverts the capture while a tap waits for a fresh one. It flips whatever
         * the widget already does, so the flash is a visible change either way.
         */
        private fun appearanceOf(prefs: WebClipPrefs, flash: Boolean = false) = WidgetAppearance(
            invertColors = prefs.invertColors != flash,
            overrideBackground = prefs.overrideBackground,
            backgroundColor = prefs.backgroundColor
        )

        /**
         * Publishes a widget update, falling back to an image-free payload if the
         * system rejects it. Android 17 throws when a RemoteViews exceeds the bitmap
         * memory ceiling; without this the widget would silently stop updating.
         */
        private fun applyUpdate(
            appWidgetManager: AppWidgetManager,
            context: Context,
            appWidgetId: Int,
            views: RemoteViews,
            flash: Boolean,
            updating: Boolean
        ) {
            try {
                appWidgetManager.updateAppWidget(appWidgetId, views)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Widget $appWidgetId payload rejected, retrying without an image", e)
                try {
                    appWidgetManager.updateAppWidget(
                        appWidgetId,
                        buildViews(context, appWidgetId, null, flash, updating, includeBitmap = false)
                    )
                } catch (t: Throwable) {
                    Log.e(TAG, "Fallback update failed for widget $appWidgetId", t)
                }
            }
        }

        private fun buildViews(
            context: Context,
            appWidgetId: Int,
            bitmap: Bitmap?,
            flash: Boolean = false,
            updating: Boolean = false,
            includeBitmap: Boolean = true
        ): RemoteViews {
            val prefs = WebClipPrefs.load(context, appWidgetId)
            val views = RemoteViews(context.packageName, R.layout.widget_webclip)
            val appearance = appearanceOf(prefs, flash)

            // The title stays the user's own: the flash is what says "updating".
            val title = prefs.title.trim()
            views.setTextViewText(R.id.widget_title, title)
            views.setViewVisibility(R.id.widget_title, if (title.isEmpty()) View.GONE else View.VISIBLE)

            // Small red mark in the top-right corner while a fresh capture is on its way.
            views.setViewVisibility(
                R.id.widget_updating,
                if (updating) View.VISIBLE else View.GONE
            )

            // The frame is a white rounded rectangle by default. Dropping it lets the
            // capture sit directly on the wallpaper.
            if (prefs.transparentFrame) {
                views.setInt(R.id.widget_root, "setBackgroundColor", Color.TRANSPARENT)
            }

            // Dark grey is only readable on the default white frame. Over a wallpaper or
            // an inverted (dark) capture, white reads better.
            val onDark = prefs.transparentFrame || appearance.invertColors
            views.setTextColor(
                R.id.widget_title,
                if (onDark) Color.WHITE else Color.parseColor("#FF444444")
            )

            val displayBitmap = if (!includeBitmap) {
                null
            } else {
                bitmap ?: loadSavedBitmap(context, appWidgetId, flash)
            }
            if (displayBitmap != null) {
                views.setImageViewBitmap(R.id.widget_image, displayBitmap)
                views.setViewVisibility(R.id.widget_image, View.VISIBLE)
                views.setViewVisibility(R.id.widget_placeholder, View.GONE)
            } else {
                // The placeholder is a separate view because the capture fills its view
                // edge to edge, which would stretch the icon out of shape.
                views.setViewVisibility(R.id.widget_image, View.GONE)
                views.setViewVisibility(R.id.widget_placeholder, View.VISIBLE)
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

        private fun loadSavedBitmap(
            context: Context,
            appWidgetId: Int,
            flash: Boolean = false
        ): Bitmap? {
            val file: File = CaptureJobService.imageFile(context, appWidgetId)
            val prefs = WebClipPrefs.load(context, appWidgetId)
            val (maxWidth, maxHeight) = WidgetSizing.imageAreaPx(
                context,
                appWidgetId,
                prefs.title.isNotBlank()
            )
            return WidgetBitmaps.decodeForWidget(
                file,
                maxWidth,
                maxHeight,
                WidgetBitmaps.budgetBytes(context),
                appearanceOf(prefs, flash)
            )
        }
    }
}
