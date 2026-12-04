package com.widgetfy

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.Toast

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        applySystemBarInsets(findViewById(R.id.main_root))

        findViewById<Button>(R.id.add_webclip).setOnClickListener {
            pinWidget(WebClipWidgetProvider::class.java)
        }

        findViewById<Button>(R.id.battery_settings).setOnClickListener {
            openBatteryOptimisationSettings()
        }
    }

    private fun pinWidget(providerClass: Class<*>) {
        val appWidgetManager = AppWidgetManager.getInstance(this)
        if (appWidgetManager.isRequestPinAppWidgetSupported) {
            appWidgetManager.requestPinAppWidget(ComponentName(this, providerClass), null, null)
        } else {
            Toast.makeText(this, R.string.pin_unsupported, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Periodic refresh runs on alarms and jobs, which aggressive battery management
     * will defer or drop. Sending the user to the settings screen is the reliable fix;
     * requesting the exemption directly needs a permission that Play restricts.
     */
    private fun openBatteryOptimisationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                })
            } catch (ignored: Throwable) {
                Toast.makeText(this, R.string.battery_settings_unavailable, Toast.LENGTH_LONG).show()
            }
        }
    }
}
