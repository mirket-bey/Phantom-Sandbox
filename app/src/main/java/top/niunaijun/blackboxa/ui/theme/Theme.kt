package top.niunaijun.blackboxa.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * App-wide Compose theme.
 *
 * The scheme is picked from [ThemePrefs] (Appearance screen):
 *  - wallpaper colors (Material You) when enabled and supported,
 *  - otherwise the selected static palette,
 * and in light or dark form according to the night-mode choice, with
 * "follow system" delegating to [isSystemInDarkTheme].
 *
 * Because every input here is read from Compose snapshot state, changing any
 * choice recomposes this and every screen below it immediately.
 *
 * Rendered with [MaterialExpressiveTheme] (Material 3 Expressive, material3
 * 1.4.0): the expressive shape scale (extraSmall..extraExtraLarge, including
 * the "increased" morphing pair) and the spring-based MotionScheme, so the
 * components that opt into expressive motion morph rather than cross-fade.
 * Colors stay entirely ours — the dynamic/palette decision above is passed
 * through unchanged.
 *
 * The still-XML screens get the same decisions through AppCompatDelegate
 * (night mode) and DynamicColors (wallpaper palette, registered at process
 * start in App.onCreate).
 */
@Composable
fun PhantomTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dark = ThemePrefs.isDarkResolved(systemDark)
    val dynamic = ThemePrefs.supportsDynamic && ThemePrefs.dynamicState.value

    val colorScheme: ColorScheme =
            if (dynamic) {
                // Wallpaper schemes get the same contrast post-pass the seed
                // palettes are built with, so cards/inks behave identically
                // either way.
                val base =
                        if (dark) dynamicDarkColorScheme(context)
                        else dynamicLightColorScheme(context)
                contrastScheme(base, dark)
            } else {
                val palette = ThemePrefs.palette()
                if (dark) palette.dark else palette.light
            }

    MaterialExpressiveTheme(colorScheme = colorScheme, content = content)
}
