package top.niunaijun.blackboxa.view.setting

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.ui.PhantomScaffold
import top.niunaijun.blackboxa.ui.SectionHeader
import top.niunaijun.blackboxa.ui.SettingRow
import top.niunaijun.blackboxa.ui.SwitchRow
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.appearance.AppearanceActivity
import top.niunaijun.blackboxa.view.gms.GmsManagerActivity

/**
 * Settings screen — Compose port of the old PreferenceFragmentCompat so the
 * whole app runs on one theme (the XML preference list kept its own gray
 * Material-XML look no matter which palette was chosen).
 */
class SettingActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PhantomTheme { SettingScreen(onBack = { finish() }) } }
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, SettingActivity::class.java)
            intent.action = Intent.ACTION_OPEN_DOCUMENT
            context.startActivity(intent)
        }
    }
}

@Composable
private fun SettingScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val loader = AppManager.mBlackBoxLoader

    // The loader is the single source of truth for these flags (it persists
    // them and pushes them into the engine); the old XML prefs only mirrored it.
    var hideRoot by remember { mutableStateOf(loader.hideRoot()) }
    var daemon by remember { mutableStateOf(loader.daemonEnable()) }
    var vpn by remember { mutableStateOf(loader.useVpnNetwork()) }
    var flagSecure by remember { mutableStateOf(loader.disableFlagSecure()) }
    var sendingLogs by remember { mutableStateOf(false) }

    PhantomScaffold(title = stringResource(R.string.setting), onBack = onBack) {
        SectionHeader(stringResource(R.string.other))

        SettingRow(
                stringResource(R.string.appearance),
                stringResource(R.string.appearance_summary),
        ) {
            AppearanceActivity.start(context)
        }

        if (BlackBoxCore.get().isSupportGms) {
            SettingRow(stringResource(R.string.gms_manager), stringResource(R.string.jump_gms)) {
                GmsManagerActivity.start(context)
            }
        } else {
            SettingRow(stringResource(R.string.gms_manager), stringResource(R.string.no_gms)) {}
        }

        SwitchRow(stringResource(R.string.hide_root), checked = hideRoot) { on ->
            hideRoot = on
            loader.invalidHideRoot(on)
            context.toast(R.string.restart_module)
        }

        SwitchRow(stringResource(R.string.daemon_enable), checked = daemon) { on ->
            daemon = on
            loader.invalidDaemonEnable(on)
            context.toast(R.string.restart_module)
        }

        SwitchRow(
                stringResource(R.string.use_vpn_network),
                stringResource(R.string.use_vpn_network_summary),
                checked = vpn,
        ) { on ->
            vpn = on
            loader.invalidUseVpnNetwork(on)
            context.toast(R.string.restart_module)
        }

        SwitchRow(
                stringResource(R.string.disable_flag_secure),
                stringResource(R.string.disable_flag_secure_summary),
                checked = flagSecure,
        ) { on ->
            flagSecure = on
            loader.invalidDisableFlagSecure(on)
            context.toast(R.string.restart_module)
        }

        SettingRow(
                "Send Logs",
                if (sendingLogs) "Sending… (check notifications)"
                else "Upload debug logs to developer",
        ) {
            if (sendingLogs) return@SettingRow
            sendingLogs = true
            BlackBoxCore.get()
                    .sendLogs(
                            "Manual Log Upload from Settings",
                            true,
                            object : BlackBoxCore.LogSendListener {
                                override fun onSuccess() {
                                    sendingLogs = false
                                }

                                override fun onFailure(error: String?) {
                                    sendingLogs = false
                                }
                            },
                    )
            toast("Sending logs... (Check notifications for status)")
        }
    }
}
