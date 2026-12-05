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

    /** Largest factor the page is rendered above its own size. */
    private const val MAX_CAPTURE_SCALE = 4f

    /** Smallest factor the page is rendered at, so a huge region still yields a bitmap. */
    private const val MIN_CAPTURE_SCALE = 0.05f

    fun captureRegion(
        context: Context,
        url: String,
        region: Rect,
        viewportWidthPx: Int,
        maxWidthPx: Int,
        maxHeightPx: Int,
        desktopView: Boolean,
        regionInDocumentPx: Boolean,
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
                // Identical settings to the selection view, so the saved region still
                // describes the same part of the page.
                applyWebViewSettings(webView.settings, context.applicationContext, desktopView)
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
                            maxWidthPx, maxHeightPx, regionInDocumentPx, done, ::finish, 0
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

    private fun attemptCapture(
        handler: Handler,
        view: WebView,
        width: Int,
        region: Rect,
        maxWidthPx: Int,
        maxHeightPx: Int,
        regionInDocumentPx: Boolean,
        done: AtomicBoolean,
        callback: (Bitmap?) -> Unit,
        attempt: Int
    ) {
        handler.postDelayed({
            if (done.get()) return@postDelayed

            val bitmap = try {
                captureNow(view, width, region, maxWidthPx, maxHeightPx, regionInDocumentPx)
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "captureNow threw on attempt $attempt", t)
                null
            }

            if ((bitmap == null || isBlank(bitmap)) && attempt < MAX_CAPTURE_ATTEMPTS) {
                bitmap?.recycle()
                attemptCapture(
                    handler, view, width, region,
                    maxWidthPx, maxHeightPx, regionInDocumentPx, done, callback, attempt + 1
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
        maxHeightPx: Int,
        regionInDocumentPx: Boolean
    ): Bitmap? {
        // A region saved from a zoomable page is in document pixels, while the capture
        // draws the page at its own scale, so the region is scaled into capture pixels.
        // Regions saved before zooming was allowed are already in those pixels.
        val pageScale = if (regionInDocumentPx) pageScaleOf(webView) else 1f

        val fullWidth = max(max(width, webView.width), 1)
        val fullHeight = min(
            max(max((webView.contentHeight * pageScale).roundToInt(), webView.height), 1),
            MAX_PAGE_HEIGHT_PX
        )

        // Lay the page out at full size only when it actually changed, so the retry
        // loop does not re-measure the document on every attempt.
        if (webView.width != fullWidth || webView.height != fullHeight) {
            webView.measure(
                View.MeasureSpec.makeMeasureSpec(fullWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(fullHeight, View.MeasureSpec.EXACTLY)
            )
            webView.layout(0, 0, fullWidth, fullHeight)
        }

        val crop = clampRect(scaleRect(region, pageScale), fullWidth, fullHeight)
        if (crop.width() <= 0 || crop.height() <= 0) return null

        // A detached WebView never receives a frame, so unless it is marked dirty
        // draw() can keep handing back the same unpainted surface on every attempt.
        webView.invalidate()

        // Scale the whole selection into the widget's size rather than cropping it, so
        // the widget still shows everything the user selected.
        val scale = captureScale(crop, maxWidthPx, maxHeightPx)
        val outWidth = max(1, (crop.width() * scale).roundToInt())
        val outHeight = max(1, (crop.height() * scale).roundToInt())

        android.util.Log.i(
            TAG,
            "captureNow full=${fullWidth}x${fullHeight} crop=$crop pageScale=$pageScale " +
                "contentHeight=${webView.contentHeight} scale=$scale out=${outWidth}x${outHeight}"
        )

        val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.scale(scale, scale)
        canvas.translate(-crop.left.toFloat(), -crop.top.toFloat())
        webView.draw(canvas)
        return bitmap
    }

    /**
     * The scale the capture is drawing the page at, in capture pixels per document pixel.
     *
     * `getScale()` has been deprecated since API 17, but it is still the only way to read
     * the scale a WebView actually applied, including the overview-mode scaling a desktop
     * page is given.
     */
    @Suppress("DEPRECATION")
    private fun pageScaleOf(webView: WebView): Float {
        val scale = webView.scale
        return if (scale > 0f) scale else 1f
    }

    /** Scales a document-pixel rectangle into capture pixels. */
    private fun scaleRect(rect: Rect, scale: Float): Rect {
        if (scale == 1f) return rect
        return Rect(
            (rect.left * scale).roundToInt(),
            (rect.top * scale).roundToInt(),
            (rect.right * scale).roundToInt(),
            (rect.bottom * scale).roundToInt()
        )
    }

    private fun clampRect(region: Rect, fullWidth: Int, fullHeight: Int): Rect {
        if (region.isEmpty) return Rect(0, 0, fullWidth, fullHeight)
        val left = region.left.coerceIn(0, fullWidth)
        val top = region.top.coerceIn(0, fullHeight)
        val right = region.right.coerceIn(left, fullWidth)
        val bottom = region.bottom.coerceIn(top, fullHeight)
        return Rect(left, top, right, bottom)
    }

    /**
     * Scale that fits the selection into the widget size and pixel cap, in either
     * direction.
     *
     * A selection smaller than the widget is rendered larger, so the widget shows it at
     * full size rather than magnifying a small capture afterwards. Text is re-rasterised
     * at the larger size, so zooming in stays sharp.
     */
    private fun captureScale(rect: Rect, maxWidthPx: Int, maxHeightPx: Int): Float {
        if (rect.width() <= 0 || rect.height() <= 0) return 1f

        var scale = if (maxWidthPx > 0 || maxHeightPx > 0) MAX_CAPTURE_SCALE else 1f
        if (maxWidthPx > 0) scale = min(scale, maxWidthPx.toFloat() / rect.width().toFloat())
        if (maxHeightPx > 0) scale = min(scale, maxHeightPx.toFloat() / rect.height().toFloat())

        val pixels = rect.width().toDouble() * rect.height().toDouble()
        if (pixels > 0.0 && pixels * scale * scale > MAX_CAPTURE_PIXELS) {
            scale = min(scale, sqrt(MAX_CAPTURE_PIXELS / pixels).toFloat())
        }
        return scale.coerceIn(MIN_CAPTURE_SCALE, MAX_CAPTURE_SCALE)
    }
}
