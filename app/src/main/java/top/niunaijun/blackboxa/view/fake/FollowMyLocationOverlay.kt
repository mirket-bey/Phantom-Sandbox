package top.niunaijun.blackboxa.view.fake

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.preference.PreferenceManager
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackbox.fake.spoof.CountryCatalog
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.phantomStatusBar
import top.niunaijun.blackboxa.ui.phantomTopBarColors
import top.niunaijun.blackboxa.ui.theme.PhantomTheme

/**
 * Fake-location point picker — osmdroid map hosted in a themed Compose scaffold.
 *
 * 2026-11-26 redesign: Google Maps "drop a pin" model. The pin is FIXED at the
 * screen centre and the map pans/zooms underneath it, so the point is whatever
 * sits under the tip — no chasing a tap target on a moving map. The chosen
 * coordinates and the matched region ride a floating bottom card with a single
 * confirm button. Tiles stay light (third-party imagery); the chrome is themed.
 */
class FollowMyLocationOverlay : ComponentActivity() {

    lateinit var startPoint: GeoPoint

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, PreferenceManager.getDefaultSharedPreferences(this))
        val location: BLocation? = intent.getParcelableExtra("location")
        startPoint =
                if (location == null) GeoPoint(51.5074, -0.1278)
                else GeoPoint(location.latitude, location.longitude)
        setContent { PhantomTheme { MapScreen(this) } }
    }

    fun finishWithResult(geoPoint: GeoPoint) {
        intent.putExtra("latitude", geoPoint.latitude)
        intent.putExtra("longitude", geoPoint.longitude)
        setResult(Activity.RESULT_OK, intent)
        finish()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapScreen(activity: FollowMyLocationOverlay) {
    // The point is the map centre; it updates live as the user pans/zooms.
    var center by remember { mutableStateOf(activity.startPoint) }
    var mapView by remember { mutableStateOf<MapView?>(null) }

    phantomStatusBar()
    Scaffold(
            topBar = {
                TopAppBar(
                        colors = phantomTopBarColors(),
                        navigationIcon = {
                            IconButton(onClick = { activity.finishWithResult(center) }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                            }
                        },
                        title = { Text(stringResource(R.string.fake_location)) },
                )
            },
    ) { insets ->
        Box(modifier = Modifier.fillMaxSize().padding(insets)) {
            AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        MapView(context).apply {
                            setTileSource(TileSourceFactory.MAPNIK)
                            setMultiTouchControls(true)
                            setUseDataConnection(true)
                            controller.setZoom(14.0)
                            controller.setCenter(center)
                            // The tip of the fixed pin IS the selection, so every
                            // map movement re-reads the centre under it.
                            setMapListener(
                                    object : MapListener {
                                        override fun onScroll(event: ScrollEvent): Boolean {
                                            event.source?.let { center = it.boundingBox.center }
                                            return true
                                        }

                                        override fun onZoom(event: ZoomEvent): Boolean {
                                            event.source?.let { center = it.boundingBox.center }
                                            return true
                                        }
                                    }
                            )
                            mapView = this
                        }
                    },
            )

            // Fixed centre pin. The teardrop's tip is ~20dp from the image
            // centre, so lift the image by that to plant the tip exactly on the
            // geometric centre (= the reported coordinates).
            Image(
                    painter = painterResource(R.drawable.ic_phantom_pin),
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.Center).offset(y = (-20).dp).size(40.dp),
            )

            // Floating coordinate / region card.
            val region = remember(center) { CountryCatalog.forPoint(center.latitude, center.longitude) }
            Surface(
                    tonalElevation = 3.dp,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier =
                            Modifier.align(Alignment.BottomCenter)
                                    .widthIn(max = 420.dp)
                                    .padding(horizontal = 16.dp, vertical = 20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp)) {
                    Text(
                            region?.name ?: stringResource(R.string.fake_location_region_unsupported),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                            // Locale.US: the coordinate readout is a data format, not UI prose — it
                            // must not switch to comma decimals on Turkish locale.
                            String.format(java.util.Locale.US, "%.5f,  %.5f", center.latitude, center.longitude),
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                            onClick = { activity.finishWithResult(center) },
                            modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.set_location_here))
                    }
                }
            }
        }
    }

    // osmdroid tiles pause/resume with the lifecycle (it fetches tiles on a
    // background thread that must not outlive the visible screen).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView?.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}
