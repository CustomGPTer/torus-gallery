// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ShieldMoon
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.MediaItem
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.vault.Intake
import uk.jj.torusgallery.vault.Kind
import uk.jj.torusgallery.vault.Private
import uk.jj.torusgallery.vault.word
import uk.jj.torusgallery.vault.PrivatePic
import uk.jj.torusgallery.vault.PrivatePrefs
import uk.jj.torusgallery.vault.VItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the Private album's screens share: the ticked items, what is waiting to go in, and the "working" box. */
object PrivateUi {
    /** How many Private screens are showing. While any are, the window is kept out of screenshots and recent apps. */
    var screens by mutableIntStateOf(0)
    val onScreen: Boolean get() = screens > 0

    /** Shown once, straight after setting up (or after asking for a new one). */
    var newCode by mutableStateOf<String?>(null)
    var offerBioAfterCode = false
    var offerBio by mutableStateOf(false)
    /** The key of an album just unpacked from a backup, until a PIN has been chosen for it. */
    var restoredKey by mutableStateOf<ByteArray?>(null)

    /** Photos chosen in the gallery (or shared from another app) waiting to go in once the album is open. */
    var pending by mutableStateOf<List<Private.Incoming>>(emptyList())
    /** Bumped to make the app go to the Private tab. */
    var goTick by mutableIntStateOf(0)
    /** The last [goTick] acted on, so a new window does not jump to the Private tab for an old request. */
    var handledTick = 0

    var selected by mutableStateOf<Set<String>>(emptySet())
    /** What the album is doing, shown over it; while set, sitting idle does not lock the album. */
    var busy by mutableStateOf<String?>(null)
        private set
    /** The job [busy] belongs to. Only that job can change or clear it. */
    private var owner: Any? = null
    var notice by mutableStateOf<String?>(null)

    fun say(msg: String) { notice = msg }

    /** Runs on after the screen that started it has gone, so a job always finishes, reports and clears up after itself. */
    private val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)

    /** One job at a time, with its progress on show until it ends, however it ends. Gives false when one is already running. */
    fun work(label: String, job: suspend (progress: (String) -> Unit) -> Unit): Boolean {
        if (owner != null) return false
        val me = Any()
        owner = me
        busy = label
        Private.working = true
        scope.launch {
            try {
                job { if (owner === me) busy = it }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                say(e.message?.takeIf { it.length < 160 && ' ' in it } ?: "That did not work. Nothing was deleted.")
            } finally {
                if (owner === me) {
                    owner = null
                    busy = null
                    Private.working = false
                }
            }
        }
        return true
    }

    /** A small change to the album's list: done off the screen's own thread, and any trouble is said out loud. */
    fun change(problem: String, job: () -> Unit, then: () -> Unit = {}) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(job) }
            if (r.isSuccess) then() else say(if (!Private.isOpen) "The Private album locked first, so nothing was changed." else problem)
        }
    }

    private var looking: kotlinx.coroutines.Job? = null

    /** Photos handed over by another app. The other app is asked about them in the background, because it may be slow to answer. */
    fun offerShared(ctx: Context, uris: List<Uri>) {
        looking?.cancel()
        pending = emptyList()
        goTick++
        looking = scope.launch {
            val found = ArrayList<Private.Incoming>()
            for (u in uris) {
                val one = withContext(Dispatchers.IO) { try { Intake.ofUri(ctx, u) } catch (_: Exception) { null } }
                if (one != null) found += one
            }
            val skipped = uris.size - found.size
            if (skipped > 0) {
                say(if (found.isEmpty()) "Only photos and videos can go into Private." else "${plural(skipped, "thing")} shared from the other app ${if (skipped == 1) "is" else "are"} not a photo or video, or could not be opened, and ${if (skipped == 1) "was" else "were"} left out.")
            }
            pending = found
        }
    }

    fun offer(list: List<Private.Incoming>) {
        if (list.isEmpty()) return
        pending = list
        goTick++
    }

    fun offerFiles(files: List<File>) {
        val all = Library.all
        offer(files.map { f -> Intake.ofItem(all.firstOrNull { it.path == f.path } ?: MediaItem.of(f)) })
    }

    /** Moves what is waiting into the album, then tells the gallery those files have gone. */
    fun runPending(ctx: Context) {
        val list = pending
        if (busy != null) return
        pending = emptyList()
        if (list.isEmpty()) return
        val app = ctx.applicationContext
        val copying = list.all { it.removeAfter == null }
        val label = if (copying) "Copying into Private…" else "Moving into Private…"
        work(label) { progress ->
            val r = withContext(Dispatchers.IO) {
                val r = try {
                    Private.add(list) { i, n -> progress("$label  ${minOf(i + 1, n)} of $n") }
                } catch (_: IllegalStateException) {
                    null
                }
                if (r != null) Store.forgetGone(app, r.removed)
                r
            }
            Coil.imageLoader(app).memoryCache?.clear()
            Prefs.bump()
            if (r == null) {
                say("The Private album locked before they could be ${if (copying) "copied" else "moved"}. Nothing was changed.")
                return@work
            }
            val parts = ArrayList<String>()
            val verb = if (copying) "copied" else "moved"
            parts += if (r.added == 0) "Nothing was $verb." else "${plural(r.added)} $verb into Private."
            r.problem?.let { parts += it }
            if (r.stopped > 0) parts += "The Private album locked part way, so ${plural(r.stopped)} ${if (r.stopped == 1) "was" else "were"} not $verb and ${if (r.stopped == 1) "is" else "are"} still ${if (copying) "in the other app" else "in the gallery"}."
            if (r.failed.isNotEmpty()) parts += "${plural(r.failed.size)} could not be ${if (r.problem != null) "stored" else "read"} and stayed where ${if (r.failed.size == 1) "it was" else "they were"}: " +
                r.failed.take(5).joinToString(", ") + if (r.failed.size > 5) "…" else ""
            if (r.changed.isNotEmpty()) parts += "${plural(r.changed.size)} changed while being moved in, so the newer version was left in the gallery and the earlier one is in Private."
            if (r.notRemoved.isNotEmpty()) parts += "${plural(r.notRemoved.size)} could not be deleted from the gallery. Delete ${if (r.notRemoved.size == 1) "it" else "them"} yourself."
            val copied = list.count { it.removeAfter == null }
            if (copied > 0 && r.added > 0) parts += "Anything shared from another app was copied in. The original is still where it was, so delete it there."
            say(parts.joinToString("\n\n"))
        }
    }
}

private fun visible(all: List<VItem>, bin: Boolean): List<VItem> =
    all.filter { (it.deletedAt != null) == bin }.sortedByDescending { if (bin) it.deletedAt ?: 0 else it.taken }

// ------------------------------------------------------------------ The album

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateTopBar(nav: Nav) {
    if (!Private.isOpen || PrivateUi.newCode != null || PrivateUi.offerBio || Private.mustSetNewSecret) {
        TopAppBar(title = { Text("Private") })
        return
    }
    val ctx = LocalContext.current
    val ops = LocalOps.current
    val idx by Private.index.collectAsState()
    val live = remember(idx) { visible(idx.items, bin = false) }
    // Only what is on this screen can be acted on, whatever else may have been ticked before.
    val sel = remember(live, PrivateUi.selected) { val here = live.mapTo(HashSet()) { it.id }; PrivateUi.selected.filterTo(LinkedHashSet()) { it in here } }
    if (sel.isNotEmpty()) {
        var menu by remember { mutableStateOf(false) }
        TopAppBar(
            title = { Text("%,d selected".format(sel.size)) },
            navigationIcon = { IconButton(onClick = { PrivateUi.selected = emptySet() }) { Icon(Icons.Rounded.Close, "Cancel selection") } },
            actions = {
                IconButton(onClick = { shareItems(ctx, ops, sel); PrivateUi.selected = emptySet() }) { Icon(Icons.Outlined.Share, "Share") }
                IconButton(onClick = { moveBack(ctx, sel); PrivateUi.selected = emptySet() }) { Icon(Icons.Outlined.Unarchive, "Move back to the gallery") }
                IconButton(onClick = { trash(ops, sel); PrivateUi.selected = emptySet() }) { Icon(Icons.Outlined.Delete, "Delete") }
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Select all") }, onClick = { menu = false; PrivateUi.selected = live.map { it.id }.toSet() })
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        return
    }
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Column {
                Text("Private", style = MaterialTheme.typography.titleLarge)
                val videos = live.count { it.kind == Kind.VIDEO }
                Text(
                    plural(live.size - videos, "photo") + if (videos > 0) "  ·  " + plural(videos, "video") else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        actions = {
            IconButton(onClick = { nav.push(Screen.PrivatePick) }) { Icon(Icons.Outlined.AddPhotoAlternate, "Add photos") }
            IconButton(onClick = { Private.lock() }) { Icon(Icons.Outlined.Lock, "Lock") }
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Bin") },
                    leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                    onClick = { menu = false; nav.push(Screen.PrivateBin) },
                )
                if (!Private.decoyOpen) {
                    DropdownMenuItem(
                        text = { Text("Break-in log") },
                        leadingIcon = { Icon(Icons.Outlined.ShieldMoon, null) },
                        onClick = { menu = false; nav.push(Screen.PrivateLog) },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Private album settings") },
                    leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                    onClick = { menu = false; nav.push(Screen.PrivateSettings) },
                )
            }
        },
    )
}

@Composable
fun PrivateAlbum(nav: Nav, pad: PaddingValues) {
    val idx by Private.index.collectAsState()
    val live = remember(idx) { visible(idx.items, bin = false) }
    var reminder by remember(idx) { mutableStateOf(Private.backupDue()) }
    val newBreakIns = if (Private.decoyOpen) 0 else remember(idx, PrivatePrefs.seenIntruders, PrivatePrefs.totalIntruders) { Private.newIntruders }

    BackHandler(enabled = PrivateUi.selected.isNotEmpty()) { PrivateUi.selected = emptySet() }

    // A recovery code that was shown but never confirmed (the album locked first): offer a new one, before anything else.
    if (PrivatePrefs.codePending && !Private.decoyOpen) {
        CenteredPage(pad) {
            BigIcon(Icons.Outlined.Lock)
            Spacer(Modifier.height(20.dp))
            Text("Write down a recovery code", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "The last recovery code was never confirmed as written down. Without one, a forgotten " +
                    "${word(Private.method)} means everything in here is lost. Make a new one now; the old one stops working.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = { makeNewCode() },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Make a new recovery code") }
        }
        return
    }

    if (live.isEmpty()) {
        CenteredPage(pad) {
            BigIcon(Icons.Outlined.Lock)
            Spacer(Modifier.height(20.dp))
            Text("Nothing in here yet", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "Choose photos and videos to move in. You can also tick photos anywhere in the gallery and choose " +
                    "Move to Private, or pick Add to Private in another app's Share menu.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(22.dp))
            Button(onClick = { nav.push(Screen.PrivatePick) }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Choose photos") }
        }
        return
    }

    PrivateGrid(
        items = live,
        pad = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 16.dp),
        onOpen = { nav.push(Screen.PrivateViewer(it.id, inBin = false)) },
        lead = {
            Column {
                if (newBreakIns > 0) {
                    Banner(
                        title = if (newBreakIns == 1) "1 wrong try since you last looked" else "$newBreakIns wrong tries since you last looked",
                        body = "Someone typed a wrong PIN or password, or a recovery code.",
                        action = "See",
                        onAction = { nav.push(Screen.PrivateLog) },
                    )
                }
                if (reminder) {
                    Banner(
                        title = "Back up your Private album",
                        body = "If the phone is lost, or Torus Gallery is removed, a backup file is the only way to get these back.",
                        action = "Back up",
                        onAction = { nav.push(Screen.PrivateSettings) },
                        second = "Later",
                        onSecond = { PrivatePrefs.snoozeReminder(System.currentTimeMillis() + 7L * 24 * 3600 * 1000); reminder = false },
                    )
                }
            }
        },
    )
}

@Composable
private fun Banner(title: String, body: String, action: String, onAction: () -> Unit, second: String? = null, onSecond: () -> Unit = {}) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(2.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (second != null) TextButton(onClick = onSecond) { Text(second) }
                TextButton(onClick = onAction) { Text(action) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PrivateGrid(items: List<VItem>, pad: PaddingValues, onOpen: (VItem) -> Unit, canSelect: Boolean = true, lead: (@Composable () -> Unit)? = null) {
    val gen = Private.generation
    val sel = if (canSelect) PrivateUi.selected else emptySet()
    LazyVerticalGrid(
        columns = GridCells.Fixed(Prefs.columns.coerceIn(3, 6)),
        contentPadding = pad,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (lead != null) item(key = "lead", span = { GridItemSpan(maxLineSpan) }) { lead() }
        items(items, key = { it.id }) { item ->
            val on = item.id in sel
            Box(
                Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainer)
                    .combinedClickable(
                        onClick = {
                            if (sel.isNotEmpty()) PrivateUi.selected = if (on) sel - item.id else sel + item.id
                            else onOpen(item)
                        },
                        onLongClick = if (canSelect) { { PrivateUi.selected = if (on) sel - item.id else sel + item.id } } else null,
                    ),
            ) {
                if (item.hasThumb) {
                    AsyncImage(
                        model = PrivatePic(item.id, full = false, generation = gen),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().then(if (on) Modifier.padding(10.dp).clip(RoundedCornerShape(8.dp)) else Modifier),
                    )
                } else {
                    Text(
                        item.name, style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.Center).padding(6.dp),
                    )
                }
                if (item.kind == Kind.VIDEO) {
                    Row(
                        Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        if (item.durationMs > 0) Text(duration(item.durationMs), color = Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (sel.isNotEmpty()) {
                    Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                        if (on) Icon(Icons.Rounded.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp).background(Color.White, CircleShape))
                        else Box(Modifier.size(22.dp).background(Color(0x55000000), CircleShape))
                    }
                }
            }
        }
    }
}

private fun duration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

// ------------------------------------------------------------------ Doing things to them

private const val NOT_SAVED = "The phone could not save that change. It may be out of space. Nothing was deleted, so try again."

/** Makes a new recovery code and shows it. The old one goes on working until the new one is safely saved. */
fun makeNewCode() {
    PrivateUi.work("Making a new code…") {
        val r = withContext(Dispatchers.Default) { runCatching { Private.newRecoveryCode() } }
        r.onSuccess { code ->
            PrivateUi.offerBioAfterCode = false
            PrivatePrefs.updateCodePending(true)
            PrivateUi.newCode = code
            PrivateUi.goTick++
        }
        r.onFailure {
            PrivateUi.say(
                if (!Private.isOpen) "The Private album locked before a new code was made. Your old code still works."
                else "A new code could not be saved. The phone may be out of space. Your old code still works, if you have it. Free some space and try again.",
            )
        }
    }
}

fun trash(ops: PhotoOps, ids: Set<String>) {
    if (ids.isEmpty()) return
    PrivateUi.change(NOT_SAVED, { Private.trash(ids) }) {
        ops.say("${plural(ids.size)} moved to the Private bin.") {
            PrivateUi.change(NOT_SAVED, { Private.untrash(ids) }) { ops.say("${plural(ids.size)} put back.") }
        }
    }
}

/** Where a photo goes when it leaves the Private album: its old folder if that is still there, else a folder of its own. */
internal fun destFor(item: VItem): File {
    val old = item.origPath?.let { File(it) }
    val dir = old?.parentFile?.takeIf { it.isDirectory && it.canWrite() }
        ?: File(Store.albumsRoot, "From Private")
    val name = Private.safeName(item.name, item.mime)
    var f = File(dir, name)
    val base = name.substringBeforeLast('.', name)
    val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
    var n = 1
    while (f.exists()) { f = File(dir, "$base ($n)$ext"); n++ }
    return f
}

fun moveBack(ctx: Context, ids: Set<String>) {
    if (ids.isEmpty()) return
    val app = ctx.applicationContext
    PrivateUi.work("Moving back to the gallery…") { progress ->
        val moved = ArrayList<File>()
        val doubled = ArrayList<File>()
        var failed = 0
        withContext(Dispatchers.IO) {
            val items = ids.mapNotNull { Private.item(it) }
            items.forEachIndexed { i, item ->
                if (!Private.isOpen) { failed++; return@forEachIndexed }
                progress("Moving back to the gallery…  ${i + 1} of ${items.size}")
                val dest = destFor(item)
                try {
                    Private.writeOut(item, dest)
                } catch (_: Exception) {
                    failed++
                    return@forEachIndexed
                }
                val gone = try {
                    Private.deleteForever(listOf(item.id))
                    true
                } catch (_: Exception) {
                    Private.isOpen && Private.item(item.id) == null
                }
                // Still in Private: take the copy away again, so it is in one place only and trying again makes no second one.
                when {
                    gone -> moved.add(dest)
                    dest.delete() -> failed++
                    else -> doubled.add(dest)
                }
            }
        }
        val made = moved + doubled
        if (made.isNotEmpty()) {
            Library.noteNew(made)
            Store.scan(app, made)
            Prefs.bump()
        }
        val where = moved.map { it.parentFile?.name ?: "" }.distinct()
        val parts = ArrayList<String>()
        if (moved.isNotEmpty()) parts += "${plural(moved.size)} moved back to ${if (where.size == 1) where[0] else "their albums"}. " + if (moved.size == 1) "It shows in the gallery again." else "They show in the gallery again."
        if (doubled.isNotEmpty()) parts += "${plural(doubled.size)} ${if (doubled.size == 1) "is" else "are"} now in the gallery and in Private as well, because the phone could not save the change: " +
            doubled.take(5).joinToString(", ") { it.name } + (if (doubled.size > 5) "…" else "") + ". Delete whichever copy you do not want."
        if (failed > 0) parts += "${plural(failed)} could not be moved and stayed in Private."
        PrivateUi.say(parts.joinToString("\n\n").ifEmpty { "The Private album locked first, so nothing was moved." })
    }
}

/** Sharing makes an ordinary copy, in the app's own scratch space, for the app it is sent to. It then goes the way the Privacy settings say: ask, always safe, or as it is. */
fun shareItems(ctx: Context, ops: PhotoOps, ids: Set<String>) {
    if (ids.isEmpty()) return
    val app = ctx.applicationContext
    PrivateUi.work("Getting ready to share…") {
        val want = ids.size
        val files = withContext(Dispatchers.IO) {
            val dir = File(app.cacheDir, "$SHARED/${uk.jj.torusgallery.vault.Rng.id()}")
            ids.mapNotNull { Private.item(it) }.mapIndexedNotNull { i, item ->
                try {
                    // A folder each, so two photos with one name do not meet.
                    File(File(dir, "$i"), Private.safeName(item.name, item.mime)).also { Private.writeOut(item, it); it.setLastModified(System.currentTimeMillis()) }
                } catch (_: Exception) {
                    null
                }
            }
        }
        TidyJob.schedule(app)
        if (files.size < want) PrivateUi.say(if (files.isEmpty()) "Nothing could be shared." else "${plural(want - files.size)} could not be got ready and ${if (want - files.size == 1) "was" else "were"} left out.")
        if (files.isNotEmpty()) ops.share(files)
    }
}

private const val SHARED = "share/private"

/** True for a readable copy of a Private photo made only to be shared. */
fun isSharedCopy(ctx: Context, f: File): Boolean = f.path.startsWith(File(ctx.cacheDir, SHARED).path + "/")

/** Restarts the ten minutes for copies that are being handed over now. */
fun keepShared(ctx: Context, files: List<File>) {
    val now = System.currentTimeMillis()
    val root = File(ctx.cacheDir, SHARED)
    val mine = files.filter { isSharedCopy(ctx, it) }
    if (mine.isEmpty()) return
    mine.forEach { File(root, it.relativeTo(root).path.substringBefore('/')).setLastModified(now) }
    TidyJob.schedule(ctx)
}

/** Removes decrypted copies made for sharing. Kept for ten minutes so the app they went to can finish reading them. Returns how many are left. */
fun cleanShared(ctx: Context, olderThanMs: Long = 10 * 60 * 1000L): Int {
    val dir = File(ctx.cacheDir, SHARED)
    val now = System.currentTimeMillis()
    // A date in the future means the clock was changed: those are old too.
    dir.listFiles()?.forEach { d -> if (now - d.lastModified() >= olderThanMs || d.lastModified() > now + 60_000) d.deleteRecursively() }
    return dir.listFiles()?.size ?: 0
}

/** Clears those copies away ten minutes after they were shared, whether or not Torus Gallery is still open. */
class TidyJob : android.app.job.JobService() {
    override fun onStartJob(params: android.app.job.JobParameters): Boolean {
        Thread {
            val left = cleanShared(this)
            jobFinished(params, false)
            if (left > 0) schedule(this)
        }.start()
        return true
    }

    override fun onStopJob(params: android.app.job.JobParameters): Boolean = true

    companion object {
        private const val ID = 4111

        fun schedule(ctx: Context) {
            try {
                ctx.getSystemService(android.app.job.JobScheduler::class.java)?.schedule(
                    android.app.job.JobInfo.Builder(ID, android.content.ComponentName(ctx, TidyJob::class.java))
                        .setMinimumLatency(10 * 60 * 1000L + 5_000).setOverrideDeadline(12 * 60 * 1000L).build(),
                )
            } catch (_: Exception) {
            }
        }
    }
}

// ------------------------------------------------------------------ Choosing from the gallery

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivatePickScreen(nav: Nav) {
    PrivateScreenMark()
    val selection = remember { Selection() }
    val all = Library.all
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (selection.active) "%,d selected".format(selection.count) else "Choose what to move in") },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
        bottomBar = {
            if (selection.active) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Button(
                        onClick = {
                            PrivateUi.offerFiles(selection.paths.map { File(it) })
                            nav.back()
                        },
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).height(52.dp),
                    ) { Text("Move ${plural(selection.count)} into Private") }
                }
            }
        },
    ) { pad ->
        MediaGrid(
            items = all,
            grouped = true,
            selection = selection,
            onOpen = { selection.toggle(it.path) },
            contentPadding = pad,
        )
    }
}

// ------------------------------------------------------------------ Viewer

@Composable
fun PrivateViewerScreen(nav: Nav, startId: String, inBin: Boolean) {
    PrivateScreenMark()
    val ctx = LocalContext.current
    val ops = LocalOps.current
    val idx by Private.index.collectAsState()
    val list = remember(idx) { visible(idx.items, inBin) }
    if (list.isEmpty()) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val start = remember { list.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = start) { list.size }
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var askForever by remember { mutableStateOf(false) }
    val gen = Private.generation
    val current = list.getOrNull(pager.currentPage.coerceIn(0, list.size - 1)) ?: return

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, userScrollEnabled = !zoomed, key = { list[it].id }, modifier = Modifier.fillMaxSize()) { i ->
            val item = list[i]
            val active = i == pager.currentPage
            if (item.kind == Kind.VIDEO) {
                VideoPlayer(
                    uri = Uri.parse("torusgallery-private://${item.id}"),
                    poster = PrivatePic(item.id, full = false, generation = gen),
                    active = active,
                    chrome = chrome,
                    frameFrom = null,
                    ops = null,
                    onTap = { chrome = !chrome },
                    privateId = item.id,
                )
            } else {
                ZoomableImage(
                    data = PrivatePic(item.id, full = true, generation = gen),
                    cacheKey = "private:$gen:${item.id}",
                    name = item.name,
                    animated = item.mime == "image/gif",
                    active = active,
                    onTap = { chrome = !chrome },
                    onZoomChange = { if (i == pager.currentPage) zoomed = it },
                    onHdr = {},
                )
            }
        }
        if (chrome) {
            Row(
                Modifier.fillMaxWidth().background(Color(0x88000000)).statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(current.name, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        SimpleDateFormat("d MMM yyyy, HH:mm", Locale.UK).format(Date(current.taken)) + "  ·  " + sizeText(current.size),
                        color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x88000000)).navigationBarsPadding().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (inBin) {
                    BarAction(Icons.Outlined.Restore, "Put back") { PrivateUi.change(NOT_SAVED, { Private.untrash(listOf(current.id)) }) }
                    BarAction(Icons.Outlined.DeleteForever, "Delete for good") { askForever = true }
                } else {
                    BarAction(Icons.Outlined.Share, "Share") { shareItems(ctx, ops, setOf(current.id)) }
                    BarAction(Icons.Outlined.Unarchive, "Move back") { moveBack(ctx, setOf(current.id)) }
                    BarAction(Icons.Outlined.Delete, "Delete") { trash(ops, setOf(current.id)) }
                }
            }
        }
    }
    if (askForever) {
        ConfirmDialog(
            title = "Delete for good?",
            text = "${current.name} will be gone for good. This cannot be undone.",
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = { askForever = false },
            onConfirm = { PrivateUi.change(NOT_SAVED, { Private.deleteForever(listOf(current.id)) }) },
        )
    }
}

@Composable
private fun BarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Icon(icon, label, tint = Color.White)
        Spacer(Modifier.height(2.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

fun sizeText(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    bytes >= 1L shl 10 -> "%d KB".format(bytes / 1024)
    else -> "$bytes bytes"
}

// ------------------------------------------------------------------ Bin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateBinScreen(nav: Nav) {
    PrivateScreenMark()
    val idx by Private.index.collectAsState()
    val inBin = remember(idx) { visible(idx.items, bin = true) }
    var askEmpty by remember { mutableStateOf(false) }
    Page(
        title = "Private bin",
        nav = nav,
        actions = { if (inBin.isNotEmpty()) TextButton(onClick = { askEmpty = true }) { Text("Empty") } },
    ) { pad ->
        if (inBin.isEmpty()) {
            CenteredPage(pad) {
                Text("The Private bin is empty.", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Anything deleted from the Private album waits here, still encrypted, for ${Private.BIN_DAYS} days.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        } else {
            PrivateGrid(
                items = inBin,
                pad = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 16.dp),
                onOpen = { nav.push(Screen.PrivateViewer(it.id, inBin = true)) },
                canSelect = false,
                lead = {
                    Text(
                        "Still encrypted. Each is deleted for good ${Private.BIN_DAYS} days after it was deleted.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                },
            )
        }
    }
    if (askEmpty) {
        ConfirmDialog(
            title = "Empty the Private bin?",
            text = "${plural(inBin.size)} will be gone for good. This cannot be undone.",
            confirmLabel = "Empty",
            destructive = true,
            onDismiss = { askEmpty = false },
            onConfirm = { PrivateUi.change(NOT_SAVED, { Private.deleteForever(inBin.map { it.id }) }) },
        )
    }
}

/** The "working…" box, the move-in question and longer messages for the Private album. Sits once, above every screen. */
@Composable
fun PrivateHost() {
    val ctx = LocalContext.current
    val ready = Private.isOpen && PrivateUi.newCode == null && !PrivateUi.offerBio && !Private.mustSetNewSecret &&
        !(PrivatePrefs.codePending && !Private.decoyOpen) && HomeTabs.tab == TAB_PRIVATE
    val pending = PrivateUi.pending
    val tell = Private.tell
    LaunchedEffect(ready, tell) { if (ready && tell != null) { PrivateUi.say(tell); Private.tell = null } }
    if (ready && PrivateUi.busy == null && pending.isNotEmpty()) {
        val n = pending.size
        val shared = pending.count { it.removeAfter == null }
        AlertDialog(
            onDismissRequest = { PrivateUi.pending = emptyList() },
            title = { Text(if (shared == n) "Copy ${plural(n)} into Private?" else "Move ${plural(n)} into Private?") },
            text = {
                Text(
                    (if (shared == n) "Copies are encrypted into the Private album. The ${if (n == 1) "original stays" else "originals stay"} where ${if (n == 1) "it is" else "they are"}: to hide ${if (n == 1) "it" else "them"}, delete ${if (n == 1) "it" else "them"} there afterwards, or open Torus Gallery and choose Move to Private instead."
                    else "They are encrypted into the Private album and taken out of the gallery, so only your " +
                        "${word(Private.method)} or fingerprint can show them." +
                        (if (shared > 0) "\n\nAnything shared from another app is copied in; that app keeps its own copy." else "")) +
                        "\n\nCopies already in a cloud backup are not affected.",
                )
            },
            confirmButton = { TextButton(onClick = { PrivateUi.runPending(ctx) }) { Text(if (shared == n) "Copy" else "Move") } },
            dismissButton = { TextButton(onClick = { PrivateUi.pending = emptyList() }) { Text("Cancel") } },
        )
    }

    val busy = PrivateUi.busy
    // The screen stays on while files are being moved or backed up, so the work is not cut short.
    val activity = androidx.activity.compose.LocalActivity.current
    DisposableEffect(busy != null) {
        val w = activity?.window
        if (busy != null) w?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    if (busy != null) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(busy)
                }
            },
        )
        return
    }
    val notice = PrivateUi.notice
    if (notice != null) {
        AlertDialog(
            onDismissRequest = { PrivateUi.notice = null },
            confirmButton = { TextButton(onClick = { PrivateUi.notice = null }) { Text("OK") } },
            text = { Text(notice) },
        )
    }
}
