package top.niunaijun.blackboxa.ui.theme

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import top.niunaijun.blackboxa.R

/**
 * One selectable non-dynamic palette: just a seed color — both variants are
 * generated from it (see Schemes.kt), contrast post-pass applied so the
 * picker previews show exactly what PhantomTheme will render.
 */
class SchemePalette(val nameRes: Int, val seed: Color) {
    val light: ColorScheme by lazy { contrastScheme(seedColorScheme(seed, false), false) }
    val dark: ColorScheme by lazy { contrastScheme(seedColorScheme(seed, true), true) }
}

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
 * Seed colors copied from the user's reference app's palette picker; the
 * light/dark schemes are GENERATED from each seed (Schemes.kt), so there is
 * no hand-tuned table to keep in sync anymore. The remaining XML chrome
 * (launcher/welcome splash) keeps its own graphite palette in colors.xml /
 * values-night — it no longer mirrors this catalog.
 */
private val Palettes: List<SchemePalette> =
        listOf(
                SchemePalette(R.string.palette_violet, Color(0xFF6750A4)),
                SchemePalette(R.string.palette_emerald, Color(0xFF006C4C)),
                SchemePalette(R.string.palette_rose, Color(0xFF984061)),
                SchemePalette(R.string.palette_amber, Color(0xFF7A5900)),
                SchemePalette(R.string.palette_ocean, Color(0xFF00639B)),
        )
