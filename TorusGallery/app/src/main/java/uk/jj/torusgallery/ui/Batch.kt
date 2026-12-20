// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.core.RenameStyle
import uk.jj.torusgallery.data.Convert
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Prefs
import java.io.File
import kotlin.math.roundToInt

/** Renaming a set of photos at once: a name and a number each, with or without the date, or the date and time taken. */
@Composable
fun RenameSetDialog(ops: PhotoOps, files: List<File>) {
    var style by remember { mutableStateOf(RenameStyle.NUMBERED) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember(files) {
        val want = files.mapTo(HashSet()) { it.path }
        Library.all.filter { it.path in want }.minByOrNull { it.time }
    }
    fun submit() {
        if (style.needsName && Naming.sanitizeFolderName(name).isEmpty()) {
            error = "Type a name. Each photo then gets it with a number: \"Site visit 001\", \"Site visit 002\"…"
            return
        }
        ops.renameManyAsk = null
        ops.runRenameMany(files, name, style)
    }
    AlertDialog(
        onDismissRequest = { ops.renameManyAsk = null },
        title = { Text("Rename ${plural(files.size)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (s in RenameStyle.entries) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { style = s; error = null }.padding(vertical = 2.dp),
                    ) {
                        RadioButton(selected = style == s, onClick = { style = s; error = null })
                        Column {
                            Text(s.title, style = MaterialTheme.typography.bodyLarge)
                            Text(s.example, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (style.needsName) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; error = null },
                        label = { Text("Name for the set") },
                        singleLine = true,
                        isError = error != null,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val e = error
                if (e != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } else if (first != null && (!style.needsName || name.isNotBlank())) {
                    Spacer(Modifier.height(10.dp))
                    val digits = maxOf(3, files.size.toString().length)
                    val ext = first.name.substringAfterLast('.', "")
                    Text(
                        "The oldest becomes \"" + style.name(Naming.sanitizeFolderName(name), 1, digits, first.time) + (if (ext.isEmpty()) "" else ".$ext") + "\". " +
                            "They stay in their albums. Undo puts the old names back.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { submit() }) { Text("Rename") } },
        dismissButton = { TextButton(onClick = { ops.renameManyAsk = null }) { Text("Cancel") } },
    )
}

private fun sizeName(side: Int): String = if (side == 0) "Keep size" else "$side px"

/** Resizing or converting a set of photos: new copies beside them, at a chosen size and file type. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvertDialog(ops: PhotoOps, files: List<File>) {
    var side by remember { mutableIntStateOf(Prefs.convertSide) }
    var format by remember { mutableStateOf(Prefs.convertFormat) }
    var quality by remember { mutableFloatStateOf(Prefs.convertQuality.toFloat()) }
    AlertDialog(
        onDismissRequest = { ops.convertAsk = null },
        title = { Text("Resize or convert ${plural(files.size, "photo")}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Longest side", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in Convert.SIZES) FilterChip(selected = side == s, onClick = { side = s }, label = { Text(sizeName(s)) })
                }
                Spacer(Modifier.height(10.dp))
                Text("File type", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((key, label) in Convert.FORMATS) FilterChip(selected = format == key, onClick = { format = key }, label = { Text(label) })
                }
                if (format != "png") {
                    Spacer(Modifier.height(10.dp))
                    Text("Quality ${quality.roundToInt()}", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = quality, onValueChange = { quality = it }, valueRange = 60f..100f, steps = 7,
                        modifier = Modifier.semantics { contentDescription = "Quality" },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Copies are saved beside the originals, which are not changed. Photos already smaller than the size " +
                        "chosen keep their own size. Date, place and tags go with the copies.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val q = quality.roundToInt()
                Prefs.updateConvert(side, format, q)
                ops.convertAsk = null
                ops.runConvert(files, format, side, q)
            }) { Text("Make copies") }
        },
        dismissButton = { TextButton(onClick = { ops.convertAsk = null }) { Text("Cancel") } },
    )
}
