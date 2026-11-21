package top.niunaijun.blackboxa.view.appearance

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.anim.LoaderCatalog
import top.niunaijun.blackboxa.ui.anim.LoaderPreviewTile
import top.niunaijun.blackboxa.ui.theme.PhantomTheme

/**
 * The loader picker ("animation catalog"): every loading animation the app
 * ships, animated live on its card. Tapping a card selects it immediately —
 * every in-app loading overlay switches over without a restart.
 *
 * Adaptive 2..4 column grid so the catalog uses the width on tablets.
 */
class LoaderCatalogActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PhantomTheme {
                LoaderCatalogScreen(onBack = { finish() })
            }
        }
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, LoaderCatalogActivity::class.java))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LoaderCatalogScreen(onBack: () -> Unit) {
    val selected by LoaderCatalog.loaderState
    Scaffold(
            topBar = {
                TopAppBar(
                        title = { Text(stringResource(R.string.theme_loader_title)) },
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
        LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 150.dp),
                modifier = Modifier.fillMaxSize().padding(insets).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(LoaderCatalog.items) { index, item ->
                LoaderCard(
                        nameRes = item.nameRes,
                        loaderKey = item.key,
                        selected = index == selected,
                        onSelect = { LoaderCatalog.set(index) },
                )
            }
        }
    }
}

@Composable
private fun LoaderCard(
        nameRes: Int,
        loaderKey: String,
        selected: Boolean,
        onSelect: () -> Unit,
) {
    Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = if (selected) 3.dp else 0.dp,
            modifier =
                    Modifier.fillMaxWidth()
                            .clickable(onClick = onSelect)
                            .then(
                                    if (selected)
                                            Modifier.border(
                                                    2.dp,
                                                    MaterialTheme.colorScheme.primary,
                                                    RoundedCornerShape(16.dp),
                                            )
                                    else Modifier
                            ),
    ) {
        Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 18.dp, horizontal = 12.dp),
        ) {
            Box {
                LoaderPreviewTile(key = loaderKey, size = 52.dp)
                if (selected) {
                    Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier =
                                    Modifier.align(Alignment.TopEnd).padding(top = 0.dp, end = 0.dp),
                    )
                }
            }
            Text(
                    stringResource(nameRes),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    color =
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
