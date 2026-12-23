package com.masterclock.paper.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.masterclock.app.logic.AppFont
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.mudita.mmd.ThemeMMD
import com.mudita.mmd.eInkTypography

/**
 * The E-Ink build's theme: Mudita's own ThemeMMD, which brings their monochrome scheme, the Lato
 * type scale and ripples turned off everywhere. The colours, type scale and indication used to be
 * written out here by hand in their shape; they come from the library now, and only the reversed
 * scheme, which MMD does not offer, is this app's.
 */
@Composable
fun MasterClockTheme(
    eInkDarkMode: Boolean = false,
    appFont: AppFont = AppFont.SYSTEM,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = (view.context as Activity).window
        // Both bars: only the status bar followed, so with reversed colours the navigation bar's
        // buttons stayed dark on black.
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !eInkDarkMode
            isAppearanceLightNavigationBars = !eInkDarkMode
        }
        // On Android 8.0 to 9 the navigation bar is not see-through: enableEdgeToEdge gives it a
        // scrim once, as the activity starts, light or dark by the system's theme and not by this
        // app's colours. Reversed on a light system, the buttons above turned white on a bar left
        // nearly white. The phone app does the same, with enableEdgeToEdge's own two scrims.
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O..Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            window.navigationBarColor =
                if (eInkDarkMode) android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)
                else android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        }
    }

    ThemeMMD(
        colorScheme = if (eInkDarkMode) EInkDarkColorScheme else EInkLightColorScheme,
        // MMD's type scale, its sizes and weights; in Lato, its own face, unless another is chosen.
        typography = appFont.typography(eInkTypography),
    ) {
        CompositionLocalProvider(LocalClockFontFamily provides appFont.clockFamily(), content = content)
    }
}
