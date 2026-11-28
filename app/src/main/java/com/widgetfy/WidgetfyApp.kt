package com.widgetfy

import android.app.Application
import android.webkit.WebView

class WidgetfyApp : Application() {

    override fun onCreate() {
        super.onCreate()
        WebView.enableSlowWholeDocumentDraw()
    }
}
