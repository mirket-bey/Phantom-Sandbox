package top.niunaijun.blackboxa.view.fake

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackbox.fake.frameworks.BLocationManager
import top.niunaijun.blackbox.fake.spoof.CountryCatalog
import top.niunaijun.blackbox.fake.spoof.SpoofStore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.FakeLocationBean
import top.niunaijun.blackboxa.ui.AppIcon
import top.niunaijun.blackboxa.ui.ObserveLiveData
import top.niunaijun.blackboxa.ui.anim.PhantomLoader
import top.niunaijun.blackboxa.ui.phantomStatusBar
import top.niunaijun.blackboxa.ui.phantomTopBarColors
import top.niunaijun.blackboxa.ui.tonalCard
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.InjectionUtil
import top.niunaijun.blackboxa.util.toast

/**
 * Per-app fake-location list — Compose port. Tap = pick a point on the map
 * (also resolves the profile region/country from that point), long-press =
 * turn an app's fake location off.
 */
class FakeManagerActivity : ComponentActivity() {

    private lateinit var viewModel: FakeLocationViewModel
    private var reloadTick by mutableStateOf(0)

    private val locationResult =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    result.data?.let { data ->
                        val latitude = data.getDoubleExtra("latitude", 0.0)
                        val longitude = data.getDoubleExtra("longitude", 0.0)
                        val pkg = data.getStringExtra("pkg").toString()
                        val userId = intent.getIntExtra("userID", 0)

                        viewModel.setPattern(userId, pkg, BLocationManager.OWN_MODE)
                        viewModel.setLocation(userId, pkg, BLocation(latitude, longitude))
                        toast(
                                getString(
                                        R.string.set_location,
                                        String.format(java.util.Locale.US, "%.4f, %.4f", latitude, longitude),
                                )
                        )

                        val region = CountryCatalog.forPoint(latitude, longitude)
                        if (region != null) {
                            SpoofStore.setRegion(userId, region.id, "")
                            toast("Region of this profile: " + region.name)
                        } else {
                            toast("This area is not supported yet, SIM and time zone stay as they are")
                        }
                        reloadTick++
                    }
                }
            }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel =
                ViewModelProvider(this, InjectionUtil.getFakeLocationFactory())
                        .get(FakeLocationViewModel::class.java)
        setContent {
            PhantomTheme {
                FakeLocationScreen(this, viewModel, intent.getIntExtra("userID", 0), reloadTick)
            }
        }
    }

    fun openMap(bean: FakeLocationBean) {
        val intent = Intent(this, FollowMyLocationOverlay::class.java)
        intent.putExtra("location", bean.fakeLocation)
        intent.putExtra("pkg", bean.packageName)
        locationResult.launch(intent)
    }

    fun reload() {
        viewModel.getInstallAppList(intent.getIntExtra("userID", 0))
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, FakeManagerActivity::class.java))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FakeLocationScreen(
        activity: FakeManagerActivity,
        viewModel: FakeLocationViewModel,
        userId: Int,
        reloadTick: Int,
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<FakeLocationBean>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var disableTarget by remember { mutableStateOf<FakeLocationBean?>(null) }

    androidx.compose.runtime.LaunchedEffect(reloadTick) { activity.reload() }

    ObserveLiveData(activity, viewModel.appsLiveData) { list ->
        if (list != null) {
            apps = list
            loading = false
        }
    }

    if (searchOpen) BackHandler {
        searchOpen = false
        query = ""
    }

    phantomStatusBar()
    Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                        colors = phantomTopBarColors(),
                        navigationIcon = {
                            IconButton(onClick = {
                                if (searchOpen) {
                                    searchOpen = false
                                    query = ""
                                } else activity.finish()
                            }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                            }
                        },
                        title = {
                            if (searchOpen) {
                                OutlinedTextField(
                                        value = query,
                                        onValueChange = { query = it },
                                        singleLine = true,
                                        placeholder = { Text(stringResource(R.string.search)) },
                                        modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                Text(stringResource(R.string.fake_location))
                            }
                        },
                        actions = {
                            if (!searchOpen) {
                                IconButton(onClick = { searchOpen = true }) {
                                    Icon(Icons.Default.Search, contentDescription = null)
                                }
                            } else {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = null)
                                }
                            }
                        },
                )
            },
    ) { insets ->
        val visible =
                apps.filter {
                    it.name.contains(query, true) || it.packageName.contains(query, true)
                }
        when {
            loading -> Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) {
                PhantomLoader(Modifier.size(64.dp))
            }
            visible.isEmpty() ->
                Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) {
                    Text(
                            stringResource(R.string.no_apps),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            else -> LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(insets),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                items(visible, key = { it.packageName }) { bean ->
                    FakeLocationRow(
                            bean = bean,
                            onClick = { activity.openMap(bean) },
                            onLongClick = { disableTarget = bean },
                    )
                }
            }
        }
    }

    disableTarget?.let { bean ->
        AlertDialog(
                onDismissRequest = { disableTarget = null },
                title = { Text(stringResource(R.string.close_fake_location)) },
                text = { Text(context.getString(R.string.close_app_fake_location, bean.name)) },
                confirmButton = {
                    TextButton(
                            onClick = {
                                viewModel.setPattern(userId, bean.packageName, BLocationManager.CLOSE_MODE)
                                toast(context.getString(R.string.close_fake_location_success, bean.name))
                                apps = apps.map { if (it.packageName == bean.packageName) {
                                    it.fakeLocationPattern = BLocationManager.CLOSE_MODE; it } else it }
                                disableTarget = null
                            }
                    ) {
                        Text(stringResource(R.string.done))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { disableTarget = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
        )
    }
}

@Composable
private fun FakeLocationRow(
        bean: FakeLocationBean,
        onClick: () -> Unit,
        onLongClick: () -> Unit,
) {
    val off = bean.fakeLocation == null || bean.fakeLocationPattern == BLocationManager.CLOSE_MODE
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                            .tonalCard()
                            .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(bean.icon)
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(bean.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                    if (off) stringResource(R.string.real_location)
                    else String.format("%f, %f", bean.fakeLocation!!.latitude, bean.fakeLocation!!.longitude),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (off) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary,
            )
        }
    }
}
