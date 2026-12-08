package top.niunaijun.blackboxa.view.profile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackbox.fake.frameworks.BLocationManager
import top.niunaijun.blackbox.fake.spoof.LocaleDefaults
import top.niunaijun.blackbox.fake.spoof.TunnelConfig
import top.niunaijun.blackbox.fake.spoof.TunnelDefaults
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.ModeCard
import top.niunaijun.blackboxa.ui.SectionHeader
import top.niunaijun.blackboxa.ui.SettingRow
import top.niunaijun.blackboxa.ui.theme.PhantomStatusBar
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.ui.tonalCard
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.fake.FakeManagerActivity
import top.niunaijun.blackboxa.view.fake.FollowMyLocationOverlay
import top.niunaijun.blackboxa.view.locale.AppLocaleActivity
import top.niunaijun.blackboxa.view.locale.LanguageCatalog
import top.niunaijun.blackboxa.view.locale.OptionPickerDialog
import top.niunaijun.blackboxa.view.locale.regionOptions
import top.niunaijun.blackboxa.view.locale.regionLabel
import top.niunaijun.blackboxa.view.tunnel.TorExitPickerDialog
import top.niunaijun.blackboxa.view.tunnel.torExitSummary

/**
 * The system defaults screen — what a profile (or an app inside it) falls back
 * to when it has nothing of its own: the default tunnel mode (TunnelStore
 * falls back to TunnelDefaults when a profile has no tunnel.json, so this is
 * real engine behavior, not just UI) and the default fake location.
 *
 * The old three-ring cascade (app > profile > system, with a copy-to-defaults
 * middle screen) was removed on the user's call (2026-11-22): profile entries
 * live in the home overflow already, per-app fake location lives in the app's
 * long-press menu, so this screen is only ever about defaults.
 */
class ProfileSettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PhantomTheme { DefaultsScreen(onBack = { finish() }) } }
    }

    companion object {
        /** The system-wide slot of the engine's default-location store. */
        const val SYSTEM_USER = -1

        fun start(context: Context) {
            context.startActivity(Intent(context, ProfileSettingsActivity::class.java))
        }
    }
}

@Composable
private fun Shell(title: String, onBack: () -> Unit, content: @Composable (Modifier) -> Unit) {
    PhantomStatusBar(MaterialTheme.colorScheme.primaryContainer)
    Scaffold(
            topBar = {
                TopAppBar(
                        // Same top band as the rest of the app (see MainActivity).
                        colors =
                                TopAppBarDefaults.topAppBarColors(
                                        containerColor =
                                                MaterialTheme.colorScheme.primaryContainer,
                                        titleContentColor =
                                                MaterialTheme.colorScheme.onPrimaryContainer,
                                        navigationIconContentColor =
                                                MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                        title = { Text(title) },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = null,
                                )
                            }
                        },
                )
            },
    ) { insets ->
        Column(
                modifier =
                        Modifier.fillMaxSize()
                                .padding(insets)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content(Modifier)
            Spacer(Modifier.size(24.dp))
        }
    }
}

@Composable
private fun DefaultsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val initial = remember { TunnelDefaults.get() }
    var mode by remember { mutableStateOf(initial.mode) }
    // Proxy URL now edited here too (the home 3-dot tunnel entry was removed —
    // this screen is the one place that writes tunnel defaults).
    var proxyUrl by remember { mutableStateOf(initial.customProxyUrl ?: "") }
    // Where Tor circuits may exit (see TorExitPickerDialog); saved with the rest.
    var exitSel by remember { mutableStateOf(initial.torExitCountries) }
    var showExitPicker by remember { mutableStateOf(false) }
    // null while the first binder query is in flight; summary falls back to
    // the "follow region" text until it lands.
    var defLoc by remember { mutableStateOf<BLocation?>(null) }
    // System-wide language/region defaults (outermost cascade ring; LocaleDefaults).
    val scope = rememberCoroutineScope()
    var defCountry by remember { mutableStateOf(LocaleDefaults.get().countryId) }
    var defLanguage by remember { mutableStateOf(LocaleDefaults.get().language) }
    var pickDefRegion by remember { mutableStateOf(false) }
    var pickDefLanguage by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { defLoc = BLocationManager.get().getDefaultLocation(ProfileSettingsActivity.SYSTEM_USER) }

    val mapLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                result ->
                if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                    val lat = result.data!!.getDoubleExtra("latitude", 0.0)
                    val lon = result.data!!.getDoubleExtra("longitude", 0.0)
                    BLocationManager.get().setDefaultLocation(ProfileSettingsActivity.SYSTEM_USER, BLocation(lat, lon))
                    defLoc = BLocation(lat, lon)
                    context.toast(
                            context.getString(
                                    R.string.set_location,
                                    String.format(java.util.Locale.US, "%.4f, %.4f", lat, lon),
                            )
                    )
                }
            }

    Shell(title = stringResource(R.string.user_defaults), onBack = onBack) {
        Text(
                stringResource(R.string.defaults_header),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SectionHeader(stringResource(R.string.tunnel_mode))
        // The inner group Column breaks the parent's spacedBy chain — cards
        // stacked here need their own gap or they touch (2026-11-28 polish).
        Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModeCard(mode == TunnelConfig.Mode.NONE,
                    stringResource(R.string.tunnel_direct),
                    stringResource(R.string.tunnel_direct_desc)) { mode = TunnelConfig.Mode.NONE }
            ModeCard(mode == TunnelConfig.Mode.TOR,
                    stringResource(R.string.tunnel_tor),
                    stringResource(R.string.tunnel_tor_desc)) { mode = TunnelConfig.Mode.TOR }
            ModeCard(mode == TunnelConfig.Mode.CUSTOM_PROXY,
                    stringResource(R.string.tunnel_custom),
                    stringResource(R.string.tunnel_custom_desc)) { mode = TunnelConfig.Mode.CUSTOM_PROXY }
        }
        if (mode == TunnelConfig.Mode.CUSTOM_PROXY) {
            OutlinedTextField(
                    value = proxyUrl,
                    onValueChange = { proxyUrl = it },
                    label = { Text(stringResource(R.string.tunnel_custom_url)) },
                    placeholder = { Text(stringResource(R.string.tunnel_custom_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
        Button(
                onClick = {
                    val trimmed = proxyUrl.trim()
                    // Validate with the same parser the tunnel uses at start, so
                    // the form can never accept a URL that only fails as a dead
                    // bridge later.
                    if (mode == TunnelConfig.Mode.CUSTOM_PROXY &&
                                    TunnelConfig.proxyUrlError(trimmed) != null) {
                        context.toast(R.string.tunnel_custom_hint)
                        return@Button
                    }
                    // Build on the stored defaults so invisible fields survive.
                    val next = TunnelDefaults.get().withMode(mode).withCustomProxyUrl(trimmed)
                            .withTorExitCountries(exitSel)
                    if (TunnelDefaults.set(next)) {
                        context.toast(R.string.tunnel_saved)
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            Text(stringResource(R.string.tunnel_save))
        }

        if (mode == TunnelConfig.Mode.TOR) {
            SectionHeader(stringResource(R.string.tor_exit))
            SettingRow(stringResource(R.string.tor_exit_entry), torExitSummary(exitSel)) {
                showExitPicker = true
            }
        }

        SectionHeader(stringResource(R.string.fake_location))
        // The full per-app fake-location list (moved here from the home 3-dot).
        // It is keyed by profile; opened on the first real profile (User 0).
        SettingRow(
                stringResource(R.string.fake_location),
                stringResource(R.string.fake_location_apps_summary),
        ) {
            context.startActivity(
                    Intent(context, FakeManagerActivity::class.java)
                            .putExtra("userID", 0)
            )
        }
        SettingRow(
                stringResource(R.string.default_fake_location),
                defLoc?.let { String.format(java.util.Locale.US, "%.4f, %.4f", it.latitude, it.longitude) }
                        ?: stringResource(R.string.fake_location_follow_region),
        ) {
            mapLauncher.launch(Intent(context, FollowMyLocationOverlay::class.java))
        }
        if (defLoc != null) {
            SettingRow(stringResource(R.string.fake_location_follow_region_instead), "") {
                BLocationManager.get().setDefaultLocation(ProfileSettingsActivity.SYSTEM_USER, null)
                defLoc = null
                context.toast(R.string.fake_location_default_cleared)
            }
        }

        // Language & region (2026-12-08): the outermost ring — profiles that leave a
        // field unset inherit these, apps inherit their profile. Rows save immediately,
        // like the fake-location rows above.
        SectionHeader(stringResource(R.string.locale_section))
        SettingRow(
                stringResource(R.string.locale_default_region),
                regionLabel(defCountry, stringResource(R.string.locale_no_region_default)),
        ) {
            pickDefRegion = true
        }
        SettingRow(
                stringResource(R.string.locale_default_language),
                if (defLanguage.isEmpty()) stringResource(R.string.locale_no_lang_default)
                else LanguageCatalog.label(defLanguage),
        ) {
            pickDefLanguage = true
        }
        SettingRow(
                stringResource(R.string.apps_locale),
                stringResource(R.string.apps_locale_summary),
        ) {
            context.startActivity(
                    Intent(context, AppLocaleActivity::class.java)
                            .putExtra("userID", 0)
            )
        }

        if (showExitPicker) {
            // "Nearest" anchor: the system default spot if set, else the app's
            // GB/London default persona location (same default the map opens at).
            TorExitPickerDialog(
                    selected = exitSel,
                    anchorLat = defLoc?.latitude ?: 51.5074,
                    anchorLon = defLoc?.longitude ?: -0.1278,
                    onDismiss = { showExitPicker = false },
                    onConfirm = {
                        exitSel = it
                        showExitPicker = false
                    },
            )
        }

        if (pickDefRegion) {
            OptionPickerDialog(
                    title = stringResource(R.string.locale_default_region),
                    options = regionOptions(stringResource(R.string.locale_no_region_default)),
                    selected = defCountry,
                    onDismiss = { pickDefRegion = false },
                    onPick = {
                        pickDefRegion = false
                        defCountry = it
                        scope.launch(Dispatchers.IO) { LocaleDefaults.set(it, defLanguage) }
                    },
            )
        }
        if (pickDefLanguage) {
            OptionPickerDialog(
                    title = stringResource(R.string.locale_default_language),
                    options = LanguageCatalog.options(stringResource(R.string.locale_no_lang_default)),
                    selected = defLanguage,
                    onDismiss = { pickDefLanguage = false },
                    onPick = {
                        pickDefLanguage = false
                        defLanguage = it
                        scope.launch(Dispatchers.IO) { LocaleDefaults.set(defCountry, it) }
                    },
            )
        }
    }
}


