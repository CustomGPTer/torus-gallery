// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.data.BurstList
import uk.jj.torusgallery.data.Cleanup
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.MediaItem
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Source
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "Burst, 17 Dec 2026, 14:32", the name a burst goes by. */
fun burstTitle(b: List<MediaItem>): String =
    "Burst, " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.UK).format(Date(b.first().time))

/**
 * Burst shots: each run shown as a strip, the best one marked (sharpest, eyes open, smiling). "Keep the
 * best" puts the rest in the bin, where they wait for 30 days.
 */
@Composable
fun BurstsScreen(nav: Nav) {
    val ops = LocalOps.current
    val all = Library.all
    val tick = Prefs.changeTick
    val bursts by produceState<List<List<MediaItem>>?>(null, all, tick) {
        value = withContext(Dispatchers.Default) { BurstList.find(all) }
    }
    Page("Bursts", nav) { pad ->
        val list = bursts
        when {
            list == null -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp) }
            list.isEmpty() -> Text(
                "No burst shots. A burst is three or more photos taken in a quick run, with the shutter held down.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(pad).padding(24.dp),
            )
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list, key = { it.first().path }) { b -> BurstCard(b, nav, ops) }
            }
        }
    }
}

@Composable
private fun BurstCard(burst: List<MediaItem>, nav: Nav, ops: PhotoOps) {
    val ctx = LocalContext.current
    val rev = uk.jj.torusgallery.data.Indexer.rev
    val faces = uk.jj.torusgallery.data.Faces.tick
    val best = remember(burst, rev, faces) { Cleanup.bestOf(burst) }
    val title = burstTitle(burst)
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(title.removePrefix("Burst, "), style = MaterialTheme.typography.titleSmall)
            Text(plural(burst.size, "shot") + "  ·  " + burst.first().album, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(burst, key = { it.path }) { m ->
                    Box(Modifier.size(76.dp).clip(RoundedCornerShape(10.dp)).clickable {
                        nav.push(Screen.Viewer(Source.Paths(burst.map { it.path }, title), m.path))
                    }) {
                        AsyncImage(
                            model = remember(m.path) { ImageRequest.Builder(ctx).data(m.file).size(240).build() },
                            contentDescription = m.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        )
                        if (m.path == best?.path) {
                            Text(
                                "Best",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(
                    enabled = best != null,
                    onClick = { best?.let { b -> ops.delete(burst.filter { it.path != b.path }.map { it.file }) } },
                ) { Text(if (best != null) "Keep the best" else "Not compared yet") }
                OutlinedButton(onClick = { nav.push(Screen.AlbumView(Source.Paths(burst.map { it.path }, title))) }) { Text("Open") }
            }
        }
    }
}
