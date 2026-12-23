// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Gif
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MotionPhotosOn
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.BurstMode
import androidx.compose.material.icons.outlined.RawOn
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.Shoot
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.Album
import uk.jj.torusgallery.data.Favs
import uk.jj.torusgallery.data.Filter
import uk.jj.torusgallery.data.Indexer
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Meta
import uk.jj.torusgallery.data.MediaItem
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Scanner
import uk.jj.torusgallery.data.Smart
import uk.jj.torusgallery.data.Source
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.session.SessionBus
import uk.jj.torusgallery.session.SessionService
import java.io.File

private const val TAB_SEARCH = "search"

fun smartIcon(s: Smart): ImageVector = when (s) {
    Smart.ON_THIS_DAY -> Icons.Outlined.History
    Smart.FAVOURITES -> Icons.Rounded.Favorite
    Smart.STARRED -> Icons.Rounded.Star
    Smart.SELFIES -> Icons.Outlined.Face
    Smart.RECENT -> Icons.Outlined.Schedule
    Smart.VIDEOS -> Icons.Outlined.Videocam
    Smart.SCREENSHOTS -> Icons.Outlined.Smartphone
    Smart.RECORDINGS -> Icons.Outlined.Smartphone
    Smart.DOWNLOADS -> Icons.Outlined.Download
    Smart.MOTION -> Icons.Outlined.MotionPhotosOn
    Smart.LOCATED -> Icons.Outlined.Place
    Smart.GIFS -> Icons.Outlined.Gif
    Smart.RAW -> Icons.Outlined.RawOn
    Smart.LARGE -> Icons.Outlined.Storage
}

/** Asks which album to shoot into, then opens the phone's camera. */
fun askShoot(ops: PhotoOps, ctx: android.content.Context) {
    val camera = Store.cameraDir.path
    // Without Usage access a session cannot tell when the camera closes; say so here, where it matters.
    val tip = if (uk.jj.torusgallery.session.Perms.usage(ctx)) "" else
        " Until Usage access is switched on (Settings > Camera > Permissions), they are filed when you come back to Torus Gallery."
    ops.pick = PickRequest(
        title = "Shoot into",
        detail = "The phone's own camera opens. When you close it, the shots are in the album you pick here.$tip",
        withCamera = true,
        current = Prefs.lastShootDir.ifEmpty { camera },
        onPick = { dir -> shootInto(ops, ctx, dir.path) },
    )
}

fun shootInto(ops: PhotoOps, ctx: android.content.Context, dir: String) {
    val problem = Shoot.begin(ctx, dir)
    if (problem != null) ops.say(problem)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(nav: Nav) {
    val ctx = LocalContext.current
    val ops = LocalOps.current
    var tab by HomeTabs.state
    val selection = remember { Selection() }
    val all = Library.all
    var query by rememberSaveable { mutableStateOf("") }
    var filterNames by rememberSaveable { mutableStateOf(listOf<String>()) }
    val filters = remember(filterNames) { filterNames.mapNotNull { n -> Filter.entries.firstOrNull { it.name == n } }.toSet() }
    val searchSource = remember(query, filters) { Source.Search(query, filters) }

    LaunchedEffect(tab) { if (tab != TAB_PRIVATE) PrivateUi.selected = emptySet() }
    BackHandler(enabled = selection.active) { selection.clear() }
    BackHandler(enabled = !selection.active && tab == TAB_SEARCH && (query.isNotEmpty() || filters.isNotEmpty())) {
        query = ""
        filterNames = emptyList()
    }

    Scaffold(
        topBar = {
            if (tab == TAB_PRIVATE) {
                PrivateTopBar(nav)
            } else if (selection.active) {
                SelectionBar(selection, if (tab == TAB_SEARCH) Library.items(searchSource) else all)
            } else if (tab != TAB_SEARCH) {
                var menu by remember { mutableStateOf(false) }
                var sortAsk by remember { mutableStateOf(false) }
                var naming by remember { mutableStateOf(false) }
                TopAppBar(
                    title = {
                        Column {
                            Text("Torus Gallery", style = MaterialTheme.typography.titleLarge)
                            if (Library.loaded) {
                                val videos = remember(all) { all.count { it.isVideo } }
                                Text(
                                    if (tab == Prefs.TAB_ALBUMS) plural(Library.albums.size, "album")
                                    else plural(all.size - videos, "photo") + (if (videos > 0) "  ·  " + plural(videos, "video") else ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    actions = {
                        if (tab == Prefs.TAB_ALBUMS) {
                            IconButton(onClick = { naming = true }) { Icon(Icons.Outlined.CreateNewFolder, "New album") }
                            IconButton(onClick = { sortAsk = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort albums") }
                        }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Places") },
                                leadingIcon = { Icon(Icons.Outlined.Place, null) },
                                onClick = { menu = false; nav.push(Screen.Places) },
                            )
                            DropdownMenuItem(
                                text = { Text("Clean up") },
                                leadingIcon = { Icon(Icons.Outlined.CleaningServices, null) },
                                onClick = { menu = false; nav.push(Screen.Cleanup) },
                            )
                            DropdownMenuItem(
                                text = { Text("Bin") },
                                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                onClick = { menu = false; nav.push(Screen.Bin) },
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                                onClick = { menu = false; nav.push(Screen.Settings) },
                            )
                        }
                    },
                )
                if (sortAsk) {
                    ChoiceDialog(
                        title = "Sort albums by",
                        options = listOf(
                            Choice(Prefs.SORT_NEWEST, "Newest photo", "The album you last added to comes first."),
                            Choice(Prefs.SORT_NAME, "Name", "A to Z."),
                            Choice(Prefs.SORT_COUNT, "Size", "The album with the most in it comes first."),
                        ),
                        selected = Prefs.albumSort,
                        onDismiss = { sortAsk = false },
                        onPick = { Prefs.updateAlbumSort(it) },
                    )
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
                                nav.push(Screen.AlbumView(Source.Dir(dir.path)))
                                null
                            } else r.exceptionOrNull()?.message ?: "That name could not be used."
                        },
                    )
                }
            }
        },
        bottomBar = {
            if (!selection.active && !(tab == TAB_PRIVATE && PrivateUi.selected.isNotEmpty())) {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == Prefs.TAB_PHOTOS,
                        onClick = { tab = Prefs.TAB_PHOTOS },
                        icon = { Icon(Icons.Rounded.Photo, null) },
                        label = { Text("Photos") },
                    )
                    NavigationBarItem(
                        selected = tab == Prefs.TAB_ALBUMS,
                        onClick = { tab = Prefs.TAB_ALBUMS },
                        icon = { Icon(Icons.Rounded.Collections, null) },
                        label = { Text("Albums") },
                    )
                    NavigationBarItem(
                        selected = tab == TAB_PRIVATE,
                        onClick = { tab = TAB_PRIVATE },
                        icon = { Icon(Icons.Rounded.Lock, null) },
                        label = { Text("Private") },
                    )
                    NavigationBarItem(
                        selected = tab == TAB_SEARCH,
                        onClick = { tab = TAB_SEARCH },
                        icon = { Icon(Icons.Rounded.Search, null) },
                        label = { Text("Search") },
                    )
                }
            }
        },
        floatingActionButton = {
            if (!selection.active && tab != TAB_SEARCH && tab != TAB_PRIVATE) {
                ShootButton("Shoot") { askShoot(ops, ctx) }
            }
        },
    ) { pad ->
        when (tab) {
            TAB_PRIVATE -> PrivateTab(nav, pad)
            Prefs.TAB_ALBUMS -> AlbumsTab(nav, pad)
            TAB_SEARCH -> SearchTab(
                nav = nav, pad = pad, selection = selection,
                query = query, onQuery = { query = it },
                filters = filters,
                onFilter = { f -> filterNames = if (f.name in filterNames) filterNames - f.name else filterNames + f.name },
                source = searchSource,
            )
            else -> PhotosTab(nav, pad, selection)
        }
    }
}

/** The phone would not hand over its list of photos. Nothing is wrong with the photos themselves. */
@Composable
private fun CannotRead(pad: PaddingValues) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(pad).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Your photos could not be listed", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "The phone's own index of photos did not answer. They have not been touched. Try again in a moment.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        androidx.compose.material3.Button(onClick = { Library.refresh(ctx, quick = true) }) { Text("Try again") }
    }
}

@Composable
private fun PhotosTab(nav: Nav, pad: PaddingValues, selection: Selection) {
    val ctx = LocalContext.current
    val all = Library.all
    val session by SessionBus.state.collectAsState()
    if (!Library.loaded) {
        if (Library.trouble) CannotRead(pad) else Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 3.dp)
        }
        return
    }
    if (all.isEmpty() && Library.trouble) {
        CannotRead(pad)
        return
    }
    if (all.isEmpty()) {
        EmptyState(
            pad = pad,
            icon = Icons.Outlined.PhotoLibrary,
            title = "No photos yet",
            body = "Photos and videos on this phone appear here by themselves. Tap the camera button to take the first one.",
        )
        return
    }
    val today = rememberDay()
    val memories by produceState(emptyList<MediaItem>(), today, all) {
        value = withContext(Dispatchers.Default) {
            val now = System.currentTimeMillis()
            all.filter { !it.isVideo && uk.jj.torusgallery.data.OnThisDay.test(it.time, now) }
        }
    }
    val sessionOn = session.active || session.finishing
    MediaGrid(
        items = all,
        grouped = true,
        selection = selection,
        onOpen = { nav.push(Screen.Viewer(Source.All, it.path)) },
        contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 88.dp),
        lead = if (sessionOn || memories.isNotEmpty()) {
            {
                Column {
                    if (sessionOn) SessionBanner(session.folderRel, session.detected, session.finishing) { SessionService.stop(ctx) }
                    if (memories.isNotEmpty() && !selection.active) OnThisDayCard(memories) { nav.push(Screen.AlbumView(Source.Auto(Smart.ON_THIS_DAY))) }
                }
            }
        } else null,
    )
}

@Composable
fun EmptyState(pad: PaddingValues, icon: ImageVector, title: String, body: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(pad).padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(84.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(38.dp)) }
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** The strip shown while the camera session is running. */
@Composable
fun SessionBanner(dir: String, detected: Int, finishing: Boolean, onStop: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.PhotoCamera, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (finishing) "Finishing up" else "Shooting into ${Naming.leaf(dir).ifEmpty { "your album" }}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (detected == 0) "No shots yet" else plural(detected, "shot") + " taken",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                )
            }
            if (!finishing) TextButton(onClick = onStop) { Text("Stop") }
        }
    }
}

/** The bar shown while photos are ticked. [pool] is what "Select all" ticks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionBar(selection: Selection, pool: List<MediaItem>) {
    val ops = LocalOps.current
    var menu by remember { mutableStateOf(false) }
    val files = remember(selection.paths) { selection.paths.map { File(it) } }
    val allFav = selection.paths.isNotEmpty() && selection.paths.all { Favs.isFav(it) }
    TopAppBar(
        title = { Text("%,d selected".format(selection.count)) },
        navigationIcon = { IconButton(onClick = { selection.clear() }) { Icon(Icons.Rounded.Close, "Cancel selection") } },
        actions = {
            IconButton(onClick = { ops.share(files); selection.clear() }) { Icon(Icons.Outlined.Share, "Share") }
            IconButton(onClick = { ops.favourite(selection.paths, !allFav); selection.clear() }) {
                Icon(if (allFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (allFav) "Remove from favourites" else "Add to favourites")
            }
            IconButton(onClick = { ops.delete(files); selection.clear() }) { Icon(Icons.Outlined.Delete, "Delete") }
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Select all") }, onClick = { menu = false; selection.paths = pool.mapTo(HashSet()) { it.path } })
                DropdownMenuItem(text = { Text("Move to album") }, onClick = { menu = false; ops.move(files) { selection.clear() } })
                DropdownMenuItem(text = { Text("Copy to album") }, onClick = { menu = false; ops.copy(files) { selection.clear() } })
                DropdownMenuItem(text = { Text("Make safe") }, onClick = { menu = false; ops.makeSafe(files); selection.clear() })
                DropdownMenuItem(text = { Text("Move to Private") }, onClick = { menu = false; PrivateUi.offerFiles(files); selection.clear() })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Tags, note and stars") }, onClick = { menu = false; ops.tags(files); selection.clear() })
                DropdownMenuItem(text = { Text(if (files.size == 1) "Rename" else "Rename as a set") }, onClick = { menu = false; ops.renameMany(files); selection.clear() })
                DropdownMenuItem(text = { Text("Resize or convert") }, onClick = { menu = false; ops.convert(files); selection.clear() })
                DropdownMenuItem(text = { Text("Slideshow") }, onClick = {
                    menu = false
                    ops.slides(pool.filter { it.path in selection.paths }.map { it.path })
                    selection.clear()
                })
                DropdownMenuItem(text = { Text("Save as a zip") }, onClick = { menu = false; ops.zip(files); selection.clear() })
                DropdownMenuItem(text = { Text("Make a PDF report") }, onClick = { menu = false; ops.pdf(files); selection.clear() })
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

// ------------------------------------------------------------------ Albums

@Composable
private fun AlbumsTab(nav: Nav, pad: PaddingValues) {
    val ctx = LocalContext.current
    val all = Library.all
    val albums = Library.albums
    val sort = Prefs.albumSort
    val pinned = Prefs.pinned
    val sorted = remember(albums, sort, pinned) { Library.sortedAlbums() }
    val session by SessionBus.state.collectAsState()
    var menuFor by remember { mutableStateOf<Album?>(null) }

    // How many photos each of Torus Gallery's own albums holds. Counted off the main thread.
    val favCount = Favs.count
    val read = Scanner.rev
    val metaTick = Meta.tick
    val looked = Indexer.rev
    val day = rememberDay()
    // Tags and people are counted from the photos on show, so nothing in a hidden album or the bin gives itself away here.
    val visible = remember(all) { all.mapTo(HashSet(all.size * 2)) { it.path } }
    val tags = remember(metaTick, visible) { Meta.allTags(visible) }
    val placeTick = uk.jj.torusgallery.data.Places.tick
    val placed = remember(all, placeTick) { all.count { uk.jj.torusgallery.data.Places.of(it) != null } }
    val faceTick = uk.jj.torusgallery.data.Faces.tick
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { uk.jj.torusgallery.data.Faces.load(ctx) } }
    val people = remember(faceTick, visible) { uk.jj.torusgallery.data.Faces.let { f -> f.shown(visible, f.people.filter { !it.hidden }) } }
    val trips by produceState(emptyList<uk.jj.torusgallery.data.Trip>(), all, placeTick) {
        value = withContext(Dispatchers.Default) { uk.jj.torusgallery.data.TripList.find(all) }
    }
    val bursts by produceState(0, all) {
        value = withContext(Dispatchers.Default) { uk.jj.torusgallery.data.BurstList.find(all).size }
    }
    val smart by produceState(emptyList<Pair<Smart, Int>>(), all, favCount, read, metaTick, looked, day) {
        // Several things can finish close together: they are counted once, a moment later.
        kotlinx.coroutines.delay(150)
        value = withContext(Dispatchers.Default) {
            val now = System.currentTimeMillis() / 1000
            Smart.entries.map { s -> s to all.count { s.test(it, now) } }.filter { it.second > 0 }
        }
    }

    if (!Library.loaded) {
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp) }
        return
    }

    // Torus Gallery's own albums and the session strip arrive a moment after the list is first drawn.
    // If the list has not been scrolled yet, keep it at the very top so they are not left out of sight above it.
    val gridState = rememberLazyGridState()
    val leading = Triple(smart.isNotEmpty() || placed > 0 || people.isNotEmpty() || bursts > 0, session.active || session.finishing, tags.isNotEmpty() || trips.isNotEmpty())
    LaunchedEffect(leading) {
        if (gridState.firstVisibleItemIndex <= 2) gridState.scrollToItem(0)
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(Prefs.albumColumns),
        state = gridState,
        contentPadding = PaddingValues(
            start = 12.dp, end = 12.dp,
            top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 88.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (session.active || session.finishing) {
            item(key = "session", span = { GridItemSpan(maxLineSpan) }) {
                SessionBanner(session.folderRel, session.detected, session.finishing) { SessionService.stop(ctx) }
            }
        }
        if (smart.isNotEmpty() || placed > 0 || people.isNotEmpty() || bursts > 0) {
            item(key = "smart", span = { GridItemSpan(maxLineSpan) }) {
                // People and Bursts arrive a moment late, in front of the rest: keep the row at its start so they show.
                val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
                LaunchedEffect(people.isNotEmpty(), bursts > 0) {
                    if (rowState.firstVisibleItemIndex <= 2) rowState.scrollToItem(0)
                }
                LazyRow(state = rowState, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (people.isNotEmpty()) item(key = "people") { PeopleRowCard(people) { nav.push(Screen.People) } }
                    if (bursts > 0) item(key = "bursts") { RowCard(Icons.Outlined.BurstMode, "Bursts", bursts) { nav.push(Screen.Bursts) } }
                    if (placed > 0) item(key = "places") { RowCard(Icons.Outlined.Place, "Places", placed) { nav.push(Screen.Places) } }
                    items(smart, key = { it.first.id }) { (s, n) ->
                        SmartCard(s, n) { nav.push(Screen.AlbumView(Source.Auto(s))) }
                    }
                }
            }
        }
        if (trips.isNotEmpty()) {
            item(key = "trips", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Text("Trips", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(trips, key = { it.id }) { t ->
                            TripCard(t) { nav.push(Screen.AlbumView(Source.Paths(t.items.map { m -> m.path }, t.title))) }
                        }
                    }
                }
            }
        }
        if (tags.isNotEmpty()) {
            item(key = "tags", span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    item(key = " title") {
                        Text("Tags", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, end = 4.dp))
                    }
                    items(tags, key = { it.first }) { (tag, n) ->
                        AssistChip(onClick = { nav.push(Screen.AlbumView(Source.Tag(tag))) }, label = { Text("$tag  $n") })
                    }
                }
            }
        }
        if (sorted.isEmpty()) {
            item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "No albums yet. Albums are simply the folders on your phone that hold photos.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
        }
        items(sorted, key = { it.dir }) { a ->
            AlbumCard(
                album = a,
                pinned = a.dir in pinned,
                onClick = { nav.push(Screen.AlbumView(Source.Dir(a.dir))) },
                onLongClick = { menuFor = a },
            )
        }
    }
    // The questions belong to this screen, not to the menu, so they are still here once the menu has gone.
    val jobs = rememberAlbumJobs(nav)
    menuFor?.let { a -> AlbumMenuSheet(a, jobs, onDismiss = { menuFor = null }) }
    AlbumJobsHost(jobs)
}

@Composable
private fun SmartCard(s: Smart, count: Int, onClick: () -> Unit) = RowCard(smartIcon(s), s.title, count, onClick)

@Composable
private fun TripCard(t: uk.jj.torusgallery.data.Trip, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.width(168.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)) {
        AsyncImage(
            model = remember(t.cover.path) { ImageRequest.Builder(ctx).data(t.cover.file).size(420).build() },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Text(t.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp))
        Text(plural(t.items.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun RowCard(icon: ImageVector, title: String, count: Int, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 18.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text("%,d".format(count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumCard(album: Album, pinned: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.clip(RoundedCornerShape(18.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            val cover = album.cover
            if (cover == null) {
                Icon(Icons.Outlined.PhotoLibrary, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(40.dp))
            } else {
                AsyncImage(
                    model = remember(cover.path, cover.mtime) { ImageRequest.Builder(ctx).data(cover.file).size(560).build() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (pinned) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.PushPin, "Pinned", tint = Color.White, modifier = Modifier.size(15.dp)) }
            }
        }
        Column(Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 4.dp)) {
            Text(album.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("%,d".format(album.count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Everything that can be done to an album, opened by holding a finger on it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumMenuSheet(album: Album, jobs: AlbumJobs, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val ops = LocalOps.current
    val pinned = album.dir in Prefs.pinned
    val system = Store.isSystemFolder(album.dir)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(album.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
            Text(
                plural(album.count) + "  ·  " + Store.shortPath(album.dir),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
            )
            Spacer(Modifier.height(8.dp))
            SheetRow(if (pinned) "Unpin" else "Pin to the top") { Prefs.setPinned(album.dir, !pinned); onDismiss() }
            SheetRow("Shoot into this album") { onDismiss(); shootInto(ops, ctx, album.dir) }
            if (!system) SheetRow("Rename") { onDismiss(); jobs.rename = album.dir }
            SheetRow("Hide from Torus Gallery") { onDismiss(); jobs.hide(album.dir) }
            if (!system) SheetRow("Delete album", danger = true) { onDismiss(); jobs.delete = album }
        }
    }
}

@Composable
fun SheetRow(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge,
        color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp),
    )
}

/** Renaming, hiding and deleting an album, with the questions they ask first. */
class AlbumJobs(private val ops: PhotoOps, private val ctx: android.content.Context, val nav: Nav) {
    var rename by mutableStateOf<String?>(null)
    var delete by mutableStateOf<Album?>(null)
    /** Set when an album open on screen was renamed, so the screen can follow it. */
    var renamedTo by mutableStateOf<String?>(null)

    fun hide(dir: String) {
        Prefs.setExcluded(dir, true)
        Library.refilter()
        redrawWidgets()
        ops.say("${Naming.leaf(dir)} is hidden from Torus Gallery. Its photos have not been touched.") {
            Prefs.setExcluded(dir, false)
            Library.refilter()
            redrawWidgets()
        }
    }

    private fun redrawWidgets() {
        uk.jj.torusgallery.PhotoWidget.refresh(ctx)
        uk.jj.torusgallery.OnThisDayWidget.refresh(ctx)
    }

    /** [agreed] are the files the question was about. If the folder holds anything else by now, it is asked again. */
    fun runDelete(a: Album, agreed: List<File>) {
        ops.work("Deleting…") {
            val now = Store.albumFiles(File(a.dir))
            if (now.map { it.path }.toSet() != agreed.map { it.path }.toSet()) {
                withContext(Dispatchers.Main) { delete = a }
                ops.say("${a.name} changed while you were being asked, so nothing was deleted.")
                return@work
            }
            val binned = Store.deleteAlbum(ctx, File(a.dir), agreed)
            val left = Store.albumFiles(File(a.dir)).size
            val said = when {
                left > 0 -> "${a.name} is still there: ${plural(left)} could not be moved to the bin." + if (binned.isNotEmpty()) " ${plural(binned.size)} did go." else ""
                File(a.dir).exists() -> "${plural(binned.size)} moved to the bin. The folder ${a.name} stays, because there are other folders or files in it."
                else -> "${a.name} deleted. ${plural(binned.size)} moved to the bin."
            }
            ops.say(said, if (binned.isEmpty()) null else {
                {
                    val n = withContext(Dispatchers.IO) { Store.restore(ctx, binned) }
                    ops.say("${plural(n)} put back.")
                }
            })
        }
    }
}

@Composable
fun rememberAlbumJobs(nav: Nav): AlbumJobs {
    val ops = LocalOps.current
    val ctx = LocalContext.current
    return remember { AlbumJobs(ops, ctx.applicationContext, nav) }
}

@Composable
fun AlbumJobsHost(jobs: AlbumJobs) {
    val ctx = LocalContext.current
    jobs.rename?.let { dir ->
        TextPrompt(
            title = "Rename album",
            initial = Naming.leaf(dir),
            label = "Album name",
            confirmLabel = "Rename",
            onDismiss = { jobs.rename = null },
            onSubmit = { typed ->
                val r = withContext(Dispatchers.IO) { Store.renameAlbum(ctx, File(dir), typed) }
                val to = r.getOrNull()
                if (to != null) {
                    jobs.renamedTo = to.path
                    null
                } else r.exceptionOrNull()?.message ?: "That name could not be used."
            },
        )
    }
    jobs.delete?.let { a ->
        // What is really in the folder, not what is on show: some of it may be hidden or not yet in the phone's index.
        val files by androidx.compose.runtime.produceState<List<File>?>(null, a) { value = withContext(Dispatchers.IO) { Store.albumFiles(File(a.dir)) } }
        val inside = files ?: return@let
        ConfirmDialog(
            title = "Delete ${a.name}?",
            text = (if (inside.isEmpty()) "There are no photos or videos in it."
                else "Its ${plural(inside.size, "photo or video", "photos and videos")} ${if (inside.size == 1) "goes" else "go"} to the bin " +
                    "and can be put back for ${Store.BIN_DAYS} days.") + " Folders inside it are not touched.",
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = { jobs.delete = null },
            onConfirm = { jobs.runDelete(a, inside) },
        )
    }
}

// ------------------------------------------------------------------ Search

@Composable
private fun SearchTab(
    nav: Nav,
    pad: PaddingValues,
    selection: Selection,
    query: String,
    onQuery: (String) -> Unit,
    filters: Set<Filter>,
    onFilter: (Filter) -> Unit,
    source: Source.Search,
) {
    val focus = LocalFocusManager.current
    val all = Library.all
    val favs = Favs.count
    val needsRead = Filter.SAFE in filters || Filter.NOT_SAFE in filters || Filter.LOCATED in filters
    val read = if (needsRead) Scanner.rev else 0
    val metaTick = Meta.tick
    val looked = Indexer.rev
    val placeTick = uk.jj.torusgallery.data.Places.tick
    val faceTick = uk.jj.torusgallery.data.Faces.tick
    val policy = Prefs.policy
    // Worked out away from the screen's own thread, and given up at once when another letter is typed.
    val results by produceState(emptyList<MediaItem>(), source, all, favs, read, metaTick, looked, placeTick, faceTick, policy) {
        value = withContext(Dispatchers.Default) { Library.items(source) }
    }
    val asked = query.isNotBlank() || filters.isNotEmpty()

    Column(Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
        if (!selection.active) {
            TextField(
                value = query,
                onValueChange = onQuery,
                placeholder = { Text("Search your photos") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Rounded.Close, "Clear") }
                },
                singleLine = true,
                shape = RoundedCornerShape(50),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (f in Filter.entries) {
                    FilterChip(selected = f in filters, onClick = { onFilter(f) }, label = { Text(f.label) })
                }
            }
        } else {
            Spacer(Modifier.height(pad.calculateTopPadding()))
        }
        if (Prefs.searchInside) IndexProgress(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), "Reading your photos, so they can be searched…")
        when {
            !asked -> SearchHints(Modifier.weight(1f))
            results.isEmpty() -> EmptyState(
                pad = PaddingValues(0.dp),
                icon = Icons.Rounded.Search,
                title = "Nothing found",
                body = "Try fewer words, or a month and year such as \"nov 2025\"." +
                    (if (Indexer.running) " Torus Gallery is still reading your photos, so more will turn up as it goes." else ""),
            )
            else -> {
                Text(
                    plural(results.size, "result"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                MediaGrid(
                    items = results,
                    grouped = true,
                    selection = selection,
                    onOpen = { nav.push(Screen.Viewer(source, it.path)) },
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SearchHints(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp)) {
        Text("What you can type", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(10.dp))
        for ((what, example) in listOf(
            "Words in a photo" to "invoice   ·   a street name   ·   a number plate",
            "What a photo shows" to "dog   ·   food   ·   car   ·   beach",
            "Your own tags and notes" to "receipts   ·   plot 14",
            "Where it was taken" to "rochdale   ·   manchester   ·   spain",
            "A month or a year" to "november   ·   2025   ·   nov 2025",
            "An album's name" to "camera   ·   whatsapp   ·   holiday",
            "Part of a file's name" to "screenshot   ·   IMG_2041",
        )) {
            Text(what, style = MaterialTheme.typography.bodyLarge)
            Text(example, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))
        Text(
            "The buttons above narrow things down. \"Not safe\" shows every photo that still holds " +
                "hidden information such as where it was taken.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}


const val TAB_PRIVATE = "private"

/** Which tab the home screen shows. Kept here, not in the screen, so other screens can send the app to the Private tab. */
object HomeTabs {
    val state = mutableStateOf(Prefs.startTab)
    var tab: String
        get() = state.value
        set(v) { state.value = v }
}


/** The "On this day" card at the top of Photos: photos taken on this date in earlier years. */
@Composable
private fun OnThisDayCard(items: List<MediaItem>, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.History, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("On this day", style = MaterialTheme.typography.titleSmall)
                    Text(
                        plural(items.size, "photo") + "  ·  " + uk.jj.torusgallery.data.OnThisDay.years(items),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (m in items.take(4)) {
                    AsyncImage(
                        model = remember(m.path) { ImageRequest.Builder(ctx).data(m.file).size(300).build() },
                        contentDescription = m.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                }
                repeat((4 - items.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
