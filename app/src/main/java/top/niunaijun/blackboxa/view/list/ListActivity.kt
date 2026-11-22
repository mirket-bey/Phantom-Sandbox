package top.niunaijun.blackboxa.view.list

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.InstalledAppBean
import top.niunaijun.blackboxa.ui.AppIcon
import top.niunaijun.blackboxa.ui.ObserveLiveData
import top.niunaijun.blackboxa.ui.anim.PhantomLoader
import top.niunaijun.blackboxa.ui.phantomStatusBar
import top.niunaijun.blackboxa.ui.phantomTopBarColors
import top.niunaijun.blackboxa.ui.tonalCard
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.InjectionUtil

/**
 * App picker ("Add apps") — Compose port of the SimpleSearchView + RVAdapter
 * screen. Same result contract as before: the chosen package (or APK uri) is
 * returned as the "source" extra.
 */
class ListActivity : ComponentActivity() {

    private lateinit var viewModel: ListViewModel

    /** "Install from APK" picker — must be created before STARTED, so a field. */
    val openApk =
            registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                uri?.run { finishWithResult(toString()) }
            }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel =
                ViewModelProvider(this, InjectionUtil.getListFactory()).get(ListViewModel::class.java)
        val userID = intent.getIntExtra("userID", 0)
        viewModel.getInstallAppList(userID)
        setContent { PhantomTheme { PickerScreen(this, viewModel) } }
    }

    fun finishWithResult(source: String) {
        intent.putExtra("source", source)
        setResult(Activity.RESULT_OK, intent)
        finish()
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, ListActivity::class.java))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerScreen(activity: ListActivity, viewModel: ListViewModel) {
    var apps by remember { mutableStateOf<List<InstalledAppBean>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    ObserveLiveData(activity, viewModel.loadingLiveData) { loading = it }
    ObserveLiveData(activity, viewModel.appsLiveData) { list ->
        apps = list
        loading = false
        if (list.isNotEmpty()) viewModel.previewInstalledList()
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
                                Text(stringResource(R.string.installed_app))
                            }
                        },
                        actions = {
                            if (!searchOpen) {
                                IconButton(onClick = { searchOpen = true }) {
                                    Icon(Icons.Default.Search, contentDescription = null)
                                }
                                IconButton(onClick = {
                                    activity.openApk.launch("application/vnd.android.package-archive")
                                }) {
                                    Icon(Icons.Default.Add, contentDescription = null)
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
                items(visible, key = { it.packageName }) { app ->
                    AppPickRow(app) { activity.finishWithResult(app.packageName) }
                }
            }
        }
    }
}

@Composable
private fun AppPickRow(app: InstalledAppBean, onClick: () -> Unit) {
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable(onClick = onClick)
                            .tonalCard()
                            .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.icon)
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(app.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                    app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
            )
        }
        // The old screen's corner label = "already added to this profile".
        if (app.isInstall) {
            Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                            Modifier.size(36.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .padding(4.dp),
            ) {
                Text("✓", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
