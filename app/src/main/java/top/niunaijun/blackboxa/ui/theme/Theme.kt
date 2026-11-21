package top.niunaijun.blackboxa.ui.theme

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * Static "graphite" scheme — the Compose mirror of the M3 XML palette in
 * res/values/colors.xml. Used as the fallback below Android 12, where no
 * wallpaper-derived (Material You) scheme exists. Keep the two in sync if the
 * brand colors ever change.
 */
private val GraphiteLight = lightColorScheme(
        primary = Color(0xFF3F3F3F),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE4E2E2),
        onPrimaryContainer = Color(0xFF1D1B1C),
        secondary = Color(0xFF5C5E5E),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE0E2E2),
        onSecondaryContainer = Color(0xFF191C1C),
        tertiary = Color(0xFF5B5D64),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE0E2EA),
        onTertiaryContainer = Color(0xFF181A20),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFFCFCFC),
        onBackground = Color(0xFF1B1C1C),
        surface = Color(0xFFFCFCFC),
        onSurface = Color(0xFF1B1C1C),
        surfaceVariant = Color(0xFFE0E3E3),
        onSurfaceVariant = Color(0xFF434747),
        outline = Color(0xFF737777),
        outlineVariant = Color(0xFFC3C7C7),
)

/**
 * App-wide Compose theme. On Android 12+ the color scheme is the user's
 * Material You (wallpaper-derived) scheme — the same one DynamicColors feeds
 * to the still-XML screens, so both UI layers stay in sync. The app currently
 * forces light mode (the XML theme does too); wire in isSystemInDarkTheme()
 * and dynamicDarkColorScheme when a dark mode ships.
 */
@Composable
fun PhantomTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colorScheme: ColorScheme =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicLightColorScheme(context)
            } else {
                GraphiteLight
            }
    MaterialTheme(colorScheme = colorScheme, content = content)
}
