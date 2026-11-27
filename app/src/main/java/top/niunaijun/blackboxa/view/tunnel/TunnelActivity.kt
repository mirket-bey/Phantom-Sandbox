package top.niunaijun.blackboxa.view.tunnel

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.material3.ExperimentalMaterial3Api
import top.niunaijun.blackbox.fake.spoof.TunnelConfig
import top.niunaijun.blackbox.fake.spoof.TunnelStore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.theme.PhantomStatusBar
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.ui.SettingRow
import top.niunaijun.blackboxa.ui.tonalCard
import top.niunaijun.blackboxa.util.toast

/**
 * Per-profile tunnel mode selector (first full-Compose screen of the app).
 * Writes tunnel.json via [TunnelStore]. The tunnel itself lives in the :black
 * process and re-reads the file on every process start, so a saved change
 * applies on the profile's next cold app start (same convention as every
 * other profile setting). Custom-proxy URLs are validated with the exact
 * parser the tunnel uses at start, so the form can never accept a URL that
 * would only fail later as a dead tunnel.
 */
class TunnelActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val userId = intent.getIntExtra("userID", 0)
        setContent {
            PhantomTheme {
                TunnelScreen(
                        userId = userId,
                        onBack = { finish() },
                        onSaved = {
                            toast(R.string.tunnel_saved)
                            finish()
                        },
                )
            }
        }
    }

    companion object {
        fun start(context: Context, userId: Int) {
            val intent = Intent(context, TunnelActivity::class.java)
            intent.putExtra("userID", userId)
            context.startActivity(intent)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TunnelScreen(userId: Int, onBack: () -> Unit, onSaved: () -> Unit) {
    val initial = remember { TunnelStore.get(userId) }
    var mode by remember { mutableStateOf(initial.mode) }
    var url by remember { mutableStateOf(initial.customProxyUrl) }
    var urlError by remember { mutableStateOf<String?>(null) }
    var exitSel by remember { mutableStateOf(initial.torExitCountries) }
    var showExitPicker by remember { mutableStateOf(false) }

    PhantomStatusBar(MaterialTheme.colorScheme.primaryContainer)
    Scaffold(
            topBar = {
                TopAppBar(
                        // Match the app-wide top band (primaryContainer) so the
                        // status bar (same color via the theme) is seamless.
                        colors =
                                TopAppBarDefaults.topAppBarColors(
                                        containerColor =
                                                MaterialTheme.colorScheme.primaryContainer,
                                        titleContentColor =
                                                MaterialTheme.colorScheme.onPrimaryContainer,
                                        navigationIconContentColor =
                                                MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                        title = { Text(stringResource(R.string.tunnel_mode)) },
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
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                    text = stringResource(R.string.tunnel_header),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Column(modifier = Modifier.selectableGroup()) {
                ModeOption(
                        selected = mode == TunnelConfig.Mode.NONE,
                        title = stringResource(R.string.tunnel_direct),
                        description = stringResource(R.string.tunnel_direct_desc),
                        onSelect = {
                            mode = TunnelConfig.Mode.NONE
                            urlError = null
                        },
                )
                ModeOption(
                        selected = mode == TunnelConfig.Mode.TOR,
                        title = stringResource(R.string.tunnel_tor),
                        description = stringResource(R.string.tunnel_tor_desc),
                        onSelect = {
                            mode = TunnelConfig.Mode.TOR
                            urlError = null
                        },
                )
                ModeOption(
                        selected = mode == TunnelConfig.Mode.CUSTOM_PROXY,
                        title = stringResource(R.string.tunnel_custom),
                        description = stringResource(R.string.tunnel_custom_desc),
                        onSelect = { mode = TunnelConfig.Mode.CUSTOM_PROXY },
                )

                if (mode == TunnelConfig.Mode.CUSTOM_PROXY) {
                    OutlinedTextField(
                            value = url,
                            onValueChange = {
                                url = it
                                urlError = null
                            },
                            label = { Text(stringResource(R.string.tunnel_custom_url)) },
                            placeholder = { Text(stringResource(R.string.tunnel_custom_hint)) },
                            isError = urlError != null,
                            supportingText = urlError?.let { { Text(it) } },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier =
                                    Modifier.fillMaxWidth().padding(start = 32.dp, top = 4.dp),
                    )
                }
            }

            if (mode == TunnelConfig.Mode.TOR) {
                SettingRow(stringResource(R.string.tor_exit_entry), torExitSummary(exitSel)) {
                    showExitPicker = true
                }
            }

            Button(
                    onClick = {
                        val trimmed = url.trim()
                        if (mode == TunnelConfig.Mode.CUSTOM_PROXY) {
                            val error = TunnelConfig.proxyUrlError(trimmed)
                            if (error != null) {
                                urlError = error
                                return@Button
                            }
                        }
                        // Build on the stored config so UI-invisible fields survive.
                        val cfg =
                                TunnelStore.get(userId)
                                        .withMode(mode)
                                        .withCustomProxyUrl(
                                                if (mode == TunnelConfig.Mode.CUSTOM_PROXY)
                                                        trimmed
                                                else ""
                                        )
                                        .withTorExitCountries(exitSel)
                        if (TunnelStore.set(userId, cfg)) onSaved()
                        else toast(R.string.tunnel_save_failed)
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
            ) {
                Text(stringResource(R.string.tunnel_save))
            }
        }

        if (showExitPicker) {
            // "Nearest" anchor for THIS profile: its region's capital, falling
            // back to the app's GB/London default persona.
            val anchor = remember {
                runCatching {
                    top.niunaijun.blackbox.fake.spoof.CountryCatalog.get(
                            top.niunaijun.blackbox.fake.spoof.SpoofStore.get(userId).countryId
                                    ?: return@runCatching null
                    )
                }.getOrNull()
            }
            TorExitPickerDialog(
                    selected = exitSel,
                    anchorLat = anchor?.capitalLat ?: 51.5074,
                    anchorLon = anchor?.capitalLon ?: -0.1278,
                    onDismiss = { showExitPicker = false },
                    onConfirm = {
                        exitSel = it
                        showExitPicker = false
                    },
            )
        }
    }
}

@Composable
private fun ModeOption(
        selected: Boolean,
        title: String,
        description: String,
        onSelect: () -> Unit,
) {
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .selectable(selected = selected, onClick = onSelect)
                            .tonalCard()
                            .padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.padding(top = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
