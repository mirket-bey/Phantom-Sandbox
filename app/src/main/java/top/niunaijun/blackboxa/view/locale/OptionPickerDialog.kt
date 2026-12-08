package top.niunaijun.blackboxa.view.locale

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import top.niunaijun.blackbox.fake.spoof.CountryCatalog
import top.niunaijun.blackboxa.R

/** One row of [OptionPickerDialog]: stored value + shown label. "" = inherit the next ring. */
data class PickerOption(val value: String, val label: String)

/**
 * The pickable UI languages: primary BCP-47 subtags, each named the way its speakers name
 * it. The engine accepts any valid tag (SpoofConfig regex) — this list is the curated
 * picker, not a limit.
 */
object LanguageCatalog {
    private val LANGS =
            listOf(
                    "en" to "English",
                    "de" to "Deutsch",
                    "fr" to "Français",
                    "es" to "Español",
                    "it" to "Italiano",
                    "nl" to "Nederlands",
                    "pl" to "Polski",
                    "tr" to "Türkçe",
                    "ru" to "Русский",
                    "ar" to "العربية",
            )

    fun options(inheritLabel: String): List<PickerOption> =
            listOf(PickerOption("", inheritLabel)) +
                    LANGS.map { PickerOption(it.first, it.second) }

    /** Display name for a tag ("de-DE" -> Deutsch); unknown tags show as-is. */
    fun label(code: String): String {
        val base = code.substringBefore('-')
        return LANGS.firstOrNull { it.first == base }?.second ?: code
    }
}

/** All catalog countries, prefixed with the inherit option. */
fun regionOptions(inheritLabel: String): List<PickerOption> =
        listOf(PickerOption("", inheritLabel)) +
                CountryCatalog.all().map { PickerOption(it.id, it.name) }

fun regionLabel(countryId: String, emptyLabel: String): String =
        if (countryId.isEmpty()) emptyLabel
        else CountryCatalog.get(countryId)?.name ?: countryId

fun languageLabel(code: String, emptyLabel: String): String =
        if (code.isEmpty()) emptyLabel else LanguageCatalog.label(code)

/**
 * Radio-list dialog shared by every locale picker (2026-12-08). Tapping an option selects
 * and closes — the pick IS the action, so per the m3-expressive two-action cap only a
 * Cancel button remains. [mapAction] (when set) adds "Choose on map…" as a content row,
 * never as a third dialog action.
 */
@Composable
fun OptionPickerDialog(
        title: String,
        options: List<PickerOption>,
        selected: String,
        onDismiss: () -> Unit,
        onPick: (String) -> Unit,
        mapAction: (() -> Unit)? = null,
) {
    AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Column(modifier = Modifier.selectableGroup()) {
                        options.forEach { option ->
                            Row(
                                    modifier =
                                            Modifier.fillMaxWidth()
                                                    .selectable(
                                                            selected = option.value == selected,
                                                            onClick = { onPick(option.value) },
                                                    )
                                                    .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = option.value == selected, onClick = null)
                                Spacer(Modifier.width(10.dp))
                                Text(option.label, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    if (mapAction != null) {
                        TextButton(onClick = mapAction, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.locale_map))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            },
    )
}
