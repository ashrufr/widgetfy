package com.widgetfy

import android.content.Context
import android.webkit.WebSettings

/**
 * Applies the WebView settings shared by the selection view and the capture view.
 *
 * Both views must be configured identically and laid out at the same width, because
 * the page layout the user selects from has to be the layout the capture renders.
 * Keeping this in one place is what guarantees that, including for the desktop view
 * option.
 *
 * Zooming is allowed: the saved region is in the page's own document pixels, so a
 * selection drawn at any zoom level still maps onto the same part of the page.
 */
fun applyWebViewSettings(settings: WebSettings, context: Context, desktopView: Boolean) {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    // Gestures need the built-in mechanisms; the on-screen zoom buttons stay hidden.
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    settings.setSupportZoom(true)
    settings.offscreenPreRaster = true
    // Rendering an arbitrary page never needs local file or content access.
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.javaScriptCanOpenWindowsAutomatically = false
    settings.setSupportMultipleWindows(false)
    // Setter only, so it cannot be reached as a Kotlin property.
    settings.setGeolocationEnabled(false)

    if (desktopView) {
        settings.userAgentString = desktopUserAgent(context)
        // A desktop layout needs a wide viewport, zoomed out to fit the view width.
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
    } else {
        // Null restores the system default user agent.
        settings.userAgentString = null
        settings.useWideViewPort = false
        settings.loadWithOverviewMode = false
    }
}

/**
 * Builds a desktop user agent from the device's own default.
 *
 * Deriving it keeps the Chrome version current instead of pinning one that will age.
 * The platform token is replaced and the "Mobile" token dropped, which is what sites
 * key on when choosing between their mobile and desktop layouts.
 *
 * Android 17 reduces the default WebView user agent; overriding it is unaffected, and
 * this deliberately does not append to the default string.
 */
fun desktopUserAgent(context: Context): String {
    val default = try {
        WebSettings.getDefaultUserAgent(context)
    } catch (t: Throwable) {
        ""
    }
    val open = default.indexOf('(')
    val close = default.indexOf(')', open)
    if (open < 0 || close <= open) return FALLBACK_DESKTOP_UA

    return default
        .replaceRange(open, close + 1, "(X11; Linux x86_64)")
        .replace(" Mobile ", " ")
}

private const val FALLBACK_DESKTOP_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/125.0.0.0 Safari/537.36"
