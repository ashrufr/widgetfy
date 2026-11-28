package com.widgetfy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Renders a webpage offscreen and captures a cropped bitmap of a region.
 *
 * Must be called on the main thread. The callback is invoked on the main thread.
 * If capture fails, the callback receives null.
 */
object CaptureEngine {

    private const val DEFAULT_VIEWPORT_WIDTH_PX = 1080
    private const val MIN_VIEWPORT_HEIGHT_PX = 480
    private const val SETTLE_DELAY_MS = 250L
    private const val MAX_CAPTURE_ATTEMPTS = 16

    fun captureRegion(
        context: Context,
        url: String,
        region: Rect,
        viewportWidthPx: Int,
        callback: (Bitmap?) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            val webView = WebView(context.applicationContext)
            try {
                webView.settings.javaScriptEnabled = true
                webView.settings.domStorageEnabled = true
                webView.settings.useWideViewPort = false
                webView.settings.loadWithOverviewMode = false
                webView.settings.builtInZoomControls = false
                webView.settings.displayZoomControls = false
                webView.settings.offscreenPreRaster = true
                webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                webView.setWillNotDraw(false)
                webView.visibility = View.VISIBLE
                webView.setBackgroundColor(android.graphics.Color.WHITE)
                webView.scrollTo(0, 0)
                webView.isDrawingCacheEnabled = true

                val width = if (viewportWidthPx > 0) viewportWidthPx else DEFAULT_VIEWPORT_WIDTH_PX
                var pageFinished = false

                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, finishedUrl: String?) {
                        if (pageFinished) return
                        pageFinished = true
                        attemptCapture(mainHandler, view, width, region, callback, 0)
                    }
                }

                // Give the WebView a concrete viewport before loading.
                val initialHeight = maxOf(region.bottom, MIN_VIEWPORT_HEIGHT_PX)
                webView.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(initialHeight, View.MeasureSpec.EXACTLY)
                )
                webView.layout(0, 0, width, initialHeight)
                webView.loadUrl(url)
            } catch (t: Throwable) {
                try {
                    webView.destroy()
                } catch (ignored: Throwable) {
                }
                callback(null)
            }
        }
    }

    private fun attemptCapture(
        handler: Handler,
        view: WebView,
        width: Int,
        region: Rect,
        callback: (Bitmap?) -> Unit,
        attempt: Int
    ) {
        handler.postDelayed({
            val bitmap = try {
                captureNow(view, width, region)
            } catch (t: Throwable) {
                null
            }
            if ((bitmap == null || isBlank(bitmap)) && attempt < MAX_CAPTURE_ATTEMPTS) {
                attemptCapture(handler, view, width, region, callback, attempt + 1)
                return@postDelayed
            }
            try {
                view.destroy()
            } catch (ignored: Throwable) {
            }
            callback(bitmap)
        }, SETTLE_DELAY_MS)
    }

    private fun isBlank(bitmap: Bitmap): Boolean {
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

    private fun captureNow(webView: WebView, width: Int, region: Rect): Bitmap? {
        val contentHeight = webView.contentHeight
        val fullWidth = maxOf(width, webView.width, 1)
        val fullHeight = maxOf(contentHeight, webView.contentHeight, webView.height, 1)

        webView.measure(
            View.MeasureSpec.makeMeasureSpec(fullWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(fullHeight, View.MeasureSpec.EXACTLY)
        )
        webView.layout(0, 0, fullWidth, fullHeight)
        webView.requestLayout()
        webView.invalidate()
        webView.buildDrawingCache()

        val full = Bitmap.createBitmap(fullWidth, fullHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(full)
        webView.draw(canvas)

        val cropRect = safeCropRect(region, fullWidth, fullHeight)
        return if (cropRect.width() > 0 && cropRect.height() > 0 && cropRect != Rect(0, 0, fullWidth, fullHeight)) {
            val cropped = Bitmap.createBitmap(full, cropRect.left, cropRect.top, cropRect.width(), cropRect.height())
            if (cropped != full) full.recycle()
            cropped
        } else {
            full
        }
    }

    private fun safeCropRect(region: Rect, fullWidth: Int, fullHeight: Int): Rect {
        if (region.isEmpty) return Rect(0, 0, fullWidth, fullHeight)
        val left = region.left.coerceIn(0, fullWidth)
        val top = region.top.coerceIn(0, fullHeight)
        val right = region.right.coerceIn(left, fullWidth)
        val bottom = region.bottom.coerceIn(top, fullHeight)
        return Rect(left, top, right, bottom)
    }
}
