// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Timeline
import uk.jj.torusgallery.data.Backup
import uk.jj.torusgallery.data.Favs
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Meta
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun Para(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    )
}

/** Backup: save everything Torus Gallery knows that is not inside the photos, and put it back. */
@Composable
fun BackupScreen(nav: Nav) {
    val ctx = LocalContext.current
    val ops = LocalOps.current
    val tick = Prefs.changeTick
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    LaunchedEffect(tick) { files = withContext(Dispatchers.IO) { Backup.found() } }
    /** The text of a backup waiting for the "restore this?" question, and where it came from. */
    var asking by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun offer(name: String, text: String?) {
        if (text == null || Backup.summary(text) == null) ops.say("That is not a Torus Gallery backup file.") else asking = name to text
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = try {
                ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            } catch (e: Exception) {
                null
            }
            offer("the file you chose", text)
        }
    }

    Page("Backup", nav) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Para(
                "Your photos are ordinary files and are not part of this. A backup is one small file holding what Torus Gallery " +
                    "itself knows: favourites, tags, notes, stars, pinned and hidden albums, album covers and settings. " +
                    "Keep a copy somewhere other than this phone, and take it with you to a new one."
            )
            SectionTitle("Make a backup")
            SettingRow(
                title = "Save a backup now",
                detail = "${plural(Favs.count, "favourite")}, ${plural(Meta.count, "tagged or rated photo")} and your settings. " +
                    "Saved in Documents/Torus Gallery. The app lock is left out, so a backup can never lock you out.",
                icon = Icons.Outlined.Save,
                onClick = {
                    ops.work("Saving the backup…") {
                        val out = Backup.save(ctx)
                        withContext(Dispatchers.Main) {
                            if (out == null) ops.say("The backup could not be saved.") else ops.exported = out
                        }
                    }
                },
            )

            SectionTitle("Restore")
            Para(
                "Restoring adds to what is here and takes nothing away. A photo is matched by its folder and name; one that " +
                    "has moved is matched by name if only one photo has that name."
            )
            if (files.isEmpty()) Para("No backup files were found in Documents/Torus Gallery or Download.")
            for (f in files.take(8)) {
                SettingRow(
                    title = "Backup made " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.UK).format(Date(f.lastModified())),
                    detail = f.name + "\n" + Timeline.sizeText(f.length()) + "  ·  " + Store.shortPath(f.parent ?: ""),
                    icon = Icons.Outlined.Restore,
                    onClick = { offer(f.name, try { f.readText() } catch (e: Exception) { null }) },
                )
            }
            SettingRow(
                title = "Choose a backup file",
                detail = "From anywhere on the phone, a memory card or a USB stick.",
                icon = Icons.Outlined.FolderOpen,
                onClick = { try { picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")) } catch (e: Exception) { ops.say("No file chooser is available on this phone.") } },
            )
        }
    }

    asking?.let { (name, text) ->
        val s = Backup.summary(text) ?: return@let
        var withSettings by remember(text) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text("Restore this backup?") },
            text = {
                Column {
                    Text("Made ${s.made} with Torus Gallery ${s.version}.", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${plural(s.favourites, "favourite")}, ${plural(s.tagged, "tagged or rated photo")}, ${plural(s.settings, "setting")}.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
                        Checkbox(checked = withSettings, onCheckedChange = { withSettings = it })
                        Text("Also restore the settings, pinned and hidden albums and covers", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = null
                    val settings = withSettings
                    ops.work("Restoring…") {
                        val r = Backup.restore(ctx, text, Library.all, settings)
                        withContext(Dispatchers.Main) {
                            if (settings) Library.refilter()
                            ops.notice = if (r == null) "That backup could not be read." else buildString {
                                append("Restored from $name: ${plural(r.favourites, "favourite")}, ${plural(r.tagged, "tagged or rated photo")}")
                                if (settings) append(", ${plural(r.settings, "setting")}")
                                append(".")
                                if (r.missing > 0) append(" ${plural(r.missing, "entry", "entries")} skipped because the photo is not on this phone.")
                            }
                        }
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("Cancel") } },
        )
    }
}
