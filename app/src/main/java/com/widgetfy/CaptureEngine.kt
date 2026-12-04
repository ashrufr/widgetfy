package com.widgetfy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Renders a webpage offscreen and captures a bitmap of a region of it.
 *
 * Must be called on the main thread. The callback is invoked exactly once, on the
 * main thread. If capture fails, the callback receives null.
 *
 * The capture is rendered directly at the size the widget can display, so neither the
 * full page nor the full selection is ever materialised as one large bitmap. That
 * matters twice over on Android 17: app memory limits are tighter, and a widget
 * payload that exceeds the RemoteViews bitmap ceiling is rejected outright.
 */
object CaptureEngine {

    private const val TAG = "WidgetfyCapture"

    private const val DEFAULT_VIEWPORT_WIDTH_PX = 1080
    private const val MIN_VIEWPORT_HEIGHT_PX = 480
    private const val SETTLE_DELAY_MS = 400L
    private const val MAX_CAPTURE_ATTEMPTS = 24

    /** Hard stop, so a page that never finishes loading cannot leave a job running. */
    private const val LOAD_TIMEOUT_MS = 45_000L

    /** Ceiling on the height we will lay a WebView out at. */
    private const val MAX_PAGE_HEIGHT_PX = 16_000

    /** Ceiling on a single capture, independent of what the widget asked for. */
    private const val MAX_CAPTURE_PIXELS = 3_000_000.0

    fun captureRegion(
        context: Context,
        url: String,
        region: Rect,
        viewportWidthPx: Int,
        maxWidthPx: Int,
        maxHeightPx: Int,
        callback: (Bitmap?) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            val webView = try {
                WebView(context.applicationContext)
            } catch (t: Throwable) {
                callback(null)
                return@post
            }

            // Guards against the timeout, a load error and a finished capture all
            // trying to complete the same request.
            val done = AtomicBoolean(false)

            fun finish(bitmap: Bitmap?) {
                if (!done.compareAndSet(false, true)) return
                try {
                    webView.destroy()
                } catch (ignored: Throwable) {
                }
                callback(bitmap)
            }

            mainHandler.postDelayed({ finish(null) }, LOAD_TIMEOUT_MS)

            try {
                configure(webView.settings)
                webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                webView.setWillNotDraw(false)
                webView.visibility = View.VISIBLE
                webView.setBackgroundColor(Color.WHITE)
                webView.scrollTo(0, 0)

                val width = if (viewportWidthPx > 0) viewportWidthPx else DEFAULT_VIEWPORT_WIDTH_PX
                val initialHeight = max(min(region.bottom, MAX_PAGE_HEIGHT_PX), MIN_VIEWPORT_HEIGHT_PX)

                webView.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(initialHeight, View.MeasureSpec.EXACTLY)
                )
                webView.layout(0, 0, width, initialHeight)

                webView.webViewClient = object : WebViewClient() {
                    private var pageFinished = false

                    override fun onPageFinished(view: WebView, finishedUrl: String?) {
                        if (pageFinished || done.get()) return
                        pageFinished = true
                        attemptCapture(
                            mainHandler, view, width, region,
                            maxWidthPx, maxHeightPx, done, ::finish, 0
                        )
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError
                    ) {
                        // A failed subresource is not fatal; a failed document is.
                        if (request.isForMainFrame) finish(null)
                    }
                }

                webView.loadUrl(url)
            } catch (t: Throwable) {
                finish(null)
            }
        }
    }

    private fun configure(settings: WebSettings) {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        // With these off the page scale is 1, so view pixels are page pixels. The
        // selection UI uses the same settings, which keeps the saved region exact
        // without relying on the deprecated WebView.getScale().
        settings.useWideViewPort = false
        settings.loadWithOverviewMode = false
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.offscreenPreRaster = true
        // Rendering an arbitrary page never needs local file or content access.
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        // Setter only, so it cannot be reached as a Kotlin property.
        settings.setGeolocationEnabled(false)
    }

    private fun attemptCapture(
        handler: Handler,
        view: WebView,
        width: Int,
        region: Rect,
        maxWidthPx: Int,
        maxHeightPx: Int,
        done: AtomicBoolean,
        callback: (Bitmap?) -> Unit,
        attempt: Int
    ) {
        handler.postDelayed({
            if (done.get()) return@postDelayed

            val bitmap = try {
                captureNow(view, width, region, maxWidthPx, maxHeightPx)
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "captureNow threw on attempt $attempt", t)
                null
            }

            if ((bitmap == null || isBlank(bitmap)) && attempt < MAX_CAPTURE_ATTEMPTS) {
                bitmap?.recycle()
                attemptCapture(
                    handler, view, width, region,
                    maxWidthPx, maxHeightPx, done, callback, attempt + 1
                )
                return@postDelayed
            }

            android.util.Log.i(
                TAG,
                "capture finished after ${attempt + 1} attempt(s): " +
                    "bitmap=${bitmap?.width}x${bitmap?.height} " +
                    "blank=${bitmap?.let { isBlank(it) }} " +
                    "contentHeight=${view.contentHeight} view=${view.width}x${view.height}"
            )
            callback(bitmap)
        }, SETTLE_DELAY_MS)
    }

    /**
     * True when the bitmap carries no visible content.
     *
     * An offscreen WebView often reports a fully painted document before it has
     * actually rasterised anything, so this is how a capture that ran too early is
     * recognised. Callers use it to avoid replacing a good capture with an empty one.
     */
    fun isBlank(bitmap: Bitmap): Boolean {
        val colors = HashSet<Int>()
        for (y in 0 until 16) {
            for (x in 0 until 16) {
                val px = x * bitmap.width / 16
                val py = y * bitmap.height / 16
                colors.add(bitmap.getPixel(px, py))
            }
        }
        return colors.size < 3
    }

    private fun captureNow(
        webView: WebView,
        width: Int,
        region: Rect,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): Bitmap? {
        val fullWidth = max(max(width, webView.width), 1)
        val fullHeight = min(max(max(webView.contentHeight, webView.height), 1), MAX_PAGE_HEIGHT_PX)

        // Lay the page out at full size only when it actually changed, so the retry
        // loop does not re-measure the document on every attempt.
        if (webView.width != fullWidth || webView.height != fullHeight) {
            webView.measure(
                View.MeasureSpec.makeMeasureSpec(fullWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(fullHeight, View.MeasureSpec.EXACTLY)
            )
            webView.layout(0, 0, fullWidth, fullHeight)
        }

        val crop = clampRect(region, fullWidth, fullHeight)
        if (crop.width() <= 0 || crop.height() <= 0) return null

        // A detached WebView never receives a frame, so unless it is marked dirty
        // draw() can keep handing back the same unpainted surface on every attempt.
        webView.invalidate()

        // Scale the whole selection down into a bounded bitmap rather than cropping
        // it, so the widget still shows everything the user selected.
        val scale = captureScale(crop, maxWidthPx, maxHeightPx)
        val outWidth = max(1, (crop.width() * scale).roundToInt())
        val outHeight = max(1, (crop.height() * scale).roundToInt())

        android.util.Log.i(
            TAG,
            "captureNow full=${fullWidth}x${fullHeight} crop=$crop scale=$scale out=${outWidth}x${outHeight}"
        )

        val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.scale(scale, scale)
        canvas.translate(-crop.left.toFloat(), -crop.top.toFloat())
        webView.draw(canvas)
        return bitmap
    }

    private fun clampRect(region: Rect, fullWidth: Int, fullHeight: Int): Rect {
        if (region.isEmpty) return Rect(0, 0, fullWidth, fullHeight)
        val left = region.left.coerceIn(0, fullWidth)
        val top = region.top.coerceIn(0, fullHeight)
        val right = region.right.coerceIn(left, fullWidth)
        val bottom = region.bottom.coerceIn(top, fullHeight)
        return Rect(left, top, right, bottom)
    }

    /** Downscale factor that fits the selection into the widget size and pixel cap. */
    private fun captureScale(rect: Rect, maxWidthPx: Int, maxHeightPx: Int): Float {
        var scale = 1f
        if (maxWidthPx > 0) scale = min(scale, maxWidthPx.toFloat() / rect.width().toFloat())
        if (maxHeightPx > 0) scale = min(scale, maxHeightPx.toFloat() / rect.height().toFloat())

        val pixels = rect.width().toDouble() * rect.height().toDouble()
        if (pixels > 0.0 && pixels * scale * scale > MAX_CAPTURE_PIXELS) {
            scale = min(scale, sqrt(MAX_CAPTURE_PIXELS / pixels).toFloat())
        }
        return scale.coerceIn(0.05f, 1f)
    }
}
