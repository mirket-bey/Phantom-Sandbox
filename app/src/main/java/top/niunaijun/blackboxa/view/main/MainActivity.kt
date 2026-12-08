package top.niunaijun.blackboxa.view.main

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import com.afollestad.materialdialogs.MaterialDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.LauncherStyle
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackbox.fake.frameworks.BLocationManager
import top.niunaijun.blackbox.fake.spoof.CountryCatalog
import top.niunaijun.blackbox.fake.spoof.LocaleDefaults
import top.niunaijun.blackbox.fake.spoof.SpoofStore
import top.niunaijun.blackbox.fake.spoof.TunnelConfig
import top.niunaijun.blackbox.fake.spoof.TunnelStore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.bean.AppInfo
import top.niunaijun.blackboxa.data.AppsRepository
import top.niunaijun.blackboxa.ui.anim.PhantomLoader
import top.niunaijun.blackboxa.ui.anim.PhantomLoadingOverlay
import top.niunaijun.blackboxa.ui.theme.PhantomStatusBar
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.ShortcutUtil
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.fake.FollowMyLocationOverlay
import top.niunaijun.blackboxa.view.list.ListActivity
import top.niunaijun.blackboxa.view.setting.SettingActivity
import top.niunaijun.blackboxa.view.locale.LocaleActivity
import top.niunaijun.blackboxa.view.tunnel.TunnelActivity

/**
 * Home screen — profile pager (one page per virtual user + one spare page for
 * the next one) of sandboxed-app grids. Compose rewrite of the old
 * MainActivity + AppsFragment: tap = launch, long-press = bottom-sheet
 * actions (stop / clear / shortcut / remove), "+" = add apps, toolbar
 * subtitle = rename the profile, overflow = the same menu as before.
 *
 * Data goes straight through [AppsRepository] (the old AppsViewModel was a
 * thin wrapper over it). Known behavior dropped in the rewrite: drag-to-
 * reorder of grid icons (TODO: re-add with the stable foundation reorderable
 * API; the saved order in prefs is still respected when present).
 */
class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"

        fun start(context: Context) {
            context.startActivity(Intent(context, MainActivity::class.java))
        }
    }

    /** Set when ListActivity returns an APK; consumed (and cleared) by the Compose side. */
    private val pendingInstall = MutableLiveData<PendingInstall?>(null)

    data class PendingInstall(val userId: Int, val source: String)

    private val apkPathResult =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                try {
                    if (result.resultCode == RESULT_OK) {
                        result.data?.let { data ->
                            val userId = data.getIntExtra("userID", 0)
                            val source = data.getStringExtra("source")
                            if (source != null) {
                                pendingInstall.value = PendingInstall(userId, source)
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error handling APK path result: ${e.message}")
                }
            }

    override fun onCreate(savedInstanceState: Bundle?) {
        try {
            super.onCreate(savedInstanceState)

            try {
                BlackBoxCore.get().onBeforeMainActivityOnCreate(this)
            } catch (e: Exception) {
                Log.e(TAG, "Error in onBeforeMainActivityOnCreate: ${e.message}")
            }

            setContent { PhantomTheme { MainRoute(activity = this, pendingInstall) } }

            checkStoragePermission()
            checkVpnPermission()

            try {
                BlackBoxCore.get().onAfterMainActivityOnCreate(this)
            } catch (e: Exception) {
                Log.e(TAG, "Error in onAfterMainActivityOnCreate: ${e.message}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Critical error in onCreate: ${e.message}")
            showErrorDialog("Failed to initialize app: ${e.message}")
        }
    }

    fun openAddAppsPage(userId: Int) {
        try {
            val intent = Intent(this, ListActivity::class.java)
            intent.putExtra("userID", userId)
            apkPathResult.launch(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Error launching ListActivity: ${e.message}")
        }
    }

    // --- permission flows (ported unchanged from the XML version) ------------

    private val storagePermissionResult =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                                    !android.os.Environment.isExternalStorageManager()
                    ) {
                        Log.w(TAG, "Storage permission still not granted")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error handling storage permission result: ${e.message}")
                }
            }

    private val vpnPermissionResult =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode != RESULT_OK) {
                    Log.w(TAG, "VPN permission denied by user")
                }
            }

    private fun checkStoragePermission() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (!android.os.Environment.isExternalStorageManager()) {
                    Log.w(TAG, "MANAGE_EXTERNAL_STORAGE permission not granted")
                    showStoragePermissionDialog()
                }
            } else {
                if (ContextCompat.checkSelfPermission(
                                        this,
                                        android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                                ) != PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(
                                        this,
                                        android.Manifest.permission.READ_EXTERNAL_STORAGE
                                ) != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(
                            this,
                            arrayOf(
                                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                            ),
                            1001,
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking storage permission: ${e.message}")
        }
    }

    private fun showStoragePermissionDialog() {
        try {
            MaterialDialog(this).show {
                title(text = "Storage Permission Required")
                message(
                        text =
                                "This app needs 'All Files Access' permission to properly run sandboxed apps. Without this permission, some apps may not work correctly.\n\nPlease grant permission in the next screen."
                )
                positiveButton(text = "Grant Permission") { openAllFilesAccessSettings() }
                negativeButton(text = "Later") {
                    Log.w(TAG, "User postponed storage permission")
                }
                cancelable(false)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error showing storage permission dialog: ${e.message}")
        }
    }

    private fun openAllFilesAccessSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val intent =
                        Intent(
                                android.provider.Settings
                                        .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION
                        )
                intent.data = Uri.parse("package:$packageName")
                storagePermissionResult.launch(intent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error opening storage settings: ${e.message}")
            try {
                storagePermissionResult.launch(
                        Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                )
            } catch (e2: Exception) {
                Log.e(TAG, "Error opening fallback storage settings: ${e2.message}")
            }
        }
    }

    private fun checkVpnPermission() {
        try {
            VpnService.prepare(this)?.let { vpnPermissionResult.launch(it) }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking VPN permission: ${e.message}")
        }
    }

    private fun showErrorDialog(message: String) {
        try {
            MaterialDialog(this).show {
                title(text = "Error")
                message(text = message)
                positiveButton(text = "OK") { finish() }
            }
        } catch (e: Exception) {
            finish()
        }
    }
}

// ---------------------------------------------------------------------------
// Compose side
// ---------------------------------------------------------------------------

private fun loadUserIds(): List<Int> =
        try {
            BlackBoxCore.get().users.map { it.id }
        } catch (e: Exception) {
            listOf(0)
        }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainRoute(
        activity: MainActivity,
        pendingInstall: MutableLiveData<MainActivity.PendingInstall?>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Keep the Bcore virtual-app launch splash in sync with the palette:
    // that screen is XML inside the engine module and cannot read this
    // ColorScheme, so the two key colors are pushed whenever the effective
    // scheme changes (palette / wallpaper / night-mode all re-run this).
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(scheme) {
        LauncherStyle.set(scheme.background.toArgb(), scheme.onBackground.toArgb())
    }

    var userIds by remember { mutableStateOf(loadUserIds()) }
    val pageCount = userIds.size + 1 // the spare page hosts the next (not yet created) profile
    val pagerState = rememberPagerState { pageCount }
    var refreshTick by remember { mutableIntStateOf(0) }
    var loadingCount by remember { mutableIntStateOf(0) }
    var overflowOpen by remember { mutableStateOf(false) }
    // Steps the CURRENT launch is running (empty when idle); drives the overlay text.
    var launchSteps by remember { mutableStateOf<List<String>>(emptyList()) }
    var launchTitle by remember { mutableStateOf("") }
    var launchDone by remember { mutableStateOf(false) }
    var runningSheetOpen by remember { mutableStateOf(false) }
    // First-run keep-alive gate (2026-11-28, pre-release): MIUI/doze killing
    // the core mid-tunnel is the loudest failure this app can have (documented
    // ":black died screen-off" orphan incidents), so early launches ask for the
    // battery-optimization exemption and point at MIUI autostart. A decline is
    // remembered; a real exemption always clears the prompt.
    val setupPrefs = remember { context.getSharedPreferences("PhantomSetup", Context.MODE_PRIVATE) }
    var setupPrompt by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val exempt = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        setupPrompt = !exempt && !setupPrefs.getBoolean("declined", false)
    }
    // The binder launch call returns in milliseconds while the profile setup
    // (tunnel, identity, locale hooks) keeps running, and the virtual app's
    // own window may take 30s+ (Gecko over Tor). With the icon splash switched
    // off (ClientConfiguration), this overlay IS the launch screen: it stays
    // until the launched app actually covers the home screen (ON_STOP below),
    // with a 60s safety timeout so a launch that never opens can't trap it.
    LaunchedEffect(launchDone) {
        if (launchDone) {
            kotlinx.coroutines.delay(60_000)
            launchSteps = emptyList()
            launchTitle = ""
            launchDone = false
        }
    }
    DisposableEffect(Unit) {
        val coverObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && launchSteps.isNotEmpty()) {
                // Something fully covered us — the app opened (or the user left
                // the host); either way the launch screen has served its purpose.
                launchSteps = emptyList()
                launchTitle = ""
                launchDone = false
            }
        }
        activity.lifecycle.addObserver(coverObserver)
        onDispose { activity.lifecycle.removeObserver(coverObserver) }
    }

    val currentUserId =
            if (pagerState.currentPage < userIds.size) userIds[pagerState.currentPage]
            else userIds.size
    var remark by remember(currentUserId) {
        mutableStateOf(
                AppManager.mRemarkSharedPreferences.getString("Remark$currentUserId", null)
                        ?: "User $currentUserId"
        )
    }
    // The old profile-settings ring screen owned the remark edit; with the ring
    // gone, tapping the header (title + remark) edits it right here.
    var remarkDialog by remember(currentUserId) { mutableStateOf(false) }

    fun refreshAll() {
        userIds = loadUserIds()
        refreshTick++
    }

    // A stopped app's engine process record dies slightly AFTER stopPackage
    // returns, so an immediate isVirtualAppRunning re-query still says
    // "running" and the green dot lingers until the pager re-renders the page
    // (user, 2026-11-22). Re-check on a short ladder until the record clears.
    fun refreshSoon() {
        refreshAll()
        scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(1200)
            withContext(Dispatchers.Main) { refreshAll() }
            kotlinx.coroutines.delay(3000)
            withContext(Dispatchers.Main) { refreshAll() }
        }
    }

    // Installs chosen in ListActivity arrive through the activity's LiveData.
    val installResult = remember { MutableLiveData<String>() }
    ObserveLiveData(activity, installResult) { msg ->
        if (!msg.isNullOrEmpty()) {
            installResult.value = ""
            loadingCount--
            context.toast(msg)
            refreshAll()
        }
    }
    ObserveLiveData(activity, pendingInstall) { pending ->
        if (pending != null) {
            pendingInstall.value = null
            loadingCount++
            scope.launch(Dispatchers.IO) {
                AppsRepository().installApk(pending.source, pending.userId, installResult)
            }
        }
    }

    PhantomStatusBar(MaterialTheme.colorScheme.primaryContainer)
    Scaffold(
            topBar = {
                TopAppBar(
                        // primaryContainer, NOT primary: in the dark scheme
                        // primary is the bright accent meant for text/icons on
                        // dark surfaces — as a bar background it glares. The
                        // container roles are tonal by design (light in light,
                        // dark in dark). XML toolbars + the status bar use the
                        // same role, so the top band reads as one surface.
                        colors =
                                TopAppBarDefaults.topAppBarColors(
                                        containerColor =
                                                MaterialTheme.colorScheme.primaryContainer,
                                        titleContentColor =
                                                MaterialTheme.colorScheme.onPrimaryContainer,
                                        navigationIconContentColor =
                                                MaterialTheme.colorScheme.onPrimaryContainer,
                                        actionIconContentColor =
                                                MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                        title = {
                            Column(
                                    modifier = Modifier.clickable { remarkDialog = true }
                            ) {
                                Text(
                                        stringResource(R.string.app_name),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                        remark,
                                        style = MaterialTheme.typography.bodySmall,
                                        // was onPrimary: in container-toned headers that
                                        // is the dark accent meant for solid fills —
                                        // near-invisible here. Subtitle = container text
                                        // at reduced weight of presence.
                                        color =
                                                MaterialTheme.colorScheme.onPrimaryContainer.copy(
                                                        alpha = 0.75f
                                                ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        actions = {
                            Box {
                                IconButton(onClick = { overflowOpen = true }) {
                                    Icon(Icons.Default.MoreVert, contentDescription = null)
                                }
                                DropdownMenu(
                                        expanded = overflowOpen,
                                        onDismissRequest = { overflowOpen = false },
                                ) {
                                    // Slim 3-dot (2026-11-26, user ask): everything
                                    // global moved into Settings (as "Default
                                    // options" + "Logs"); the menu keeps only
                                    // Settings / Running apps / Open Source.
                                    DropdownMenuItem(
                                            text = { Text(stringResource(R.string.setting)) },
                                            onClick = {
                                                overflowOpen = false
                                                SettingActivity.start(context)
                                            },
                                    )
                                    DropdownMenuItem(
                                            text = { Text(stringResource(R.string.running_apps)) },
                                            onClick = {
                                                overflowOpen = false
                                                runningSheetOpen = true
                                            },
                                    )
                                    DropdownMenuItem(
                                            text = {
                                                Text(stringResource(R.string.open_source_path))
                                            },
                                            onClick = {
                                                overflowOpen = false
                                                context.startActivity(
                                                        Intent(
                                                                Intent.ACTION_VIEW,
                                                                Uri.parse(
                                                                        "https://github.com/mirket-bey/Phantom-Sandbox"
                                                                )
                                                        )
                                                )
                                            },
                                    )
                                }
                            }
                        },
                )
            },
            floatingActionButton = {
                FloatingActionButton(
                        onClick = { activity.openAddAppsPage(currentUserId) },
                        // M3 Expressive "large increased" squircle — the FAB's
                        // corners grow as it presses (expressive shape pair).
                        shape = MaterialTheme.shapes.largeIncreased,
                ) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.add_app))
                }
            },
    ) { insets ->
        Column(modifier = Modifier.fillMaxSize().padding(insets)) {
            HorizontalPager(state = pagerState, modifier = Modifier.weight(1f)) { page ->
                val userId = if (page < userIds.size) userIds[page] else userIds.size
                AppsPage(
                        activity = activity,
                        userId = userId,
                        active = page == pagerState.currentPage,
                        refreshTick = refreshTick,
                        onLoadingStart = { loadingCount++ },
                        onLoadingEnd = { failed ->
                            loadingCount--
                            if (failed) {
                                // Launch failed outright (no launch intent / permission
                                // gate) — drop the launch screen immediately instead of
                                // waiting out the timeout.
                                launchSteps = emptyList()
                                launchTitle = ""
                                launchDone = false
                            } else {
                                launchDone = true
                            }
                        },
                        onLaunchSteps = { steps, title ->
                            // Restart the safety timer for THIS launch (a stale
                            // launchDone from a previous one must not cut it short).
                            launchDone = false
                            launchSteps = steps
                            launchTitle = title
                        },
                        onDataChanged = { refreshSoon() },
                )
            }
            Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(pageCount) { index ->
                    val selected = index == pagerState.currentPage
                    val dotWidth by animateDpAsState(if (selected) 22.dp else 8.dp, label = "dot")
                    Box(
                            modifier =
                                    Modifier.padding(horizontal = 3.dp)
                                            .width(dotWidth)
                                            .height(8.dp)
                                            .clip(CircleShape)
                                            .background(
                                                    if (selected) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.outlineVariant
                                            )
                    )
                }
            }
        }
    }

    if (loadingCount > 0 || launchSteps.isNotEmpty()) {
        PhantomLoadingOverlay(steps = launchSteps, title = launchTitle)
    }

    if (runningSheetOpen) {
        RunningAppsSheet(
                userIds = userIds.toList(),
                onDismiss = { runningSheetOpen = false },
                onChanged = { refreshSoon() },
        )
    }

    if (setupPrompt) {
        // Shaped by the m3-expressive dialog spec: an icon centers the whole
        // dialog (icon/title/body/actions center-aligned), actions are capped at
        // TWO (confirm + dismiss — a third action is an explicit anti-pattern,
        // so the MIUI autostart pointer lives in the body text instead), and
        // stacked buttons put the confirming action above the dismissive one.
        AlertDialog(
                onDismissRequest = {
                    setupPrompt = false
                    setupPrefs.edit().putBoolean("declined", true).apply()
                },
                icon = {
                    Icon(
                            painterResource(R.drawable.ic_setup_battery),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                    )
                },
                title = {
                    Text(
                            stringResource(R.string.setup_title),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                    )
                },
                text = {
                    Text(
                            stringResource(R.string.setup_body),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        TextButton(
                                onClick = {
                                    setupPrompt = false
                                    // The system's own "ignore optimization" dialog —
                                    // we never toggle it silently.
                                    runCatching {
                                        context.startActivity(
                                                Intent(
                                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                                        Uri.parse("package:" + context.packageName),
                                                )
                                        )
                                    }
                                }
                        ) {
                            Text(stringResource(R.string.setup_battery))
                        }
                        Spacer(Modifier.size(8.dp)) // spec: padding between buttons
                        TextButton(
                                onClick = {
                                    setupPrompt = false
                                    setupPrefs.edit().putBoolean("declined", true).apply()
                                }
                        ) {
                            Text(
                                    stringResource(R.string.setup_later),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
        )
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
                                remark = text.trim().ifEmpty { "User $currentUserId" }
                                AppManager.mRemarkSharedPreferences
                                        .edit()
                                        .putString("Remark$currentUserId", remark)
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

/**
 * Cross-profile "what is running right now" sheet — one row per live virtual
 * app ("User N" + app label), each individually stoppable, plus stop-all.
 * Engine-process records are only ever created for virtual apps, so a live
 * process for an installed package == that app is running in that profile.
 */
private data class RunningRow(val userId: Int, val packageName: String, val label: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RunningAppsSheet(
        userIds: List<Int>,
        onDismiss: () -> Unit,
        onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // null = querying; engine+binder calls are not instant.
    var rows by remember { mutableStateOf<List<RunningRow>?>(null) }

    suspend fun query(): List<RunningRow> =
            withContext(Dispatchers.IO) {
                val out = mutableListOf<RunningRow>()
                // Virtual-PM-backed labels (same accessor the grid labels use —
                // virtual apps are unknown to the real PackageManager).
                val pm = BlackBoxCore.getPackageManager()
                for (u in userIds) {
                    val installed =
                            try {
                                BlackBoxCore.get().getInstalledApplications(0, u)
                            } catch (e: Exception) {
                                continue
                            }
                    for (info in installed) {
                        if (!isVirtualAppRunning(info.packageName, u)) continue
                        val label =
                                try {
                                    pm.getApplicationLabel(info).toString()
                                } catch (e: Exception) {
                                    info.packageName
                                }
                        out.add(RunningRow(u, info.packageName, label))
                    }
                }
                out
            }

    LaunchedEffect(Unit) { rows = query() }

    fun stop(row: RunningRow) {
        scope.launch(Dispatchers.IO) {
            try {
                BlackBoxCore.get().stopPackage(row.packageName, row.userId)
                withContext(Dispatchers.Main) {
                    context.toast(context.getString(R.string.is_stop, row.label))
                }
            } catch (e: Exception) {
                Log.e("RunningApps", "stopPackage ${row.packageName}@${row.userId}: ${e.message}")
            }
            withContext(Dispatchers.Main) {
                rows = rows?.filterNot { it === row }
                onChanged()
            }
        }
    }

    ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(),
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                    stringResource(R.string.running_apps),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
            )
            if (!rows.isNullOrEmpty()) {
                TextButton(
                        onClick = {
                            val all = rows.orEmpty()
                            scope.launch(Dispatchers.IO) {
                                all.forEach { row ->
                                    try {
                                        BlackBoxCore.get()
                                                .stopPackage(row.packageName, row.userId)
                                    } catch (e: Exception) {
                                        Log.e(
                                                "RunningApps",
                                                "stop-all ${row.packageName}@${row.userId}: ${e.message}",
                                        )
                                    }
                                }
                                withContext(Dispatchers.Main) {
                                    rows = emptyList()
                                    onChanged()
                                    context.toast(R.string.all_apps_stopped)
                                }
                            }
                        }
                ) {
                    Text(stringResource(R.string.stop_all))
                }
            }
        }
        when (val current = rows) {
            null ->
                    Box(
                            Modifier.fillMaxWidth().padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center,
                    ) {
                        PhantomLoader(size = 40.dp)
                    }
            emptyList<RunningRow>() ->
                    Text(
                            stringResource(R.string.no_running_apps),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp),
                    )
            else ->
                    current.forEach { row ->
                        val profileLabel =
                                AppManager.mRemarkSharedPreferences.getString(
                                        "Remark${row.userId}",
                                        null,
                                ) ?: "User ${row.userId}"
                        Row(
                                modifier =
                                        Modifier.fillMaxWidth()
                                                .clickable { stop(row) }
                                                .padding(horizontal = 20.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(row.label, style = MaterialTheme.typography.titleMedium)
                                Text(
                                        profileLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { stop(row) }) {
                                Icon(
                                        Icons.Default.Close,
                                        contentDescription =
                                                stringResource(R.string.app_stop),
                                )
                            }
                        }
                    }
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** User cap: how many virtual apps may be alive at the same time (2026-11-22). */
private const val MAX_CONCURRENT_APPS = 2

/** Live virtual apps summed over every profile; stops early at the cap. */
private fun countRunningVirtualApps(): Int {
    var count = 0
    for (u in loadUserIds()) {
        val installed =
                try {
                    BlackBoxCore.get().getInstalledApplications(0, u)
                } catch (e: Exception) {
                    continue
                }
        for (info in installed) {
            if (isVirtualAppRunning(info.packageName, u)) {
                count++
                if (count >= MAX_CONCURRENT_APPS) return count
            }
        }
    }
    return count
}

/** True when the engine has a live process for (package, profile). */
private fun isVirtualAppRunning(packageName: String, userId: Int): Boolean =
        try {
            BlackBoxCore.getBActivityManager()
                    .getRunningAppProcesses(packageName, userId)
                    ?.mAppProcessInfoList
                    ?.isNotEmpty() == true
        } catch (e: Exception) {
            // Services not up yet / binder hiccup — treat as not running.
            false
        }

/**
 * What launching this profile's app will actually do, derived from the same
 * per-profile files the process-start sequence reads (tunnel.json,
 * spoof.json). Static list on purpose — no fake per-step progress.
 */
private suspend fun launchStepsFor(
        context: Context,
        appName: String,
        userId: Int,
        packageName: String,
): List<String> {
    val steps = mutableListOf<String>()
    try {
        when (TunnelStore.get(userId).mode) {
            TunnelConfig.Mode.TOR -> steps.add(context.getString(R.string.launch_step_tor))
            TunnelConfig.Mode.CUSTOM_PROXY ->
                    steps.add(context.getString(R.string.launch_step_proxy))
            TunnelConfig.Mode.NONE -> Unit
        }
    } catch (e: Exception) {
        Log.e("LaunchSteps", "tunnel mode unreadable: ${e.message}")
    }
    try {
        steps.add(context.getString(R.string.launch_step_identity))
        // Locale spoof fires if ANY cascade ring provides a region: app overrides are
        // invisible here (per-package), so profile + system default decide the step.
        val cfg = SpoofStore.get(userId)
        if (cfg.countryId.isNotEmpty() || LocaleDefaults.get().countryId.isNotEmpty()) {
            steps.add(context.getString(R.string.launch_step_locale))
        }
    } catch (e: Exception) {
        Log.e("LaunchSteps", "spoof config unreadable: ${e.message}")
    }
    // Per-app fake location (the ring's inner tier): pattern != CLOSE means the
    // process-start will install a location provider for this package.
    try {
        val pattern = withContext(Dispatchers.IO) {
            BLocationManager.get().getPattern(userId, packageName)
        }
        if (pattern != BLocationManager.CLOSE_MODE) {
            steps.add(context.getString(R.string.step_location))
        }
    } catch (e: Exception) {
        Log.e("LaunchSteps", "location pattern unreadable: ${e.message}")
    }
    steps.add(context.getString(R.string.launch_step_start, appName))
    return steps
}

/** One profile page: grid of sandboxed apps + per-app bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsPage(
        activity: MainActivity,
        userId: Int,
        active: Boolean,
        refreshTick: Int,
        onLoadingStart: () -> Unit,
        onLoadingEnd: (failed: Boolean) -> Unit,
        onLaunchSteps: (steps: List<String>, title: String) -> Unit,
        onDataChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { AppsRepository() }

    // null = never loaded yet (spinner); empty list = the empty-state page.
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var menuApp by remember { mutableStateOf<AppInfo?>(null) }
    var confirm by remember { mutableStateOf<ConfirmAction?>(null) }
    // Long-press fake-location controls: the sheet queries the app's current
    // pattern while open, "App fake location" opens the map directly (no ring
    // dialog in between); pendingMapApp carries the package to the result.
    var menuPattern by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(menuApp) {
        menuPattern =
                menuApp?.let { a ->
                    withContext(Dispatchers.IO) {
                        BLocationManager.get().getPattern(userId, a.packageName)
                    }
                }
    }
    var pendingMapApp by remember { mutableStateOf<Pair<String, String>?>(null) }
    val mapLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                result ->
                val target = pendingMapApp
                pendingMapApp = null
                if (target == null ||
                        result.resultCode != Activity.RESULT_OK ||
                        result.data == null
                )
                    return@rememberLauncherForActivityResult
                val lat = result.data!!.getDoubleExtra("latitude", 0.0)
                val lon = result.data!!.getDoubleExtra("longitude", 0.0)
                scope.launch(Dispatchers.IO) {
                    BLocationManager.get()
                            .setPattern(userId, target.first, BLocationManager.OWN_MODE)
                    BLocationManager.get()
                            .setLocation(userId, target.first, BLocation(lat, lon))
                    // Same region resolution as the Fake Location screen: a
                    // picked point also decides the profile's SIM/timezone country.
                    val region = CountryCatalog.forPoint(lat, lon)
                    if (region != null) SpoofStore.setRegion(userId, region.id, "")
                    withContext(Dispatchers.Main) {
                        toast(
                                context.getString(
                                        R.string.set_location,
                                        String.format(java.util.Locale.US, "%.4f, %.4f", lat, lon),
                                )
                        )
                        if (region != null) toast("Region of this profile: " + region.name)
                        else
                            toast(
                                    "This area is not supported yet, SIM and time zone stay as they are"
                            )
                    }
                }
            }
    // Packages of THIS profile with at least one live engine process — the
    // green dot on the grid cell. Recomputed whenever the app list is reloaded
    // (page entry, resume, refreshTick), so returning from an app updates it.
    var running by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(apps, userId, refreshTick) {
        val list = apps.orEmpty()
        running =
                withContext(Dispatchers.IO) {
                    list.filter { isVirtualAppRunning(it.packageName, userId) }
                            .map { it.packageName }
                            .toSet()
                }
    }

    val appsLive = remember { MutableLiveData<List<AppInfo>>() }
    ObserveLiveData(activity, appsLive) { list -> apps = list ?: emptyList() }

    val resultLive = remember { MutableLiveData<String>() }
    val launchLive = remember { MutableLiveData<Boolean>() }
    ObserveLiveData(activity, resultLive) { msg ->
        if (!msg.isNullOrEmpty()) {
            resultLive.value = ""
            onLoadingEnd(false)
            context.toast(msg)
            scope.launch(Dispatchers.IO) { repo.getVmInstallList(userId, appsLive) }
            onDataChanged()
        }
    }
    ObserveLiveData(activity, launchLive) { ok ->
        if (ok != null) {
            launchLive.value = null
            onLoadingEnd(!ok)
            if (!ok) toast(R.string.start_fail)
        }
    }

    fun load() {
        scope.launch(Dispatchers.IO) { repo.getVmInstallList(userId, appsLive) }
    }

    // Reload when the page is entered/refreshed, on activity resume (the old
    // fragment did this per onStart), and when the sandbox core reports its
    // services became available (cold-start race).
    LaunchedEffect(userId, refreshTick, active) { if (active) load() }
    DisposableEffect(userId) {
        val resumeObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) load()
        }
        activity.lifecycle.addObserver(resumeObserver)
        try {
            BlackBoxCore.get().addServiceAvailableCallback { load() }
        } catch (e: Exception) {
            Log.e("AppsPage", "addServiceAvailableCallback failed: ${e.message}")
        }
        onDispose { activity.lifecycle.removeObserver(resumeObserver) }
    }

    val list = apps
    when {
        list == null ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PhantomLoader(size = 56.dp)
                }
        list.isEmpty() ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                            stringResource(R.string.empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
        else ->
                LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(top = 12.dp, bottom = 96.dp),
                ) {
                    items(list, key = { it.packageName }) { app ->
                        AppCell(
                                app = app,
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        // User cap (2026-11-22): at most 2 virtual
                                        // apps may run at the same time. A 3rd launch
                                        // started while another was still binding hit
                                        // a stub-process slot race in the engine —
                                        // the activity got instantiated in the wrong
                                        // app's process and crashed it. Re-tapping an
                                        // already-running app is always allowed (the
                                        // engine just raises its task).
                                        val alreadyRunning =
                                                isVirtualAppRunning(app.packageName, userId)
                                        if (!alreadyRunning &&
                                                countRunningVirtualApps() >= MAX_CONCURRENT_APPS
                                        ) {
                                            withContext(Dispatchers.Main) {
                                                context.toast(R.string.max_apps_running)
                                            }
                                            return@launch
                                        }
                                        onLoadingStart()
                                        val steps =
                                                launchStepsFor(
                                                        context,
                                                        app.name,
                                                        userId,
                                                        app.packageName,
                                                )
                                        withContext(Dispatchers.Main) {
                                            onLaunchSteps(steps, app.name)
                                        }
                                        repo.launchApk(app.packageName, userId, launchLive)
                                    }
                                },
                                onLongClick = { menuApp = app },
                                running = app.packageName in running,
                        )
                    }
                }
    }

    if (menuApp != null) {
        val app = menuApp!!
        ModalBottomSheet(
                onDismissRequest = { menuApp = null },
                sheetState = rememberModalBottomSheetState(),
                // The default sheet tone is the untouched M3 baseline surface —
                // nearly identical to our near-black background, so the menu
                // read as "nothing there" (user, 2026-11-22). surfaceVariant is
                // the app's guaranteed-contrast card tone.
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                // Default content insets put ~24dp + the nav bar around the
                // rows on top of the row padding itself — the menu read as
                // mostly empty background. Own the padding now.
                contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        ) {
            SheetAction(R.string.app_stop) {
                menuApp = null
                confirm = ConfirmAction.Stop(app)
            }
            SheetAction(R.string.app_clear) {
                menuApp = null
                confirm = ConfirmAction.Clear(app)
            }
            SheetAction(R.string.app_fake_location) {
                menuApp = null
                pendingMapApp = app.packageName to app.name
                mapLauncher.launch(
                        Intent(context, FollowMyLocationOverlay::class.java)
                                .putExtra("pkg", app.packageName)
                )
            }
            if (menuPattern != null && menuPattern != BLocationManager.CLOSE_MODE) {
                SheetAction(R.string.use_real_location) {
                    menuApp = null
                    scope.launch(Dispatchers.IO) {
                        BLocationManager.get()
                                .setPattern(
                                        userId,
                                        app.packageName,
                                        BLocationManager.CLOSE_MODE,
                                )
                    }
                    toast(R.string.restart_module)
                }
            }
            // Per-profile tunnel editor (2026-11-27): the global 3-dot lost its
            // tunnel entry, so the profile's tunnel — Tor mode and its exit
            // countries included — is reached from the app's own menu.
            SheetAction(R.string.tunnel_mode) {
                menuApp = null
                TunnelActivity.start(context, userId)
            }
            // Per-profile language & region (2026-12-08): the locale ring of the
            // cascade — same file the map picks write (spoof.json).
            SheetAction(R.string.locale_section) {
                menuApp = null
                LocaleActivity.start(context, userId)
            }
            SheetAction(R.string.app_shortcut) {
                menuApp = null
                try {
                    ShortcutUtil.createShortcut(context, userId, app)
                } catch (e: Exception) {
                    Log.e("AppsPage", "createShortcut: ${e.message}")
                }
            }
            SheetAction(R.string.app_remove) {
                menuApp = null
                if (app.isXpModule) {
                    toast(R.string.uninstall_module_toast)
                } else {
                    confirm = ConfirmAction.Remove(app)
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    val action = confirm
    if (action != null) {
        val (titleRes, hintRes) =
                when (action) {
                    is ConfirmAction.Remove -> R.string.uninstall_app to R.string.uninstall_app_hint
                    is ConfirmAction.Clear -> R.string.app_clear to R.string.app_clear_hint
                    is ConfirmAction.Stop -> R.string.app_stop to R.string.app_stop_hint
                }
        AlertDialog(
                onDismissRequest = { confirm = null },
                title = { Text(stringResource(titleRes)) },
                text = { Text(context.getString(hintRes, action.app.name)) },
                confirmButton = {
                    TextButton(
                            onClick = {
                                confirm = null
                                when (action) {
                                    is ConfirmAction.Remove -> {
                                        onLoadingStart()
                                        scope.launch(Dispatchers.IO) {
                                                repo.unInstall(
                                                        action.app.packageName,
                                                        userId,
                                                        resultLive,
                                                )
                                        }
                                    }
                                    is ConfirmAction.Clear -> {
                                        onLoadingStart()
                                        scope.launch(Dispatchers.IO) {
                                                repo.clearApkData(
                                                        action.app.packageName,
                                                        userId,
                                                        resultLive,
                                                )
                                        }
                                    }
                                    is ConfirmAction.Stop -> {
                                        try {
                                            BlackBoxCore.get()
                                                    .stopPackage(action.app.packageName, userId)
                                            toast(
                                                    context.getString(
                                                            R.string.is_stop,
                                                            action.app.name,
                                                    )
                                            )
                                            // refreshSoon's ladder clears the
                                            // green dot once the engine record
                                            // is actually gone.
                                            onDataChanged()
                                        } catch (e: Exception) {
                                            Log.e("AppsPage", "stopPackage: ${e.message}")
                                        }
                                    }
                                }
                            }
                    ) {
                        Text(stringResource(R.string.done))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirm = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
        )
    }
}

private sealed class ConfirmAction(val app: AppInfo) {
    class Remove(app: AppInfo) : ConfirmAction(app)
    class Clear(app: AppInfo) : ConfirmAction(app)
    class Stop(app: AppInfo) : ConfirmAction(app)
}

@Composable
private fun SheetAction(@StringRes labelRes: Int, onClick: () -> Unit) {
    // Plain clickable row instead of TextButton: the button's enforced 48dp
    // touch height + default padding left big empty bands around every label
    // (user: "yazıların yukarısı aşağısı boş arka plan", 2026-11-22) and the
    // whole sheet read as floating text. The row itself is the hit target.
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onClick)
                            .padding(horizontal = 24.dp, vertical = 11.dp),
    ) {
        Text(
                stringResource(labelRes),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** Universal "this process is alive" green — deliberately NOT a palette role. */
private val RunningGreen = Color(0xFF43A047)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AppCell(
        app: AppInfo,
        running: Boolean,
        onClick: () -> Unit,
        onLongClick: () -> Unit,
) {
    Column(
            modifier =
                    Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                            .padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val bitmap = remember(app) { iconToBitmap(app.icon) }
        Box(modifier = Modifier.size(52.dp), contentAlignment = Alignment.Center) {
            if (bitmap != null) {
                Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = app.name,
                        modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Fit,
                )
            } else {
                Box(
                        modifier =
                                Modifier.size(52.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                ) {
                    Text(
                            "?",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
            if (running) {
                // Live-process badge, top-left; ring in the screen background so
                // it reads against any icon.
                Box(
                        modifier =
                                Modifier.align(Alignment.TopStart)
                                        .padding(1.dp)
                                        .size(13.dp)
                                        .border(2.dp, MaterialTheme.colorScheme.background, CircleShape)
                                        .clip(CircleShape)
                                        .background(RunningGreen)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        // Tonal pill under every grid label — the name must never dissolve into
        // the page background (2026-11-22, same card logic as lists and sheets).
        Text(
                app.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier =
                        Modifier.widthIn(max = 88.dp)
                                .clip(RoundedCornerShape(8.dp))
                                // surfaceVariant = the contrast-guaranteed card tone
                                // (see Modifier.tonalCard); this pill predates the switch.
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

private fun iconToBitmap(icon: Drawable?): Bitmap? =
        try {
            icon?.toBitmap(128, 128)
        } catch (e: Exception) {
            null
        }

/** Observe a LiveData for the lifetime of the composition, on [owner]'s lifecycle. */
@Composable
private fun <T> ObserveLiveData(
        owner: LifecycleOwner,
        live: LiveData<T>,
        onChange: (T?) -> Unit,
) {
    DisposableEffect(live) {
        val observer = Observer<T> { onChange(it) }
        live.observe(owner, observer)
        onDispose { live.removeObserver(observer) }
    }
}
