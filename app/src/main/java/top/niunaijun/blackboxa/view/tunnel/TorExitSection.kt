package top.niunaijun.blackboxa.view.tunnel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import top.niunaijun.blackbox.fake.spoof.TunnelConfig
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.tonalCard

/** Human summary of a stored torExitCountries value, for the settings row. */
@Composable
fun torExitSummary(codes: String): String = when {
    codes.isEmpty() -> stringResource(R.string.tor_exit_any)
    codes == TunnelConfig.EXIT_REGION_SENTINEL -> stringResource(R.string.tor_exit_region)
    codes.split(",").map { it.trim() }.sorted() == listOf("de", "nl", "us") ->
        stringResource(R.string.tor_exit_safe)
    else -> codes.split(",").joinToString(" · ") { it.trim().uppercase() }
}

/**
 * The Tor exit picker: pool modes first; "Choose countries" switches to the
 * live Onionoo survey (searchable, checkboxes, top-3 recommended chips and a
 * "nearest to my map location" quick-fill that resolves to explicit codes —
 * the engine stores concrete countries and stays offline).
 */
@Composable
fun TorExitPickerDialog(
        selected: String,
        anchorLat: Double,
        anchorLon: Double,
        onDismiss: () -> Unit,
        onConfirm: (String) -> Unit,
) {
    var choosingList by remember { mutableStateOf(false) }
    var chosen by remember {
        mutableStateOf(
                selected
                        .takeIf { it.isNotEmpty() && it != TunnelConfig.EXIT_REGION_SENTINEL }
                        ?.split(",")
                        ?.map { it.trim() }
                        ?.filter { it.length == 2 }
                        ?.toSet()
                        .orEmpty()
        )
    }
    var query by remember { mutableStateOf("") }
    var countries by remember { mutableStateOf<List<TorExitRepository.ExitCountry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var fetchTick by remember { mutableStateOf(0) }

    LaunchedEffect(choosingList, fetchTick) {
        if (choosingList && countries == null) {
            failed = false
            countries = try {
                TorExitRepository.countries()
            } catch (e: Exception) {
                failed = true
                null
            }
        }
    }

    AlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                if (choosingList) {
                    Button(
                            enabled = chosen.isNotEmpty(),
                            onClick = { onConfirm(chosen.sorted().joinToString(",")) },
                    ) {
                        Text(stringResource(R.string.tor_exit_apply, chosen.size))
                    }
                } else {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                }
            },
            dismissButton = {
                if (choosingList) TextButton(onClick = { choosingList = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            title = { Text(stringResource(R.string.tor_exit_title)) },
            text = {
                if (!choosingList) {
                    Column(modifier = Modifier.selectableGroup()) {
                        ModeRadio(stringResource(R.string.tor_exit_any),
                                stringResource(R.string.tor_exit_any_desc),
                                selected.isEmpty()) {
                            onConfirm("")
                        }
                        ModeRadio(stringResource(R.string.tor_exit_safe),
                                stringResource(R.string.tor_exit_safe_desc),
                                selected.split(",").map { it.trim() }.sorted() == listOf("de", "nl", "us")) {
                            onConfirm(TunnelConfig.DEFAULT_TOR_EXIT)
                        }
                        ModeRadio(stringResource(R.string.tor_exit_region),
                                stringResource(R.string.tor_exit_region_desc),
                                selected == TunnelConfig.EXIT_REGION_SENTINEL) {
                            onConfirm(TunnelConfig.EXIT_REGION_SENTINEL)
                        }
                        Spacer(Modifier.height(6.dp))
                        // enters the live country list instead of confirming
                        Row(
                                modifier =
                                        Modifier.fillMaxWidth()
                                                .clickable { choosingList = true }
                                                .tonalCard()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.tor_exit_pick),
                                        style = MaterialTheme.typography.titleSmall)
                                Text(
                                        stringResource(R.string.tor_exit_pick_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    Column {
                        when {
                            failed -> {
                                Text(stringResource(R.string.tor_exit_fail),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(onClick = { fetchTick++ }) {
                                    Text(stringResource(R.string.tor_exit_retry))
                                }
                            }
                            countries == null -> {
                                Text(stringResource(R.string.tor_exit_loading),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            else -> {
                                val list = countries!!
                                OutlinedTextField(
                                        value = query,
                                        onValueChange = { query = it },
                                        placeholder = { Text(stringResource(R.string.tor_exit_search)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(8.dp))
                                // Recommended three = biggest exit pools on the wire right now.
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                            stringResource(R.string.tor_exit_recommended),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.align(Alignment.CenterVertically),
                                    )
                                    TorExitRepository.recommended(list).forEach { rec ->
                                        FilterChip(
                                                selected = chosen.contains(rec.code),
                                                onClick = {
                                                    chosen = if (chosen.contains(rec.code))
                                                        chosen - rec.code else chosen + rec.code
                                                },
                                                label = { Text(rec.code.uppercase()) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(
                                        onClick = {
                                            chosen = TorExitRepository
                                                    .nearest(list, anchorLat, anchorLon)
                                                    .map { it.code }
                                                    .toSet()
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stringResource(R.string.tor_exit_near))
                                }
                                Spacer(Modifier.height(6.dp))
                                val q = query.trim().lowercase()
                                val shown =
                                        if (q.isEmpty()) list
                                        else list.filter {
                                            it.name.lowercase().contains(q) || it.code.contains(q)
                                        }
                                LazyColumn(modifier = Modifier.heightIn(max = 340.dp)) {
                                    items(shown, key = { it.code }) { ec ->
                                        Row(
                                                modifier =
                                                        Modifier.fillMaxWidth()
                                                                .toggleable(
                                                                        value = chosen.contains(ec.code),
                                                                        onValueChange = { on ->
                                                                            chosen =
                                                                                    if (on) chosen + ec.code
                                                                                    else chosen - ec.code
                                                                        },
                                                                )
                                                                .padding(vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(checked = chosen.contains(ec.code), onCheckedChange = null)
                                            Column(Modifier.weight(1f)) {
                                                Text("${ec.name} (${ec.code.uppercase()})",
                                                        style = MaterialTheme.typography.bodyMedium)
                                                Text(
                                                        stringResource(R.string.tor_exit_count, ec.exits),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
    )
}

@Composable
private fun ModeRadio(title: String, desc: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
            modifier =
                    Modifier.fillMaxWidth()
                            .selectable(selected = selected, onClick = onSelect)
                            .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.size(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
