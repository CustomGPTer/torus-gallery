// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import uk.jj.torusgallery.core.Timeline
import uk.jj.torusgallery.data.Favs
import uk.jj.torusgallery.data.MediaItem
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Scanner
import java.util.TimeZone
import kotlin.math.roundToInt

/** The photos ticked on a screen. */
class Selection {
    var paths by mutableStateOf<Set<String>>(emptySet())
    val active: Boolean get() = paths.isNotEmpty()
    val count: Int get() = paths.size

    fun toggle(path: String) {
        paths = if (path in paths) paths - path else paths + path
    }

    fun clear() {
        paths = emptySet()
    }

    fun set(some: Collection<String>, on: Boolean) {
        paths = if (on) paths + some else paths - some.toSet()
    }
}

/**
 * The grid laid out as one long run of squares: date headings and photos in
 * the order they appear. Held as plain numbers so a library of tens of
 * thousands of photos costs next to nothing.
 */
class GridModel(val items: List<MediaItem>, val sections: List<Timeline.Section>, private val byMonth: Boolean) {
    /** For each square: a photo's place in [items], or -(heading number) - 1. */
    private val entries: IntArray
    private val sectionEntry: IntArray

    init {
        if (sections.isEmpty()) {
            entries = IntArray(items.size) { it }
            sectionEntry = IntArray(0)
        } else {
            entries = IntArray(items.size + sections.size)
            sectionEntry = IntArray(sections.size)
            var e = 0
            for ((s, sec) in sections.withIndex()) {
                sectionEntry[s] = e
                entries[e++] = -s - 1
                for (i in sec.start until sec.start + sec.count) entries[e++] = i
            }
        }
    }

    val size: Int get() = entries.size

    fun isHeading(entry: Int): Boolean = entries[entry] < 0
    fun headingOf(entry: Int): Int = -entries[entry] - 1
    fun itemIndex(entry: Int): Int = entries[entry]
    fun itemAt(entry: Int): MediaItem? = entries.getOrNull(entry)?.takeIf { it >= 0 }?.let { items[it] }

    fun key(entry: Int): Any {
        val v = entries[entry]
        return if (v >= 0) items[v].path else "heading:" + sections[-v - 1].dayNumber + (if (byMonth) "m" else "d")
    }

    /** The heading a square sits under. */
    fun sectionAt(entry: Int): Timeline.Section? {
        if (sections.isEmpty() || entry < 0) return null
        var lo = 0
        var hi = sectionEntry.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (sectionEntry[mid] <= entry) lo = mid else hi = mid - 1
        }
        return sections[lo]
    }

    fun pathsIn(section: Timeline.Section): List<String> =
        (section.start until section.start + section.count).map { items[it].path }

    /** The photos between two squares, both included, whichever way round. */
    fun pathsBetween(a: Int, b: Int): List<String> {
        val out = ArrayList<String>()
        for (e in minOf(a, b)..maxOf(a, b)) {
            val v = entries.getOrNull(e) ?: continue
            if (v >= 0) out.add(items[v].path)
        }
        return out
    }

    companion object {
        fun build(items: List<MediaItem>, grouped: Boolean, byMonth: Boolean): GridModel {
            if (!grouped || items.isEmpty()) return GridModel(items, emptyList(), byMonth)
            val times = LongArray(items.size) { items[it].time }
            val sections = Timeline.sections(times, byMonth, System.currentTimeMillis(), TimeZone.getDefault())
            return GridModel(items, sections, byMonth)
        }
    }
}

/** Picture sizes thumbnails are loaded at, so changing the grid a little reuses what is already loaded. */
private fun thumbSize(px: Int): Int = when {
    px <= 180 -> 180
    px <= 270 -> 270
    px <= 400 -> 400
    else -> 560
}

/**
 * The photo grid: date headings, pinch to change the size of the squares,
 * hold and drag to select a run, and a handle on the right to fly through
 * the dates.
 */
@Composable
fun MediaGrid(
    items: List<MediaItem>,
    grouped: Boolean,
    selection: Selection,
    onOpen: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    lead: (@Composable () -> Unit)? = null,
    /** False when only one photo is being asked for: then a hold does nothing, and a tap always chooses. */
    canSelect: Boolean = true,
) {
    val ctx = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val columns = Prefs.columns
    val byMonth = columns >= 6
    val model = remember(items, grouped, byMonth) { GridModel.build(items, grouped, byMonth) }
    val leadCount = if (lead != null) 1 else 0
    val policy = Prefs.policy
    val pills = Prefs.showSafePill
    val dense = columns >= 5
    // At four or more across there is no room for the word; a small green shield says the same thing.
    val dot = columns >= 4
    val screenPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val thumb = thumbSize(screenPx / columns)

    // Something appearing above the photos (the session strip, folders inside an album) must not
    // be left out of sight above the top of a list that has not been scrolled yet.
    LaunchedEffect(lead != null) {
        if (state.firstVisibleItemIndex <= 1) state.scrollToItem(0)
    }

    // Hold-and-drag selecting.
    var autoScroll by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(autoScroll) {
        if (autoScroll != 0f) {
            while (isActive) {
                state.scrollBy(autoScroll)
                delay(10)
            }
        }
    }
    fun entryAt(offset: Offset): Int? {
        // The grid counts its squares from under any space left at the top (for the title bar);
        // a finger's position is counted from the very top. This lines the two up.
        val y = offset.y + state.layoutInfo.viewportStartOffset
        val hit = state.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            offset.x >= info.offset.x && offset.x < info.offset.x + info.size.width &&
                y >= info.offset.y && y < info.offset.y + info.size.height
        } ?: return null
        val e = hit.index - leadCount
        return if (e in 0 until model.size && !model.isHeading(e)) e else null
    }

    Box(modifier) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(columns) {
                    // Two fingers: pinch out for bigger squares, in for smaller ones.
                    awaitEachGesture {
                        var zoom = 1f
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                zoom *= event.calculateZoom()
                                event.changes.forEach { it.consume() }
                                if (zoom > 1.35f && columns > Prefs.MIN_COLUMNS) {
                                    Prefs.updateColumns(columns - 1)
                                    zoom = 1f
                                } else if (zoom < 0.74f && columns < Prefs.MAX_COLUMNS) {
                                    Prefs.updateColumns(columns + 1)
                                    zoom = 1f
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(model, leadCount, canSelect) {
                    if (!canSelect) return@pointerInput
                    // Hold a finger on a photo to tick it, then drag to tick a run. This watches
                    // touches before the photos themselves see them, and only steps in once the
                    // finger has stayed put long enough; until then taps and scrolling are untouched.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val slop = viewConfiguration.touchSlop
                        var held = false
                        try {
                            withTimeout(viewConfiguration.longPressTimeoutMillis) {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.size > 1) return@withTimeout
                                    val c = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeout
                                    if (!c.pressed) return@withTimeout
                                    if ((c.position - down.position).getDistance() > slop) return@withTimeout
                                }
                            }
                        } catch (_: PointerEventTimeoutCancellationException) {
                            held = true
                        }
                        if (!held) return@awaitEachGesture
                        val anchor = entryAt(down.position) ?: return@awaitEachGesture
                        val first = model.itemAt(anchor)?.path ?: return@awaitEachGesture
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        val before = selection.paths
                        val adding = first !in before
                        selection.set(listOf(first), adding)
                        val edge = 72.dp.toPx()
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val c = event.changes.firstOrNull { it.id == down.id } ?: break
                                event.changes.forEach { it.consume() }
                                if (!c.pressed) break
                                val y = c.position.y
                                autoScroll = when {
                                    y < edge -> -((edge - y) / edge).coerceIn(0.15f, 1f) * 36f
                                    y > size.height - edge -> ((y - (size.height - edge)) / edge).coerceIn(0.15f, 1f) * 36f
                                    else -> 0f
                                }
                                val e = entryAt(c.position)
                                if (e != null) {
                                    val run = model.pathsBetween(anchor, e)
                                    selection.paths = if (adding) before + run else before - run.toSet()
                                }
                            }
                        } finally {
                            autoScroll = 0f
                        }
                    }
                },
        ) {
            if (lead != null) {
                item(key = "lead", span = { GridItemSpan(maxLineSpan) }, contentType = "lead") { lead() }
            }
            items(
                count = model.size,
                key = { model.key(it) },
                span = { if (model.isHeading(it)) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                contentType = { if (model.isHeading(it)) "heading" else "photo" },
            ) { entry ->
                if (model.isHeading(entry)) {
                    val section = model.sections[model.headingOf(entry)]
                    Heading(section, selection, model)
                } else {
                    val item = model.items[model.itemIndex(entry)]
                    val path = item.path
                    MediaCell(
                        item = item,
                        selected = path in selection.paths,
                        selecting = selection.active,
                        policy = policy,
                        pills = pills,
                        dense = dense,
                        dot = dot,
                        thumb = thumb,
                        onClick = { if (selection.active) selection.toggle(path) else onOpen(item) },
                        onSelect = if (canSelect) { { selection.toggle(path) } } else null,
                    )
                }
            }
        }
        FastScroller(state, model, leadCount, contentPadding)
    }
}

@Composable
private fun Heading(section: Timeline.Section, selection: Selection, model: GridModel) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 14.dp, bottom = 6.dp).height(28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(section.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (selection.active) {
            val paths = remember(section, model) { model.pathsIn(section) }
            val all = paths.all { it in selection.paths }
            Icon(
                if (all) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                if (all) "Untick this group" else "Tick this group",
                tint = if (all) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { selection.set(paths, !all) }
                    .padding(4.dp)
                    .size(22.dp),
            )
        }
    }
}

/** One square in the photo grid. */
@Composable
fun MediaCell(
    item: MediaItem,
    selected: Boolean,
    selecting: Boolean,
    policy: uk.jj.torusgallery.core.Policy,
    pills: Boolean,
    dense: Boolean,
    dot: Boolean,
    thumb: Int,
    onClick: () -> Unit,
    /** Ticks or unticks it. Offered to TalkBack and switch access as an action of its own, since they cannot do the hold and drag. */
    onSelect: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val inset by animateFloatAsState(if (selected) 0.86f else 1f, label = "inset")
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .semantics {
                if (onSelect != null) {
                    this.selected = selected
                    onLongClick(if (selected) "Untick" else "Tick") { onSelect(); true }
                }
            }
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize(inset)
                .align(Alignment.Center)
                .clip(RoundedCornerShape(if (selected) 10.dp else 0.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Icon(
                Icons.Outlined.Image, null,
                tint = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.align(Alignment.Center).size(22.dp),
            )
            AsyncImage(
                model = remember(item.path, item.mtime, thumb) {
                    ImageRequest.Builder(ctx).data(item.file).size(thumb).allowRgb565(true).build()
                },
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (pills) {
                val safe = Scanner.isSafe(item, policy)
                if (safe == true) {
                    if (dot) {
                        Box(
                            Modifier.align(Alignment.TopStart).padding(4.dp).size(15.dp).background(Mint, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.Shield, "Safe", tint = MintInk, modifier = Modifier.size(9.dp)) }
                    } else {
                        SafePill(Modifier.align(Alignment.TopStart).padding(5.dp))
                    }
                }
            }
            if (item.isVideo) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))
                        .padding(start = 3.dp, end = if (dense || item.duration <= 0) 3.dp else 7.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.PlayArrow, "Video", tint = Color.White, modifier = Modifier.size(14.dp))
                    if (!dense && item.duration > 0) {
                        Text(Timeline.duration(item.duration), color = Color.White, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (Favs.isFav(item.path)) {
                Icon(
                    Icons.Rounded.Favorite, "Favourite",
                    tint = Color.White,
                    modifier = Modifier.align(Alignment.BottomStart).padding(5.dp).size(if (dense) 12.dp else 15.dp),
                )
            }
        }
        if (selecting) {
            if (selected) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(3.dp).size(22.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape),
                )
                Icon(
                    Icons.Rounded.CheckCircle, "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(24.dp),
                )
            } else {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp)
                        .background(Color.Black.copy(alpha = 0.25f), CircleShape)
                        .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                )
            }
        }
    }
}

/** The handle on the right-hand edge: drag it to fly through the dates. */
@Composable
private fun FastScroller(state: LazyGridState, model: GridModel, leadCount: Int, padding: PaddingValues) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val total by remember { derivedStateOf { state.layoutInfo.totalItemsCount } }
    val visible by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.size } }
    // Only worth having when there are several screens of photos.
    if (total < 120 || visible <= 0 || total <= visible * 3) return

    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(state.isScrollInProgress, dragging) {
        if (state.isScrollInProgress || dragging) shown = true
        else {
            delay(1400)
            shown = false
        }
    }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, label = "scroller")
    if (alpha <= 0.01f) return

    val listFraction by remember {
        derivedStateOf {
            val span = (state.layoutInfo.totalItemsCount - state.layoutInfo.visibleItemsInfo.size).coerceAtLeast(1)
            (state.firstVisibleItemIndex.toFloat() / span).coerceIn(0f, 1f)
        }
    }
    val fraction = if (dragging) dragFraction else listFraction
    val handle = 52.dp

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(
                top = padding.calculateTopPadding() + 6.dp,
                bottom = padding.calculateBottomPadding() + 6.dp,
                start = padding.calculateStartPadding(direction),
                end = padding.calculateEndPadding(direction),
            )
            .alpha(alpha),
    ) {
        val trackPx = with(density) { (maxHeight - handle).toPx() }.coerceAtLeast(1f)
        val y = (fraction * trackPx).roundToInt()
        if (dragging) {
            val label = model.sectionAt(state.firstVisibleItemIndex - leadCount)?.let {
                // While flying, the month is what helps; the exact day does not.
                Timeline.monthLabel(it.dayNumber)
            }
            if (label != null) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.align(Alignment.TopEnd).offset { IntOffset(-with(density) { 52.dp.roundToPx() }, y + with(density) { 8.dp.roundToPx() }) },
                ) {
                    Text(
                        label,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, y) }
                .size(width = 40.dp, height = handle)
                .pointerInput(trackPx) {
                    detectDragGestures(
                        onDragStart = {
                            dragFraction = listFraction
                            dragging = true
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onDrag = { change, amount ->
                            change.consume()
                            dragFraction = (dragFraction + amount.y / trackPx).coerceIn(0f, 1f)
                            val target = (dragFraction * (state.layoutInfo.totalItemsCount - 1)).roundToInt()
                            scope.launch { state.scrollToItem(target) }
                        },
                    )
                },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp),
                color = if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = 4.dp,
                modifier = Modifier.size(width = if (dragging) 34.dp else 26.dp, height = handle),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.UnfoldMore, "Scroll through dates",
                        tint = if (dragging) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(0.dp))
    }
}
