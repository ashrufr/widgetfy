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
    private const val SETTLE_DELAY_MS = 500L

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
                WebView.enableSlowWholeDocumentDraw()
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

                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, finishedUrl: String?) {
                        mainHandler.postDelayed({
                            val bitmap = try {
                                captureNow(view, width, region)
                            } catch (t: Throwable) {
                                null
                            }
                            try {
                                view.destroy()
                            } catch (ignored: Throwable) {
                            }
                            callback(bitmap)
                        }, SETTLE_DELAY_MS)
                    }
                }

                // Give the WebView a concrete viewport before loading.
                webView.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                webView.layout(0, 0, width, webView.measuredHeight)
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
        // Prefer Chromium's recorded page picture; fall back to direct view drawing.
        val picture = webView.capturePicture()
        if (picture.width > 0 && picture.height > 0) {
            picture.draw(canvas)
        } else {
            webView.draw(canvas)
        }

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
