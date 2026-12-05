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
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.PopupWindow
import android.widget.Spinner
import android.widget.Toast
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

class WebClipConfigureActivity : Activity() {

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private var webView: WebView? = null
    private var regionSelector: RegionSelectorView? = null
    private var selectingArea = false
    private var saving = false
    private var optionsPopup: PopupWindow? = null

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

        val urlInput = findViewById<EditText>(R.id.url_input)
        val loadButton = findViewById<Button>(R.id.load_button)
        val selectButton = findViewById<Button>(R.id.select_button)
        val saveButton = findViewById<Button>(R.id.save_button)
        val optionsButton = findViewById<View>(R.id.options_button)

        // Title, refresh interval and appearance live in a popup, so the page keeps the
        // screen. The popup is built once and reused, which keeps whatever was typed
        // into it across being opened and closed.
        val optionsView = layoutInflater.inflate(
            R.layout.popup_webclip_options,
            findViewById(R.id.configure_root),
            false
        )
        val titleInput = optionsView.findViewById<EditText>(R.id.title_input)
        val refreshInput = optionsView.findViewById<EditText>(R.id.refresh_input)
        val invertCheck = optionsView.findViewById<CheckBox>(R.id.invert_colors)
        val transparentFrameCheck = optionsView.findViewById<CheckBox>(R.id.transparent_frame)
        val desktopCheck = optionsView.findViewById<CheckBox>(R.id.desktop_view)
        val backgroundChoice = optionsView.findViewById<Spinner>(R.id.background_choice)

        optionsPopup = buildOptionsPopup(optionsView)
        optionsButton.setOnClickListener {
            val popup = optionsPopup ?: return@setOnClickListener
            if (popup.isShowing) {
                popup.dismiss()
            } else {
                popup.showAsDropDown(optionsButton, dropDownOffsetX(optionsButton, popup), 0)
            }
        }
        optionsView.findViewById<View>(R.id.done_button).setOnClickListener {
            optionsPopup?.dismiss()
        }

        val existing = WebClipPrefs.load(this, appWidgetId)

        // Same helper the capture uses, so both views always agree.
        webView?.settings?.let { applyWebViewSettings(it, this, existing.desktopView) }
        webView?.webViewClient = object : WebViewClient() {}

        backgroundChoice.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            BACKGROUND_LABELS.map { getString(it) }
        )

        urlInput.setText(existing.url)
        titleInput.setText(existing.title)
        refreshInput.setText(existing.refreshMinutes.toString())
        invertCheck.isChecked = existing.invertColors
        transparentFrameCheck.isChecked = existing.transparentFrame
        desktopCheck.isChecked = existing.desktopView
        backgroundChoice.setSelection(
            backgroundIndex(existing.overrideBackground, existing.backgroundColor)
        )

        desktopCheck.setOnCheckedChangeListener { _, checked ->
            webView?.settings?.let { applyWebViewSettings(it, this, checked) }
            // The layout changes with the user agent, so a rectangle drawn on the old
            // layout no longer describes the same part of the page.
            regionSelector?.setSelectionRect(RectF())
            selectingArea = false
            regionSelector?.selectionMode = false
            selectButton.text = getString(R.string.select_area)
            val url = normalizeUrl(urlInput.text.toString())
            if (url.isNotBlank()) webView?.loadUrl(url)
        }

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

            // The page can be zoomed and scrolled, so the region has to come from the
            // page itself before anything is stored.
            if (saving) return@setOnClickListener
            saving = true
            computePageRegion { region, pageScale ->
                saveWidget(
                    url = url,
                    region = region,
                    pageScale = pageScale,
                    title = titleInput.text.toString().trim(),
                    refreshMinutes = refreshMinutes,
                    invertColors = invertCheck.isChecked,
                    transparentFrame = transparentFrameCheck.isChecked,
                    desktopView = desktopCheck.isChecked,
                    backgroundChoice = backgroundChoice.selectedItemPosition
                )
            }
        }
    }

    private fun saveWidget(
        url: String,
        region: Rect,
        pageScale: Float,
        title: String,
        refreshMinutes: Int,
        invertColors: Boolean,
        transparentFrame: Boolean,
        desktopView: Boolean,
        backgroundChoice: Int
    ) {
        if (url.isBlank()) {
            setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            finish()
            return
        }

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
                backgroundColor = backgroundColorFor(backgroundChoice),
                desktopView = desktopView,
                regionInDocumentPx = true
            )
        )

        // Re-capture and render the widget. Arming the alarm here matters: the system
        // does not call onUpdate() for a widget that has a configuration activity, so
        // without this a freshly saved widget never refreshed on a schedule.
        //
        // Appearance is applied when the widget renders, so changing it takes effect
        // from the render below without needing a new capture.
        val appWidgetManager = AppWidgetManager.getInstance(this)
        // Ask the host for a widget whose image area is the size of the selection, before
        // anything reads the widget's size. A host that keeps its own size gets the
        // capture stretched to fill it instead.
        WidgetSizing.requestSizeForRegion(
            this,
            appWidgetId,
            region,
            title.isNotBlank(),
            pageScale
        )
        WebClipWidgetProvider.render(this, appWidgetManager, appWidgetId)
        WebClipWidgetProvider.armRefresh(this, appWidgetId)
        CaptureJobService.schedule(this, appWidgetId)

        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }

    /**
     * Converts the on-screen selection to the page's own document pixels and hands it,
     * with the scale the capture will render at, to [onReady].
     *
     * The page can be scrolled and zoomed, so view pixels are not page pixels. The page
     * answers with `visualViewport` — where the visible part sits in the document and how
     * wide it is — which converts the selection without the deprecated
     * `WebView.getScale()`. Document pixels are what the capture crops, whichever zoom
     * level the selection was drawn at.
     *
     * If the page cannot answer, the mapping falls back to the unzoomed one this screen
     * used before zooming was allowed.
     */
    private fun computePageRegion(onReady: (Rect, Float) -> Unit) {
        val view = webView
        val selector = regionSelector
        val density = resources.displayMetrics.density
        if (view == null || view.width <= 0) {
            onReady(
                Rect(0, 0, WebClipPrefs.DEFAULT_VIEWPORT_WIDTH_PX, MIN_FALLBACK_HEIGHT_PX),
                density
            )
            return
        }

        val selection = if (selector != null && selector.hasSelection()) {
            selector.getSelectionRect()
        } else {
            // Nothing selected: capture whatever is on screen.
            RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
        }

        view.evaluateJavascript(VIEWPORT_SCRIPT) { raw ->
            val viewport = parseViewport(raw)
            if (viewport == null) {
                onReady(unzoomedRegion(selection), density)
                return@evaluateJavascript
            }

            // Document pixels per view pixel, from the width the page reports for the
            // part of it that fills the view.
            val documentPerView = viewport[2] / view.width.toFloat()
            val left = floor(viewport[0] + selection.left * documentPerView).toInt()
            val top = floor(viewport[1] + selection.top * documentPerView).toInt()
            val right = ceil(viewport[0] + selection.right * documentPerView).toInt()
            val bottom = ceil(viewport[1] + selection.bottom * documentPerView).toInt()
            val region = Rect(left, top, maxOf(right, left + 1), maxOf(bottom, top + 1))
            // The layout width does not move with the user's zoom, so dividing the view
            // width by it gives the scale the capture renders at — which is what the
            // widget is sized against.
            val pageScale = if (viewport[4] > 0f) view.width / viewport[4] else density
            onReady(region, pageScale)
        }
    }

    /**
     * Reads the `pageLeft,pageTop,width,height,layoutWidth` the page reported. Anything
     * unexpected returns null so the caller can fall back.
     */
    private fun parseViewport(raw: String?): FloatArray? {
        val text = raw?.trim()?.removeSurrounding("\"") ?: return null
        if (text.isEmpty() || text == "none" || text == "null") return null
        val parts = text.split(",")
        if (parts.size != 5) return null

        val values = FloatArray(5)
        for (i in parts.indices) {
            val value = parts[i].toFloatOrNull() ?: return null
            if (!value.isFinite()) return null
            values[i] = value
        }
        // A viewport with no width cannot be divided by.
        if (values[2] <= 0f || values[3] <= 0f) return null
        return values
    }

    /** Selection in page pixels for an unzoomed page, as this screen mapped it before. */
    private fun unzoomedRegion(selection: RectF): Rect {
        val view = webView
            ?: return Rect(0, 0, WebClipPrefs.DEFAULT_VIEWPORT_WIDTH_PX, MIN_FALLBACK_HEIGHT_PX)
        val left = floor(selection.left).toInt() + view.scrollX
        val top = floor(selection.top).toInt() + view.scrollY
        val right = ceil(selection.right).toInt() + view.scrollX
        val bottom = ceil(selection.bottom).toInt() + view.scrollY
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

    /**
     * Builds the popup holding the options that are not needed while picking a region.
     *
     * It is focusable so its text fields take input, and the background is what lets a
     * tap outside dismiss it. The height is capped so a short screen scrolls the panel
     * instead of losing the bottom of it.
     */
    private fun buildOptionsPopup(optionsView: View): PopupWindow {
        val density = resources.displayMetrics.density
        val margin = (POPUP_MARGIN_DP * density).roundToInt()
        val width = min(
            (POPUP_MAX_WIDTH_DP * density).roundToInt(),
            resources.displayMetrics.widthPixels - 2 * margin
        )

        // Measured first so the cap below has something to compare against.
        optionsView.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val height = min(
            optionsView.measuredHeight,
            (resources.displayMetrics.heightPixels * POPUP_MAX_HEIGHT_FRACTION).roundToInt()
        )

        return PopupWindow(optionsView, width, height, true).apply {
            isFocusable = true
            isOutsideTouchable = true
            setBackgroundDrawable(resources.getDrawable(R.drawable.popup_background, theme))
            elevation = POPUP_ELEVATION_DP * density
        }
    }

    /**
     * Horizontal offset that keeps the popup a margin away from the right edge.
     *
     * `showAsDropDown` lines the popup up with the anchor and only pulls it back on
     * screen, which leaves a panel this wide touching the edge.
     */
    private fun dropDownOffsetX(anchor: View, popup: PopupWindow): Int {
        val location = IntArray(2)
        anchor.getLocationOnScreen(location)
        val margin = (POPUP_MARGIN_DP * resources.displayMetrics.density).roundToInt()
        return resources.displayMetrics.widthPixels - margin - popup.width - location[0]
    }

    private companion object {
        const val REQ_LOCAL_NETWORK = 4101
        const val MIN_FALLBACK_HEIGHT_PX = 480

        /**
         * Asks the page where the visible part sits in the document — page offset and
         * width in document pixels — and how wide the document is laid out. Plain
         * numbers, so nothing has to be parsed as JSON, and "none" when the page has no
         * visual viewport.
         */
        const val VIEWPORT_SCRIPT =
            "(function(){var v=window.visualViewport;if(!v){return 'none';}" +
                "return [v.pageLeft,v.pageTop,v.width,v.height," +
                "document.documentElement.clientWidth].join(',');})()"

        const val POPUP_MARGIN_DP = 8
        const val POPUP_MAX_WIDTH_DP = 340
        const val POPUP_MAX_HEIGHT_FRACTION = 0.7f
        const val POPUP_ELEVATION_DP = 8f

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
