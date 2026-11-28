package com.widgetfy

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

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

        activeJobs[appWidgetId] = params

        CaptureEngine.captureRegion(
            context = this,
            url = prefs.url,
            region = prefs.region,
            viewportWidthPx = prefs.viewportWidthPx
        ) { bitmap ->
            synchronized(this) {
                if (activeJobs[appWidgetId] != params) return@synchronized
                try {
                    if (bitmap != null) saveBitmap(this, appWidgetId, bitmap)
                    WebClipWidgetProvider.updateWidget(this, appWidgetId, bitmap)
                } catch (ignored: Throwable) {
                    WebClipWidgetProvider.updateWidget(this, appWidgetId, null)
                } finally {
                    activeJobs.remove(appWidgetId)
                    jobFinished(params, false)
                }
            }
        }

        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        params?.extras?.getInt(EXTRA_APP_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?.let { activeJobs.remove(it) }
        return false
    }

    companion object {
        private const val EXTRA_APP_WIDGET_ID = "appWidgetId"

        fun schedule(context: Context, appWidgetId: Int) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val extras = PersistableBundle().apply {
                putInt(EXTRA_APP_WIDGET_ID, appWidgetId)
            }
            val job = JobInfo.Builder(appWidgetId, ComponentName(context, CaptureJobService::class.java))
                .setExtras(extras)
                .setMinimumLatency(0L)
                .build()
            scheduler.schedule(job)
        }

        fun imageFile(context: Context, appWidgetId: Int): File =
            File(context.filesDir, "webclip_$appWidgetId.png")

        private fun saveBitmap(context: Context, appWidgetId: Int, bitmap: android.graphics.Bitmap) {
            FileOutputStream(imageFile(context, appWidgetId)).use { out ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            }
        }
    }
}
