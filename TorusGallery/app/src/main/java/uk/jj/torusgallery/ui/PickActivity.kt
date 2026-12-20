// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.MediaItem
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Work
import uk.jj.torusgallery.session.Perms
import java.io.File

/**
 * Torus Gallery as the place another app gets a photo from ("attach a photo",
 * "choose a picture"). It shows the library, and hands back what is chosen.
 * A switch hands back cleaned copies instead, with the hidden information
 * taken out, so a photo attached to an email or a form does not carry where
 * it was taken.
 */
class PickActivity : ComponentActivity() {
    private var unlocked by mutableStateOf(false)
    private var busy by mutableStateOf<String?>(null)

    /** Which kinds the asking app wants: photos, videos or both. */
    internal fun wants(intent: Intent?): Pair<Boolean, Boolean> {
        val types = ArrayList<String>()
        intent?.type?.let { types.add(it) }
        intent?.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.let { types.addAll(it) }
        if (types.isEmpty() || types.any { it == "*/*" }) return true to true
        return types.any { it.startsWith("image/") } to types.any { it.startsWith("video/") }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        enableEdgeToEdge()
        setResult(Activity.RESULT_CANCELED)
        val many = intent?.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false) == true
        val (photos, videos) = wants(intent)
        unlocked = !Prefs.lockOn
        if (!unlocked) Lock.ask(this, "Unlock Torus Gallery") { unlocked = true }

        setContent {
            GalleryTheme {
                val ready = Perms.allFiles() && Prefs.introDone
                LaunchedEffect(ready, unlocked) { if (ready && unlocked) Library.start(this@PickActivity) }
                val selection = remember { Selection() }
                var safe by remember { mutableStateOf(Prefs.shareMode == Prefs.SHARE_SAFE) }
                var dir by remember { mutableStateOf<String?>(null) }
                var menu by remember { mutableStateOf(false) }
                val all = Library.all
                val items = remember(all, dir, photos, videos) {
                    all.filter { m -> (if (m.isVideo) videos else photos) && (dir == null || m.dir == dir) }
                }
                val what = if (photos && videos) "photos and videos" else if (videos) "videos" else "photos"
                Scaffold(
                    topBar = {
                        TopAppBar(
                            navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.Rounded.Close, "Cancel") } },
                            title = {
                                Text(
                                    if (many) "Choose $what" else if (photos && videos) "Choose a photo or video" else if (videos) "Choose a video" else "Choose a photo",
                                    style = MaterialTheme.typography.titleLarge,
                                )
                            },
                            actions = {
                                Box {
                                    TextButton(onClick = { menu = true }) {
                                        Text(dir?.let { File(it).name } ?: "Everything")
                                        Icon(Icons.Rounded.ArrowDropDown, "Choose an album")
                                    }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text("Everything") }, onClick = { dir = null; menu = false })
                                        for (a in Library.sortedAlbums()) {
                                            DropdownMenuItem(text = { Text("${a.name}  (${a.count})") }, onClick = { dir = a.dir; menu = false })
                                        }
                                    }
                                }
                            },
                        )
                    },
                    bottomBar = {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                            Row(
                                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f).clickable { safe = !safe }) {
                                    Text("Hand over a safe copy", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "Without where, when and which phone.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(checked = safe, onCheckedChange = { safe = it })
                                if (many) {
                                    Spacer(Modifier.width(12.dp))
                                    Button(
                                        enabled = selection.active && busy == null,
                                        onClick = { done(all.filter { it.path in selection.paths }, safe) },
                                    ) { Text(if (selection.active) "Done (${selection.count})" else "Done") }
                                }
                            }
                        }
                    },
                ) { pad ->
                    Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                        when {
                            !ready -> Text(
                                "Open Torus Gallery once first and give it access to your photos. Then come back here.",
                                modifier = Modifier.padding(32.dp),
                            )
                            !unlocked -> TextButton(onClick = { Lock.ask(this@PickActivity, "Unlock Torus Gallery") { unlocked = true } }) { Text("Unlock Torus Gallery") }
                            busy != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(strokeWidth = 2.5.dp)
                                Spacer(Modifier.width(16.dp))
                                Text(busy ?: "")
                            }
                            !Library.loaded -> CircularProgressIndicator(strokeWidth = 3.dp)
                            items.isEmpty() -> Text("Nothing here to choose from.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else -> MediaGrid(
                                items = items,
                                grouped = true,
                                selection = selection,
                                onOpen = { m -> if (many) selection.toggle(m.path) else done(listOf(m), safe) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }

    /** Hands the chosen files back to the app that asked, as they are or as cleaned copies. */
    private fun done(chosen: List<MediaItem>, safe: Boolean) {
        if (chosen.isEmpty() || busy != null) return
        lifecycleScope.launch {
            val files = ArrayList<File>()
            var failed = 0
            if (safe) {
                busy = "Making safe…"
                withContext(Dispatchers.IO) {
                    for ((i, m) in chosen.withIndex()) {
                        if (chosen.size > 1) busy = "Making safe… ${i + 1} of ${chosen.size}"
                        val out = try { Work.forSharing(this@PickActivity, Uri.fromFile(m.file)) } catch (e: Throwable) { null }
                        if (out?.file != null && out.safe) files.add(out.file) else {
                            out?.file?.delete()
                            failed++
                        }
                    }
                }
                busy = null
            } else files.addAll(chosen.map { it.file })

            if (failed > 0) {
                Actions.toast(
                    this@PickActivity,
                    if (files.isEmpty()) "Torus Gallery could not make ${if (failed == 1) "that" else "those"} safe, so nothing was handed over. Switch safe copy off to send it as it is."
                    else "$failed could not be made safe and ${if (failed == 1) "was" else "were"} left out.",
                )
            }
            if (files.isEmpty()) return@launch
            val uris = files.map { Actions.uriFor(this@PickActivity, it) }
            val result = Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            result.setDataAndType(uris[0], Actions.mime(files[0]))
            if (uris.size > 1) {
                val clip = ClipData.newUri(contentResolver, "Photos", uris[0])
                for (u in uris.drop(1)) clip.addItem(ClipData.Item(u))
                result.clipData = clip
            }
            setResult(Activity.RESULT_OK, result)
            finish()
        }
    }
}
