// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Geo
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.MapRender
import uk.jj.torusgallery.data.MapView
import uk.jj.torusgallery.data.MediaItem
import uk.jj.torusgallery.data.PlaceGroup
import uk.jj.torusgallery.data.Places
import uk.jj.torusgallery.data.Source
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A bunch of photos that fall on the same spot of the screen at the present zoom. */
private class Pin(val x: Float, val y: Float, val items: List<MediaItem>)

/**
 * Places: an offline map with a pin for every spot photos were taken, and
 * under it the same photos listed by town. The map and the town names are
 * inside the app; nothing is looked up online.
 */
@Composable
fun PlacesScreen(nav: Nav) {
    val ctx = LocalContext.current
    val dark = isDarkNow()
    val density = LocalDensity.current.density
    val all = Library.all
    val tick = Places.tick
    val located = remember(all, tick) { all.mapNotNull { m -> Places.of(m)?.let { m to it } } }
    val groups by produceState<List<PlaceGroup>?>(null, all, tick) {
        value = withContext(Dispatchers.Default) {
            Places.gazetteer(ctx)
            Places.groups(all)
        }
    }

    // Where the map is looking. Kept when you open a place's photos and come back.
    var cx by rememberSaveable { mutableDoubleStateOf(0.5) }
    var cy by rememberSaveable { mutableDoubleStateOf(0.42) }
    var world by rememberSaveable { mutableDoubleStateOf(0.0) }

    Page(
        "Places", nav,
        actions = {
            if (located.isNotEmpty()) {
                // Sends the map back to the view that shows every pin.
                IconButton(onClick = { world = 0.0 }) { Icon(Icons.Outlined.ZoomOutMap, "Show every place") }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (located.isEmpty()) {
                EmptyState(
                    PaddingValues(0.dp), Icons.Outlined.Place,
                    if (Places.running) "Reading where your photos were taken…" else "No photos with a location",
                    if (Places.running) "This only takes a moment."
                    else "A photo shows here when the place it was taken is stored inside it. The camera does that when " +
                        "\"Location tags\" is on in its settings. Make safe takes the location out again.",
                )
                return@Column
            }

            BoxWithConstraints(Modifier.fillMaxWidth().weight(1.15f).background(Color(if (dark) MapRender.DARK.sea else MapRender.LIGHT.sea))) {
                val w = constraints.maxWidth
                val h = constraints.maxHeight
                // As far out as it takes to see every pin, even when that leaves some sea round the edges.
                val points = remember(located) { located.map { it.second.lat to it.second.lon } }
                val minWorld = kotlin.math.min(max(w.toDouble(), h * 0.9), Geo.fit(points, w, h, 1.0, 1e12).third)
                val maxWorld = 256.0 * 8192 * density
                fun clamp() {
                    world = world.coerceIn(minWorld, maxWorld)
                    val halfW = w / 2.0 / world
                    val halfH = h / 2.0 / world
                    cx = if (halfW >= 0.5) 0.5 else cx.coerceIn(halfW, 1 - halfW)
                    cy = if (halfH >= 0.5) 0.5 else cy.coerceIn(halfH, 1 - halfH)
                }
                // First time in (or after "show every place"): frame all the pins.
                LaunchedEffect(world == 0.0, w, h) {
                    if (world == 0.0 && w > 0 && h > 0) {
                        val (fx, fy, fw) = Geo.fit(points, w, h, minWorld, 256.0 * 96 * density)
                        cx = fx
                        cy = fy
                        world = fw
                        clamp()
                    }
                }
                if (world <= 0.0) return@BoxWithConstraints
                val view = MapView(cx, cy, world, w, h)

                // The map is drawn off screen whenever the view comes to rest; while fingers move, the last drawing is stretched to follow.
                var drawn by remember { mutableStateOf<Pair<Bitmap, MapView>?>(null) }
                LaunchedEffect(cx, cy, world, w, h, dark) {
                    if (drawn != null) delay(70)
                    val v = MapView(cx, cy, world, w, h)
                    val bmp = withContext(Dispatchers.Default) { MapRender.render(ctx, v, dark, density, Places.gazetteer(ctx)) }
                    drawn = bmp to v
                }

                val cell = 52 * density
                val pins = remember(located, cx, cy, world, w, h) {
                    val buckets = HashMap<Long, ArrayList<Pair<MediaItem, Offset>>>()
                    for ((m, s) in located) {
                        val x = view.sx(Geo.x(s.lon))
                        val y = view.sy(Geo.y(s.lat))
                        if (x < -cell || y < -cell || x > w + cell || y > h + cell) continue
                        val key = (Math.floor((x / cell).toDouble()).toLong() shl 32) xor (Math.floor((y / cell).toDouble()).toLong() and 0xFFFFFFFFL)
                        buckets.getOrPut(key) { ArrayList() }.add(m to Offset(x, y))
                    }
                    buckets.values.map { list ->
                        Pin(list.map { it.second.x }.average().toFloat(), list.map { it.second.y }.average().toFloat(), list.map { it.first })
                    }
                }
                val pinsNow = rememberUpdatedState(pins)
                val viewNow = rememberUpdatedState(view)
                val amber = MaterialTheme.colorScheme.primary
                val onAmber = MaterialTheme.colorScheme.onPrimary
                val ring = Color(if (dark) MapRender.DARK.sea else MapRender.LIGHT.land)

                fun openPin(p: Pin) {
                    val names = p.items.mapNotNull { Places.name(it) }.toSet()
                    val title = names.singleOrNull()?.substringBefore(",") ?: plural(p.items.size, "photo") + " here"
                    nav.push(Screen.AlbumView(Source.Paths(p.items.map { it.path }, title)))
                }

                Canvas(
                    Modifier.fillMaxSize()
                        .semantics { contentDescription = "Map with ${pins.size} pins" }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { at ->
                                    val hit = pinsNow.value.minByOrNull { hypot(it.x - at.x, it.y - at.y) }
                                    if (hit != null && hypot(hit.x - at.x, hit.y - at.y) <= 30 * density) openPin(hit)
                                },
                                onDoubleTap = { at ->
                                    val v = viewNow.value
                                    val wx = v.wx(at.x)
                                    val wy = v.wy(at.y)
                                    world = min(maxWorld, world * 2)
                                    cx = wx - (at.x - w / 2.0) / world
                                    cy = wy - (at.y - h / 2.0) / world
                                    clamp()
                                },
                            )
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                val v = viewNow.value
                                val wx = v.wx(centroid.x)
                                val wy = v.wy(centroid.y)
                                world = (world * zoom).coerceIn(minWorld, maxWorld)
                                // The point under the fingers stays under the fingers.
                                cx = wx - (centroid.x + pan.x - w / 2.0) / world
                                cy = wy - (centroid.y + pan.y - h / 2.0) / world
                                clamp()
                            }
                        },
                ) {
                    drawn?.let { (bmp, v0) ->
                        val left = view.sx(v0.wx(0f))
                        val top = view.sy(v0.wy(0f))
                        val k = (view.world / v0.world).toFloat()
                        drawIntoCanvas {
                            it.nativeCanvas.drawBitmap(bmp, null, RectF(left, top, left + v0.w * k, top + v0.h * k), Paint(Paint.FILTER_BITMAP_FLAG))
                        }
                    }
                    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = onAmber.toArgb()
                        textAlign = Paint.Align.CENTER
                        textSize = 12.5f * density
                        isFakeBoldText = true
                    }
                    for (p in pins) {
                        val n = p.items.size
                        val r = (if (n == 1) 9f else if (n < 10) 13f else if (n < 100) 16f else 20f) * density
                        drawCircle(ring, r + 2.5f * density, Offset(p.x, p.y))
                        drawCircle(amber, r, Offset(p.x, p.y))
                        if (n == 1) drawCircle(ring, 3f * density, Offset(p.x, p.y))
                        else drawIntoCanvas { it.nativeCanvas.drawText(if (n > 999) "999+" else n.toString(), p.x, p.y + 4.5f * density, label) }
                    }
                }

                Column(Modifier.align(Alignment.BottomEnd).padding(10.dp)) {
                    for ((icon, what, factor) in listOf(Triple(Icons.Outlined.Add, "Zoom in", 2.0), Triple(Icons.Outlined.Remove, "Zoom out", 0.5))) {
                        Box(
                            Modifier.padding(top = 6.dp).size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f))
                                .clickable {
                                    world = (world * factor).coerceIn(minWorld, maxWorld)
                                    clamp()
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(icon, what, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp)) }
                    }
                }
                Text(
                    "Map: Natural Earth  ·  Towns: GeoNames",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(if (dark) MapRender.DARK.text else MapRender.LIGHT.text).copy(alpha = 0.75f),
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                        .background(Color(if (dark) MapRender.DARK.sea else MapRender.LIGHT.land).copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }

            val g = groups
            Text(
                if (g == null) "Working out the places…"
                else plural(located.size, "photo", "photos") + " in " + plural(g.size, "place") + (if (Places.running) "  ·  still reading" else ""),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(g ?: emptyList(), key = { it.name + it.lat + it.lon }) { place ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { nav.push(Screen.AlbumView(Source.Paths(place.items.map { it.path }, place.name))) }
                            .padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val cover = place.items.first()
                        AsyncImage(
                            model = remember(cover.path, cover.mtime) { ImageRequest.Builder(ctx).data(cover.file).size(160).allowRgb565(true).build() },
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(place.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                place.country + "  ·  " + "%,d".format(place.items.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = {
                            cx = Geo.x(place.lon)
                            cy = Geo.y(place.lat)
                            world = 256.0 * 512 * density
                        }) { Icon(Icons.Outlined.MyLocation, "Show ${place.name} on the map", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                item { Spacer(Modifier.navigationBarsPadding()) }
            }
        }
    }
}
