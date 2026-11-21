package top.niunaijun.blackboxa.view.appearance

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.anim.LoaderCatalog
import top.niunaijun.blackboxa.ui.anim.LoaderPreviewTile
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.ui.theme.SchemePalette
import top.niunaijun.blackboxa.ui.theme.ThemePrefs

/**
 * Appearance settings (Compose): night-mode choice, wallpaper colors
 * (Material You) on/off, and the static base palette used when wallpaper
 * colors are off. All choices apply to Compose screens live; XML screens
 * follow via night mode / a restart (footer note on-screen).
 */
class AppearanceActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            // Read prefs into snapshot state (idempotent if App already did).
            ThemePrefs.init(applicationContext)
            PhantomTheme {
                AppearanceScreen(onBack = { finish() })
            }
        }
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, AppearanceActivity::class.java))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // Recompose trigger: ThemePrefs exposes snapshot state, but reading it
    // through these local mirrors keeps the section bodies tidy.
    var mode by ThemePrefs.modeState
    val dynamic by ThemePrefs.dynamicState
    var paletteIndex by ThemePrefs.paletteState
    // A private bump so the palette list re-evaluates scheme previews when
    // the light/dark resolution flips via "follow system" is NOT needed —
    // MaterialTheme already drives preview colors from its own scheme.
    val dark = ThemePrefs.isDarkResolved(androidx.compose.foundation.isSystemInDarkTheme())

    Scaffold(
            topBar = {
                TopAppBar(
                        title = { Text(stringResource(R.string.appearance)) },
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
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SectionTitle(stringResource(R.string.theme_mode_title))
            val modes =
                    listOf(
                            ThemePrefs.MODE_SYSTEM to R.string.theme_follow_system,
                            ThemePrefs.MODE_LIGHT to R.string.theme_light,
                            ThemePrefs.MODE_DARK to R.string.theme_dark,
                    )
            Column(modifier = Modifier.selectableGroup()) {
                modes.forEach { (value, labelRes) ->
                    Row(
                            modifier =
                                    Modifier.fillMaxWidth()
                                            .selectable(
                                                    selected = mode == value,
                                                    onClick = { ThemePrefs.setMode(value) },
                                            )
                                            .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = mode == value, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(labelRes))
                    }
                }
            }

            Spacer(Modifier.size(12.dp))
            Divider()
            Spacer(Modifier.size(12.dp))

            SectionTitle(stringResource(R.string.theme_colors_title))
            Row(
                    modifier =
                            Modifier.fillMaxWidth()
                                    .clickable(enabled = ThemePrefs.supportsDynamic) {
                                        ThemePrefs.setDynamic(!dynamic)
                                    }
                                    .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                            stringResource(R.string.theme_dynamic),
                            style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                            stringResource(
                                    if (ThemePrefs.supportsDynamic)
                                            R.string.theme_dynamic_desc
                                    else R.string.theme_dynamic_unsupported
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                        checked = dynamic && ThemePrefs.supportsDynamic,
                        onCheckedChange = { ThemePrefs.setDynamic(it) },
                        enabled = ThemePrefs.supportsDynamic,
                )
            }

            // The base palette only matters when wallpaper colors are off.
            if (!(dynamic && ThemePrefs.supportsDynamic)) {
                Spacer(Modifier.size(8.dp))
                SectionTitle(stringResource(R.string.theme_palette_title))
                ThemePreviewPalettes().forEachIndexed { index, palette ->
                    PaletteRow(
                            palette = palette,
                            selected = paletteIndex == index,
                            dark = dark,
                            onSelect = { ThemePrefs.setPalette(index) },
                    )
                }
            }

            Spacer(Modifier.size(12.dp))
            Divider()
            Spacer(Modifier.size(12.dp))

            SectionTitle(stringResource(R.string.theme_loader_title))
            Row(
                    modifier =
                            Modifier.fillMaxWidth()
                                    .clickable { LoaderCatalogActivity.start(context) }
                                    .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                            stringResource(
                                    LoaderCatalog.items[LoaderCatalog.loaderState.intValue].nameRes
                            ),
                            style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                            stringResource(R.string.theme_loader_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LoaderPreviewTile(key = LoaderCatalog.current(), size = 40.dp)
            }

            Spacer(Modifier.size(16.dp))
            Text(
                    stringResource(R.string.theme_restart_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(24.dp))
        }
    }
}

/**
 * The palette catalog for the picker. Hard-coded here instead of reading
 * ThemePrefs' private list so the Activity stays the single owner of what is
 * offered; ThemePrefs picks the same order (see Palettes there).
 */
@Composable
private fun ThemePreviewPalettes(): List<SchemePalette> {
    // Palettes in ThemePrefs are private; expose them through this screen's
    // own constant list would duplicate — so ThemePrefs offers an accessor.
    return ThemePrefs.palettes()
}

@Composable
private fun SectionTitle(text: String) {
    Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
    )
}

@Composable
private fun PaletteRow(
        palette: SchemePalette,
        selected: Boolean,
        dark: Boolean,
        onSelect: () -> Unit,
) {
    val scheme = if (dark) palette.dark else palette.light
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .clickable(onClick = onSelect)
                            .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Swatch(scheme.primary)
            Swatch(scheme.primaryContainer)
            Swatch(scheme.tertiaryContainer)
            Swatch(scheme.surfaceVariant)
        }
        Spacer(Modifier.width(14.dp))
        Text(stringResource(palette.nameRes), modifier = Modifier.weight(1f))
        if (selected) {
            Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun Swatch(color: Color) {
    Box(
            modifier =
                    Modifier.size(26.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(color)
    )
}
