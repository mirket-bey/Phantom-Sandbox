package top.niunaijun.blackboxa.view.setup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackbox.fake.frameworks.BLocationManager
import top.niunaijun.blackbox.fake.spoof.LocaleDefaults
import top.niunaijun.blackbox.fake.spoof.TunnelConfig
import top.niunaijun.blackbox.fake.spoof.TunnelDefaults
import top.niunaijun.blackbox.fake.spoof.TunnelStore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.ModeCard
import top.niunaijun.blackboxa.ui.PhantomScaffold
import top.niunaijun.blackboxa.ui.SectionHeader
import top.niunaijun.blackboxa.ui.SettingRow
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.ui.theme.ThemePrefs
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.fake.FollowMyLocationOverlay
import top.niunaijun.blackboxa.view.locale.LanguageCatalog
import top.niunaijun.blackboxa.view.locale.OptionPickerDialog
import top.niunaijun.blackboxa.view.locale.regionLabel
import top.niunaijun.blackboxa.view.locale.regionOptions
import top.niunaijun.blackboxa.view.main.MainActivity
import top.niunaijun.blackboxa.view.profile.ProfileSettingsActivity

/**
 * First-run wizard (2026-12-11, user ask): on a fresh install the app asks the
 * handful of questions that shape everything downstream — theme, the default
 * language/region (outermost cascade ring), whether tunnels should default to
 * Tor, and a default fake-location spot. WelcomeActivity routes here until
 * [markConfigured] records a decision (completing OR skipping both count — the
 * wizard must never nag twice). Everything stays editable in Settings.
 */
class SetupActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PhantomTheme {
                SetupScreen(onDone = {
                    markConfigured(this)
                    MainActivity.start(this)
                    finish()
                })
            }
        }
    }

    companion object {
        private const val PREFS = "PhantomSetup"
        private const val KEY_CONFIGURED = "configured"

        fun isConfigured(context: Context): Boolean =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .getBoolean(KEY_CONFIGURED, false)

        fun markConfigured(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_CONFIGURED, true)
                    .apply()
        }

        fun start(context: Context) {
            context.startActivity(Intent(context, SetupActivity::class.java))
        }
    }
}

@Composable
private fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- theme (applies live through ThemePrefs' snapshot state) -----------
    val mode = ThemePrefs.modeState.intValue
    val paletteIndex = ThemePrefs.paletteState.intValue

    // ---- default language & region (outermost cascade ring) ----------------
    var defCountry by remember { mutableStateOf(LocaleDefaults.get().countryId) }
    var defLanguage by remember { mutableStateOf(LocaleDefaults.get().language) }
    var pickRegion by remember { mutableStateOf(false) }
    var pickLanguage by remember { mutableStateOf(false) }

    // ---- default tunnel mode ------------------------------------------------
    var tunnelMode by remember { mutableStateOf(TunnelDefaults.get().mode) }
    var proxyUrl by remember { mutableStateOf("") }
    var urlError by remember { mutableStateOf<String?>(null) }

    // ---- default fake spot (system-wide slot, same as User defaults) --------
    var defLoc by remember { mutableStateOf<BLocation?>(null) }
    LaunchedEffect(Unit) {
        defLoc =
                withContext(Dispatchers.IO) {
                    BLocationManager.get().getDefaultLocation(ProfileSettingsActivity.SYSTEM_USER)
                }
    }
    val mapLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                result ->
                if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                    val lat = result.data!!.getDoubleExtra("latitude", 0.0)
                    val lon = result.data!!.getDoubleExtra("longitude", 0.0)
                    BLocationManager.get()
                            .setDefaultLocation(
                                    ProfileSettingsActivity.SYSTEM_USER,
                                    BLocation(lat, lon),
                            )
                    defLoc = BLocation(lat, lon)
                    context.toast(
                            context.getString(
                                    R.string.set_location,
                                    String.format(java.util.Locale.US, "%.4f, %.4f", lat, lon),
                            )
                    )
                }
            }

    PhantomScaffold(
            title = stringResource(R.string.wizard_welcome),
            actions = { TextButton(onClick = onDone) { Text(stringResource(R.string.wizard_skip)) } },
    ) {
        Text(
                stringResource(R.string.wizard_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SectionHeader(stringResource(R.string.wizard_theme))
        Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModeCard(mode == ThemePrefs.MODE_SYSTEM,
                    stringResource(R.string.theme_follow_system), "") {
                ThemePrefs.setMode(ThemePrefs.MODE_SYSTEM)
            }
            ModeCard(mode == ThemePrefs.MODE_LIGHT,
                    stringResource(R.string.theme_light), "") {
                ThemePrefs.setMode(ThemePrefs.MODE_LIGHT)
            }
            ModeCard(mode == ThemePrefs.MODE_DARK,
                    stringResource(R.string.theme_dark), "") {
                ThemePrefs.setMode(ThemePrefs.MODE_DARK)
            }
        }
        // Palette swatches: seed colors are the palette's identity; live-apply.
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemePrefs.palettes().forEachIndexed { index, palette ->
                Box(
                        modifier =
                                Modifier.size(40.dp)
                                        .clip(CircleShape)
                                        .background(palette.seed)
                                        .border(
                                                if (index == paletteIndex) 3.dp else 0.dp,
                                                MaterialTheme.colorScheme.onBackground,
                                                CircleShape,
                                        )
                                        .clickable { ThemePrefs.setPalette(index) },
                        contentAlignment = Alignment.Center,
                ) {}
            }
        }
        Text(
                stringResource(ThemePrefs.palettes()[paletteIndex].nameRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SectionHeader(stringResource(R.string.locale_section))
        SettingRow(
                title = stringResource(R.string.locale_region),
                summary =
                        regionLabel(
                                defCountry,
                                stringResource(R.string.locale_no_region_default),
                        ),
                onClick = { pickRegion = true },
        )
        SettingRow(
                title = stringResource(R.string.locale_language),
                summary =
                        if (defLanguage.isEmpty()) stringResource(R.string.locale_no_lang_default)
                        else LanguageCatalog.label(defLanguage),
                onClick = { pickLanguage = true },
        )
        if (pickRegion) {
            OptionPickerDialog(
                    title = stringResource(R.string.locale_region),
                    options =
                            regionOptions(stringResource(R.string.locale_no_region_default)),
                    selected = defCountry,
                    onDismiss = { pickRegion = false },
                    onPick = { v ->
                        pickRegion = false
                        defCountry = v
                        LocaleDefaults.set(v, defLanguage)
                    },
            )
        }
        if (pickLanguage) {
            OptionPickerDialog(
                    title = stringResource(R.string.locale_language),
                    options =
                            LanguageCatalog.options(stringResource(R.string.locale_no_lang_default)),
                    selected = defLanguage,
                    onDismiss = { pickLanguage = false },
                    onPick = { v ->
                        pickLanguage = false
                        defLanguage = v
                        LocaleDefaults.set(defCountry, v)
                    },
            )
        }

        SectionHeader(stringResource(R.string.tunnel_mode))
        Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModeCard(tunnelMode == TunnelConfig.Mode.NONE,
                    stringResource(R.string.tunnel_direct),
                    stringResource(R.string.tunnel_direct_desc)) {
                tunnelMode = TunnelConfig.Mode.NONE
            }
            ModeCard(tunnelMode == TunnelConfig.Mode.TOR,
                    stringResource(R.string.tunnel_tor),
                    stringResource(R.string.tunnel_tor_desc)) {
                tunnelMode = TunnelConfig.Mode.TOR
            }
            ModeCard(tunnelMode == TunnelConfig.Mode.CUSTOM_PROXY,
                    stringResource(R.string.tunnel_custom),
                    stringResource(R.string.tunnel_custom_desc)) {
                tunnelMode = TunnelConfig.Mode.CUSTOM_PROXY
            }
        }
        if (tunnelMode == TunnelConfig.Mode.CUSTOM_PROXY) {
            OutlinedTextField(
                    value = proxyUrl,
                    onValueChange = {
                        proxyUrl = it
                        urlError = null
                    },
                    label = { Text(stringResource(R.string.tunnel_custom_url)) },
                    supportingText = {
                        Text(
                                urlError
                                        ?: stringResource(R.string.tunnel_custom_hint)
                                        ?: ""
                        )
                    },
                    isError = urlError != null,
                    singleLine = true,
            )
        }

        SectionHeader(stringResource(R.string.default_fake_location))
        SettingRow(
                title = stringResource(R.string.default_fake_location),
                summary =
                        if (defLoc == null) stringResource(R.string.fake_location_follow_region)
                        else
                                String.format(
                                        java.util.Locale.US,
                                        "%.4f, %.4f",
                                        defLoc!!.latitude,
                                        defLoc!!.longitude,
                                ),
                onClick = { mapLauncher.launch(Intent(context, FollowMyLocationOverlay::class.java)) },
        )
        if (defLoc != null) {
            SettingRow(
                    title = stringResource(R.string.fake_location_follow_region_instead),
                    onClick = {
                        BLocationManager.get()
                                .setDefaultLocation(ProfileSettingsActivity.SYSTEM_USER, null)
                        defLoc = null
                        context.toast(R.string.fake_location_default_cleared)
                    },
            )
        }

        Spacer(Modifier.height(20.dp))
        Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val trimmed = proxyUrl.trim()
                    if (tunnelMode == TunnelConfig.Mode.CUSTOM_PROXY) {
                        val err = TunnelConfig.proxyUrlError(trimmed)
                        if (err != null) {
                            urlError = err
                            return@Button
                        }
                    }
                    urlError = null
                    // Persist the tunnel decision as BOTH the global default (new
                    // profiles) and profile 0's own config (what launches now).
                    val next = TunnelDefaults.get().withMode(tunnelMode)
                            .let { if (tunnelMode == TunnelConfig.Mode.CUSTOM_PROXY) it.withCustomProxyUrl(trimmed) else it }
                    TunnelDefaults.set(next)
                    TunnelStore.set(0, next)
                    onDone()
                },
        ) {
            Text(stringResource(R.string.wizard_done))
        }
        urlError?.let {
            Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
