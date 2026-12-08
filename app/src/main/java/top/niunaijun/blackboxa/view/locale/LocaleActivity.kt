package top.niunaijun.blackboxa.view.locale

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import top.niunaijun.blackbox.fake.spoof.CountryCatalog
import top.niunaijun.blackbox.fake.spoof.SpoofStore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.PhantomScaffold
import top.niunaijun.blackboxa.ui.SectionHeader
import top.niunaijun.blackboxa.ui.SettingRow
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.fake.FollowMyLocationOverlay

/**
 * Per-profile language & region (2026-12-08) — the middle ring of the locale cascade:
 * per-app override (AppLocaleActivity) > this screen > system default (User defaults).
 * Region writes go through SpoofStore.setRegion — the same call the map picks in the
 * fake-location flows make, so the SIM/time-zone identity follows with it — and language
 * through SpoofStore.setLanguage ("" = inherit the default). Every choice saves
 * immediately, like the fake-location rows; a saved change lands on the profile's next
 * cold app start (same convention as the tunnel screen).
 */
class LocaleActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val userId = intent.getIntExtra("userID", 0)
        setContent { PhantomTheme { LocaleScreen(userId, onBack = { finish() }) } }
    }

    companion object {
        fun start(context: Context, userId: Int) {
            context.startActivity(
                    Intent(context, LocaleActivity::class.java).putExtra("userID", userId)
            )
        }
    }
}

@Composable
private fun LocaleScreen(userId: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = remember { SpoofStore.get(userId) }
    var country by remember { mutableStateOf(initial.countryId) }
    var language by remember { mutableStateOf(initial.prefLanguage) }
    var pickRegion by remember { mutableStateOf(false) }
    var pickLanguage by remember { mutableStateOf(false) }

    // "Choose on map" — the region ring keeps the flow the fake-location picks use:
    // resolve the country from the dropped pin, never guess outside known regions.
    val mapLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                result ->
                if (result.resultCode != Activity.RESULT_OK || result.data == null) return@rememberLauncherForActivityResult
                val lat = result.data!!.getDoubleExtra("latitude", 0.0)
                val lon = result.data!!.getDoubleExtra("longitude", 0.0)
                val region = CountryCatalog.forPoint(lat, lon)
                if (region == null) {
                    toast(R.string.locale_map_unsupported)
                } else {
                    country = region.id
                    scope.launch(Dispatchers.IO) { SpoofStore.setRegion(userId, region.id, "") }
                    toast(context.getString(R.string.locale_region_set, region.name))
                }
            }

    PhantomScaffold(title = stringResource(R.string.locale_section), onBack = onBack) { _ ->
        Text(
                stringResource(R.string.locale_header),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SectionHeader(stringResource(R.string.locale_this_profile))
        SettingRow(
                stringResource(R.string.locale_region),
                regionLabel(country, stringResource(R.string.locale_follow_default)),
        ) {
            pickRegion = true
        }
        SettingRow(
                stringResource(R.string.locale_language),
                languageLabel(language, stringResource(R.string.locale_follow_default)),
        ) {
            pickLanguage = true
        }
    }

    if (pickRegion) {
        OptionPickerDialog(
                title = stringResource(R.string.locale_region),
                options = regionOptions(stringResource(R.string.locale_follow_default)),
                selected = country,
                onDismiss = { pickRegion = false },
                onPick = {
                    pickRegion = false
                    country = it
                    scope.launch(Dispatchers.IO) { SpoofStore.setRegion(userId, it, "") }
                    toast(R.string.locale_applied)
                },
                mapAction = {
                    pickRegion = false
                    mapLauncher.launch(Intent(context, FollowMyLocationOverlay::class.java))
                },
        )
    }
    if (pickLanguage) {
        OptionPickerDialog(
                title = stringResource(R.string.locale_language),
                options = LanguageCatalog.options(stringResource(R.string.locale_follow_default)),
                selected = language,
                onDismiss = { pickLanguage = false },
                onPick = {
                    pickLanguage = false
                    language = it
                    scope.launch(Dispatchers.IO) { SpoofStore.setLanguage(userId, it) }
                    toast(R.string.locale_applied)
                },
        )
    }
}
