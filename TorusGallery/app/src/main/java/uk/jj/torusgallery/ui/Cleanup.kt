// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Timeline
import uk.jj.torusgallery.data.Cleanup
import uk.jj.torusgallery.data.Indexer
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.MediaItem
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Source
import uk.jj.torusgallery.data.Store

private fun kindIcon(k: Cleanup.Kind): ImageVector = when (k) {
    Cleanup.Kind.DUPLICATES -> Icons.Outlined.ContentCopy
    Cleanup.Kind.SIMILAR -> Icons.Outlined.PhotoLibrary
    Cleanup.Kind.BLURRY -> Icons.Outlined.BlurOn
    Cleanup.Kind.BIG_VIDEOS -> Icons.Outlined.Movie
    Cleanup.Kind.SCREENSHOTS -> Icons.Outlined.Smartphone
}

/** A line saying how far the look through the photos has got. Nothing once it is finished. */
@Composable
fun IndexProgress(modifier: Modifier = Modifier, what: String) {
    if (!Indexer.running || Indexer.total == 0) return
    Column(modifier.fillMaxWidth()) {
        Text(
            "$what  ${"%,d".format(Indexer.done)} of ${"%,d".format(Indexer.total)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { Indexer.done.toFloat() / Indexer.total.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
        )
    }
}

/** The Clean-up page: what could be cleared, and how much room it would give back. */
@Composable
fun CleanupScreen(nav: Nav) {
    val ctx = LocalContext.current
    val all = Library.all
    // Look-alikes and blurry photos fill in as the photos are looked at.
    val looked = Indexer.rev / 8 + (if (Indexer.running) 0 else 1_000_000)
    val running = Indexer.running
    val found by produceState<Map<Cleanup.Kind, Cleanup.Found>?>(null, all, looked, running) {
        value = withContext(Dispatchers.Default) { Cleanup.Kind.entries.associateWith { Cleanup.find(it, all) } }
    }
    var binBytes by remember { mutableStateOf(-1L) }
    val tick = Prefs.changeTick
    LaunchedEffect(tick, all) { binBytes = withContext(Dispatchers.IO) { Store.binBytes(ctx) } }

    Page("Clean up", nav) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Text(
                "Torus Gallery finds what is probably not worth keeping. Nothing is deleted until you choose it, and " +
                    "everything you delete waits in the bin for ${Store.BIN_DAYS} days.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            IndexProgress(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), "Looking through your photos…")
            val f = found
            if (f == null) {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp) }
            } else {
                for (kind in Cleanup.Kind.entries) {
                    val r = f[kind] ?: continue
                    val none = r.count == 0
                    SettingRow(
                        title = kind.title,
                        detail = if (none) "None found." else "${plural(r.count)}  ·  ${Timeline.sizeText(r.bytes)}\n${kind.detail}",
                        icon = kindIcon(kind),
                        enabled = !none,
                        onClick = { nav.push(Screen.CleanupKind(kind)) },
                        trailing = { if (!none) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    )
                }
            }
            SectionTitle("Bin")
            SettingRow(
                title = "Open the bin",
                detail = if (binBytes > 0) Timeline.sizeText(binBytes) + " waiting in it. Emptying the bin is what frees the space."
                else "The bin is empty.",
                icon = Icons.Outlined.Delete,
                onClick = { nav.push(Screen.Bin) },
            )
        }
    }
}

/** One square with a tick to choose it and a corner button to look at it properly. */
@Composable
private fun PickCell(item: MediaItem, picked: Boolean, badge: String?, caption: String?, modifier: Modifier, onToggle: () -> Unit, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onToggle),
        ) {
            AsyncImage(
                model = remember(item.path, item.mtime) { ImageRequest.Builder(ctx).data(item.file).size(320).allowRgb565(true).build() },
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (picked) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
            Box(
                Modifier.align(Alignment.TopStart).padding(6.dp).size(24.dp)
                    .background(if (picked) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.35f), CircleShape)
                    .border(1.5.dp, if (picked) MaterialTheme.colorScheme.primary else Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (picked) Icon(Icons.Rounded.Check, "Chosen", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
            }
            Box(
                Modifier.align(Alignment.TopEnd).padding(4.dp).size(30.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)).clickable(onClick = onOpen),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.OpenInFull, "Look at ${item.name}", tint = Color.White, modifier = Modifier.size(15.dp)) }
            if (badge != null) {
                Text(
                    badge,
                    color = MintInk,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).background(Mint, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        if (caption != null) {
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp, start = 2.dp),
            )
        }
    }
}

/** One kind of clean-up: tick what should go, then send it to the bin. */
@Composable
fun CleanupKindScreen(kind: Cleanup.Kind, nav: Nav, keep: Screen.CleanupKind = remember { Screen.CleanupKind(kind) }) {
    val ops = LocalOps.current
    val all = Library.all
    val looked = Indexer.rev / 8 + (if (Indexer.running) 0 else 1_000_000)
    val found by produceState<Cleanup.Found?>(null, all, looked) {
        value = withContext(Dispatchers.Default) { Cleanup.find(kind, all) }
    }
    var picked by keep::picked
    var touched by keep::touched
    val f = found
    val grouped = f != null && f.groups.isNotEmpty()
    val pool = remember(f) { if (f == null) emptyList() else if (f.groups.isNotEmpty()) f.groups.flatMap { it.items } else f.loose }
    // In sets, everything but the one to keep starts off ticked. Loose lists start with nothing ticked.
    LaunchedEffect(f) {
        if (f == null) return@LaunchedEffect
        val here = pool.mapTo(HashSet()) { it.path }
        val next = if (!touched && f.groups.isNotEmpty()) f.spare.mapTo(HashSet()) { it.path } else picked.filterTo(HashSet()) { it in here }
        // One of every set always stays.
        for (g in f.groups) if (g.items.all { it.path in next }) next.remove(g.items.first().path)
        picked = next
    }
    fun toggle(p: String) {
        val set = f?.groups?.firstOrNull { g -> g.items.any { it.path == p } }
        if (set != null && p !in picked && set.items.all { it.path == p || it.path in picked }) {
            ops.say("One of each set has to stay. Untick another one first.")
            return
        }
        touched = true
        picked = if (p in picked) picked - p else picked + p
    }
    fun open(m: MediaItem, among: List<MediaItem>) = nav.push(Screen.Viewer(Source.Paths(among.map { it.path }), m.path))

    val chosen = pool.filter { it.path in picked }
    Page(
        kind.title, nav,
        actions = {
            if (pool.isNotEmpty() && !grouped) {
                TextButton(onClick = {
                    touched = true
                    picked = if (chosen.size == pool.size) emptySet() else pool.mapTo(HashSet()) { it.path }
                }) { Text(if (chosen.size == pool.size) "None" else "All") }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when {
                f == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp) }
                pool.isEmpty() -> EmptyState(PaddingValues(0.dp), kindIcon(kind), "Nothing to clean here", "Torus Gallery found none of these.")
                else -> {
                    Text(
                        when (kind) {
                            Cleanup.Kind.DUPLICATES -> "Each row is one photo saved more than once. The oldest copy is kept; the ticked ones go."
                            Cleanup.Kind.SIMILAR -> "Each row is one moment. The best shot (sharpest, with open eyes and smiles where there are faces) is kept; the ticked ones go. Untick any you want."
                            Cleanup.Kind.BLURRY -> "These look soft, but a soft photo can still be a good one. Tick only the ones you want gone."
                            Cleanup.Kind.BIG_VIDEOS -> "Your largest videos. Tick the ones you no longer need."
                            Cleanup.Kind.SCREENSHOTS -> "Screenshots over ${Cleanup.OLD_DAYS} days old. Tick the ones you no longer need."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    if (grouped) {
                        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(f.groups, key = { it.items.first().path }) { g ->
                                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(g.items, key = { it.path }) { m ->
                                        PickCell(
                                            item = m,
                                            picked = m.path in picked,
                                            badge = when {
                                                m.path in picked -> null
                                                m === g.items.first() && kind == Cleanup.Kind.SIMILAR -> "Best"
                                                m === g.items.first { it.path !in picked } -> "Keep"
                                                else -> null
                                            },
                                            caption = if (kind == Cleanup.Kind.DUPLICATES) m.album else Timeline.sizeText(m.size),
                                            modifier = Modifier.width(118.dp),
                                            onToggle = { toggle(m.path) },
                                            onOpen = { open(m, g.items) },
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            items(pool, key = { it.path }) { m ->
                                PickCell(
                                    item = m,
                                    picked = m.path in picked,
                                    badge = null,
                                    caption = Timeline.sizeText(m.size) + (if (m.isVideo && m.duration > 0) "  ·  " + Timeline.duration(m.duration) else ""),
                                    modifier = Modifier,
                                    onToggle = { toggle(m.path) },
                                    onOpen = { open(m, pool) },
                                )
                            }
                        }
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = chosen.isNotEmpty(),
                            onClick = {
                                // A file that has changed since it was looked at may no longer be what the list says, so it is left alone.
                                val same = chosen.filter { it.file.length() == it.size && it.file.lastModified() / 1000 == it.mtime }
                                if (same.size < chosen.size) ops.say("${plural(chosen.size - same.size)} changed since the list was made and ${if (chosen.size - same.size == 1) "was" else "were"} left alone.")
                                ops.delete(same.map { it.file })
                                picked = emptySet()
                                touched = false
                            },
                            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp).height(52.dp),
                        ) {
                            Text(
                                if (chosen.isEmpty()) "Nothing ticked"
                                else "Move ${plural(chosen.size)} to the bin  ·  ${Timeline.sizeText(chosen.sumOf { it.size })}"
                            )
                        }
                    }
                }
            }
        }
    }
}
