package com.masterclock.app.ui.theme

import com.masterclock.app.logic.AppColors
import com.masterclock.app.logic.AppFont
import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.masterclock.app.logic.FlavorConfig

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.drawscope.ContentDrawScope

private object NoIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode {
        return object : DelegatableNode, androidx.compose.ui.Modifier.Node() {}
    }
    override fun hashCode(): Int = -1
    override fun equals(other: Any?): Boolean = other === this
}

/** Whether this phone has wallpaper colours to give: Android 12 and later. */
val hasDynamicColors: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** The scrim under the navigation bar's buttons where it is not see-through, as enableEdgeToEdge has them. */
internal fun navigationBarScrim(lightBars: Boolean): Int =
    if (lightBars) android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF) else android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)

@Composable
fun MasterClockTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    appColors: AppColors = AppColors.BLUE,
    eInkDarkMode: Boolean = false,
    pureBlack: Boolean = false,
    appFont: AppFont = AppFont.SYSTEM,
    content: @Composable () -> Unit
) {
    val isEInk = FlavorConfig.isEInk()
    
    val colorScheme = when {
        isEInk -> {
            if (eInkDarkMode) {
                // Reversed Colors
                EInkColorScheme.copy(
                    primary = EInkWhite,
                    onPrimary = EInkBlack,
                    primaryContainer = EInkWhite,
                    onPrimaryContainer = EInkBlack,
                    background = EInkBlack,
                    onBackground = EInkWhite,
                    surface = EInkBlack,
                    onSurface = EInkWhite,
                    outline = EInkWhite,
                    surfaceContainerLow = EInkBlack
                )
            } else EInkColorScheme
        }
        appColors == AppColors.DYNAMIC && hasDynamicColors -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        // Material's own. Light is Expressive's palette; the dark one is plain Material's, which has
        // no expressive dark palette.
        appColors == AppColors.VIOLET -> if (darkTheme) darkColorScheme() else expressiveLightColorScheme()
        // The app's own: the choice of a new install, and what Dynamic falls back on where Android
        // has no wallpaper colours -- settings can arrive from a phone that had them.
        darkTheme -> defaultDarkColorScheme()
        else -> defaultLightColorScheme()
    }.let { scheme ->
        // Pure black: the screen's own background and the surfaces drawn flat on it, so an OLED pixel is
        // off. The raised containers -- cards, dialogs, the clock's toolbar -- keep their dark grey, or
        // they would vanish into the black around them.
        if (pureBlack && darkTheme && !isEInk) scheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceDim = Color.Black,
            surfaceContainerLowest = Color.Black,
        ) else scheme
    }

    val typography = appFont.typography(if (isEInk) EInkTypography else Typography)

    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = (view.context as Activity).window
        // Both bars follow the app's theme. Only the status bar did, so with the app dark on a light
        // system -- or the other way round -- the navigation bar's buttons could vanish into it.
        val lightBars = (!darkTheme && !isEInk) || (isEInk && !eInkDarkMode)
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
        }
        // On Android 8.0 to 9 the navigation bar is not see-through: enableEdgeToEdge gives it a
        // scrim, light or dark by the system's theme, once as the activity starts. With the app Dark
        // or Black on a light system the buttons above turned white on a bar left nearly white. The
        // scrim follows the app's theme too; they are enableEdgeToEdge's own two. Android 10 and
        // later draw the bar see-through and need nothing, and before 8.0 the buttons are always
        // white, on a scrim that is always dark.
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O..Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            window.navigationBarColor = navigationBarScrim(lightBars)
        }
    }

    CompositionLocalProvider(
        LocalIndication provides if (isEInk) NoIndication else LocalIndication.current,
        LocalClockFontFamily provides appFont.clockFamily(),
    ) {
        if (isEInk) {
            // E Ink keeps the plain theme: a spring that overshoots leaves a trace of every frame there.
            MaterialTheme(colorScheme = colorScheme, typography = typography, content = content)
        } else {
            // Material 3 Expressive: its motion, springs that overshoot a little, for every component
            // that moves, and the expressive defaults of the components that read them. The colours
            // are the ones chosen in the settings, whichever they are, and Black stays black.
            MaterialExpressiveTheme(
                colorScheme = colorScheme,
                motionScheme = MotionScheme.expressive(),
                typography = typography,
                content = content,
            )
        }
    }
}
