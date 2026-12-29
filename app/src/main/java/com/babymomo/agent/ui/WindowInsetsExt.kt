package com.babymomo.agent.ui

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Ensures the activity's content fits cleanly within the usable screen area:
 * below the notification/status bar & display cutout, above the system navigation buttons/gesture bar,
 * and above the on-screen keyboard (IME).
 */
fun AppCompatActivity.applyScreenInsets(
    rootView: View,
    includeIme: Boolean = true,
    onImeChanged: ((imeVisible: Boolean) -> Unit)? = null
) {
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = true
        isAppearanceLightNavigationBars = true
    }

    ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
        val mask = WindowInsetsCompat.Type.systemBars() or
            WindowInsetsCompat.Type.displayCutout() or
            (if (includeIme) WindowInsetsCompat.Type.ime() else 0)
        val bars = insets.getInsets(mask)
        v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        onImeChanged?.invoke(insets.isVisible(WindowInsetsCompat.Type.ime()))
        insets
    }
    ViewCompat.requestApplyInsets(rootView)
}
