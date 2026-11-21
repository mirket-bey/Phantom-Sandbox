package top.niunaijun.blackboxa.ui.theme

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import top.niunaijun.blackboxa.R

/** One selectable non-dynamic color scheme, with the name shown in the picker. */
data class SchemePalette(
        val nameRes: Int,
        val light: ColorScheme,
        val dark: ColorScheme,
)

/**
 * User-facing appearance preferences (Appearance screen) + the static
 * palette catalog.
 *
 * The values live in SharedPreferences but are ALSO exposed as Compose
 * snapshot state ([modeState]/[dynamicState]/[paletteState]) so every
 * PhantomTheme recomposes the instant a choice is made — no activity
 * restart needed on the Compose side. The still-XML screens follow dark mode
 * through [AppCompatDelegate] (which recreates them), but their dynamic-vs-
 * graphite decision is taken once at process start (DynamicColors is a
 * lifecycle callback registered in App.onCreate), so that toggle says
 * "applies on next start" in the UI.
 */
object ThemePrefs {

    const val MODE_SYSTEM = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2

    /** Material You exists from Android 12 up; below that "wallpaper colors" is disabled. */
    val supportsDynamic: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val modeState = mutableIntStateOf(MODE_SYSTEM)
    val dynamicState = mutableStateOf(true)
    val paletteState = mutableIntStateOf(0)

    private const val PREFS = "appearance"
    private const val KEY_MODE = "night_mode"
    private const val KEY_DYNAMIC = "dynamic_colors"
    private const val KEY_PALETTE = "palette"

    private lateinit var prefs: SharedPreferences

    /** Read persisted values. Call once from Application.onCreate (main thread). */
    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        modeState.intValue = prefs.getInt(KEY_MODE, MODE_SYSTEM)
        dynamicState.value = prefs.getBoolean(KEY_DYNAMIC, true)
        paletteState.intValue = prefs.getInt(KEY_PALETTE, 0).coerceIn(Palettes.indices)
        applyNightMode()
    }

    /**
     * Snapshot for App.onCreate: DynamicColors must know at process start
     * whether to wrap XML activities at all.
     */
    fun dynamicEnabledAtStart(): Boolean =
            supportsDynamic && prefs.getBoolean(KEY_DYNAMIC, true)

    fun setMode(mode: Int) {
        modeState.intValue = mode
        prefs.edit().putInt(KEY_MODE, mode).apply()
        applyNightMode()
    }

    fun setDynamic(enabled: Boolean) {
        dynamicState.value = enabled
        prefs.edit().putBoolean(KEY_DYNAMIC, enabled).apply()
    }

    fun setPalette(index: Int) {
        paletteState.intValue = index.coerceIn(Palettes.indices)
        prefs.edit().putInt(KEY_PALETTE, paletteState.intValue).apply()
    }

    fun palette(): SchemePalette = Palettes[paletteState.intValue]

    /** The selectable catalog, in picker order. */
    fun palettes(): List<SchemePalette> = Palettes

    /** True when the effective scheme right now is dark (resolves "follow system"). */
    fun isDarkResolved(systemDark: Boolean): Boolean =
            when (modeState.intValue) {
                MODE_DARK -> true
                MODE_LIGHT -> false
                else -> systemDark
            }

    private fun applyNightMode() {
        AppCompatDelegate.setDefaultNightMode(
                when (modeState.intValue) {
                    MODE_DARK -> AppCompatDelegate.MODE_NIGHT_YES
                    MODE_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
        )
    }
}

/**
 * The static palettes used when wallpaper colors are off (or unsupported).
 * Graphite is the Compose mirror of the XML M3 palette — keep both dark
 * variants in sync with res/values-night/colors.xml so XML and Compose
 * screens agree while the migration is unfinished.
 */
private val Palettes: List<SchemePalette> =
        listOf(
                SchemePalette(
                        nameRes = R.string.palette_graphite,
                        light =
                                lightColorScheme(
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
                                        background = Color(0xFFFCFCFC),
                                        onBackground = Color(0xFF1B1C1C),
                                        surface = Color(0xFFFCFCFC),
                                        onSurface = Color(0xFF1B1C1C),
                                        surfaceVariant = Color(0xFFE0E3E3),
                                        onSurfaceVariant = Color(0xFF434747),
                                        outline = Color(0xFF737777),
                                        outlineVariant = Color(0xFFC3C7C7),
                                ),
                        dark =
                                darkColorScheme(
                                        primary = Color(0xFFC3C6C6),
                                        onPrimary = Color(0xFF2D3131),
                                        primaryContainer = Color(0xFF464848),
                                        onPrimaryContainer = Color(0xFFDFE3E3),
                                        secondary = Color(0xFFC0C7C7),
                                        onSecondary = Color(0xFF2A3131),
                                        secondaryContainer = Color(0xFF424848),
                                        onSecondaryContainer = Color(0xFFD8E3E3),
                                        tertiary = Color(0xFFBEC6DC),
                                        onTertiary = Color(0xFF283041),
                                        tertiaryContainer = Color(0xFF3E4758),
                                        onTertiaryContainer = Color(0xFFDAE2F9),
                                        background = Color(0xFF1B1C1C),
                                        onBackground = Color(0xFFE4E2E2),
                                        surface = Color(0xFF1B1C1C),
                                        onSurface = Color(0xFFE4E2E2),
                                        surfaceVariant = Color(0xFF434747),
                                        onSurfaceVariant = Color(0xFFC3C7C7),
                                        outline = Color(0xFF8D9191),
                                        outlineVariant = Color(0xFF434747),
                                ),
                ),
                SchemePalette(
                        nameRes = R.string.palette_ocean,
                        light =
                                lightColorScheme(
                                        primary = Color(0xFF26618C),
                                        onPrimary = Color(0xFFFFFFFF),
                                        primaryContainer = Color(0xFFCBE6FF),
                                        onPrimaryContainer = Color(0xFF001E2F),
                                        secondary = Color(0xFF51606C),
                                        onSecondary = Color(0xFFFFFFFF),
                                        secondaryContainer = Color(0xFFD4E5F3),
                                        onSecondaryContainer = Color(0xFF0D1D28),
                                        tertiary = Color(0xFF685878),
                                        onTertiary = Color(0xFFFFFFFF),
                                        tertiaryContainer = Color(0xFFEEDCFF),
                                        onTertiaryContainer = Color(0xFF231532),
                                        background = Color(0xFFFBFCFF),
                                        onBackground = Color(0xFF1A1C1E),
                                        surface = Color(0xFFFBFCFF),
                                        onSurface = Color(0xFF1A1C1E),
                                        surfaceVariant = Color(0xFFDFE3EB),
                                        onSurfaceVariant = Color(0xFF42474E),
                                        outline = Color(0xFF73777F),
                                        outlineVariant = Color(0xFFC2C7CF),
                                ),
                        dark =
                                darkColorScheme(
                                        primary = Color(0xFF92C9FF),
                                        onPrimary = Color(0xFF00344E),
                                        primaryContainer = Color(0xFF004B6E),
                                        onPrimaryContainer = Color(0xFFCBE6FF),
                                        secondary = Color(0xFFB8C9DA),
                                        onSecondary = Color(0xFF23323D),
                                        secondaryContainer = Color(0xFF394954),
                                        onSecondaryContainer = Color(0xFFD4E5F3),
                                        tertiary = Color(0xFFD2B9EB),
                                        onTertiary = Color(0xFF3A2B49),
                                        tertiaryContainer = Color(0xFF514262),
                                        onTertiaryContainer = Color(0xFFEEDCFF),
                                        background = Color(0xFF191C1E),
                                        onBackground = Color(0xFFE2E2E5),
                                        surface = Color(0xFF191C1E),
                                        onSurface = Color(0xFFE2E2E5),
                                        surfaceVariant = Color(0xFF42474E),
                                        onSurfaceVariant = Color(0xFFC2C7CF),
                                        outline = Color(0xFF8D9299),
                                        outlineVariant = Color(0xFF42474E),
                                ),
                ),
                SchemePalette(
                        nameRes = R.string.palette_violet,
                        light =
                                lightColorScheme(
                                        primary = Color(0xFF6750A4),
                                        onPrimary = Color(0xFFFFFFFF),
                                        primaryContainer = Color(0xFFEADDFF),
                                        onPrimaryContainer = Color(0xFF21005D),
                                        secondary = Color(0xFF625B71),
                                        onSecondary = Color(0xFFFFFFFF),
                                        secondaryContainer = Color(0xFFE8DEF8),
                                        onSecondaryContainer = Color(0xFF1D192B),
                                        tertiary = Color(0xFF7D5260),
                                        onTertiary = Color(0xFFFFFFFF),
                                        tertiaryContainer = Color(0xFFFFD8E4),
                                        onTertiaryContainer = Color(0xFF31111D),
                                        background = Color(0xFFFEF7FF),
                                        onBackground = Color(0xFF1D1B20),
                                        surface = Color(0xFFFEF7FF),
                                        onSurface = Color(0xFF1D1B20),
                                        surfaceVariant = Color(0xFFE7E0EC),
                                        onSurfaceVariant = Color(0xFF49454F),
                                        outline = Color(0xFF79747E),
                                        outlineVariant = Color(0xFFCAC4D0),
                                ),
                        dark =
                                darkColorScheme(
                                        primary = Color(0xFFD0BCFF),
                                        onPrimary = Color(0xFF381E72),
                                        primaryContainer = Color(0xFF4F378B),
                                        onPrimaryContainer = Color(0xFFEADDFF),
                                        secondary = Color(0xFFCCC2DC),
                                        onSecondary = Color(0xFF332D41),
                                        secondaryContainer = Color(0xFF4A4458),
                                        onSecondaryContainer = Color(0xFFE8DEF8),
                                        tertiary = Color(0xFFEFB8C8),
                                        onTertiary = Color(0xFF492532),
                                        tertiaryContainer = Color(0xFF633B48),
                                        onTertiaryContainer = Color(0xFFFFD8E4),
                                        background = Color(0xFF141218),
                                        onBackground = Color(0xFFE6E0E9),
                                        surface = Color(0xFF141218),
                                        onSurface = Color(0xFFE6E0E9),
                                        surfaceVariant = Color(0xFF49454F),
                                        onSurfaceVariant = Color(0xFFCAC4D0),
                                        outline = Color(0xFF938F99),
                                        outlineVariant = Color(0xFF49454F),
                                ),
                ),
                SchemePalette(
                        nameRes = R.string.palette_forest,
                        light =
                                lightColorScheme(
                                        primary = Color(0xFF3F6A4B),
                                        onPrimary = Color(0xFFFFFFFF),
                                        primaryContainer = Color(0xFFC0F0CA),
                                        onPrimaryContainer = Color(0xFF00210F),
                                        secondary = Color(0xFF526355),
                                        onSecondary = Color(0xFFFFFFFF),
                                        secondaryContainer = Color(0xFFD5E8D6),
                                        onSecondaryContainer = Color(0xFF101F14),
                                        tertiary = Color(0xFF586271),
                                        onTertiary = Color(0xFFFFFFFF),
                                        tertiaryContainer = Color(0xFFDCE7F1),
                                        onTertiaryContainer = Color(0xFF151F2C),
                                        background = Color(0xFFFCFDF8),
                                        onBackground = Color(0xFF1A1C19),
                                        surface = Color(0xFFFCFDF8),
                                        onSurface = Color(0xFF1A1C19),
                                        surfaceVariant = Color(0xFFDFE4DD),
                                        onSurfaceVariant = Color(0xFF434843),
                                        outline = Color(0xFF737973),
                                        outlineVariant = Color(0xFFC3C8C2),
                                ),
                        dark =
                                darkColorScheme(
                                        primary = Color(0xFFA4D9A4),
                                        onPrimary = Color(0xFF0C3922),
                                        primaryContainer = Color(0xFF275137),
                                        onPrimaryContainer = Color(0xFFC0F0CA),
                                        secondary = Color(0xFFB9CCB9),
                                        onSecondary = Color(0xFF243428),
                                        secondaryContainer = Color(0xFF3A4B3E),
                                        onSecondaryContainer = Color(0xFFD5E8D6),
                                        tertiary = Color(0xFFC0C7DD),
                                        onTertiary = Color(0xFF2A3442),
                                        tertiaryContainer = Color(0xFF404B59),
                                        onTertiaryContainer = Color(0xFFDCE7F1),
                                        background = Color(0xFF191C1A),
                                        onBackground = Color(0xFFE1E3DF),
                                        surface = Color(0xFF191C1A),
                                        onSurface = Color(0xFFE1E3DF),
                                        surfaceVariant = Color(0xFF434843),
                                        onSurfaceVariant = Color(0xFFC3C8C2),
                                        outline = Color(0xFF8D938D),
                                        outlineVariant = Color(0xFF434843),
                                ),
                ),
                SchemePalette(
                        nameRes = R.string.palette_ember,
                        light =
                                lightColorScheme(
                                        primary = Color(0xFF8C4A2E),
                                        onPrimary = Color(0xFFFFFFFF),
                                        primaryContainer = Color(0xFFFFDBCC),
                                        onPrimaryContainer = Color(0xFF380D00),
                                        secondary = Color(0xFF74584C),
                                        onSecondary = Color(0xFFFFFFFF),
                                        secondaryContainer = Color(0xFFFFDBCE),
                                        onSecondaryContainer = Color(0xFF2A160D),
                                        tertiary = Color(0xFF5F6132),
                                        onTertiary = Color(0xFFFFFFFF),
                                        tertiaryContainer = Color(0xFFE5E7BC),
                                        onTertiaryContainer = Color(0xFF1C1D00),
                                        background = Color(0xFFFFF8F6),
                                        onBackground = Color(0xFF221A16),
                                        surface = Color(0xFFFFF8F6),
                                        onSurface = Color(0xFF221A16),
                                        surfaceVariant = Color(0xFFF1DFD7),
                                        onSurfaceVariant = Color(0xFF50453F),
                                        outline = Color(0xFF83756E),
                                        outlineVariant = Color(0xFFD5C3BC),
                                ),
                        dark =
                                darkColorScheme(
                                        primary = Color(0xFFFFB59A),
                                        onPrimary = Color(0xFF5A2000),
                                        primaryContainer = Color(0xFF733517),
                                        onPrimaryContainer = Color(0xFFFFDBCC),
                                        secondary = Color(0xFFE3BDAE),
                                        onSecondary = Color(0xFF422A20),
                                        secondaryContainer = Color(0xFF5A4035),
                                        onSecondaryContainer = Color(0xFFFFDBCE),
                                        tertiary = Color(0xFFC9CB90),
                                        onTertiary = Color(0xFF313209),
                                        tertiaryContainer = Color(0xFF47491D),
                                        onTertiaryContainer = Color(0xFFE5E7BC),
                                        background = Color(0xFF1A110E),
                                        onBackground = Color(0xFFF0DFD9),
                                        surface = Color(0xFF1A110E),
                                        onSurface = Color(0xFFF0DFD9),
                                        surfaceVariant = Color(0xFF50453F),
                                        onSurfaceVariant = Color(0xFFD5C3BC),
                                        outline = Color(0xFF9E8E87),
                                        outlineVariant = Color(0xFF50453F),
                                ),
                ),
        )
