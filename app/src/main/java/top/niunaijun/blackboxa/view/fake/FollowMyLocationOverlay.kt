package top.niunaijun.blackboxa.view.fake

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.preference.PreferenceManager
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.phantomStatusBar
import top.niunaijun.blackboxa.ui.phantomTopBarColors
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.toast

/**
 * Fake-location point picker — osmdroid map hosted in a themed Compose
 * scaffold (AndroidView). Tap moves the pin; back/confirm return the point.
 * The map tiles themselves are third-party imagery and stay light — that's
 * normal for maps; the chrome around them follows the app theme.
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
    // Marker position lives in Compose state so the pin redraws on tap.
    var point by remember { mutableStateOf(activity.startPoint) }
    var mapView by remember { mutableStateOf<MapView?>(null) }

    phantomStatusBar()
    Scaffold(
            topBar = {
                TopAppBar(
                        colors = phantomTopBarColors(),
                        navigationIcon = {
                            IconButton(onClick = { activity.finishWithResult(point) }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                            }
                        },
                        title = { Text(stringResource(R.string.fake_location)) },
                        actions = {
                            IconButton(onClick = { activity.finishWithResult(point) }) {
                                Icon(Icons.Default.Check, contentDescription = null)
                            }
                        },
                )
            },
    ) { insets ->
        AndroidView(
                modifier = Modifier.fillMaxSize().padding(insets),
                factory = { context ->
                    MapView(context).apply {
                        setTileSource(TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        controller.setZoom(12.5)
                        controller.setCenter(point)
                        val pin =
                                Marker(this).apply {
                                    position = point
                                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                                }
                        overlays.add(pin)
                        overlays.add(
                                MapEventsOverlay(
                                        object : MapEventsReceiver {
                                            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                                                point = p
                                                pin.position = p
                                                invalidate()
                                                toast(p.latitude.toString() + " - " + p.longitude)
                                                return false
                                            }

                                            override fun longPressHelper(p: GeoPoint): Boolean = false
                                        }
                                )
                        )
                        mapView = this
                    }
                },
        )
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
