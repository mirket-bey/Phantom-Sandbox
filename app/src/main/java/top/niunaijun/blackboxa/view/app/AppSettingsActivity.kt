package top.niunaijun.blackboxa.view.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.MutableLiveData
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackbox.fake.frameworks.BLocationManager
import top.niunaijun.blackbox.fake.spoof.AppLocaleStore
import top.niunaijun.blackbox.fake.spoof.CountryCatalog
import top.niunaijun.blackbox.fake.spoof.LocaleDefaults
import top.niunaijun.blackbox.fake.spoof.SpoofStore
import top.niunaijun.blackbox.fake.spoof.TunnelConfig
import top.niunaijun.blackbox.fake.spoof.TunnelStore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.AppInfo
import top.niunaijun.blackboxa.ui.ObserveLiveData
import top.niunaijun.blackboxa.ui.PhantomScaffold
import top.niunaijun.blackboxa.ui.SectionHeader
import top.niunaijun.blackboxa.ui.SettingRow
import top.niunaijun.blackboxa.data.AppsRepository
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.fake.FollowMyLocationOverlay
import top.niunaijun.blackboxa.view.locale.LanguageCatalog
import top.niunaijun.blackboxa.view.locale.LocaleActivity
import top.niunaijun.blackboxa.view.locale.OptionPickerDialog
import top.niunaijun.blackboxa.view.locale.regionLabel
import top.niunaijun.blackboxa.view.locale.regionOptions
import top.niunaijun.blackboxa.view.profile.ProfileSettingsActivity
import top.niunaijun.blackboxa.view.tunnel.TunnelActivity
import top.niunaijun.blackboxa.ui.theme.PhantomTheme

/**
 * Per-app settings hub (2026-12-11, user ask): the long-press corner menu was
 * slimmed to the actions (stop/shortcut/uninstall/running) and everything that
 * configures THIS app moved behind one "App settings" entry. The screen is the
 * cascade made visible — each row states which ring currently answers (app
 * override > profile > system default) and lets you reach the next ring down.
 *
 * Location: per-app pattern on BLocationManager (OWN_MODE map pick / follow the
 * default / real). Language & region: AppLocaleStore override rows plus jump
 * rows into the profile and system-default rings. Tunnel is profile-level and
 * clearly labelled as such. Clear-data moved here from the old bottom sheet.
 */
class AppSettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val userId = intent.getIntExtra("userID", 0)
        val pkg = intent.getStringExtra("pkg") ?: run { finish(); return }
        val name = intent.getStringExtra("name") ?: pkg
        setContent {
            PhantomTheme { AppSettingsScreen(name, pkg, userId, onBack = { finish() }) }
        }
    }

    companion object {
        fun start(context: Context, userId: Int, app: AppInfo) {
            context.startActivity(
                    Intent(context, AppSettingsActivity::class.java)
                            .putExtra("userID", userId)
                            .putExtra("pkg", app.packageName)
                            .putExtra("name", app.name)
            )
        }
    }
}

@Composable
private fun AppSettingsScreen(name: String, pkg: String, userId: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Cascade state (read once per entry; every write also updates these).
    var pattern by remember { mutableStateOf<Int?>(null) } // null = loading
    var entryCountry by remember { mutableStateOf("") }
    var entryLanguage by remember { mutableStateOf("") }
    LaunchedEffect(pkg, userId) {
        withContext(Dispatchers.IO) {
            val p = BLocationManager.get().getPattern(userId, pkg)
            val e = AppLocaleStore.get(userId, pkg)
            withContext(Dispatchers.Main) {
                pattern = p
                entryCountry = e.countryId
                entryLanguage = e.language
            }
        }
    }

    var pickLocation by remember { mutableStateOf(false) }
    var pickRegion by remember { mutableStateOf(false) }
    var pickLanguage by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    // Map pick writes the OWN_MODE override (pattern + point + profile region),
    // mirroring the home-screen flow exactly.
    val mapLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                result ->
                if (result.resultCode != Activity.RESULT_OK || result.data == null) return@rememberLauncherForActivityResult
                val lat = result.data!!.getDoubleExtra("latitude", 0.0)
                val lon = result.data!!.getDoubleExtra("longitude", 0.0)
                scope.launch(Dispatchers.IO) {
                    BLocationManager.get().setPattern(userId, pkg, BLocationManager.OWN_MODE)
                    BLocationManager.get().setLocation(userId, pkg, BLocation(lat, lon))
                    val region = CountryCatalog.forPoint(lat, lon)
                    if (region != null) SpoofStore.setRegion(userId, region.id, "")
                    withContext(Dispatchers.Main) {
                        pattern = BLocationManager.OWN_MODE
                        toast(
                                context.getString(
                                        R.string.set_location,
                                        String.format(java.util.Locale.US, "%.4f, %.4f", lat, lon),
                                )
                        )
                        if (region != null)
                                toast(
                                        context.getString(R.string.locale_region_set, region.name)
                                )
                        else context.toast(R.string.locale_map_unsupported)
                    }
                }
            }

    val clearLive = remember { MutableLiveData<String>() }
    ObserveLiveData(context as ComponentActivity, clearLive) { msg ->
        if (!msg.isNullOrEmpty()) context.toast(msg)
    }

    PhantomScaffold(title = name, onBack = onBack) { _ ->
        Text(
                stringResource(R.string.app_settings_header),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // ---- fake location (per-app ring) ----------------------------------
        SectionHeader(stringResource(R.string.fake_location))
        val patternNow = pattern
        SettingRow(
                title = stringResource(R.string.fake_location),
                summary =
                        when (patternNow) {
                            null -> ""
                            BLocationManager.OWN_MODE ->
                                    stringResource(R.string.loc_summary_own)
                            BLocationManager.CLOSE_MODE ->
                                    stringResource(R.string.real_location)
                            else -> stringResource(R.string.loc_summary_default)
                        },
                onClick = { pickLocation = true },
        )
        if (pickLocation) {
            OptionPickerDialog(
                    title = stringResource(R.string.fake_location),
                    options =
                            listOf(
                                    top.niunaijun.blackboxa.view.locale.PickerOption(
                                            "own",
                                            stringResource(R.string.loc_own_map),
                                    ),
                                    top.niunaijun.blackboxa.view.locale.PickerOption(
                                            "follow",
                                            stringResource(R.string.loc_follow_default_choice),
                                    ),
                                    top.niunaijun.blackboxa.view.locale.PickerOption(
                                            "real",
                                            stringResource(R.string.real_location),
                                    ),
                            ),
                    selected =
                            when (patternNow) {
                                BLocationManager.OWN_MODE -> "own"
                                BLocationManager.CLOSE_MODE -> "real"
                                else -> "follow"
                            },
                    onDismiss = { pickLocation = false },
                    onPick = { v ->
                        pickLocation = false
                        val mode =
                                when (v) {
                                    "own" -> null
                                    "real" -> BLocationManager.CLOSE_MODE
                                    else -> BLocationManager.DEFAULT_MODE
                                }
                        if (mode == null) {
                            mapLauncher.launch(
                                    Intent(context, FollowMyLocationOverlay::class.java)
                                            .putExtra("pkg", pkg)
                            )
                        } else {
                            scope.launch(Dispatchers.IO) {
                                BLocationManager.get().setPattern(userId, pkg, mode)
                            }
                            pattern = mode
                            context.toast(R.string.restart_module)
                        }
                    },
            )
        }

        // ---- language & region (app ring + jumps down the cascade) ---------
        SectionHeader(stringResource(R.string.locale_section))
        val followProfile = stringResource(R.string.locale_follow_profile)
        SettingRow(
                title = stringResource(R.string.locale_region),
                summary = regionLabel(entryCountry, followProfile),
                onClick = { pickRegion = true },
        )
        SettingRow(
                title = stringResource(R.string.locale_language),
                summary =
                        if (entryLanguage.isEmpty()) followProfile
                        else LanguageCatalog.label(entryLanguage),
                onClick = { pickLanguage = true },
        )
        if (pickRegion) {
            OptionPickerDialog(
                    title = stringResource(R.string.locale_region),
                    options = regionOptions(followProfile),
                    selected = entryCountry,
                    onDismiss = { pickRegion = false },
                    onPick = { v ->
                        pickRegion = false
                        scope.launch(Dispatchers.IO) {
                                AppLocaleStore.set(userId, pkg, v, entryLanguage)
                        }
                        entryCountry = v
                        context.toast(R.string.locale_applied)
                    },
            )
        }
        if (pickLanguage) {
            OptionPickerDialog(
                    title = stringResource(R.string.locale_language),
                    options = LanguageCatalog.options(followProfile),
                    selected = entryLanguage,
                    onDismiss = { pickLanguage = false },
                    onPick = { v ->
                        pickLanguage = false
                        scope.launch(Dispatchers.IO) {
                                AppLocaleStore.set(userId, pkg, entryCountry, v)
                        }
                        entryLanguage = v
                        context.toast(R.string.locale_applied)
                    },
            )
        }
        val cfg = remember { SpoofStore.get(userId) }
        SettingRow(
                title = stringResource(R.string.locale_profile_choice),
                summary =
                        regionLabel(cfg.countryId, stringResource(R.string.locale_no_region_default)) +
                                " · " +
                                if (cfg.prefLanguage.isEmpty())
                                        stringResource(R.string.locale_no_lang_default)
                                else LanguageCatalog.label(cfg.prefLanguage),
                onClick = { LocaleActivity.start(context, userId) },
        )
        val sys = remember { LocaleDefaults.get() }
        SettingRow(
                title = stringResource(R.string.locale_system_default),
                summary =
                        regionLabel(
                                sys.countryId,
                                stringResource(R.string.locale_no_region_default),
                        ) +
                                " · " +
                                if (sys.language.isEmpty())
                                        stringResource(R.string.locale_no_lang_default)
                                else LanguageCatalog.label(sys.language),
                onClick = { ProfileSettingsActivity.start(context) },
        )

        // ---- network tunnel (profile-level; be explicit about the ring) ----
        SectionHeader(stringResource(R.string.tunnel_mode))
        val tunnelMode = remember { TunnelStore.get(userId).mode }
        SettingRow(
                title = stringResource(R.string.tunnel_mode),
                summary =
                        when (tunnelMode) {
                            TunnelConfig.Mode.TOR -> stringResource(R.string.tunnel_tor)
                            TunnelConfig.Mode.CUSTOM_PROXY ->
                                    stringResource(R.string.tunnel_custom)
                            else -> stringResource(R.string.tunnel_direct)
                        } +
                                " · " +
                                stringResource(R.string.locale_profile_choice),
                onClick = { TunnelActivity.start(context, userId) },
        )

        // ---- storage --------------------------------------------------------
        SectionHeader(stringResource(R.string.app_clear))
        SettingRow(
                title = stringResource(R.string.app_clear),
                summary = stringResource(R.string.app_clear_summary),
                onClick = { confirmClear = true },
        )
    }

    if (confirmClear) {
        AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text(stringResource(R.string.app_clear)) },
                text = { Text(context.getString(R.string.app_clear_hint, name)) },
                confirmButton = {
                    TextButton(
                            onClick = {
                                confirmClear = false
                                scope.launch(Dispatchers.IO) {
                                        AppsRepository().clearApkData(pkg, userId, clearLive)
                                }
                            }
                    ) {
                        Text(stringResource(R.string.done))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClear = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
        )
    }
}
