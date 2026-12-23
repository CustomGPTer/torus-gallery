// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.data.Faces
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Person
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Source

/** A person's face, cut from one of their photos, in a circle. */
@Composable
fun FaceCircle(path: String, n: Int, size: Int, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val tick = Faces.tick
    val bytes by produceState<ByteArray?>(null, path, n, tick) {
        value = withContext(Dispatchers.IO) { Faces.thumb(ctx, path, n) }
    }
    Box(
        modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val b = bytes
        if (b != null) AsyncImage(model = b, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(Icons.Outlined.Face, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size((size / 2).dp))
    }
}

/** Looks for faces while this screen is open (as well as while the phone charges). */
@Composable
private fun ScanWhileOpen(on: Boolean) {
    val ctx = LocalContext.current
    DisposableEffect(on) {
        var open = true
        if (on) {
            Thread {
                try { Faces.scan(ctx, Faces.listPhotos(ctx)) { !open } } catch (_: Throwable) {}
            }.apply { name = "faces-now"; priority = Thread.MIN_PRIORITY }.start()
        }
        onDispose { open = false }
    }
}

@Composable
fun PeopleScreen(nav: Nav) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Faces.load(ctx, force = true) } }
    var showHidden by remember { mutableStateOf(false) }
    var scanNow by remember { mutableStateOf(false) }
    ScanWhileOpen(scanNow)
    val photos = uk.jj.torusgallery.data.Library.all
    val known = Faces.people
    val all = remember(known, photos) { Faces.shown(photos.mapTo(HashSet(photos.size * 2)) { it.path }, known) }
    val shown = remember(all, showHidden) { all.filter { it.hidden == showHidden } }
    val hiddenCount = all.count { it.hidden }
    var menu by remember { mutableStateOf(false) }

    Page(
        title = if (showHidden) "Hidden people" else "People",
        nav = nav,
        actions = {
            if (Prefs.faces) {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(if (showHidden) "Show people" else "Hidden people ($hiddenCount)") },
                        onClick = { menu = false; showHidden = !showHidden },
                    )
                }
            }
        },
    ) { pad ->
        if (!Prefs.faces) {
            CenteredPage(pad) {
                BigIcon(Icons.Outlined.Face)
                Spacer(Modifier.height(20.dp))
                Text("Faces are switched off", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Torus Gallery can find the faces in your photos and group them into people, on the phone, while it " +
                        "charges. Nothing is uploaded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = { Prefs.updateFaces(true); uk.jj.torusgallery.FaceJob.schedule(ctx) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text("Switch on faces")
                }
            }
            return@Page
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "status", span = { GridItemSpan(maxLineSpan) }) { ScanStatus(scanNow) { scanNow = true } }
            if (shown.isEmpty()) {
                item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        if (showHidden) "Nobody is hidden." else
                            "Nobody yet. A person appears here once their face has been found in three or more photos.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            items(shown, key = { it.id }) { p ->
                Column(
                    Modifier.clip(RoundedCornerShape(16.dp)).clickable { nav.push(Screen.PersonView(p.id)) }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    FaceCircle(p.coverPath, p.coverN, 92)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        p.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (p.name.isBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(plural(p.count, "photo"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ScanStatus(scanning: Boolean, onScan: () -> Unit) {
    val running = Faces.running
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            if (running && Faces.total > 0) {
                Text("Finding faces… ${"%,d".format(Faces.done)} of ${"%,d".format(Faces.total)} photos", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { Faces.done / Faces.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text(
                    if (scanning) "Keep this screen open, or leave the phone charging: it carries on then by itself."
                    else "Running while the phone charges.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "${"%,d".format(Faces.scannedCount)} photos looked at for faces",
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "New photos are looked at while the phone charges. Everything is worked out on the phone; nothing is uploaded.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!scanning) {
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = onScan) { Text("Look for faces now") }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonScreen(nav: Nav, id: Long) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ops = LocalOps.current
    val all = Library.all
    val known = Faces.people
    val onShow = remember(known, all) { Faces.shown(all.mapTo(HashSet(all.size * 2)) { it.path }, known) }
    val person = onShow.firstOrNull { it.id == id }
    val items = remember(person, all) { if (person == null) emptyList() else all.filter { it.path in person.paths } }
    val selection = remember { Selection() }
    var naming by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    /** Someone else already has the name just typed: whether the two are one person is asked, never assumed. */
    var sameName by remember { mutableStateOf<Person?>(null) }
    var menu by remember { mutableStateOf(false) }
    BackHandler(enabled = selection.active) { selection.clear() }
    // Joined to someone else, or every face forgotten: there is nothing left to show here.
    LaunchedEffect(person == null) { if (person == null && (Faces.people.isNotEmpty() || Faces.loaded)) nav.back() }
    if (person == null) return

    Scaffold(
        topBar = {
            if (selection.active) {
                TopAppBar(
                    title = { Text("%,d selected".format(selection.count)) },
                    navigationIcon = { IconButton(onClick = { selection.clear() }) { Icon(Icons.Rounded.Close, "Cancel selection") } },
                    actions = {
                        TextButton(onClick = {
                            val paths = selection.paths.toList()
                            selection.clear()
                            scope.launch {
                                withContext(Dispatchers.IO) { Faces.notThisPerson(ctx, id, paths) }
                                ops.say("${plural(paths.size)} taken out of ${person.name.ifBlank { "this person" }}.")
                            }
                        }) {
                            Icon(Icons.Outlined.PersonOff, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Not ${person.name.ifBlank { "this person" }}")
                        }
                        if (selection.count == 1) {
                            TextButton(onClick = {
                                val p = selection.paths.first()
                                selection.clear()
                                scope.launch { withContext(Dispatchers.IO) { Faces.setCover(ctx, id, p) } }
                            }) { Text("Use as picture") }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            } else {
                TopAppBar(
                    title = { Text(person.name.ifBlank { "Not named yet" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    actions = {
                        IconButton(onClick = { naming = true }) { Icon(Icons.Outlined.Edit, "Name") }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Same person as…") }, onClick = { menu = false; merging = true })
                            DropdownMenuItem(
                                text = { Text(if (person.hidden) "Show this person" else "Hide this person") },
                                onClick = {
                                    menu = false
                                    scope.launch { withContext(Dispatchers.IO) { Faces.setHidden(ctx, id, !person.hidden) } }
                                    if (!person.hidden) nav.back()
                                },
                            )
                        }
                    },
                )
            }
        },
    ) { pad ->
        MediaGrid(
            items = items,
            grouped = true,
            selection = selection,
            onOpen = { nav.push(Screen.Viewer(Source.Paths(items.map { m -> m.path }, person.name.ifBlank { "Not named yet" }), it.path)) },
            contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp),
            lead = {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    FaceCircle(person.coverPath, person.coverN, 72)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(person.label, style = MaterialTheme.typography.titleLarge,
                            color = if (person.name.isBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.clickable { naming = true })
                        Text(plural(person.count, "photo"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "Hold a photo to say it is not them.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        )
    }

    if (naming) {
        TextPrompt(
            title = if (person.name.isBlank()) "Who is this?" else "Change the name",
            initial = person.name,
            label = "Name",
            confirmLabel = "Save",
            onDismiss = { naming = false },
            onSubmit = { typed ->
                val name = typed.trim()
                if (name.isEmpty()) "Type a name." else {
                    val same = onShow.firstOrNull { it.id != id && it.name.equals(name, ignoreCase = true) }
                    if (same != null) sameName = same
                    else withContext(Dispatchers.IO) { Faces.rename(ctx, id, name) }
                    null
                }
            },
        )
    }

    sameName?.let { o ->
        AlertDialog(
            onDismissRequest = { sameName = null },
            title = { Text("There is already a ${o.name}") },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        FaceCircle(person.coverPath, person.coverN, 84)
                        FaceCircle(o.coverPath, o.coverN, 84)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("Are these two the same person? Putting them together cannot be undone. If they are two people with one name, use a surname or a nickname for one of them.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    sameName = null
                    scope.launch {
                        withContext(Dispatchers.IO) { Faces.merge(ctx, id, o.id) }
                        ops.say("Put together with the ${o.name} already here.")
                        nav.replaceTop(Screen.PersonView(o.id))
                    }
                }) { Text("Same person") }
            },
            dismissButton = { TextButton(onClick = { sameName = null; naming = true }) { Text("Two people") } },
        )
    }

    if (merging) {
        AlertDialog(
            onDismissRequest = { merging = false },
            title = { Text("Same person as…") },
            text = {
                val others = onShow.filter { it.id != id }
                if (others.isEmpty()) Text("Nobody else has been found yet.")
                else LazyColumn(Modifier.height(380.dp)) {
                    items(others, key = { it.id }) { o ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                merging = false
                                scope.launch {
                                    withContext(Dispatchers.IO) { Faces.merge(ctx, id, o.id) }
                                    nav.replaceTop(Screen.PersonView(o.id))
                                }
                            }.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FaceCircle(o.coverPath, o.coverN, 44)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(o.label, style = MaterialTheme.typography.bodyLarge)
                                Text(plural(o.count, "photo"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { merging = false }) { Text("Cancel") } },
        )
    }
}

/** The People card's faces on the Albums tab: the first few people, named first. */
@Composable
fun PeopleRowCard(people: List<Person>, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(start = 10.dp, end = 18.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
                for (p in people.take(3)) FaceCircle(p.coverPath, p.coverN, 36)
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("People", style = MaterialTheme.typography.labelLarge)
                Text("%,d".format(people.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
