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

    private var asked = false

    private fun unlock() = Lock.ask(this, "Unlock Torus Gallery") {
        Lock.passed()
        unlocked = true
    }

    override fun onStart() {
        super.onStart()
        // The same rule as the app itself, every time this screen comes back.
        if (!Lock.needed()) unlocked = true
        else if (!unlocked && !asked) { asked = true; unlock() }
    }

    override fun onStop() {
        if (unlocked) Lock.left()
        if (!isChangingConfigurations) { unlocked = !Prefs.lockOn; asked = false }
        super.onStop()
    }

    /** The exact types the asking app can take: its own list when it gives one, else the one type it names. */
    internal fun types(intent: Intent?): List<String> {
        val list = intent?.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.filter { !it.isNullOrBlank() }.orEmpty()
        return list.ifEmpty { listOfNotNull(intent?.type?.takeIf { it.isNotBlank() }) }.ifEmpty { listOf("*/*") }.map { it.lowercase().substringBefore(';').trim() }
    }

    internal fun takes(types: List<String>, mime: String): Boolean = types.any { t ->
        t == "*/*" || t == mime || (t.endsWith("/*") && mime.startsWith(t.dropLast(1))) ||
            // One type goes by two names.
            (t == "image/jpg" && mime == "image/jpeg")
    }

    /** Which kinds the asking app wants: photos, videos or both. */
    internal fun wants(intent: Intent?): Pair<Boolean, Boolean> {
        val types = types(intent)
        if (types.any { it == "*/*" }) return true to true
        return types.any { it.startsWith("image/") } to types.any { it.startsWith("video/") }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        enableEdgeToEdge()
        setResult(Activity.RESULT_CANCELED)
        // Set before anything is drawn, not after the first frame.
        if (Prefs.secureScreen) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val many = intent?.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false) == true
        val (photos, videos) = wants(intent)
        val wanted = types(intent)

        setContent {
            GalleryTheme {
                val ready = Perms.allFiles() && Prefs.introDone
                androidx.compose.runtime.SideEffect {
                    if (Prefs.secureScreen) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                    else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                }
                LaunchedEffect(ready, unlocked) { if (ready && unlocked) Library.start(this@PickActivity) }
                val selection = remember { Selection() }
                var safe by remember { mutableStateOf(Prefs.shareMode == Prefs.SHARE_SAFE) }
                var dir by remember { mutableStateOf<String?>(null) }
                var menu by remember { mutableStateOf(false) }
                val all = Library.all
                val items = remember(all, dir, photos, videos) {
                    val known = HashMap<String, Boolean>()
                    all.filter { m ->
                        (dir == null || m.dir == dir) && known.getOrPut(uk.jj.torusgallery.core.Naming.ext(m.name)) { takes(wanted, Actions.mime(m.file)) }
                    }
                }
                // Nothing about the library, not even an album's name, until it is unlocked.
                if (!unlocked) {
                    Scaffold(topBar = {
                        TopAppBar(
                            navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.Rounded.Close, "Cancel") } },
                            title = { Text("Torus Gallery is locked", style = MaterialTheme.typography.titleLarge) },
                        )
                    }) { pad ->
                        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                            TextButton(onClick = { unlock() }) { Text("Unlock Torus Gallery") }
                        }
                    }
                    return@GalleryTheme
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
                                canSelect = many,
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
                // The switch says without where, when and which phone, so those go whatever the Privacy settings let stay elsewhere.
                val strict = Prefs.policy.copy(location = false, date = false, device = false)
                withContext(Dispatchers.IO) {
                    for ((i, m) in chosen.withIndex()) {
                        if (chosen.size > 1) busy = "Making safe… ${i + 1} of ${chosen.size}"
                        val out = try { Work.forSharing(this@PickActivity, Uri.fromFile(m.file), p = strict) } catch (e: Throwable) { null }
                        if (out?.file != null && out.safe && takes(types(intent), Actions.mime(out.file))) files.add(out.file) else {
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
            // Left and locked while it was being got ready: nothing is handed over until it is unlocked again.
            while (!unlocked) kotlinx.coroutines.delay(200)
            val uris = try {
                files.map { require(it.isFile); Actions.uriFor(this@PickActivity, it) }
            } catch (_: Exception) {
                Actions.toast(this@PickActivity, if (files.size == 1) "That photo can no longer be read. Choose another." else "One of those can no longer be read. Choose again.")
                return@launch
            }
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
