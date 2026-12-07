package top.niunaijun.blackboxa.ui

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import top.niunaijun.blackboxa.ui.theme.PhantomStatusBar

/**
 * Shared screen chrome so EVERY screen (Compose migration or not) draws the
 * same top band: status bar + TopAppBar in the same tonal container color,
 * content scrolling under it. This is what makes the theme feel global —
 * palette/wallpaper/dark switches repaint every screen identically.
 */
@Composable
fun phantomTopBarColors() =
        TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                actionIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )

/** Fuses the system status bar with the given container color. */
@Composable
fun phantomStatusBar(container: Color = MaterialTheme.colorScheme.primaryContainer) =
        PhantomStatusBar(container)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhantomScaffold(
        title: String,
        onBack: (() -> Unit)? = null,
        actions: @Composable RowScope.() -> Unit = {},
        // When true the content modifier is scrollable (settings-style lists);
        // screens with their own scrolling container (LazyColumn, maps) pass false.
        scroll: Boolean = true,
        content: @Composable (Modifier) -> Unit,
) {
    phantomStatusBar()
    Scaffold(
            topBar = {
                TopAppBar(
                        colors = phantomTopBarColors(),
                        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        navigationIcon = {
                            if (onBack != null) {
                                IconButton(onClick = onBack) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                                }
                            }
                        },
                        actions = actions,
                )
            },
    ) { insets ->
        var modifier = Modifier.fillMaxSize().padding(insets)
        if (scroll) {
            modifier =
                    modifier.verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 8.dp)
        }
        if (scroll) {
            // 8.dp gap between tonal cards: rounded 16dp corners at 2dp read as one
            // stuck blob (user call 2026-11-28 — no card stack may touch anywhere).
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content(Modifier)
                Spacer(Modifier.size(24.dp))
            }
        } else {
            content(modifier)
        }
    }
}

/**
 * Rounded tonal card behind a list row (2026-11-22, user ask): text must never sit on
 * the bare screen background — same reasoning that makes the bottom sheets and menus
 * readable, their content rides a tonal panel. Applied BEFORE the row's content
 * padding so the color block covers the text's breathing room.
 */
@Composable
fun Modifier.tonalCard(): Modifier =
        this.clip(RoundedCornerShape(16.dp))
                // surfaceVariant, not surfaceContainer: in our generated schemes it is
                // the "card" tone whose separation from the background is guaranteed
                // by contrastScheme(); surfaceContainer is the untouched M3 baseline.
                .background(MaterialTheme.colorScheme.surfaceVariant)

/** Section header inside settings-style lists (M3: small colored label). */
@Composable
fun SectionHeader(text: String) {
    Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
    )
}

/** Navigating row: title (+optional summary) and a chevron. */
@Composable
fun SettingRow(title: String, summary: String = "", onClick: () -> Unit) {
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .clickable(onClick = onClick)
                            .tonalCard()
                            .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (summary.isNotEmpty()) {
                Text(
                        summary,
                        style = MaterialTheme.typography.bodyMedium,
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

/** Toggle row (M3 switch), e.g. Hide Root / Daemon. */
@Composable
fun SwitchRow(
        title: String,
        summary: String = "",
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
) {
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .clickable { onCheckedChange(!checked) }
                            .tonalCard()
                            .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (summary.isNotEmpty()) {
                Text(
                        summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * Radio-select tonal card (tunnel modes etc.) — the ONE component for every
 * "pick one of N" card list (2026-12-07): per the m3-expressive input spec the
 * radio control and its label group are CENTER-aligned in the row (the old
 * per-screen copies used a Top alignment + a `padding(top=10)` fudge that made
 * titles look like they slid down next to the circle), and the row keeps the
 * 48dp minimum target. Both tunnel screens call this so they match exactly.
 */
@Composable
fun ModeCard(
        selected: Boolean,
        title: String,
        description: String,
        onClick: () -> Unit,
) {
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .selectable(selected = selected, onClick = onClick)
                            .tonalCard()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** App icon placeholder shared by the picker and the fake-location lists. */
@Composable
fun AppIcon(icon: Drawable?, size: Dp = 52.dp) {
    if (icon == null) {
        Spacer(Modifier.size(size))
        return
    }
    Image(
            bitmap = icon.toBitmap(96, 96).asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(size).clip(RoundedCornerShape(14.dp)),
            contentScale = ContentScale.Fit,
    )
}

/** Observe a LiveData from Compose without a ViewModel plumbing detour. */
@Composable
fun <T> ObserveLiveData(owner: LifecycleOwner, live: LiveData<T>, onChange: (T) -> Unit) {
    DisposableEffect(live) {
        val observer = Observer<T> { it?.let(onChange) }
        live.observe(owner, observer)
        onDispose { live.removeObserver(observer) }
    }
}
