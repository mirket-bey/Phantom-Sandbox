package top.niunaijun.blackboxa.view.profile

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import top.niunaijun.blackbox.fake.spoof.TunnelConfig
import top.niunaijun.blackbox.fake.spoof.TunnelDefaults
import top.niunaijun.blackbox.fake.spoof.TunnelStore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.ui.theme.PhantomStatusBar
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.fake.FakeManagerActivity
import top.niunaijun.blackboxa.view.tunnel.TunnelActivity

/**
 * The middle ring of the scoped-settings cascade (app settings > profile
 * settings > system defaults).
 *
 * Two modes in one screen:
 *  - userId >= 0: this profile's settings (remark, tunnel — the full form in
 *    TunnelActivity —, fake location) plus a one-tap "copy tunnel settings to
 *    defaults".
 *  - userId == DEFAULTS_USER: the system defaults new profiles start from.
 *    TunnelStore falls back to TunnelDefaults when a profile has no
 *    tunnel.json, so this ring is real engine behavior, not just UI.
 */
class ProfileSettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val userId = intent.getIntExtra("userID", DEFAULTS_USER)
        setContent {
            PhantomTheme {
                if (userId == DEFAULTS_USER) {
                    DefaultsScreen(onBack = { finish() })
                } else {
                    ProfileScreen(userId = userId, onBack = { finish() })
                }
            }
        }
    }

    companion object {
        const val DEFAULTS_USER = -1

        fun start(context: Context, userId: Int) {
            val intent = Intent(context, ProfileSettingsActivity::class.java)
            intent.putExtra("userID", userId)
            context.startActivity(intent)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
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
                verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            content(Modifier)
            Spacer(Modifier.size(24.dp))
        }
    }
}

@Composable
private fun ProfileScreen(userId: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    var remark by
            remember {
                mutableStateOf(
                        AppManager.mRemarkSharedPreferences.getString("Remark$userId", null)
                                ?: "User $userId"
                )
    }
    var remarkDialog by remember { mutableStateOf(false) }

    Shell(title = stringResource(R.string.profile_settings), onBack = onBack) {        SettingRow(stringResource(R.string.userRemark), remark) { remarkDialog = true }
        SettingRow(
                stringResource(R.string.tunnel_mode),
                stringResource(R.string.profile_tunnel_desc),
        ) {
            TunnelActivity.start(context, userId)
        }
        SettingRow(stringResource(R.string.fake_location), "") {
            val intent = Intent(context, FakeManagerActivity::class.java)
            intent.putExtra("userID", userId)
            context.startActivity(intent)
        }

        Spacer(Modifier.size(12.dp))
        HorizontalDivider()
        Spacer(Modifier.size(12.dp))

        Button(
                onClick = {
                    if (TunnelDefaults.set(TunnelStore.get(userId)))
                            context.toast(R.string.copied_to_defaults)
                },
                modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.copy_to_defaults))
        }
    }

    if (remarkDialog) {
        var text by remember(remark) { mutableStateOf(remark) }
        AlertDialog(
                onDismissRequest = { remarkDialog = false },
                title = { Text(stringResource(R.string.userRemark)) },
                text = {
                    OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    TextButton(
                            onClick = {
                                remark = text.trim().ifEmpty { "User $userId" }
                                AppManager.mRemarkSharedPreferences
                                        .edit()
                                        .putString("Remark$userId", remark)
                                        .apply()
                                remarkDialog = false
                            }
                    ) {
                        Text(stringResource(R.string.done))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { remarkDialog = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
        )
    }
}

@Composable
private fun DefaultsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val initial = remember { TunnelDefaults.get() }
    var mode by remember { mutableStateOf(initial.mode) }

    Shell(title = stringResource(R.string.defaults_settings), onBack = onBack) {
        Text(
                stringResource(R.string.defaults_header),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(10.dp))
        Text(
                stringResource(R.string.tunnel_mode),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
        )
        Column(modifier = Modifier.selectableGroup()) {
            ModeRow(TunnelConfig.Mode.NONE, stringResource(R.string.tunnel_direct),
                    stringResource(R.string.tunnel_direct_desc), mode) { mode = it }
            ModeRow(TunnelConfig.Mode.TOR, stringResource(R.string.tunnel_tor),
                    stringResource(R.string.tunnel_tor_desc), mode) { mode = it }
            ModeRow(TunnelConfig.Mode.CUSTOM_PROXY, stringResource(R.string.tunnel_custom),
                    stringResource(R.string.tunnel_custom_desc), mode) { mode = it }
        }
        Spacer(Modifier.size(14.dp))
        Button(
                onClick = {
                    // Build on the stored defaults so invisible fields survive.
                    if (TunnelDefaults.set(TunnelDefaults.get().withMode(mode))) {
                        context.toast(R.string.tunnel_saved)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.tunnel_save))
        }
        if (mode == TunnelConfig.Mode.CUSTOM_PROXY) {
            Spacer(Modifier.size(8.dp))
            Text(
                    stringResource(R.string.tunnel_custom_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ModeRow(
        value: TunnelConfig.Mode,
        title: String,
        description: String,
        selected: TunnelConfig.Mode,
        onSelect: (TunnelConfig.Mode) -> Unit,
) {
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .selectable(selected = value == selected, onClick = { onSelect(value) })
                            .padding(vertical = 6.dp),
            verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = value == selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingRow(title: String, summary: String, onClick: () -> Unit) {
    Row(
            modifier =
                    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (summary.isNotEmpty()) {
                Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
