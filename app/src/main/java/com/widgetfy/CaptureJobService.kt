package com.widgetfy

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PersistableBundle
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

class CaptureJobService : JobService() {

    private val activeJobs = ConcurrentHashMap<Int, JobParameters>()

    override fun onStartJob(params: JobParameters?): Boolean {
        if (params == null) return false
        val appWidgetId = params.extras.getInt(
            EXTRA_APP_WIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            jobFinished(params, false)
            return false
        }

        val prefs = WebClipPrefs.load(this, appWidgetId)
        if (prefs.url.isBlank()) {
            WebClipWidgetProvider.updateWidget(this, appWidgetId, null)
            jobFinished(params, false)
            return false
        }

        if (!hasNetwork()) {
            // Nothing to capture yet. Ask JobScheduler to retry with backoff instead
            // of burning an attempt and leaving the widget stale until the next alarm.
            // Re-rendering clears the update mark a tap left behind.
            WebClipWidgetProvider.updateWidget(this, appWidgetId, null)
            jobFinished(params, true)
            return false
        }

        activeJobs[appWidgetId] = params

        val (maxWidth, maxHeight) = WidgetSizing.imageAreaPx(
            this,
            appWidgetId,
            prefs.title.isNotBlank()
        )

        CaptureEngine.captureRegion(
            context = this,
            url = prefs.url,
            region = prefs.region,
            viewportWidthPx = prefs.viewportWidthPx,
            maxWidthPx = max(1, (maxWidth * OVERSAMPLE).roundToInt()),
            maxHeightPx = max(1, (maxHeight * OVERSAMPLE).roundToInt()),
            desktopView = prefs.desktopView,
            regionInDocumentPx = prefs.regionInDocumentPx
        ) { bitmap ->
            // Only the job that is still current may publish a result. A newer
            // schedule() for the same widget replaces the running job.
            val current = activeJobs.remove(appWidgetId)
            if (current !== params) {
                jobFinished(params, false)
                return@captureRegion
            }

            var retry = false
            try {
                val blank = bitmap != null && CaptureEngine.isBlank(bitmap)
                val hadPrevious = imageFile(this, appWidgetId).exists()

                // An offscreen WebView can report a finished page before it has painted
                // anything. Replacing a good capture with that empty frame would leave
                // the widget blank until the next successful refresh, so keep the
                // previous image and only fall back to it.
                if (bitmap != null && (!blank || !hadPrevious)) {
                    saveBitmap(this, appWidgetId, bitmap)
                } else if (bitmap == null) {
                    retry = !hasNetwork()
                }

                if (blank && hadPrevious) {
                    Log.w(TAG, "Capture for widget $appWidgetId was blank; kept previous image")
                    WebClipWidgetProvider.updateWidget(this, appWidgetId, null)
                } else {
                    WebClipWidgetProvider.updateWidget(this, appWidgetId, bitmap)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Capture failed for widget $appWidgetId", t)
                WebClipWidgetProvider.updateWidget(this, appWidgetId, null)
            } finally {
                // Always finish: a job left running is never rescheduled by the system.
                jobFinished(params, retry)
            }
        }

        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        val id = params?.extras?.getInt(EXTRA_APP_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (params != null) {
            // Remove only our own entry; a replacement job may already hold this id.
            activeJobs.remove(id, params)
        }
        // The usual cause is a constraint dropping out, so ask to be run again.
        return true
    }

    private fun hasNetwork(): Boolean {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = connectivity.activeNetwork ?: return false
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        private const val TAG = "WidgetfyCapture"
        private const val EXTRA_APP_WIDGET_ID = "appWidgetId"

        /**
         * Capture slightly above the widget's largest displayed size so a resize does
         * not immediately look soft, without rendering far more than can be shown.
         */
        private const val OVERSAMPLE = 1.5f

        private const val BACKOFF_MS = 30_000L

        fun schedule(context: Context, appWidgetId: Int) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val extras = PersistableBundle().apply {
                putInt(EXTRA_APP_WIDGET_ID, appWidgetId)
            }
            val job = JobInfo.Builder(appWidgetId, ComponentName(context, CaptureJobService::class.java))
                .setExtras(extras)
                // A capture is useless without connectivity, and without this the job
                // would run anyway, fail, and never be retried.
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(0L)
                // No override deadline: combined with the network constraint it makes
                // the window so short that the system warns the constraints are
                // unlikely to be satisfied, and defers the job instead of running it.
                .setBackoffCriteria(BACKOFF_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                // Survive a reboot, so a widget does not go stale until the next alarm.
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        }

        fun imageFile(context: Context, appWidgetId: Int): File =
            File(context.filesDir, "webclip_$appWidgetId.png")

        /**
         * Writes to a temporary file and renames it into place, so a render that reads
         * the file concurrently can never see a half-written PNG.
         */
        private fun saveBitmap(context: Context, appWidgetId: Int, bitmap: Bitmap) {
            val target = imageFile(context, appWidgetId)
            val temp = File(target.parentFile, "${target.name}.tmp")
            FileOutputStream(temp).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
            }
            if (!temp.renameTo(target)) {
                Log.w(TAG, "Could not move capture into place for widget $appWidgetId")
                temp.delete()
            }
        }
    }
}
