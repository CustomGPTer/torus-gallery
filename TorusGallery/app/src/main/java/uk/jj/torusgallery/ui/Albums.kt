// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.Album
import uk.jj.torusgallery.data.Favs
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Scanner
import uk.jj.torusgallery.data.Smart
import uk.jj.torusgallery.data.Source
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.session.SessionBus
import uk.jj.torusgallery.session.SessionService
import java.io.File

/** One album: a folder on the phone, or one of the albums Torus Gallery puts together itself. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumScreen(source: Source, nav: Nav) {
    val ctx = LocalContext.current
    val ops = LocalOps.current
    val jobs = rememberAlbumJobs(nav)
    val selection = remember { Selection() }
    val dir = (source as? Source.Dir)?.dir
    val smart = (source as? Source.Auto)?.smart
    val all = Library.all
    val sort = Prefs.itemSort
    val favs = Favs.count
    val read = if (smart == Smart.MOTION || smart == Smart.LOCATED) Scanner.rev else 0
    val tag = (source as? Source.Tag)?.tag
    val metaTick = if (tag != null || smart == Smart.STARRED) uk.jj.torusgallery.data.Meta.tick else 0
    val looked = if (smart == Smart.SELFIES) uk.jj.torusgallery.data.Indexer.rev else 0
    val day = if (smart == Smart.ON_THIS_DAY) rememberDay() else 0L
    val items = remember(source, all, sort, favs, read, metaTick, looked, day) { Library.items(source) }
    val albums = Library.albums
    val children = remember(dir, albums) { if (dir == null) emptyList() else Store.childAlbums(dir, albums) }
    val session by SessionBus.state.collectAsState()

    BackHandler(enabled = selection.active) { selection.clear() }

    // A renamed album is followed to its new name; a deleted one closes.
    LaunchedEffect(jobs.renamedTo) {
        val to = jobs.renamedTo ?: return@LaunchedEffect
        jobs.renamedTo = null
        nav.replaceTop(Screen.AlbumView(Source.Dir(to)))
    }
    LaunchedEffect(dir, all) {
        if (dir != null && Library.loaded && items.isEmpty() && !File(dir).isDirectory) nav.back()
    }

    val title = when {
        dir != null -> Naming.leaf(dir)
        smart != null -> smart.title
        tag != null -> "#$tag"
        source is Source.Paths && source.title.isNotEmpty() -> source.title
        else -> "Album"
    }
    val grouped = when {
        smart == Smart.LARGE || smart == Smart.RECENT -> false
        dir != null -> sort == Prefs.ITEMS_NEWEST || sort == Prefs.ITEMS_OLDEST
        else -> true
    }

    var menu by remember { mutableStateOf(false) }
    var sortAsk by remember { mutableStateOf(false) }
    var newInside by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            if (selection.active) {
                SelectionBar(selection, items)
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                plural(items.size) + (if (dir != null) "  ·  " + Store.shortPath(dir) else ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    },
                    navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    actions = {
                        val photos = remember(items) { items.filter { !it.isVideo && Slides.canShow(it.path) } }
                        if (photos.size > 1) {
                            IconButton(onClick = { nav.push(Screen.Slideshow(photos.map { it.path })) }) { Icon(Icons.Outlined.Slideshow, "Slideshow") }
                        }
                        if (dir != null) {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            val pinned = dir in Prefs.pinned
                            val cleans = dir in Prefs.cleanAlbums
                            val system = Store.isSystemFolder(dir)
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Sort by") }, onClick = { menu = false; sortAsk = true })
                                DropdownMenuItem(
                                    text = { Text(if (pinned) "Unpin" else "Pin to the top") },
                                    onClick = { menu = false; Prefs.setPinned(dir, !pinned) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Clean shots taken into this album") },
                                    trailingIcon = { if (cleans || Prefs.cleanShots) Icon(Icons.Rounded.Check, "On") },
                                    enabled = !Prefs.cleanShots,
                                    onClick = {
                                        menu = false
                                        Prefs.setCleanAlbum(dir, !cleans)
                                        ops.say(
                                            if (!cleans) "On. Shots you take into ${Naming.leaf(dir)} will have their hidden information taken out."
                                            else "Off. Shots you take into ${Naming.leaf(dir)} keep their hidden information."
                                        )
                                    },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("New folder inside") }, onClick = { menu = false; newInside = true })
                                if (!system) DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; jobs.rename = dir })
                                DropdownMenuItem(
                                    text = { Text("Hide from Torus Gallery") },
                                    onClick = { menu = false; jobs.hide(dir); nav.back() },
                                )
                                if (!system) {
                                    DropdownMenuItem(
                                        text = { Text("Delete album", color = MaterialTheme.colorScheme.error) },
                                        onClick = {
                                            menu = false
                                            jobs.delete = Library.album(dir) ?: Album(dir, Naming.leaf(dir), 0, 0, null, 0L, 0L)
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (dir != null && !selection.active) {
                ShootButton("Shoot into this album") { shootInto(ops, ctx, dir) }
            }
        },
    ) { pad ->
        val shootingHere = (session.active || session.finishing) && session.folderRel == dir
        val lead: (@Composable () -> Unit)? = if (children.isNotEmpty() || shootingHere) {
            {
                Column {
                    if (shootingHere) SessionBanner(session.folderRel, session.detected, session.finishing) { SessionService.stop(ctx) }
                    if (children.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(children, key = { it.dir }) { c ->
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.clip(RoundedCornerShape(50))
                                        .clickable { nav.push(Screen.AlbumView(Source.Dir(c.dir))) },
                                ) {
                                    Row(Modifier.padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(c.name, style = MaterialTheme.typography.labelLarge)
                                        Spacer(Modifier.width(8.dp))
                                        Text("%,d".format(c.count), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else null

        if (items.isEmpty() && lead == null) {
            EmptyState(
                pad = pad,
                icon = Icons.Outlined.PhotoLibrary,
                title = if (dir != null) "This album is empty" else "Nothing here yet",
                body = if (dir != null) "Tap the camera button to shoot straight into it, or move photos here from another album."
                else "Photos appear here by themselves as they are added to the phone.",
            )
        } else {
            MediaGrid(
                items = items,
                grouped = grouped,
                selection = selection,
                onOpen = { nav.push(Screen.Viewer(source, it.path)) },
                contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 88.dp),
                lead = lead,
            )
        }
    }

    if (sortAsk) {
        ChoiceDialog(
            title = "Sort this album by",
            options = listOf(
                Choice(Prefs.ITEMS_NEWEST, "Newest first"),
                Choice(Prefs.ITEMS_OLDEST, "Oldest first"),
                Choice(Prefs.ITEMS_NAME, "Name"),
                Choice(Prefs.ITEMS_SIZE, "Size", "The biggest files come first."),
            ),
            selected = Prefs.itemSort,
            onDismiss = { sortAsk = false },
            onPick = { Prefs.updateItemSort(it) },
        )
    }
    if (newInside && dir != null) {
        TextPrompt(
            title = "New folder in ${Naming.leaf(dir)}",
            initial = "",
            label = "Folder name",
            confirmLabel = "Create",
            onDismiss = { newInside = false },
            onSubmit = { typed ->
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Store.createAlbum(File(dir), typed) }
                val made = r.getOrNull()
                if (made != null) {
                    nav.push(Screen.AlbumView(Source.Dir(made.path)))
                    null
                } else r.exceptionOrNull()?.message ?: "That name could not be used."
            },
        )
    }
    AlbumJobsHost(jobs)
}
