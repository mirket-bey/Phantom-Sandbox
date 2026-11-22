package top.niunaijun.blackboxa.view.gms

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModelProvider
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.GmsBean
import top.niunaijun.blackboxa.ui.ObserveLiveData
import top.niunaijun.blackboxa.ui.PhantomScaffold
import top.niunaijun.blackboxa.ui.SwitchRow
import top.niunaijun.blackboxa.ui.anim.PhantomLoadingOverlay
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.InjectionUtil
import top.niunaijun.blackboxa.util.toast

/**
 * GMS Manager — Compose port (was RVAdapter + afollestad dialogs). Lists the
 * sandbox profiles and installs/uninstalls the Google-services stub per
 * profile, on the same themed chrome as the rest of the app.
 */
class GmsManagerActivity : ComponentActivity() {

    private lateinit var viewModel: GmsViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = ViewModelProvider(this, InjectionUtil.getGmsFactory())[GmsViewModel::class.java]
        setContent {
            PhantomTheme { GmsScreen(this, viewModel, onBack = { finish() }) }
        }
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, GmsManagerActivity::class.java))
        }
    }
}

@Composable
private fun GmsScreen(
        owner: GmsManagerActivity,
        viewModel: GmsViewModel,
        onBack: () -> Unit,
) {
    val context = LocalContext.current
    var users by remember { mutableStateOf<List<GmsBean>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    // userID + desired action for the confirm dialog; null = closed.
    var pendingInstall by remember { mutableStateOf<Int?>(null) }
    var pendingUninstall by remember { mutableStateOf<Int?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    // Initial profile list — the repo posts it through mInstalledLiveData.
    LaunchedEffect(Unit) { viewModel.getInstalledUser() }

    ObserveLiveData(owner, viewModel.mInstalledLiveData) { list ->
        users = list
        loading = false
    }

    ObserveLiveData(owner, viewModel.mUpdateInstalledLiveData) { result ->
        loading = false
        if (result.success) {
            users = users.map { if (it.userID == result.userID) {
                it.isInstalledGms = !it.isInstalledGms; it } else it }
            toast(result.msg)
        } else {
            errorText = result.msg
        }
    }

    PhantomScaffold(title = stringResource(R.string.gms_manager), onBack = onBack) {
        users.forEach { bean ->
            SwitchRow(
                    bean.userName,
                    checked = bean.isInstalledGms,
            ) { on ->
                if (on) pendingInstall = bean.userID else pendingUninstall = bean.userID
            }
        }
    }

    if (loading) {
        PhantomLoadingOverlay()
    }

    if (pendingInstall != null) {
        ConfirmDialog(
                title = stringResource(R.string.enable_gms),
                message = stringResource(R.string.enable_gms_hint),
                onConfirm = {
                    loading = true
                    viewModel.installGms(pendingInstall!!)
                    pendingInstall = null
                },
                onDismiss = { pendingInstall = null },
        )
    }

    if (pendingUninstall != null) {
        ConfirmDialog(
                title = stringResource(R.string.disable_gms),
                message = stringResource(R.string.disable_gms_hint),
                onConfirm = {
                    loading = true
                    viewModel.uninstallGms(pendingUninstall!!)
                    pendingUninstall = null
                },
                onDismiss = { pendingUninstall = null },
        )
    }

    errorText?.let { msg ->
        AlertDialog(
                onDismissRequest = { errorText = null },
                title = { Text(stringResource(R.string.gms_manager)) },
                text = { Text(msg) },
                confirmButton = {
                    TextButton(onClick = { errorText = null }) {
                        Text(stringResource(R.string.done))
                    }
                },
        )
    }
}

@Composable
private fun ConfirmDialog(
        title: String,
        message: String,
        onConfirm: () -> Unit,
        onDismiss: () -> Unit,
) {
    AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.done)) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
