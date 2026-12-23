// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Media
import uk.jj.torusgallery.data.Album
import uk.jj.torusgallery.data.Favs
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.MediaItem
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.data.Work
import java.io.File

/** A request to choose an album (to move into, copy into, or shoot into). */
class PickRequest(
    val title: String,
    val detail: String = "",
    /** An album left out of the list (the one the photos are already in). */
    val exclude: String? = null,
    /** Offer the phone's own Camera album at the top. */
    val withCamera: Boolean = false,
    /** The album marked as the current one. */
    val current: String? = null,
    val onPick: (File) -> Unit,
)

val LocalOps = staticCompositionLocalOf<PhotoOps> { error("No PhotoOps") }

/**
 * The jobs that can be done to photos, shared by every screen. One of these
 * lives for as long as the app is open, so the "Undo" bar stays up while you
 * move from screen to screen.
 */
class PhotoOps(private val ctx: Context, private val scope: CoroutineScope) {
    var busy by mutableStateOf<String?>(null)
        private set

    /** A result too long for the bar at the bottom. */
    var notice by mutableStateOf<String?>(null)
    val snack = SnackbarHostState()

    var shareAsk by mutableStateOf<List<File>?>(null)
    var safeAsk by mutableStateOf<List<File>?>(null)
    var pick by mutableStateOf<PickRequest?>(null)
    var renameAsk by mutableStateOf<File?>(null)

    /** Shows a line at the bottom of the screen, with an Undo button when [undo] is given. */
    fun say(msg: String, undo: (suspend () -> Unit)? = null) {
        if (undo == null && msg.length > 90) {
            notice = msg
            return
        }
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            val r = snack.showSnackbar(
                message = msg,
                actionLabel = if (undo != null) "Undo" else null,
                withDismissAction = undo == null,
                duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (r == SnackbarResult.ActionPerformed && undo != null) undo()
        }
    }

    /** Deletes go to the bin, and can be undone straight away or put back any time in 30 days. */
    fun delete(files: List<File>) {
        if (files.isEmpty()) return
        scope.launch {
            val binned = withContext(Dispatchers.IO) { Store.toBin(ctx, files) }
            Prefs.bump()
            if (binned.isEmpty()) {
                say("The phone would not let ${if (files.size == 1) "that" else "those"} be deleted.")
                return@launch
            }
            say("${plural(binned.size)} moved to the bin.") {
                val n = withContext(Dispatchers.IO) { Store.restore(ctx, binned) }
                Prefs.bump()
                say("${plural(n)} put back.")
            }
        }
    }

    fun move(files: List<File>, then: () -> Unit = {}) {
        if (files.isEmpty()) return
        val from = files.map { it.parent }.toSet().singleOrNull()
        pick = PickRequest(
            title = "Move ${plural(files.size)} to",
            exclude = from,
            onPick = { dir ->
                then()
                scope.launch {
                    val moved = withContext(Dispatchers.IO) { Store.moveInto(ctx, files, dir) }
                    Prefs.bump()
                    if (moved.isEmpty()) say("Nothing was moved.")
                    else say("${plural(moved.size)} moved to ${dir.name}.") {
                        val n = withContext(Dispatchers.IO) { Store.moveBack(ctx, moved) }
                        Prefs.bump()
                        say("${plural(n)} put back.")
                    }
                }
            },
        )
    }

    fun copy(files: List<File>, then: () -> Unit = {}) {
        if (files.isEmpty()) return
        pick = PickRequest(
            title = "Copy ${plural(files.size)} to",
            onPick = { dir ->
                then()
                scope.launch {
                    busy = "Copying…"
                    val made = withContext(Dispatchers.IO) { Store.copyInto(ctx, files, dir) }
                    busy = null
                    Prefs.bump()
                    say(if (made.isEmpty()) "Nothing was copied." else "${plural(made.size)} copied to ${dir.name}.")
                }
            },
        )
    }

    fun favourite(paths: Collection<String>, on: Boolean) {
        Favs.set(ctx, paths, on)
    }

    /** Share, the way the Privacy settings say: ask, always safe, or always as it is. */
    fun share(files: List<File>) {
        if (files.isEmpty() || busy != null) return
        when (Prefs.shareMode) {
            Prefs.SHARE_SAFE -> shareSafe(files)
            Prefs.SHARE_AS_IS -> Actions.share(ctx, files)
            else -> shareAsk = files
        }
    }

    /** Shares clean copies: a photo that is not safe is cleaned first, in scratch space, and that copy is sent. */
    fun shareSafe(files: List<File>) {
        if (files.isEmpty() || busy != null) return
        scope.launch {
            val ready = ArrayList<File>()
            var skipped = 0
            withContext(Dispatchers.IO) {
                for ((i, f) in files.withIndex()) {
                    busy = "Getting ready to share… ${i + 1} of ${files.size}"
                    // Always a fresh copy with a plain name, even of a photo that is clean already: the name and album say things too.
                    val out = try {
                        Work.forSharing(ctx, Uri.fromFile(f), if (isSharedCopy(ctx, f)) f.parentFile else null)
                    } catch (e: Throwable) {
                        null
                    }
                    if (isSharedCopy(ctx, f)) f.delete()
                    if (out?.file != null && out.safe) ready.add(out.file) else {
                        out?.file?.delete()
                        skipped++
                    }
                }
            }
            busy = null
            if (skipped > 0) {
                notice = "${plural(skipped)} could not be made safe (RAW, GIF and a few other kinds cannot be cleaned) " +
                    "and ${if (skipped == 1) "was" else "were"} left out. To send ${if (skipped == 1) "it" else "them"} anyway, " +
                    "choose \"Share with everything in it\"."
            }
            if (ready.isNotEmpty()) Actions.share(ctx, ready)
        }
    }

    /** Asks first, then takes the hidden information out of the files themselves (or makes clean copies). */
    fun makeSafe(files: List<File>) {
        if (files.isEmpty() || busy != null) return
        safeAsk = files
    }

    internal fun runMakeSafe(files: List<File>) {
        scope.launch {
            val policy = Prefs.policy
            val copies = Prefs.keepOriginal
            var made = 0
            var already = 0
            var partly = 0
            var cannot = 0
            var failed = 0
            val fresh = ArrayList<File>()
            withContext(Dispatchers.IO) {
                for ((i, f) in files.withIndex()) {
                    busy = "Making safe… ${i + 1} of ${files.size}"
                    if (!f.isFile) {
                        failed++
                        continue
                    }
                    if (Media.inspect(f, policy).safeUnder(policy) && !Work.dateToReset(f)) {
                        already++
                        continue
                    }
                    val out = try {
                        if (copies) Work.copyBeside(ctx, f) else Work.inPlace(ctx, f)
                    } catch (e: Throwable) {
                        null
                    }
                    when {
                        out?.file != null && out.safe && !Work.dateToReset(out.file) -> {
                            made++
                            if (copies) fresh.add(out.file)
                        }
                        out?.file != null -> {
                            partly++
                            if (copies) fresh.add(out.file)
                        }
                        out != null && out.unsupported -> cannot++
                        else -> failed++
                    }
                }
            }
            busy = null
            if (fresh.isNotEmpty()) Library.noteNew(fresh)
            Library.refresh(ctx)
            Prefs.bump()
            val parts = ArrayList<String>()
            if (made > 0) {
                parts.add(
                    "${plural(made)} made safe." + when {
                        !copies -> ""
                        made == 1 -> " The clean copy is beside the original, which is untouched."
                        else -> " The clean copies are beside the originals, which are untouched."
                    }
                )
            }
            if (already > 0) parts.add(if (already == 1) "1 was already safe." else "$already were already safe.")
            if (partly > 0) parts.add("${plural(partly)} cleaned, but still ${if (partly == 1) "holds" else "hold"} something that cannot be taken out.")
            if (cannot > 0) parts.add("${plural(cannot)} ${if (cannot == 1) "is a kind" else "are kinds"} of file Torus Gallery cannot clean (RAW, GIF).")
            if (failed > 0) parts.add("${plural(failed)} could not be cleaned.")
            say(parts.joinToString(" "))
        }
    }

    fun rename(file: File) {
        renameAsk = file
    }

    // ---------- Tags, notes and stars ----------

    var metaAsk by mutableStateOf<List<File>?>(null)
    var renameManyAsk by mutableStateOf<List<File>?>(null)
    var pdfAsk by mutableStateOf<List<File>?>(null)

    /** A zip or PDF that has just been made, for the "what now" box. */
    var exported by mutableStateOf<File?>(null)

    fun tags(files: List<File>) {
        if (files.isNotEmpty()) metaAsk = files
    }

    /** Saves a change to the tags, note or stars of [files]. */
    fun saveMeta(files: List<File>, quiet: Boolean = false, change: (uk.jj.torusgallery.data.PhotoMeta) -> uk.jj.torusgallery.data.PhotoMeta) {
        if (files.isEmpty()) return
        scope.launch {
            if (files.size > 3) busy = "Saving…"
            val missed = try {
                // One at a time and in the order they were asked for, so a quick second tap is never beaten by the first.
                withContext(uk.jj.torusgallery.data.Meta.queue) { uk.jj.torusgallery.data.Meta.save(ctx, files, change = change) }
            } finally {
                if (files.size > 3) busy = null
            }
            Prefs.bump()
            when {
                missed > 0 -> say("Saved in Torus Gallery. ${plural(missed, "photo")} could not have it written into the file itself.")
                !quiet -> say(if (files.size == 1) "Saved." else "Saved on ${plural(files.size)}.")
            }
        }
    }

    private fun itemsOf(files: List<File>): List<MediaItem> {
        val want = files.mapTo(HashSet()) { it.path }
        return Library.all.filter { it.path in want }
    }

    /** Gives a set of photos one name and a number each, oldest first. */
    fun renameMany(files: List<File>) {
        if (files.size == 1) renameAsk = files[0] else if (files.isNotEmpty()) renameManyAsk = files
    }

    internal fun runRenameMany(files: List<File>, base: String, style: uk.jj.torusgallery.core.RenameStyle = uk.jj.torusgallery.core.RenameStyle.NUMBERED) {
        val items = itemsOf(files).sortedWith(compareBy<MediaItem> { it.time }.thenBy { it.name })
        val taken = items.associate { it.path to it.time }
        val ordered = items.map { it.file }
        scope.launch {
            busy = "Renaming…"
            val done = try {
                withContext(Dispatchers.IO) { Store.renameMany(ctx, ordered, base, style) { f -> taken[f.path] ?: f.lastModified() } }
            } finally {
                busy = null
            }
            Prefs.bump()
            if (done.isEmpty()) say("Nothing was renamed.")
            else say("${plural(done.size)} renamed.") {
                val back = withContext(Dispatchers.IO) { Store.moveAllBack(ctx, done) }
                Prefs.bump()
                val clash = back.count { it.second.name != it.first.from.name }
                val n = back.size - clash
                say("${plural(n)} given ${if (n == 1) "its old name" else "their old names"} back." +
                    if (clash > 0) " ${plural(clash)} could not have the very same name, because another file has it now." else "")
            }
        }
    }

    // ---------- Slideshows ----------

    /** Photos asked for as a slideshow from somewhere without the screen list to hand; the main screen opens it. */
    var slidesAsk by mutableStateOf<List<String>?>(null)

    fun slides(paths: List<String>) {
        val photos = paths.filter { uk.jj.torusgallery.ui.Slides.canShow(it) }
        if (photos.isEmpty()) say("A slideshow needs photos. Videos are left out.") else slidesAsk = photos
    }

    // ---------- Resize and convert ----------

    var convertAsk by mutableStateOf<List<File>?>(null)

    fun convert(files: List<File>) {
        val photos = files.filter { uk.jj.torusgallery.data.Convert.canConvert(it.name) }
        when {
            photos.isEmpty() -> say("Only photos can be resized or converted (not videos, GIFs or RAW files).")
            else -> convertAsk = photos
        }
    }

    /** Makes the resized or converted copies, one by one, beside the originals. */
    internal fun runConvert(files: List<File>, format: String, maxSide: Int, quality: Int) {
        scope.launch {
            val made = ArrayList<File>()
            var failed = 0
            var tooBig = 0
            try {
                withContext(Dispatchers.IO) {
                    for ((i, f) in files.withIndex()) {
                        busy = "Making copies… ${i + 1} of ${files.size}"
                        try {
                            val out = uk.jj.torusgallery.data.Convert.one(ctx, f, format, maxSide, quality)
                            if (out != null) made.add(out) else failed++
                        } catch (_: uk.jj.torusgallery.data.Convert.TooBig) {
                            tooBig++
                        }
                    }
                }
            } finally {
                busy = null
            }
            if (made.isNotEmpty()) {
                Library.noteNew(made)
                Store.scan(ctx, made)
                Prefs.bump()
            }
            val gone = (if (failed > 0) " ${plural(failed)} could not be done." else "") +
                if (tooBig > 0) " ${plural(tooBig)} ${if (tooBig == 1) "is" else "are"} too big to convert at that size on this phone, so no smaller copy was made without asking. Choose a longest side of 3840 or less for ${if (tooBig == 1) "it" else "them"}." else ""
            if (made.isEmpty()) say("No copies were made.$gone")
            else say("${plural(made.size, "copy", "copies")} made, beside the originals.$gone") {
                withContext(Dispatchers.IO) { Store.toBin(ctx, made) }
                Prefs.bump()
                say("The copies were put in the bin.")
            }
        }
    }

    /** Packs [files] into one zip in Documents/Torus Gallery, with a list of their tags and notes. */
    fun zip(files: List<File>) {
        val items = itemsOf(files)
        if (items.isEmpty() || busy != null) return
        scope.launch {
            busy = "Making the zip…"
            val out = try {
                withContext(Dispatchers.IO) {
                    uk.jj.torusgallery.data.Export.zip(exportTitle(items), items) { i -> busy = "Making the zip… $i of ${items.size}" }
                }
            } finally {
                busy = null
            }
            if (out == null) say("The zip could not be made. Check there is enough free space.") else {
                Store.scan(ctx, listOf(out))
                exported = out
            }
        }
    }

    fun pdf(files: List<File>) {
        val photos = itemsOf(files).filter { !it.isVideo }
        if (photos.isEmpty()) say("A PDF report is made from photos, and only videos are selected.") else pdfAsk = photos.map { it.file }
    }

    internal fun exportTitle(items: List<MediaItem>): String =
        items.map { it.album }.toSet().singleOrNull() ?: "Torus Gallery photos"

    internal fun runPdf(files: List<File>, title: String) {
        val items = itemsOf(files)
        if (items.isEmpty() || busy != null) return
        scope.launch {
            busy = "Making the report…"
            val out = try {
                withContext(Dispatchers.IO) {
                    uk.jj.torusgallery.data.Export.pdf(title.trim().ifEmpty { "Photo report" }, items) { i -> busy = "Making the report… $i of ${items.size}" }
                }
            } finally {
                busy = null
            }
            if (out == null) say("The report could not be made.") else {
                Store.scan(ctx, listOf(out))
                exported = out
            }
        }
    }

    /** Runs a longer job with the "working" box up. */
    fun work(label: String, job: suspend () -> Unit) {
        if (busy != null) return
        scope.launch {
            busy = label
            try {
                withContext(Dispatchers.IO) { job() }
            } finally {
                busy = null
                Prefs.bump()
            }
        }
    }
}

/** Draws whatever the photo jobs need on screen: the Undo bar, questions, and "working…". Sits once, above every screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpsHost(ops: PhotoOps) {
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        SnackbarHost(
            hostState = ops.snack,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = 84.dp),
        )
    }

    ops.pick?.let { req -> AlbumPickerSheet(req, onDismiss = { ops.pick = null }) }

    ops.shareAsk?.let { files ->
        ModalBottomSheet(onDismissRequest = { ops.shareAsk = null }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
                Text("Share ${plural(files.size)}", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Share safe sends ${if (files.size == 1) "a copy" else "copies"} with the hidden information taken out: " +
                        "where it was taken, when, and on which phone. Your own ${if (files.size == 1) "photo is" else "photos are"} not changed.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { ops.shareAsk = null; ops.shareSafe(files) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Share safe") }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { ops.shareAsk = null; Actions.share(ctx, files) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Share with everything in it") }
                Spacer(Modifier.height(10.dp))
                Text(
                    "To stop being asked, choose what Share does in Settings > Privacy.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    ops.safeAsk?.let { files ->
        AlertDialog(
            onDismissRequest = { ops.safeAsk = null },
            title = { Text("Make ${plural(files.size)} safe?") },
            text = {
                Column {
                    Text(
                        "Torus Gallery takes out the hidden information your Privacy settings do not allow: where, when, " +
                            "which phone. The picture itself is not touched." +
                            if (Prefs.keepOriginal) "" else "\n\nThis changes the ${if (files.size == 1) "file" else "files"} " +
                                "and cannot be undone. A photo with its location taken out can no longer be found by place.",
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .clickable { Prefs.updateKeepOriginal(!Prefs.keepOriginal) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = Prefs.keepOriginal, onCheckedChange = { Prefs.updateKeepOriginal(it) })
                        Text("Keep the originals and put clean copies beside them", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { ops.safeAsk = null; ops.runMakeSafe(files) }) { Text("Make safe") }
            },
            dismissButton = { TextButton(onClick = { ops.safeAsk = null }) { Text("Cancel") } },
        )
    }

    ops.renameAsk?.let { file ->
        TextPrompt(
            title = "Rename",
            initial = file.name,
            label = "Name",
            confirmLabel = "Rename",
            selectUpTo = file.name.lastIndexOf('.').let { if (it > 0) it else file.name.length },
            onDismiss = { ops.renameAsk = null },
            onSubmit = { typed ->
                val r = withContext(Dispatchers.IO) { Store.rename(ctx, file, typed) }
                if (r.isSuccess) {
                    Prefs.bump()
                    null
                } else r.exceptionOrNull()?.message ?: "That name could not be used."
            },
        )
    }

    val notice = ops.notice
    if (notice != null && ops.busy == null) {
        AlertDialog(
            onDismissRequest = { ops.notice = null },
            confirmButton = { TextButton(onClick = { ops.notice = null }) { Text("OK") } },
            text = { Text(notice) },
        )
    }
    MoreOpsHost(ops)

    val busy = ops.busy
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
    }
}

/** A sheet listing every album, with "New album" at the top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumPickerSheet(req: PickRequest, onDismiss: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(req.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
            if (req.detail.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    req.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            AlbumList(
                exclude = req.exclude,
                withCamera = req.withCamera,
                current = req.current,
                modifier = Modifier.heightIn(max = 520.dp),
                onNew = { naming = true },
                onPick = { onDismiss(); req.onPick(it) },
            )
            Spacer(Modifier.height(12.dp))
        }
    }
    if (naming) {
        TextPrompt(
            title = "New album",
            initial = "",
            label = "Album name",
            confirmLabel = "Create",
            onDismiss = { naming = false },
            onSubmit = { typed ->
                val r = withContext(Dispatchers.IO) { Store.createAlbum(Store.albumsRoot, typed) }
                val dir = r.getOrNull()
                if (dir != null) {
                    onDismiss()
                    req.onPick(dir)
                    null
                } else r.exceptionOrNull()?.message ?: "That name could not be used."
            },
        )
    }
}

/** The list of albums used wherever one has to be chosen. */
@Composable
fun AlbumList(
    exclude: String?,
    withCamera: Boolean,
    current: String?,
    modifier: Modifier = Modifier,
    onNew: (() -> Unit)?,
    onPick: (File) -> Unit,
) {
    val albums = Library.albums
    val sort = Prefs.albumSort
    val pinned = Prefs.pinned
    val sorted = remember(albums, sort, pinned) { Library.sortedAlbums() }
    var filter by remember { mutableStateOf("") }
    val camera = Store.cameraDir.path
    val shown = remember(sorted, filter, exclude, withCamera) {
        sorted.filter { it.dir != exclude && !(withCamera && it.dir == camera) && (filter.isBlank() || it.name.contains(filter.trim(), true)) }
    }
    Column(modifier) {
        if (sorted.size > 8) {
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                placeholder = { Text("Find an album") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
        LazyColumn {
            if (onNew != null && filter.isBlank()) {
                item(key = "new") {
                    PickRow(icon = Icons.Outlined.CreateNewFolder, title = "New album", detail = "Made in Pictures", onClick = onNew)
                }
            }
            if (withCamera && filter.isBlank()) {
                item(key = "camera") {
                    PickRow(
                        icon = Icons.Outlined.PhotoCamera,
                        title = "Camera",
                        detail = "The phone's own album. Shots stay where the camera puts them.",
                        ticked = current == camera,
                        onClick = { onPick(File(camera)) },
                    )
                }
            }
            items(shown, key = { it.dir }) { a ->
                AlbumRow(a, pinned = a.dir in pinned, ticked = a.dir == current, onClick = { onPick(File(a.dir)) })
            }
        }
    }
}

@Composable
private fun PickRow(icon: ImageVector, title: String, detail: String, ticked: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ticked) Icon(Icons.Rounded.Check, "Current", tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun AlbumRow(a: Album, pinned: Boolean, ticked: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            val cover = a.cover
            if (cover == null) {
                Icon(Icons.Outlined.PhotoLibrary, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                AsyncImage(
                    model = remember(cover.path, cover.mtime) { ImageRequest.Builder(ctx).data(cover.file).size(180).build() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (pinned) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Rounded.PushPin, "Pinned", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                }
            }
            Text(
                "%,d  ·  %s".format(a.count, Store.shortPath(a.dir)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
        if (ticked) Icon(Icons.Rounded.Check, "Current", tint = MaterialTheme.colorScheme.primary)
    }
}
