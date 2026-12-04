package com.widgetfy

import android.os.Build
import android.view.View
import android.view.WindowInsets

/**
 * Pads [root] by the system bars and display cutout, on top of whatever padding the
 * layout already declares.
 *
 * Edge-to-edge is enforced for apps targeting Android 15 and higher, so without this
 * the top of a form sits underneath the status bar.
 */
fun applySystemBarInsets(root: View) {
    val baseLeft = root.paddingLeft
    val baseTop = root.paddingTop
    val baseRight = root.paddingRight
    val baseBottom = root.paddingBottom

    root.setOnApplyWindowInsetsListener { view, insets ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
        } else {
            @Suppress("DEPRECATION")
            view.setPadding(
                baseLeft + insets.systemWindowInsetLeft,
                baseTop + insets.systemWindowInsetTop,
                baseRight + insets.systemWindowInsetRight,
                baseBottom + insets.systemWindowInsetBottom
            )
        }
        insets
    }
    root.requestApplyInsets()
}
