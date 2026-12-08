package top.niunaijun.blackboxa.view.locale

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.fake.spoof.AppLocaleStore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.AppIcon
import top.niunaijun.blackboxa.ui.PhantomScaffold
import top.niunaijun.blackboxa.ui.anim.PhantomLoader
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.ui.tonalCard
import top.niunaijun.blackboxa.util.toast

/**
 * Per-app language/region overrides (2026-12-08) — the innermost ring of the locale
 * cascade: this screen > profile (LocaleActivity) > system default (User defaults).
 * Same list pattern as the fake-location app list, but writes go to the profile's
 * app-locale.json via [AppLocaleStore]; an app with both fields cleared inherits the
 * profile again (the row shows "Profile's settings").
 */
class AppLocaleActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val userId = intent.getIntExtra("userID", 0)
        setContent { PhantomTheme { AppLocaleScreen(userId, onBack = { finish() }) } }
    }

    companion object {
        fun start(context: Context, userId: Int) {
            context.startActivity(
                    Intent(context, AppLocaleActivity::class.java).putExtra("userID", userId)
            )
        }
    }
}

private data class AppRow(val pkg: String, val name: String, val icon: Drawable?)

@Composable
private fun AppLocaleScreen(userId: Int, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    // null list = the first load is still on the binder.
    var apps by remember { mutableStateOf<List<AppRow>?>(null) }
    var overrides by remember { mutableStateOf<Map<String, AppLocaleStore.Entry>>(emptyMap()) }
    var editTarget by remember { mutableStateOf<AppRow?>(null) }
    var regionTarget by remember { mutableStateOf<AppRow?>(null) }
    var languageTarget by remember { mutableStateOf<AppRow?>(null) }

    LaunchedEffect(userId) {
        val list =
                withContext(Dispatchers.IO) {
                    BlackBoxCore.get().getInstalledApplications(0, userId)
                            .map { info ->
                                AppRow(
                                        info.packageName,
                                        info.loadLabel(BlackBoxCore.getPackageManager())
                                                .toString(),
                                        runCatching {
                                                    info.loadIcon(BlackBoxCore.getPackageManager())
                                                }
                                                .getOrNull(),
                                )
                            }
                            .sortedBy { it.name.lowercase() }
                }
        overrides = withContext(Dispatchers.IO) { AppLocaleStore.all(userId) }
        apps = list
    }

    fun save(row: AppRow, countryId: String, language: String) {
        scope.launch {
            withContext(Dispatchers.IO) {
                AppLocaleStore.set(userId, row.pkg, countryId, language)
            }
            // Re-read instead of trusting the write blindly — sanitize() may drop a value.
            overrides = withContext(Dispatchers.IO) { AppLocaleStore.all(userId) }
        }
        toast(R.string.locale_applied)
    }

    PhantomScaffold(
            title = stringResource(R.string.apps_locale),
            onBack = onBack,
            scroll = false,
    ) { contentModifier ->
        val list = apps
        when {
            list == null ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PhantomLoader(Modifier.size(64.dp))
                }
            list.isEmpty() ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                            stringResource(R.string.no_apps),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            else ->
                LazyColumn(
                        modifier = contentModifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(list.size, key = { list[it].pkg }) { index ->
                        val row = list[index]
                        val entry = overrides[row.pkg]
                        val country = entry?.countryId ?: ""
                        val language = entry?.language ?: ""
                        val summary =
                                if (country.isEmpty() && language.isEmpty())
                                        stringResource(R.string.locale_follow_profile)
                                else
                                        listOfNotNull(
                                                if (country.isNotEmpty())
                                                        regionLabel(country, "")
                                                else null,
                                                if (language.isNotEmpty())
                                                        LanguageCatalog.label(language)
                                                else null,
                                        )
                                                .joinToString(" · ")
                        Row(
                                modifier =
                                        Modifier.fillMaxWidth()
                                                .clickable { editTarget = row }
                                                .tonalCard()
                                                .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIcon(row.icon, size = 44.dp)
                            Spacer(Modifier.width(16.dp))
                            Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(row.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                        summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color =
                                                if (country.isEmpty() && language.isEmpty())
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
        }
    }

    // Edit sheet: which field to change first — cards, not bare rows (cover law);
    // pickers are the dialogs below.
    editTarget?.let { row ->
        val entry = overrides[row.pkg]
        AlertDialog(
                onDismissRequest = { editTarget = null },
                // Base surface for the same reason as OptionPickerDialog: the card tone
                // is only contrast-guaranteed against surface in our generated schemes.
                containerColor = MaterialTheme.colorScheme.surface,
                title = { Text(row.name) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LocaleFieldRow(
                                stringResource(R.string.locale_region),
                                regionLabel(
                                        entry?.countryId ?: "",
                                        stringResource(R.string.locale_follow_profile),
                                ),
                        ) {
                            editTarget = null
                            regionTarget = row
                        }
                        LocaleFieldRow(
                                stringResource(R.string.locale_language),
                                languageLabel(
                                        entry?.language ?: "",
                                        stringResource(R.string.locale_follow_profile),
                                ),
                        ) {
                            editTarget = null
                            languageTarget = row
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { editTarget = null }) {
                        Text(stringResource(R.string.done))
                    }
                },
        )
    }

    regionTarget?.let { row ->
        OptionPickerDialog(
                title = row.name + " · " + stringResource(R.string.locale_region),
                options = regionOptions(stringResource(R.string.locale_follow_profile)),
                selected = overrides[row.pkg]?.countryId ?: "",
                onDismiss = { regionTarget = null },
                onPick = {
                    regionTarget = null
                    save(row, it, overrides[row.pkg]?.language ?: "")
                },
        )
    }
    languageTarget?.let { row ->
        OptionPickerDialog(
                title = row.name + " · " + stringResource(R.string.locale_language),
                options = LanguageCatalog.options(stringResource(R.string.locale_follow_profile)),
                selected = overrides[row.pkg]?.language ?: "",
                onDismiss = { languageTarget = null },
                onPick = {
                    languageTarget = null
                    save(row, overrides[row.pkg]?.countryId ?: "", it)
                },
        )
    }
}

/**
 * One "Field — current value" card row inside the per-app edit dialog. Tonal cover +
 * chevron, same idiom as SettingRow (nothing clickable sits bare on a surface).
 */
@Composable
private fun LocaleFieldRow(title: String, value: String, onClick: () -> Unit) {
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .clickable(onClick = onClick)
                            .inDialogCard()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                    value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
