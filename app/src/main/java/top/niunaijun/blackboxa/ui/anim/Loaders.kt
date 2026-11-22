package top.niunaijun.blackboxa.ui.anim

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.niunaijun.blackboxa.R

/**
 * The app's own set of indeterminate "loading" animations, drawn with plain
 * Canvas — the geometric, morphing look rather than the stock circular
 * spinner. Every loader is deterministic (driven by one 0..1 phase), so the
 * catalog previews and the real overlays animate identically.
 *
 * The catalog order is the persisted picker order: [LoaderCatalog.items]
 * index == [LoaderCatalog.loaderState].
 */

private const val LOADER_PREFS = "appearance"
private const val KEY_LOADER = "loader"

/** Named loaders in picker order. */
object LoaderCatalog {
    data class Item(val key: String, val nameRes: Int)

    val items =
            listOf(
                    Item("ribbon", R.string.loader_ribbon),
                    Item("blob", R.string.loader_blob),
                    Item("orbit", R.string.loader_orbit),
                    Item("squares", R.string.loader_squares),
                    Item("segments", R.string.loader_segments),
                    Item("bars", R.string.loader_bars),
            )

    /** Which loader the app should use. Default: the ribbon. */
    val loaderState = mutableIntStateOf(0)

    private var prefs: android.content.SharedPreferences? = null

    /** Called from App.onCreate with the application context. */
    fun init(context: android.content.Context) {
        prefs = context.getSharedPreferences(LOADER_PREFS, android.content.Context.MODE_PRIVATE)
        loaderState.intValue = prefs?.getInt(KEY_LOADER, 0)?.coerceIn(items.indices) ?: 0
    }

    fun set(index: Int) {
        loaderState.intValue = index.coerceIn(items.indices)
        prefs?.edit()?.putInt(KEY_LOADER, loaderState.intValue)?.apply()
    }

    fun current(): String = items[loaderState.intValue].key
}

/**
 * One animation phase, 0..1, looping over [durationMillis]. Everything in this
 * file derives from that single value.
 */
@Composable
private fun loaderPhase(durationMillis: Int = 1600): Float {
    val transition = rememberInfiniteTransition(label = "loader")
    val phase by
            transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec =
                            infiniteRepeatable(
                                    animation = tween(durationMillis, easing = LinearEasing),
                                    repeatMode = RepeatMode.Restart,
                            ),
                    label = "phase",
            )
    return phase
}

/**
 * Draw [key] inside a square of [size] using [color]. Unknown keys draw
 * nothing, so a stale preference can never crash a screen.
 */
@Composable
fun Loader(key: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, size: Dp = 48.dp) {
    val phase = loaderPhase()
    val stroke = with(LocalDensity.current) { (size / 9).toPx() }
    Canvas(modifier = modifier.size(size)) {
        when (key) {
            "ribbon" -> drawRibbon(phase, color, stroke)
            "blob" -> drawBlob(phase, color)
            "orbit" -> drawOrbit(phase, color, stroke)
            "squares" -> drawSquares(phase, color)
            "segments" -> drawSegments(phase, color, stroke)
            "bars" -> drawBars(phase, color, stroke)
        }
    }
}

/** The app's chosen loader, sized and colored for the situation it is in. */
@Composable
fun PhantomLoader(modifier: Modifier = Modifier, size: Dp = 48.dp, color: Color = MaterialTheme.colorScheme.primary) {
    Loader(LoaderCatalog.current(), modifier = modifier, color = color, size = size)
}

/** A tile for the catalog page: the loader centered on the scheme surface. */
@Composable
fun LoaderPreviewTile(key: String, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) { Loader(key, size = size) }
}

// ---------------------------------------------------------------------------
// Individual loaders. All coordinates are normalized to the canvas size, so a
// loader scales with the requested Dp size.
// ---------------------------------------------------------------------------

/** A thick wavy band that travels to the right: the default look. */
private fun DrawScope.drawRibbon(phase: Float, color: Color, stroke: Float) {
    val amp = size.minDimension * 0.20f
    val mid = size.height / 2f
    val path = Path()
    val steps = 64
    for (i in 0..steps) {
        val t = i / steps.toFloat()
        val x = t * size.width
        val y = mid + kotlin.math.sin((t * 3f + phase) * 2f * Math.PI).toFloat() * amp
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(
            path,
            brush =
                    Brush.linearGradient(
                            colors =
                                    listOf(
                                            color.copy(alpha = 0.25f),
                                            color,
                                            color.copy(alpha = 0.25f),
                                    ),
                            start = Offset.Zero,
                            end = Offset(size.width, 0f),
                    ),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
}

/** A blob whose corner roundness keeps changing — the morphing one. */
private fun DrawScope.drawBlob(phase: Float, color: Color) {
    val inset = size.minDimension * 0.12f
    val corner = size.minDimension * (0.15f + 0.35f * (0.5f - 0.5f * kotlin.math.cos(phase * 2 * Math.PI)).toFloat())
    rotate(degrees = phase * 360f, pivot = Offset(size.width / 2f, size.height / 2f)) {
        drawRoundRect(
                color = color,
                topLeft = Offset(inset, inset),
                size = Size(size.width - inset * 2f, size.height - inset * 2f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
        )
    }
}

/** A ring with a comet gap that spins. */
private fun DrawScope.drawOrbit(phase: Float, color: Color, stroke: Float) {
    val inset = stroke
    val box = Size(size.width - inset * 2f, size.height - inset * 2f)
    val start = phase * 360f
    drawArc(
            color = color.copy(alpha = 0.20f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = box,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
    drawArc(
            color = color,
            startAngle = start,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = box,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
}

/** Four squares chasing each other around a circuit (Material-ish). */
private fun DrawScope.drawSquares(phase: Float, color: Color) {
    val side = size.minDimension * 0.22f
    val centers =
            listOf(
                    Offset(size.width * 0.25f, size.height * 0.25f),
                    Offset(size.width * 0.75f, size.height * 0.25f),
                    Offset(size.width * 0.75f, size.height * 0.75f),
                    Offset(size.width * 0.25f, size.height * 0.75f),
            )
    centers.forEachIndexed { i, c ->
        val local = (phase * 4f - i * 0.25f) % 1f
        val scale = 0.55f + 0.45f * kotlin.math.sin(local * Math.PI).toFloat()
        val s = side * scale
        drawRoundRect(
                color = color.copy(alpha = 0.35f + 0.65f * scale),
                topLeft = Offset(c.x - s / 2f, c.y - s / 2f),
                size = Size(s, s),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(s * 0.25f, s * 0.25f),
        )
    }
}

/** A dashed ring whose dashes slide — reads as quiet, mechanical motion. */
private fun DrawScope.drawSegments(phase: Float, color: Color, stroke: Float) {
    val inset = stroke
    val box = Size(size.width - inset * 2f, size.height - inset * 2f)
    drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = box,
            style =
                    Stroke(
                            width = stroke,
                            cap = StrokeCap.Round,
                            pathEffect =
                                    PathEffect.dashPathEffect(
                                            floatArrayOf(stroke * 1.2f, stroke * 2.4f),
                                            phase * stroke * 10f,
                                    ),
                    ),
    )
}

/** Three rounded bars breathing out of phase. */
private fun DrawScope.drawBars(phase: Float, color: Color, stroke: Float) {
    val gap = size.width / 5f
    for (i in 0..2) {
        val local = (phase + i * 0.2f) % 1f
        val h = size.height * (0.35f + 0.6f * kotlin.math.sin(local * Math.PI).toFloat())
        val x = gap * (i + 1f)
        drawLine(
                color = color,
                start = Offset(x, (size.height - h) / 2f),
                end = Offset(x, (size.height + h) / 2f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
        )
    }
}

/**
 * Full-viewport overlay with the chosen loader and (optionally) the steps
 * that are genuinely in flight — e.g. launching a sandboxed app whose profile
 * enables Tor or identity spoofing. The list is static on purpose: it
 * describes what the process-start sequence will do, it does NOT fake a
 * progress percentage per line.
 *
 * The wash follows the ACTIVE theme (light scheme → light wash, dark → dark)
 * instead of a fixed black dim, because with the proxy activities' preview
 * window disabled this overlay IS the launch screen — it must never flash a
 * white page in dark mode.
 */
@Composable
fun PhantomLoadingOverlay(
        steps: List<String> = emptyList(),
        title: String = "",
        modifier: Modifier = Modifier,
) {
    // Full-screen touch barrier: while a launch is in flight this overlay IS
    // the screen — taps must not reach the grid behind it. Starting a second
    // app while another was still binding caused a stub-process slot race in
    // the engine (a second app's activity got instantiated in the first one's
    // process → ClassNotFoundException crash, seen 2026-11-22).
    Box(
            modifier =
                    modifier.fillMaxSize()
                            .background(
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.94f)
                            )
                            .pointerInput(Unit) {
                                // Swallow EVERY pointer event, not just completed
                                // taps (detectTapGestures leaves the down pass
                                // unconsumed — a press still reached the grid and
                                // started a second launch in the first test).
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent(PointerEventPass.Main)
                                                .changes
                                                .forEach { it.consume() }
                                    }
                                }
                            },
            contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 3.dp,
        ) {
            Column(
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 28.dp),
            ) {
                // The launch screen has no separate icon splash anymore, so the
                // app being started names itself here.
                if (title.isNotEmpty()) {
                    Text(
                            title,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth(),
                    )
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    PhantomLoader(size = 60.dp)
                }
                if (steps.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        steps.forEachIndexed { index, step ->
                            val last = index == steps.size - 1
                            Text(
                                    step,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color =
                                            if (last) MaterialTheme.colorScheme.onSurface
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
