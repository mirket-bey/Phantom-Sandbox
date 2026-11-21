package top.niunaijun.blackboxa.ui.theme

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Paints the system status bar with [container] and flips the icon
 * appearance to match its luminance.
 *
 * The XML statusBarColor (theme attr) mirrors only the static graphite
 * palette — a Compose screen running the violet/dynamic/wallpaper scheme
 * would otherwise sit under a graphite-gray bar while drawing its own
 * colored top bar right below it. This makes the bar follow the ACTUAL
 * scheme live (palette switch recomposes us), so the bar always reads as
 * the top of the header it touches.
 */
@Composable
fun PhantomStatusBar(container: Color) {
    val view = LocalView.current
    val lightIcons = container.luminance() < 0.5f
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        window.statusBarColor = container.toArgb()
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !lightIcons
    }
}
