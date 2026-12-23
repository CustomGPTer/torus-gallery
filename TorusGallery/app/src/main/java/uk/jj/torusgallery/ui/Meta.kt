// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import uk.jj.torusgallery.core.Tags
import uk.jj.torusgallery.core.Timeline
import uk.jj.torusgallery.data.Meta
import uk.jj.torusgallery.data.PhotoMeta
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import java.io.File

/** Five stars in a row. Tapping the star already chosen takes the rating off. */
@Composable
fun StarRow(rating: Int, size: Int = 34, tint: Color = Gold, onRate: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (n in 1..5) {
            val on = n <= rating
            Icon(
                if (on) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                contentDescription = null,
                tint = if (on) tint else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size((size + 10).dp)
                    .clip(CircleShape)
                    // Says which is chosen, and what a tap on that one does.
                    .clickable(
                        role = androidx.compose.ui.semantics.Role.RadioButton,
                        onClickLabel = if (n == rating) "take the stars off" else "choose",
                    ) { onRate(if (n == rating) 0 else n) }
                    .semantics { contentDescription = if (n == 1) "1 star" else "$n stars"; this.selected = n == rating }
                    .padding(5.dp),
            )
        }
    }
}

/**
 * Tags, a note and a star rating, for one photo or for several at once. With
 * several, the tags shown are the ones every photo has; a tag added goes on
 * all of them, and the note and stars are only changed if you touch them.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MetaSheet(files: List<File>, onDismiss: () -> Unit) {
    val ops = LocalOps.current
    val many = files.size > 1
    val before = remember(files) { files.map { Meta.of(it.path) } }
    val shared = remember(before) {
        val first = before.first()
        first.tags.filter { t -> before.all { m -> m.tags.any { Tags.key(it) == Tags.key(t) } } }
    }
    val partial = remember(before) {
        val keys = shared.map { Tags.key(it) }.toSet()
        val seen = LinkedHashMap<String, String>()
        for (m in before) for (t in m.tags) if (Tags.key(t) !in keys) seen.putIfAbsent(Tags.key(t), t)
        seen.values.toList()
    }
    val sameRating = remember(before) { before.map { it.rating }.toSet().singleOrNull() }
    val sameNote = remember(before) { before.map { it.note }.toSet().singleOrNull() }

    var tags by remember { mutableStateOf(shared) }
    var removed by remember { mutableStateOf(setOf<String>()) }
    var rating by remember { mutableStateOf(sameRating ?: 0) }
    var ratingTouched by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf(sameNote ?: "") }
    var noteTouched by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf("") }

    fun add(raw: String) {
        val fresh = Tags.parse(raw).filter { t -> tags.none { Tags.key(it) == Tags.key(t) } }
        if (fresh.isNotEmpty()) {
            tags = tags + fresh
            removed = removed - fresh.map { Tags.key(it) }.toSet()
        }
        typing = ""
    }

    fun save() {
        val pending = Tags.parse(typing)
        val add = (tags + pending).distinctBy { Tags.key(it) }
        val addKeys = add.map { Tags.key(it) }.toSet()
        val drop = removed - addKeys
        val newNote = note
        val newRating = rating
        val setNote = !many || noteTouched
        val setRating = !many || ratingTouched
        ops.saveMeta(files) { m ->
            val kept = m.tags.filter { Tags.key(it) !in drop && Tags.key(it) !in addKeys }
            PhotoMeta(
                tags = if (many) kept + add else add,
                note = if (setNote) newNote else m.note,
                rating = if (setRating) newRating else m.rating,
            )
        }
        onDismiss()
    }

    val known = remember(Meta.tick) { Meta.allTags().map { it.first } }
    val used = (tags + partial).map { Tags.key(it) }.toSet()
    val typed = typing.trim()
    val ideas = known.filter { Tags.key(it) !in used && (typed.isEmpty() || it.contains(typed, ignoreCase = true)) }.take(10)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            Text(if (many) "Tags, note and stars for ${plural(files.size)}" else "Tags, note and stars", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(14.dp))

            StarRow(rating) {
                rating = it
                ratingTouched = true
            }
            if (many && sameRating == null && !ratingTouched) {
                Text("These have different ratings. Tap a star to give them all the same.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(16.dp))
            Text("Tags", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            if (tags.isEmpty() && partial.isEmpty()) {
                Text(
                    "A tag is a word of your own, such as \"receipts\" or \"plot 14\". Tagged photos can be found by searching, and each tag gets its own album.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (t in tags) {
                    InputChip(
                        selected = true,
                        onClick = {
                            tags = tags - t
                            removed = removed + Tags.key(t)
                        },
                        label = { Text(t) },
                        trailingIcon = { Icon(Icons.Rounded.Close, "Remove $t", modifier = Modifier.size(16.dp)) },
                    )
                }
                for (t in partial) {
                    if (tags.any { Tags.key(it) == Tags.key(t) } || Tags.key(t) in removed) continue
                    InputChip(
                        selected = false,
                        onClick = { add(t) },
                        label = { Text("$t (some)") },
                        trailingIcon = {
                            Icon(
                                Icons.Rounded.Close, "Remove $t from all",
                                modifier = Modifier.size(16.dp).clickable { removed = removed + Tags.key(t) },
                            )
                        },
                    )
                }
            }
            OutlinedTextField(
                value = typing,
                onValueChange = { v -> if (v.endsWith(",")) add(v) else typing = v },
                label = { Text("Add a tag") },
                singleLine = true,
                trailingIcon = { if (typed.isNotEmpty()) IconButton(onClick = { add(typing) }) { Icon(Icons.Rounded.Add, "Add tag") } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { add(typing) }),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            if (ideas.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    for (t in ideas) SuggestionChip(onClick = { add(t) }, label = { Text(t) })
                }
            }

            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = note,
                onValueChange = {
                    note = it
                    noteTouched = true
                },
                label = { Text("Note") },
                placeholder = { if (many && sameNote == null) Text("These have different notes. Type to give them all the same.") },
                minLines = 2,
                maxLines = 6,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(10.dp))
            Text(
                if (Prefs.writeMeta)
                    "Kept in Torus Gallery, and also written into JPEG photos so they travel with the file. Make safe and Share safe take them out of the file again."
                else "Kept in Torus Gallery only. Nothing is written into your photos.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).height(50.dp)) { Text("Cancel") }
                Button(onClick = { save() }, modifier = Modifier.weight(1f).height(50.dp)) { Text("Save") }
            }
        }
    }
}

/** The questions and results for tags, bulk rename, zip and PDF. Drawn once, by [OpsHost]. */
@Composable
fun MoreOpsHost(ops: PhotoOps) {
    val ctx = LocalContext.current
    ops.metaAsk?.let { files -> MetaSheet(files, onDismiss = { ops.metaAsk = null }) }

    ops.renameManyAsk?.let { files -> RenameSetDialog(ops, files) }
    ops.convertAsk?.let { files -> ConvertDialog(ops, files) }

    ops.pdfAsk?.let { files ->
        TextPrompt(
            title = "PDF report of ${plural(files.size, "photo")}",
            initial = ops.exportTitle(uk.jj.torusgallery.data.Library.all.filter { m -> files.any { it.path == m.path } }),
            label = "Title on the first page",
            confirmLabel = "Make PDF",
            onDismiss = { ops.pdfAsk = null },
            onSubmit = { typed ->
                ops.runPdf(files, typed)
                null
            },
        )
    }

    ops.exported?.let { file ->
        AlertDialog(
            onDismissRequest = { ops.exported = null },
            title = { Text(if (file.name.endsWith(".pdf")) "Report made" else if (file.name.endsWith(".json")) "Backup saved" else "Zip made") },
            text = {
                Column {
                    Text(file.name, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        Timeline.sizeText(file.length()) + "  ·  saved in " + Store.shortPath(file.parent ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(onClick = { Actions.share(ctx, listOf(file)); ops.exported = null }) { Text("Share") }
                        OutlinedButton(onClick = { Actions.openWith(ctx, file); ops.exported = null }) { Text("Open") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { ops.exported = null }) { Text("Done") } },
        )
    }
}
