// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import uk.jj.torusgallery.core.Curve
import uk.jj.torusgallery.data.Redact
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.Box as Area
import uk.jj.torusgallery.data.EditSpec
import uk.jj.torusgallery.data.Editing
import uk.jj.torusgallery.data.Export
import uk.jj.torusgallery.data.Label
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Pt
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.data.Stroke
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Tool(val label: String, val icon: ImageVector) {
    CROP("Crop", Icons.Outlined.Crop),
    ADJUST("Adjust", Icons.Outlined.Tune),
    CURVES("Curves", Icons.Outlined.ShowChart),
    FILTER("Filters", Icons.Outlined.AutoAwesome),
    DRAW("Draw", Icons.Outlined.Draw),
    BLUR("Blur", Icons.Outlined.BlurOn),
    TEXT("Text", Icons.Outlined.TextFields),
}

private val INKS = listOf(Color.White, Color.Black, Color(0xFFE53935), Accent, Color(0xFF43A047), Color(0xFF1E88E5))

private class Shape(val name: String, val ratio: Float?)

private val SHAPES = listOf(
    Shape("Free", null), Shape("Square", 1f), Shape("4:3", 4f / 3f), Shape("3:4", 3f / 4f),
    Shape("16:9", 16f / 9f), Shape("9:16", 9f / 16f), Shape("3:2", 3f / 2f), Shape("2:3", 2f / 3f),
)

/** Which photos the editor can open. */
fun canEdit(name: String, isVideo: Boolean): Boolean = !isVideo && !Naming.isGif(name) && !Naming.isRaw(name)

// A quarter turn clockwise, and a mirror flip, applied to things already placed on the picture.
internal fun Pt.turned() = Pt(1f - y, x)
internal fun Pt.flipped() = Pt(1f - x, y)
// A turn swaps which way "leaning in" goes, and a mirror flip reverses it from side to side.
internal fun Area.turned() = Area(1f - b, l, 1f - t, r, uk.jj.torusgallery.data.Lean(at.straighten, at.sideways, -at.upright))
internal fun Area.flipped() = Area(1f - r, t, 1f - l, b, uk.jj.torusgallery.data.Lean(-at.straighten, at.upright, -at.sideways))

internal fun EditSpec.turnedRight(): EditSpec = copy(
    // A mirrored picture has to be turned the other way inside to turn the same way on screen.
    quarter = quarter + if (flip) -1 else 1,
    crop = crop.turned(),
    strokes = strokes.map { Stroke(it.points.map { p -> p.turned() }, it.colour, it.width) },
    blurs = blurs.map { it.turned() },
    labels = labels.map { Label(it.text, it.at.turned(), it.size, it.colour) },
)

internal fun EditSpec.mirrored(): EditSpec = copy(
    flip = !flip,
    straighten = -straighten,
    crop = crop.flipped(),
    strokes = strokes.map { Stroke(it.points.map { p -> p.flipped() }, it.colour, it.width) },
    blurs = blurs.map { it.flipped() },
    labels = labels.map { Label(it.text, it.at.flipped(), it.size, it.colour) },
)

/** The biggest box of the shape [ratio] (width over height, in pixels) that fits a picture of [w] by [h]. */
private fun biggest(ratio: Float, w: Float, h: Float): Area {
    val rn = ratio * h / w
    var bw = min(1f, rn)
    var bh = bw / rn
    if (bh > 1f) {
        bh = 1f
        bw = rn
    }
    return Area((1f - bw) / 2f, (1f - bh) / 2f, (1f + bw) / 2f, (1f + bh) / 2f)
}

/**
 * The photo editor. Every step is kept as a list and replayed on the photo,
 * so anything can be undone until it is saved, and saving makes a copy unless
 * you ask it to replace the original.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(path: String, nav: Nav, forShare: Boolean = false) {
    val ctx = LocalContext.current
    val ops = LocalOps.current
    val file = remember(path) { File(path) }
    var src by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(path) {
        val b = withContext(Dispatchers.IO) { Export.loadScaled(file, 1440) }
        if (b == null) failed = true else src = b
    }

    var spec by remember { mutableStateOf(EditSpec()) }
    /** Each step back: the edit as it was, and the crop shape that went with it. */
    val history = remember { mutableStateListOf<Pair<EditSpec, Float?>>() }
    var tool by remember { mutableStateOf(if (forShare) Tool.BLUR else Tool.CROP) }
    /** In the Crop tool: the perspective sliders in place of Straighten. */
    var skew by remember { mutableStateOf(false) }
    /** "faces", "plates" while one is being looked for. */
    var finding by remember { mutableStateOf<String?>(null) }
    /** Which of the two searches went wrong, so that "nothing found" is never claimed for one that did not finish. */
    var couldNot by remember { mutableStateOf<Set<String>>(emptySet()) }
    var askBare by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var sliding by remember { mutableStateOf(false) }
    var shape by remember { mutableStateOf<Float?>(null) }
    var ink by remember { mutableStateOf(INKS[2]) }
    var penWidth by remember { mutableStateOf(0.012f) }
    var active by remember { mutableIntStateOf(-1) }
    var leaving by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }

    fun set(next: EditSpec, record: Boolean = true, shapeNext: Float? = shape) {
        if (next == spec && shapeNext == shape) return
        if (record) {
            history.add(spec to shape)
            if (history.size > 80) history.removeAt(0)
        }
        spec = next
        shape = shapeNext
    }
    /** A change made while a finger is still moving: only the first one of the move is remembered for Undo. */
    fun slide(next: EditSpec) {
        set(next, record = !sliding)
        sliding = true
    }
    fun undo() {
        if (history.isNotEmpty()) history.removeAt(history.size - 1).let { (s, r) -> spec = s; shape = r }
        active = active.coerceAtMost(spec.labels.size - 1)
    }
    fun close() {
        if (spec.changed && !forShare) leaving = true else nav.back()
    }
    val scope = rememberCoroutineScope()
    /** Looks for faces or number plates and adds a blur box over each one not already covered. */
    fun find(kind: String, quiet: Boolean = false) {
        val s = src ?: return
        if (finding != null) return
        finding = kind
        val base = spec
        scope.launch {
            val found = withContext(Dispatchers.Default) {
                try {
                    val stage = Editing.render(s, base.copy(crop = Area.FULL, blurs = emptyList(), strokes = emptyList(), labels = emptyList()), cropped = false, maxSide = 1440)
                    val boxes = if (kind == "faces") Redact.findFaces(stage) else Redact.findPlates(stage)
                    stage.recycle()
                    boxes
                } catch (e: Throwable) {
                    null
                }
            }
            finding = null
            val now = spec
            couldNot = if (found == null) couldNot + kind else couldNot - kind
            if (found != null && (now.quarter != base.quarter || now.flip != base.flip)) {
                // Turned round while it was being looked at: the places found are for the picture as it was, so it is looked at again.
                find(kind, quiet)
                return@launch
            }
            val add = if (found == null) emptyList() else Redact.fresh(now.blurs.filter { it.at == base.lean }, found).map { it.copy(at = base.lean) }
            if (add.isNotEmpty()) set(now.copy(blurs = now.blurs + add))
            if (!quiet || add.isNotEmpty() || found == null) ops.say(when {
                found == null -> "Torus Gallery could not look for " + (if (kind == "faces") "faces" else "number plates") + " in this photo. Nothing has been blurred for you: drag a box over anything that should not be seen."
                add.isNotEmpty() -> (if (kind == "faces") plural(add.size, "face") else plural(add.size, "number plate")) + " blurred. Check them, and drag a box over anything missed."
                found.isNotEmpty() -> "Everything found is already blurred."
                kind == "faces" -> "No faces were found. Drag a box over any that were missed."
                else -> "No number plates were found. Drag a box over any that were missed."
            })
        }
    }
    if (forShare) {
        LaunchedEffect(src) {
            if (src != null && spec.blurs.isEmpty()) {
                find("faces", quiet = true)
                while (finding != null) kotlinx.coroutines.delay(50)
                find("plates", quiet = true)
                while (finding != null) kotlinx.coroutines.delay(50)
                if (spec.blurs.isEmpty() && couldNot.isEmpty()) ops.say("No faces or number plates were found. Drag a box over anything that should not be seen.")
            }
        }
    }
    BackHandler { close() }

    val cropping = tool == Tool.CROP
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(src, spec, cropping) {
        val s = src ?: return@LaunchedEffect
        shown = withContext(Dispatchers.Default) { Editing.render(s, spec, cropped = !cropping, maxSide = 1440) }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { close() }) { Icon(Icons.Rounded.Close, "Close the editor", tint = Color.White) }
            Text(if (forShare) "Blur, then share" else "Edit", color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { undo() }, enabled = history.isNotEmpty()) {
                Icon(Icons.AutoMirrored.Rounded.Undo, "Undo", tint = if (history.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.3f))
            }
            TextButton(onClick = { set(EditSpec(), shapeNext = null); active = -1 }, enabled = spec.changed) { Text("Reset") }
            if (forShare) Button(onClick = { if (spec.blurs.isEmpty() || couldNot.isNotEmpty()) askBare = true else sharing = true }, enabled = src != null && finding == null, modifier = Modifier.padding(end = 8.dp)) { Text("Share") }
            else Button(onClick = { saving = true }, enabled = spec.changed, modifier = Modifier.padding(end = 8.dp)) { Text("Save") }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
            val bmp = shown
            if (failed) {
                Text("Torus Gallery could not open this photo for editing.", color = Color.White)
            } else if (bmp == null) {
                CircularProgressIndicator(strokeWidth = 3.dp)
            } else {
                val boxW = constraints.maxWidth.toFloat()
                val boxH = constraints.maxHeight.toFloat()
                val k = min(boxW / bmp.width, boxH / bmp.height)
                val w = bmp.width * k
                val h = bmp.height * k
                val left = (boxW - w) / 2f
                val top = (boxH - h) / 2f
                val geo = rememberUpdatedState(floatArrayOf(left, top, w, h))
                val now = rememberUpdatedState(spec)
                val inkNow = rememberUpdatedState(ink)
                val penNow = rememberUpdatedState(penWidth)
                val shapeNow = rememberUpdatedState(shape)
                val activeNow = rememberUpdatedState(active)
                val grab = with(LocalDensity.current) { 40.dp.toPx() }
                val live = remember { mutableStateListOf<Pt>() }
                var boxing by remember { mutableStateOf<Pair<Pt, Pt>?>(null) }

                fun toStage(p: Offset, cropView: Boolean): Pt {
                    val g = geo.value
                    val fx = ((p.x - g[0]) / g[2]).coerceIn(0f, 1f)
                    val fy = ((p.y - g[1]) / g[3]).coerceIn(0f, 1f)
                    val c = now.value.crop
                    return if (cropView) Pt(fx, fy) else Pt(c.l + fx * c.w, c.t + fy * c.h)
                }
                fun toScreen(pt: Pt, cropView: Boolean, c: Area, g: FloatArray): Offset =
                    if (cropView) Offset(g[0] + pt.x * g[2], g[1] + pt.y * g[3])
                    else Offset(g[0] + (pt.x - c.l) / c.w * g[2], g[1] + (pt.y - c.t) / c.h * g[3])

                Image(bitmap = bmp.asImageBitmap(), contentDescription = "The photo being edited", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())

                Canvas(
                    Modifier.fillMaxSize().pointerInput(tool) {
                        when (tool) {
                            Tool.CROP -> {
                                var mode = -1
                                var start = Area.FULL
                                var total = Offset.Zero
                                detectDragGestures(
                                    onDragStart = { pos ->
                                        val g = geo.value
                                        val c = now.value.crop
                                        start = c
                                        total = Offset.Zero
                                        val corners = listOf(Pt(c.l, c.t), Pt(c.r, c.t), Pt(c.l, c.b), Pt(c.r, c.b))
                                        val near = corners.withIndex().minByOrNull { (_, p) -> (toScreen(p, true, c, g) - pos).getDistance() }!!
                                        val inside = pos.x in (g[0] + c.l * g[2])..(g[0] + c.r * g[2]) && pos.y in (g[1] + c.t * g[3])..(g[1] + c.b * g[3])
                                        mode = when {
                                            (toScreen(near.value, true, c, g) - pos).getDistance() <= grab -> near.index
                                            inside -> 4
                                            else -> -1
                                        }
                                    },
                                    onDragEnd = { sliding = false },
                                    onDragCancel = { sliding = false },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        if (mode < 0) return@detectDragGestures
                                        total += amount
                                        val g = geo.value
                                        val dx = total.x / g[2]
                                        val dy = total.y / g[3]
                                        val small = 0.08f
                                        val next = if (mode == 4) {
                                            val l = (start.l + dx).coerceIn(0f, 1f - start.w)
                                            val t = (start.t + dy).coerceIn(0f, 1f - start.h)
                                            Area(l, t, l + start.w, t + start.h)
                                        } else {
                                            val right = mode == 1 || mode == 3
                                            val bottom = mode == 2 || mode == 3
                                            val ax = if (right) start.l else start.r
                                            val ay = if (bottom) start.t else start.b
                                            val maxW = if (right) 1f - ax else ax
                                            val maxH = if (bottom) 1f - ay else ay
                                            var nw = (start.w + (if (right) dx else -dx)).coerceIn(min(small, maxW), maxW)
                                            var nh = (start.h + (if (bottom) dy else -dy)).coerceIn(min(small, maxH), maxH)
                                            val r = shapeNow.value
                                            if (r != null) {
                                                val rn = r * g[3] / g[2]
                                                nh = nw / rn
                                                if (nh > maxH) {
                                                    nh = maxH
                                                    nw = nh * rn
                                                }
                                            }
                                            val l = if (right) ax else ax - nw
                                            val t = if (bottom) ay else ay - nh
                                            Area(l, t, l + nw, t + nh)
                                        }
                                        slide(now.value.copy(crop = next))
                                    },
                                )
                            }
                            Tool.DRAW -> detectDragGestures(
                                onDragStart = { pos ->
                                    live.clear()
                                    live.add(toStage(pos, false))
                                },
                                onDragEnd = {
                                    if (live.size > 1) set(now.value.copy(strokes = now.value.strokes + Stroke(live.toList(), inkNow.value.toArgb(), penNow.value)))
                                    live.clear()
                                },
                                onDragCancel = { live.clear() },
                                onDrag = { change, _ ->
                                    change.consume()
                                    live.add(toStage(change.position, false))
                                },
                            )
                            Tool.BLUR -> detectDragGestures(
                                onDragStart = { pos ->
                                    val p = toStage(pos, false)
                                    boxing = p to p
                                },
                                onDragEnd = {
                                    val b = boxing
                                    boxing = null
                                    if (b != null) {
                                        val a = Area(min(b.first.x, b.second.x), min(b.first.y, b.second.y), max(b.first.x, b.second.x), max(b.first.y, b.second.y), now.value.lean)
                                        if (a.w > 0.015f && a.h > 0.015f) set(now.value.copy(blurs = now.value.blurs + a))
                                    }
                                },
                                onDragCancel = { boxing = null },
                                onDrag = { change, _ ->
                                    change.consume()
                                    boxing = boxing?.let { it.first to toStage(change.position, false) }
                                },
                            )
                            Tool.TEXT -> detectDragGestures(
                                onDragStart = { pos ->
                                    val s = now.value
                                    val g = geo.value
                                    val near = s.labels.withIndex().minByOrNull { (_, l) -> (toScreen(l.at, false, s.crop, g) - pos).getDistance() }
                                    if (near != null) active = near.index
                                },
                                onDragEnd = { sliding = false },
                                onDragCancel = { sliding = false },
                                onDrag = { change, amount ->
                                    change.consume()
                                    val s = now.value
                                    val i = activeNow.value
                                    if (i !in s.labels.indices) return@detectDragGestures
                                    val g = geo.value
                                    val l = s.labels[i]
                                    val at = Pt(
                                        (l.at.x + amount.x / g[2] * s.crop.w).coerceIn(s.crop.l, s.crop.r),
                                        (l.at.y + amount.y / g[3] * s.crop.h).coerceIn(s.crop.t, s.crop.b),
                                    )
                                    slide(s.copy(labels = s.labels.toMutableList().also { it[i] = Label(l.text, at, l.size, l.colour) }))
                                },
                            )
                            else -> {}
                        }
                    },
                ) {
                    val g = floatArrayOf(left, top, w, h)
                    val c = spec.crop
                    when (tool) {
                        Tool.CROP -> {
                            val x0 = left + c.l * w
                            val y0 = top + c.t * h
                            val x1 = left + c.r * w
                            val y1 = top + c.b * h
                            val dim = Color.Black.copy(alpha = 0.6f)
                            drawRect(dim, Offset(left, top), Size(w, y0 - top))
                            drawRect(dim, Offset(left, y1), Size(w, top + h - y1))
                            drawRect(dim, Offset(left, y0), Size(x0 - left, y1 - y0))
                            drawRect(dim, Offset(x1, y0), Size(left + w - x1, y1 - y0))
                            val thin = 1.dp.toPx()
                            for (i in 1..2) {
                                val gx = x0 + (x1 - x0) * i / 3f
                                val gy = y0 + (y1 - y0) * i / 3f
                                drawLine(Color.White.copy(alpha = 0.45f), Offset(gx, y0), Offset(gx, y1), thin)
                                drawLine(Color.White.copy(alpha = 0.45f), Offset(x0, gy), Offset(x1, gy), thin)
                            }
                            drawRect(Color.White, Offset(x0, y0), Size(x1 - x0, y1 - y0), style = DrawStroke(1.5.dp.toPx()))
                            val arm = min(22.dp.toPx(), min(x1 - x0, y1 - y0) / 3f)
                            val thick = 4.dp.toPx()
                            for ((cx, cy, sx, sy) in listOf(
                                floatArrayOf(x0, y0, 1f, 1f), floatArrayOf(x1, y0, -1f, 1f), floatArrayOf(x0, y1, 1f, -1f), floatArrayOf(x1, y1, -1f, -1f),
                            ).map { listOf(it[0], it[1], it[2], it[3]) }) {
                                drawLine(Color.White, Offset(cx, cy), Offset(cx + arm * sx, cy), thick, StrokeCap.Round)
                                drawLine(Color.White, Offset(cx, cy), Offset(cx, cy + arm * sy), thick, StrokeCap.Round)
                            }
                        }
                        Tool.DRAW -> if (live.size > 1) {
                            val side = min(w / c.w, h / c.h)
                            val path = Path()
                            val first = toScreen(live[0], false, c, g)
                            path.moveTo(first.x, first.y)
                            for (i in 1 until live.size) {
                                val p = toScreen(live[i], false, c, g)
                                path.lineTo(p.x, p.y)
                            }
                            drawPath(path, ink, style = DrawStroke(penWidth * side, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        Tool.BLUR -> boxing?.let { b ->
                            val p = toScreen(b.first, false, c, g)
                            val q = toScreen(b.second, false, c, g)
                            val o = Offset(min(p.x, q.x), min(p.y, q.y))
                            val s = Size(kotlin.math.abs(p.x - q.x), kotlin.math.abs(p.y - q.y))
                            drawRect(Color.White.copy(alpha = 0.25f), o, s)
                            drawRect(Color.White, o, s, style = DrawStroke(1.5.dp.toPx()))
                        }
                        Tool.TEXT -> spec.labels.getOrNull(active)?.let { l ->
                            val p = toScreen(l.at, false, c, g)
                            drawCircle(Accent, 7.dp.toPx(), Offset(p.x, p.y + l.size * min(w / c.w, h / c.h) * 0.9f), style = DrawStroke(2.dp.toPx()))
                        }
                        else -> {}
                    }
                }
            }
        }

        // ---------- The controls for the tool in use ----------
        Column(Modifier.fillMaxWidth().height(132.dp).padding(horizontal = 12.dp), verticalArrangement = Arrangement.Center) {
            val s = src
            when (tool) {
                Tool.CROP -> {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(onClick = {
                            set(spec.turnedRight(), shapeNext = shape?.let { 1f / it })
                        }) {
                            Icon(Icons.AutoMirrored.Rounded.RotateRight, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Turn")
                        }
                        FilledTonalButton(onClick = { set(spec.mirrored()) }) {
                            Icon(Icons.Outlined.Flip, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Flip")
                        }
                        for (sh in SHAPES) {
                            FilterChip(
                                selected = shape == sh.ratio,
                                onClick = {
                                    val r = sh.ratio
                                    if (r != null && s != null) {
                                        val sw = if (spec.turned) s.height else s.width
                                        val shh = if (spec.turned) s.width else s.height
                                        set(spec.copy(crop = biggest(r, sw.toFloat(), shh.toFloat())), shapeNext = r)
                                    } else set(spec, shapeNext = r)
                                },
                                label = { Text(sh.name) },
                            )
                        }
                    }
                    if (skew) {
                        for ((name, value, change) in listOf<Triple<String, Float, (Float) -> EditSpec>>(
                            Triple("Upright", spec.upright) { v -> spec.copy(upright = v) },
                            Triple("Sideways", spec.sideways) { v -> spec.copy(sideways = v) },
                        )) {
                            val first = name == "Upright"
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(36.dp)) {
                                Text(name, color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(76.dp))
                                Slider(
                                    value = value,
                                    onValueChange = { slide(change(if (kotlin.math.abs(it) < 0.03f) 0f else it)) },
                                    onValueChangeFinished = { sliding = false },
                                    valueRange = -1f..1f,
                                    colors = centred(),
                                    modifier = Modifier.weight(1f).semantics { contentDescription = name },
                                )
                                Text(
                                    (value * 100).roundToInt().let { if (it > 0) "+$it" else "$it" },
                                    color = Color.White, style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.width(40.dp).padding(start = 8.dp),
                                )
                                if (first) TextButton(onClick = { skew = false }, modifier = Modifier.width(96.dp)) { Text("Straighten", maxLines = 1) }
                                else Spacer(Modifier.width(96.dp))
                            }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Straighten", color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(76.dp))
                            Slider(
                                value = spec.straighten,
                                onValueChange = { slide(spec.copy(straighten = if (kotlin.math.abs(it) < 0.6f) 0f else it)) },
                                onValueChangeFinished = { sliding = false },
                                valueRange = -30f..30f,
                                colors = centred(),
                                modifier = Modifier.weight(1f).semantics { contentDescription = "Straighten" },
                            )
                            Text("${spec.straighten.roundToInt()}°", color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(36.dp).padding(start = 8.dp))
                            TextButton(onClick = { skew = true }, modifier = Modifier.width(104.dp)) { Text("Perspective", maxLines = 1) }
                        }
                    }
                }
                Tool.CURVES -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CurveBox(spec.curve, onMove = { slide(spec.copy(curve = it)) }, onDone = { sliding = false })
                        Column(Modifier.weight(1f).height(120.dp).verticalScroll(rememberScrollState())) {
                            for (p in Curve.PRESETS) {
                                FilterChip(
                                    selected = spec.curve == p.ys,
                                    onClick = { set(spec.copy(curve = p.ys)) },
                                    label = { Text(p.name) },
                                    modifier = Modifier.height(30.dp),
                                )
                            }
                        }
                    }
                }
                Tool.ADJUST -> {
                    @Composable
                    fun Dial(name: String, value: Float, change: (Float) -> EditSpec) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(32.dp)) {
                            Text(name, color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(76.dp))
                            Slider(
                                value = value,
                                onValueChange = { slide(change(if (kotlin.math.abs(it) < 0.03f) 0f else it)) },
                                onValueChangeFinished = { sliding = false },
                                valueRange = -1f..1f,
                                colors = centred(),
                                modifier = Modifier.weight(1f).semantics { contentDescription = name },
                            )
                            Text(
                                (value * 100).roundToInt().let { if (it > 0) "+$it" else "$it" },
                                color = Color.White, style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.width(40.dp).padding(start = 8.dp),
                            )
                        }
                    }
                    Dial("Brightness", spec.brightness) { spec.copy(brightness = it) }
                    Dial("Contrast", spec.contrast) { spec.copy(contrast = it) }
                    Dial("Colour", spec.saturation) { spec.copy(saturation = it) }
                    Dial("Warmth", spec.warmth) { spec.copy(warmth = it) }
                }
                Tool.FILTER -> {
                    var thumbs by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
                    LaunchedEffect(s) {
                        if (s == null) return@LaunchedEffect
                        thumbs = withContext(Dispatchers.Default) {
                            val small = Editing.render(s, EditSpec(), maxSide = 200)
                            Editing.FILTERS.associate { it.key to Editing.render(small, EditSpec(filter = it.key)) }
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (f in Editing.FILTERS) {
                            val on = spec.filter == f.key
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { set(spec.copy(filter = f.key)) }) {
                                Box(
                                    Modifier.size(76.dp).clip(RoundedCornerShape(10.dp)).background(Color.DarkGray)
                                        .border(if (on) 2.5.dp else 0.dp, if (on) Accent else Color.Transparent, RoundedCornerShape(10.dp)),
                                ) {
                                    thumbs[f.key]?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                                }
                                Text(f.name, color = if (on) Accent else Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
                            }
                        }
                    }
                }
                Tool.DRAW -> {
                    Hint("Draw on the photo with a finger.")
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp)) {
                        Swatches(ink) { ink = it }
                        Spacer(Modifier.width(4.dp))
                        for ((name, wd) in listOf("Fine" to 0.006f, "Medium" to 0.012f, "Thick" to 0.026f)) {
                            FilterChip(selected = penWidth == wd, onClick = { penWidth = wd }, label = { Text(name) })
                        }
                    }
                }
                Tool.BLUR -> {
                    Hint(
                        if (forShare) "Faces and number plates found are blurred. Drag a box over anything else; Share sends a blurred copy and leaves this photo as it is."
                        else "Drag a box over anything that should not be readable: a face, a number plate, an address. It is blurred for good in the saved photo."
                    )
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(onClick = { find("faces") }, enabled = finding == null && s != null) {
                            Text(if (finding == "faces") "Looking…" else "Find faces")
                        }
                        FilledTonalButton(onClick = { find("plates") }, enabled = finding == null && s != null) {
                            Text(if (finding == "plates") "Looking…" else "Find number plates")
                        }
                        if (spec.blurs.isNotEmpty()) {
                            TextButton(onClick = { set(spec.copy(blurs = spec.blurs.dropLast(1))) }) { Text("Remove the last box") }
                        }
                    }
                }
                Tool.TEXT -> {
                    val l = spec.labels.getOrNull(active)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        FilledTonalButton(onClick = { typing = true }) { Text("Add text") }
                        Swatches(l?.let { Color(it.colour) } ?: ink) { picked ->
                            ink = picked
                            if (l != null) set(spec.copy(labels = spec.labels.toMutableList().also { it[active] = Label(l.text, l.at, l.size, picked.toArgb()) }))
                        }
                    }
                    if (l != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Size", color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(44.dp))
                            Slider(
                                value = l.size,
                                onValueChange = { v -> slide(spec.copy(labels = spec.labels.toMutableList().also { it[active] = Label(l.text, l.at, v, l.colour) })) },
                                onValueChangeFinished = { sliding = false },
                                valueRange = 0.025f..0.22f,
                                modifier = Modifier.weight(1f).semantics { contentDescription = "Text size" },
                            )
                            TextButton(onClick = {
                                set(spec.copy(labels = spec.labels.filterIndexed { i, _ -> i != active }))
                                active = spec.labels.size - 1
                            }) { Text("Remove") }
                        }
                    } else Hint("Add a line of text, then drag it into place.")
                }
            }
        }

        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (t in Tool.entries) {
                val on = tool == t
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { tool = t }.padding(horizontal = 4.dp, vertical = 6.dp),
                ) {
                    Icon(t.icon, null, tint = if (on) Accent else Color.White, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.height(3.dp))
                    Text(t.label, color = if (on) Accent else Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }

    if (typing) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { typing = false },
            title = { Text("Add text") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Text") },
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val t = text.trim()
                    if (t.isNotEmpty()) {
                        val c = spec.crop
                        set(spec.copy(labels = spec.labels + Label(t, Pt((c.l + c.r) / 2f, (c.t + c.b) / 2f), 0.07f, ink.toArgb())))
                        active = spec.labels.size - 1
                    }
                    typing = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { typing = false }) { Text("Cancel") } },
        )
    }

    if (askBare) {
        ConfirmDialog(
            title = if (spec.blurs.isEmpty()) "Nothing is blurred" else "Check it before you share",
            text = (if (couldNot.isEmpty()) "No faces or number plates were found, and no boxes have been drawn."
                else "Torus Gallery could not look for ${couldNot.sorted().joinToString(" or ") { if (it == "faces") "faces" else "number plates" }} in this photo, so any in it are not blurred" +
                    (if (spec.blurs.isEmpty()) "." else " unless you have drawn a box over them.")) + " Share it as it looks now?",
            confirmLabel = "Share it",
            dismissLabel = "Go back",
            onDismiss = { askBare = false },
            onConfirm = { sharing = true },
        )
    }

    if (sharing) {
        LaunchedEffect(Unit) {
            val wanted = spec
            val out = withContext(Dispatchers.IO) { Editing.forSharing(ctx, file, wanted) }
            sharing = false
            if (out == null) ops.say("The blurred copy could not be made.") else {
                Actions.share(ctx, listOf(out))
                nav.back()
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 3.dp)
        }
    }

    if (leaving) {
        ConfirmDialog(
            title = "Leave without saving?",
            text = "The changes you have made to this photo will be lost. The photo itself has not been touched.",
            confirmLabel = "Leave",
            destructive = true,
            dismissLabel = "Keep editing",
            onDismiss = { leaving = false },
            onConfirm = { nav.back() },
        )
    }

    if (saving) {
        val ext = Naming.ext(file.name)
        val own = when (ext) { "jpg", "jpeg" -> "jpg"; "png" -> "png"; "webp" -> "webp"; else -> null }
        var asCopy by remember { mutableStateOf(true) }
        var format by remember { mutableStateOf(own ?: "jpg") }
        var side by remember { mutableIntStateOf(0) }
        // A very large photo cannot be edited whole on a phone. That is said here, before it is saved, not found out afterwards.
        val most by androidx.compose.runtime.produceState<Pair<Int, Int>?>(null, file) { value = withContext(Dispatchers.IO) { Editing.reducedTo(file) } }
        val shrinks = side == 0 && most != null
        ModalBottomSheet(onDismissRequest = { saving = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
                Text("Save the edited photo", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                SaveChoice(asCopy, "Save as a copy", "Your original stays exactly as it is. The edit is saved beside it.") { asCopy = true }
                SaveChoice(
                    !asCopy, "Replace the original",
                    if (own == null) "Not for this kind of photo: it is saved as a JPEG copy instead."
                    else if (shrinks) "Not at full size: this photo is too big to edit without making it smaller."
                    else "The edit takes the original's place. The original waits in the bin for ${Store.BIN_DAYS} days.",
                    enabled = own != null && !shrinks,
                ) {
                    asCopy = false
                    format = own ?: "jpg"
                }
                Spacer(Modifier.height(12.dp))
                Text("Kind of file", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((key, name) in listOf("jpg" to "JPEG", "png" to "PNG", "webp" to "WebP")) {
                        FilterChip(selected = format == key, enabled = asCopy || key == own, onClick = { format = key }, label = { Text(name) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Size", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((px, name) in listOf(0 to (most?.let { "Largest possible, ${it.first} × ${it.second}" } ?: "Full size"), 2560 to "Large", 1600 to "Medium", 1024 to "Small")) {
                        FilterChip(selected = side == px, onClick = { side = px; if (px == 0 && most != null) asCopy = true }, label = { Text(name) })
                    }
                }
                if (shrinks) Text(
                    "This photo has more detail than can be edited at once on a phone, so the copy is saved smaller than the original.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    "JPEG suits photos. PNG keeps every dot exactly but makes a much bigger file. Smaller sizes are for sending.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { saving = false }, modifier = Modifier.weight(1f).height(50.dp)) { Text("Cancel") }
                    Button(
                        onClick = {
                            saving = false
                            val options = Editing.SaveOptions(asCopy = asCopy || shrinks, format = format, maxSide = side)
                            val wanted = spec
                            ops.work("Saving the photo…") {
                                val out = Editing.save(ctx, file, wanted, options)
                                withContext(Dispatchers.Main) {
                                    if (out == null) ops.say("The edited photo could not be saved. Your original has not been changed.")
                                    else {
                                        Library.noteNew(listOf(out))
                                        Store.scan(ctx, listOf(out))
                                        ops.say(
                                            if (out.path == file.path) "Saved. The original is in the bin for ${Store.BIN_DAYS} days."
                                            else "Saved as ${out.name}, next to the original."
                                        )
                                        nav.back()
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).height(50.dp),
                    ) { Text("Save") }
                }
            }
        }
    }
}

/** For a slider whose middle means "no change": the track is one colour, so only the knob shows where it is set. */
@Composable
private fun centred() = SliderDefaults.colors(
    thumbColor = Accent,
    activeTrackColor = Color.White.copy(alpha = 0.28f),
    inactiveTrackColor = Color.White.copy(alpha = 0.28f),
    activeTickColor = Color.Transparent,
    inactiveTickColor = Color.Transparent,
)

@Composable
private fun Hint(text: String) {
    Text(text, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Swatches(chosen: Color, onPick: (Color) -> Unit) {
    val names = listOf("White", "Black", "Red", "Accent", "Green", "Blue")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((i, c) in INKS.withIndex()) {
            val on = c.toArgb() == chosen.toArgb()
            Box(
                Modifier.size(if (on) 34.dp else 28.dp).clip(CircleShape).background(c)
                    .border(if (on) 3.dp else 1.dp, if (on) Accent else Color.White.copy(alpha = 0.6f), CircleShape)
                    .clickable { onPick(c) }
                    .semantics { contentDescription = names[i] },
            )
        }
    }
}

@Composable
private fun SaveChoice(selected: Boolean, title: String, detail: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = if (enabled) onClick else null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.4f))
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.6f))
        }
    }
}

/** The tone curve: five points on a square, each dragged up or down. */
@Composable
private fun CurveBox(ys: List<Float>, onMove: (List<Float>) -> Unit, onDone: () -> Unit) {
    val now = rememberUpdatedState(ys)
    var held by remember { mutableIntStateOf(-1) }
    Canvas(
        Modifier.size(120.dp).background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(8.dp))
            .semantics { contentDescription = "Tone curve" }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val x = pos.x / size.width
                        held = Curve.XS.indices.minByOrNull { kotlin.math.abs(Curve.XS[it] - x) } ?: -1
                    },
                    onDragEnd = { held = -1; onDone() },
                    onDragCancel = { held = -1; onDone() },
                    onDrag = { change, _ ->
                        change.consume()
                        val i = held
                        if (i >= 0) onMove(Curve.moved(now.value, i, 1f - change.position.y / size.height))
                    },
                )
            },
    ) {
        val w = size.width
        val h = size.height
        val faint = Color.White.copy(alpha = 0.18f)
        for (i in 1..3) {
            drawLine(faint, Offset(w * i / 4f, 0f), Offset(w * i / 4f, h), 1f)
            drawLine(faint, Offset(0f, h * i / 4f), Offset(w, h * i / 4f), 1f)
        }
        drawLine(faint, Offset(0f, h), Offset(w, 0f), 1f)
        val table = Curve.table(ys)
        val path = Path()
        for (v in 0..255) {
            val x = v / 255f * w
            val y = h - table[v] / 255f * h
            if (v == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, Color.White, style = DrawStroke(2.dp.toPx()))
        for (i in Curve.XS.indices) {
            drawCircle(if (i == held) Accent else Color.White, 5.dp.toPx(), Offset(Curve.XS[i] * w, h - ys[i] * h))
        }
    }
}
