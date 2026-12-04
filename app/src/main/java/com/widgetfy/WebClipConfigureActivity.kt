package com.widgetfy

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.Toast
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

        applySystemBarInsets(findViewById(R.id.configure_root))

        webView = findViewById(R.id.web_view)
        regionSelector = findViewById(R.id.region_selector)

        webView?.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // Match CaptureEngine exactly: no wide viewport and no zoom keeps the page
            // scale at 1, so view pixels are page pixels and the saved region is exact.
            // Zoom is off because mapping a zoomed selection back to page coordinates
            // needs WebView.getScale(), which has been deprecated since API 17.
            settings.useWideViewPort = false
            settings.loadWithOverviewMode = false
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            // Setter only, so it cannot be reached as a Kotlin property.
            settings.setGeolocationEnabled(false)
            webViewClient = object : WebViewClient() {}
        }

        val urlInput = findViewById<EditText>(R.id.url_input)
        val titleInput = findViewById<EditText>(R.id.title_input)
        val refreshInput = findViewById<EditText>(R.id.refresh_input)
        val loadButton = findViewById<Button>(R.id.load_button)
        val selectButton = findViewById<Button>(R.id.select_button)
        val saveButton = findViewById<Button>(R.id.save_button)
        val invertCheck = findViewById<CheckBox>(R.id.invert_colors)
        val transparentFrameCheck = findViewById<CheckBox>(R.id.transparent_frame)
        val backgroundChoice = findViewById<Spinner>(R.id.background_choice)

        backgroundChoice.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            BACKGROUND_LABELS.map { getString(it) }
        )

        val existing = WebClipPrefs.load(this, appWidgetId)
        urlInput.setText(existing.url)
        titleInput.setText(existing.title)
        refreshInput.setText(existing.refreshMinutes.toString())
        invertCheck.isChecked = existing.invertColors
        transparentFrameCheck.isChecked = existing.transparentFrame
        backgroundChoice.setSelection(
            backgroundIndex(existing.overrideBackground, existing.backgroundColor)
        )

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
            if (url.isBlank()) return@setOnClickListener
            if (!ensureLocalNetworkAccess(url)) return@setOnClickListener
            webView?.loadUrl(url)
        }

        selectButton.setOnClickListener {
            selectingArea = !selectingArea
            regionSelector?.selectionMode = selectingArea
            selectButton.text = if (selectingArea) {
                getString(R.string.selecting_area)
            } else {
                getString(R.string.select_area)
            }
            // The overlay consumes touches while selecting, so the page cannot scroll.
            webView?.isVerticalScrollBarEnabled = !selectingArea
        }

        saveButton.setOnClickListener {
            val url = normalizeUrl(urlInput.text.toString())
            if (url.isBlank()) return@setOnClickListener
            if (!ensureLocalNetworkAccess(url)) return@setOnClickListener

            val requested = refreshInput.text.toString().toIntOrNull()
                ?: WebClipPrefs.DEFAULT_REFRESH_MINUTES
            val refreshMinutes = requested.coerceAtLeast(WebClipPrefs.MIN_REFRESH_MINUTES)
            if (requested < WebClipPrefs.MIN_REFRESH_MINUTES) {
                // Show what will actually be used rather than silently changing it.
                refreshInput.setText(refreshMinutes.toString())
                Toast.makeText(this, R.string.refresh_clamped, Toast.LENGTH_LONG).show()
            }

            saveWidget(
                url = url,
                title = titleInput.text.toString().trim(),
                refreshMinutes = refreshMinutes,
                invertColors = invertCheck.isChecked,
                transparentFrame = transparentFrameCheck.isChecked,
                backgroundChoice = backgroundChoice.selectedItemPosition
            )
        }
    }

    private fun saveWidget(
        url: String,
        title: String,
        refreshMinutes: Int,
        invertColors: Boolean,
        transparentFrame: Boolean,
        backgroundChoice: Int
    ) {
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
                viewportWidthPx = if (viewportWidthPx > 0) {
                    viewportWidthPx
                } else {
                    WebClipPrefs.DEFAULT_VIEWPORT_WIDTH_PX
                },
                refreshMinutes = refreshMinutes,
                title = title,
                invertColors = invertColors,
                transparentFrame = transparentFrame,
                overrideBackground = backgroundChoice != BACKGROUND_KEEP,
                backgroundColor = backgroundColorFor(backgroundChoice)
            )
        )

        // Re-capture and render the widget. Arming the alarm here matters: the system
        // does not call onUpdate() for a widget that has a configuration activity, so
        // without this a freshly saved widget never refreshed on a schedule.
        //
        // Appearance is applied when the widget renders, so changing it takes effect
        // from the render below without needing a new capture.
        val appWidgetManager = AppWidgetManager.getInstance(this)
        WebClipWidgetProvider.render(this, appWidgetManager, appWidgetId)
        WebClipWidgetProvider.armRefresh(this, appWidgetId)
        CaptureJobService.schedule(this, appWidgetId)

        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }

    /**
     * Converts the on-screen selection rectangle to page pixel coordinates.
     *
     * The page scale is pinned to 1 by the WebView settings, so view pixels and page
     * pixels are the same unit and only the scroll offset needs adding.
     */
    private fun computePageRegion(): Rect {
        val selector = regionSelector
        val view = webView
        if (view == null) {
            return Rect(0, 0, WebClipPrefs.DEFAULT_VIEWPORT_WIDTH_PX, MIN_FALLBACK_HEIGHT_PX)
        }

        val scrollX = view.scrollX
        val scrollY = view.scrollY

        if (selector == null || !selector.hasSelection()) {
            // Fall back to the currently visible region.
            val width = if (view.width > 0) view.width else WebClipPrefs.DEFAULT_VIEWPORT_WIDTH_PX
            val height = if (view.height > 0) view.height else MIN_FALLBACK_HEIGHT_PX
            return Rect(scrollX, scrollY, scrollX + width, scrollY + height)
        }

        val sel: RectF = selector.getSelectionRect()
        val left = floor(sel.left).toInt() + scrollX
        val top = floor(sel.top).toInt() + scrollY
        val right = ceil(sel.right).toInt() + scrollX
        val bottom = ceil(sel.bottom).toInt() + scrollY

        return Rect(left, top, maxOf(right, left + 1), maxOf(bottom, top + 1))
    }

    private fun normalizeUrl(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.contains("://")) trimmed else "https://$trimmed"
    }

    /**
     * Android 17 requires ACCESS_LOCAL_NETWORK for apps that target it to reach
     * anything on the LAN, so clipping a router page or a home dashboard would
     * otherwise fail. Only asked for when the URL actually points at a local address.
     *
     * Returns true when loading may proceed.
     */
    private fun ensureLocalNetworkAccess(url: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return true
        if (!isLocalHost(hostOf(url))) return true
        if (checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return true
        }
        Toast.makeText(this, R.string.local_network_rationale, Toast.LENGTH_LONG).show()
        requestPermissions(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK), REQ_LOCAL_NETWORK)
        return false
    }

    private fun hostOf(url: String): String {
        val host = try {
            Uri.parse(url).host
        } catch (t: Throwable) {
            null
        }
        return host?.removePrefix("[")?.removeSuffix("]") ?: ""
    }

    private fun isLocalHost(host: String): Boolean {
        val h = host.lowercase()
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "::1") return true
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
        // IPv6 link-local and unique-local ranges.
        if (h.startsWith("fe80") || h.startsWith("fc") || h.startsWith("fd")) return true

        val parts = h.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return when {
            octets[0] == 10 -> true
            octets[0] == 127 -> true
            octets[0] == 192 && octets[1] == 168 -> true
            octets[0] == 172 && octets[1] in 16..31 -> true
            octets[0] == 169 && octets[1] == 254 -> true
            else -> false
        }
    }

    private companion object {
        const val REQ_LOCAL_NETWORK = 4101
        const val MIN_FALLBACK_HEIGHT_PX = 480

        const val BACKGROUND_KEEP = 0
        const val BACKGROUND_TRANSPARENT = 1
        const val BACKGROUND_BLACK = 2
        const val BACKGROUND_DARK_GREY = 3
        const val BACKGROUND_LIGHT_GREY = 4
        const val BACKGROUND_WHITE = 5

        val BACKGROUND_LABELS = listOf(
            R.string.bg_keep,
            R.string.bg_transparent,
            R.string.bg_black,
            R.string.bg_dark_grey,
            R.string.bg_light_grey,
            R.string.bg_white
        )

        fun backgroundColorFor(choice: Int): Int = when (choice) {
            BACKGROUND_TRANSPARENT -> 0x00000000
            BACKGROUND_BLACK -> 0xFF000000.toInt()
            BACKGROUND_DARK_GREY -> 0xFF212121.toInt()
            BACKGROUND_LIGHT_GREY -> 0xFFEEEEEE.toInt()
            BACKGROUND_WHITE -> 0xFFFFFFFF.toInt()
            else -> WebClipPrefs.DEFAULT_BACKGROUND_COLOR
        }

        fun backgroundIndex(override: Boolean, color: Int): Int {
            if (!override) return BACKGROUND_KEEP
            return when (color) {
                0x00000000 -> BACKGROUND_TRANSPARENT
                0xFF000000.toInt() -> BACKGROUND_BLACK
                0xFF212121.toInt() -> BACKGROUND_DARK_GREY
                0xFFEEEEEE.toInt() -> BACKGROUND_LIGHT_GREY
                0xFFFFFFFF.toInt() -> BACKGROUND_WHITE
                else -> BACKGROUND_KEEP
            }
        }
    }
}
