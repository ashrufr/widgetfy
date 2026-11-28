package com.widgetfy

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import kotlin.math.ceil
import kotlin.math.floor

class WebClipConfigureActivity : Activity() {

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private var webView: WebView? = null
    private var regionSelector: RegionSelectorView? = null
    private var selectingArea = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_webclip_configure)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        // Default cancellation result.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        webView = findViewById(R.id.web_view)
        regionSelector = findViewById(R.id.region_selector)

        webView?.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            webViewClient = object : WebViewClient() {}
        }

        val urlInput = findViewById<EditText>(R.id.url_input)
        val titleInput = findViewById<EditText>(R.id.title_input)
        val refreshInput = findViewById<EditText>(R.id.refresh_input)
        val loadButton = findViewById<Button>(R.id.load_button)
        val selectButton = findViewById<Button>(R.id.select_button)
        val saveButton = findViewById<Button>(R.id.save_button)

        val existing = WebClipPrefs.load(this, appWidgetId)
        urlInput.setText(existing.url)
        titleInput.setText(existing.title)
        refreshInput.setText(existing.refreshMinutes.toString())

        if (existing.url.isNotBlank()) webView?.loadUrl(existing.url)
        webView?.post {
            val view = webView ?: return@post
            if (existing.viewportWidthPx > 0 && view.width > 0) {
                val scale = view.width.toFloat() / existing.viewportWidthPx
                regionSelector?.setSelectionRect(
                    RectF(
                        existing.region.left * scale,
                        existing.region.top * scale,
                        existing.region.right * scale,
                        existing.region.bottom * scale
                    )
                )
            }
        }

        loadButton.setOnClickListener {
            val url = normalizeUrl(urlInput.text.toString())
            if (url.isNotBlank()) {
                webView?.loadUrl(url)
            }
        }

        selectButton.setOnClickListener {
            selectingArea = !selectingArea
            regionSelector?.selectionMode = selectingArea
            selectButton.text = if (selectingArea) getString(R.string.selecting_area) else getString(R.string.select_area)
            if (selectingArea) {
                // Disable scrolling while selecting.
                webView?.isVerticalScrollBarEnabled = false
            } else {
                webView?.isVerticalScrollBarEnabled = true
            }
        }

        saveButton.setOnClickListener {
            saveWidget(
                url = normalizeUrl(urlInput.text.toString()),
                title = titleInput.text.toString().trim(),
                refreshMinutes = refreshInput.text.toString().toIntOrNull()?.coerceAtLeast(1)
                    ?: WebClipPrefs.DEFAULT_REFRESH_MINUTES
            )
        }
    }

    private fun saveWidget(url: String, title: String, refreshMinutes: Int) {
        if (url.isBlank()) {
            setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            finish()
            return
        }

        val region = computePageRegion()
        val viewportWidthPx = webView?.width ?: WebClipPrefs.DEFAULT_VIEWPORT_WIDTH_PX

        WebClipPrefs.save(
            this,
            appWidgetId,
            WebClipPrefs(
                url = url,
                region = region,
                viewportWidthPx = if (viewportWidthPx > 0) viewportWidthPx else WebClipPrefs.DEFAULT_VIEWPORT_WIDTH_PX,
                refreshMinutes = refreshMinutes,
                title = title
            )
        )

        // Re-capture and render the widget.
        val appWidgetManager = AppWidgetManager.getInstance(this)
        WebClipWidgetProvider.render(this, appWidgetManager, appWidgetId)
        CaptureJobService.schedule(this, appWidgetId)

        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }

    /** Convert the on-screen selection rectangle to webpage pixel coordinates. */
    private fun computePageRegion(): Rect {
        val selector = regionSelector
        val view = webView
        if (selector == null || view == null || !selector.hasSelection()) {
            // Fall back to currently visible region.
            val scrollX = view?.scrollX ?: 0
            val scrollY = view?.scrollY ?: 0
            val w = view?.width ?: WebClipPrefs.DEFAULT_VIEWPORT_WIDTH_PX
            val h = view?.height ?: WebClipPrefs.DEFAULT_VIEWPORT_WIDTH_PX
            return Rect(scrollX, scrollY, scrollX + w, scrollY + h)
        }

        val sel: RectF = selector.getSelectionRect()
        val scale = view.scale.takeIf { it > 0f } ?: 1f
        val scrollX = view.scrollX * scale
        val scrollY = view.scrollY * scale

        val left = floor(sel.left + scrollX).toInt()
        val top = floor(sel.top + scrollY).toInt()
        val right = ceil(sel.right + scrollX).toInt()
        val bottom = ceil(sel.bottom + scrollY).toInt()

        return Rect(left, top, maxOf(right, left + 1), maxOf(bottom, top + 1))
    }

    private fun normalizeUrl(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.contains("://")) trimmed else "https://$trimmed"
    }
}
