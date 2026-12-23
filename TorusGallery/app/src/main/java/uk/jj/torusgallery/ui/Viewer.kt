// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MotionPhotosOn
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Cat
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.core.Policy
import uk.jj.torusgallery.core.Report
import uk.jj.torusgallery.core.Timeline
import uk.jj.torusgallery.core.Motion
import uk.jj.torusgallery.data.Favs
import uk.jj.torusgallery.data.Indexer
import uk.jj.torusgallery.data.Meta
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.MediaItem
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Scanner
import uk.jj.torusgallery.data.Source
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.data.Work
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import androidx.media3.common.MediaItem as ExoItem

/** Full-screen view of photos and videos. Swipe between them, pinch or double-tap to zoom, swipe down to close. */
@Composable
fun ViewerScreen(source: Source, startPath: String, nav: Nav) {
    val ctx = LocalContext.current
    val activity = LocalActivity.current as ComponentActivity
    val ops = LocalOps.current
    val policy = Prefs.policy
    val dark = isDarkNow()
    val all = Library.all
    val sort = Prefs.itemSort
    val items = remember(source, all, sort) { Library.items(source) }

    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        // Everything in this list has gone (deleted or moved away): nothing left to show.
        LaunchedEffect(Library.loaded) { if (Library.loaded) nav.back() }
        return
    }

    val startIndex = remember { items.indexOfFirst { it.path == startPath }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = startIndex) { items.size }
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var hdrPath by remember { mutableStateOf<String?>(null) }

    val page = pager.currentPage.coerceIn(0, items.size - 1)
    val current = items[page]

    // The Safe pill here is always a fresh, full read of the file on show.
    var report by remember { mutableStateOf<Report?>(null) }
    LaunchedEffect(current.path, current.mtime, current.size) {
        report = null
        val r = withContext(Dispatchers.IO) { Work.look(current.file) }
        report = r
        Scanner.put(ctx, current.file, r)
    }
    val safe = report?.safeUnder(policy)

    // A motion photo has a second or two of video inside it. It is found here and played on request.
    var motion by remember { mutableStateOf<Motion.Clip?>(null) }
    var motionFile by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(current.path, current.mtime) {
        motion = null
        motionFile = null
        if (!current.isVideo && Naming.isJpegName(current.name)) motion = withContext(Dispatchers.IO) { Motion.clip(current.file) }
    }
    // Getting the clip out can take a moment, and by then another photo may be on show.
    val onShow by androidx.compose.runtime.rememberUpdatedState(current.path)
    var extracting by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = motionFile != null) { motionFile = null }
    val pip = Pip.active

    // Full screen: the phone's bars go when the buttons go.
    val bars = remember { WindowCompat.getInsetsController(activity.window, activity.window.decorView) }
    LaunchedEffect(chrome) {
        if (chrome) bars.show(WindowInsetsCompat.Type.systemBars())
        else {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(Unit) {
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        if (Prefs.keepScreenOn) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            bars.isAppearanceLightStatusBars = !dark
            bars.isAppearanceLightNavigationBars = !dark
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        }
    }
    // An HDR photo is shown with its extra brightness; anything else is not.
    LaunchedEffect(hdrPath, current.path) {
        activity.window.colorMode =
            if (Prefs.hdr && hdrPath == current.path) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
    }

    val density = LocalDensity.current
    val closeAt = with(density) { 130.dp.toPx() }
    val infoAt = with(density) { 80.dp.toPx() }
    val fade = (1f - (dragY.coerceAtLeast(0f) / (closeAt * 3f))).coerceIn(0.35f, 1f)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = fade))
            .pointerInput(zoomed) {
                if (zoomed) return@pointerInput
                detectVerticalDragGestures(
                    onDragEnd = {
                        when {
                            dragY > closeAt -> nav.back()
                            dragY < -infoAt -> {
                                info = true
                                dragY = 0f
                            }
                            else -> scope.launch { animate(dragY, 0f) { v, _ -> dragY = v } }
                        }
                    },
                    onDragCancel = { dragY = 0f },
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        dragY += amount
                    },
                )
            },
    ) {
        HorizontalPager(
            state = pager,
            userScrollEnabled = !zoomed,
            key = { items[it].path },
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                // Follows the finger down (to close); only a little way up (for details).
                translationY = if (dragY > 0) dragY else dragY * 0.25f
                val s = 1f - (dragY.coerceAtLeast(0f) / (closeAt * 8f)).coerceAtMost(0.15f)
                scaleX = s
                scaleY = s
            },
        ) { index ->
            val item = items[index]
            val active = index == pager.currentPage
            if (item.isVideo) {
                VideoPlayer(
                    uri = Uri.fromFile(item.file),
                    poster = item.file,
                    active = active,
                    chrome = chrome,
                    frameFrom = item.file,
                    ops = ops,
                    onTap = { chrome = !chrome },
                )
            } else {
                ZoomableImage(
                    data = item.file,
                    cacheKey = item.path + ":" + item.mtime,
                    name = item.name,
                    animated = Naming.isGif(item.name),
                    active = active,
                    onTap = { chrome = !chrome },
                    onZoomChange = { if (index == pager.currentPage) zoomed = it },
                    onHdr = { if (it) hdrPath = item.path },
                )
            }
        }

        motionFile?.let { clip ->
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                VideoPlayer(
                    uri = Uri.fromFile(clip), poster = current.file, active = true, chrome = chrome,
                    frameFrom = null, ops = null, onTap = { chrome = !chrome }, autoPlay = true, loopAlways = true,
                )
            }
        }

        AnimatedVisibility(visible = chrome && !pip && dragY == 0f, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { nav.back() }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    val date = remember(current.time) { SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.UK).format(Date(current.time)) }
                    Text(date, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text(
                        "${current.album}  ·  ${"%,d".format(page + 1)} of ${"%,d".format(items.size)}",
                        color = Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (safe == true && Prefs.showSafePill) {
                    SafePill()
                    Spacer(Modifier.width(4.dp))
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More", tint = Color.White) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        val file = current.file
                        DropdownMenuItem(text = { Text("Tags, note and stars") }, onClick = { menu = false; ops.tags(listOf(file)) })
                        DropdownMenuItem(text = { Text("Move to album") }, onClick = { menu = false; ops.move(listOf(file)) })
                        DropdownMenuItem(text = { Text("Copy to album") }, onClick = { menu = false; ops.copy(listOf(file)) })
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; ops.rename(file) })
                        if (androidx.activity.compose.LocalActivity.current is MainActivity) {
                            DropdownMenuItem(text = { Text("Move to Private") }, onClick = { menu = false; PrivateUi.offerFiles(listOf(file)) })
                            if (canEdit(current.name, current.isVideo)) {
                                DropdownMenuItem(text = { Text("Blur faces and plates, then share") }, onClick = { menu = false; nav.push(Screen.Edit(current.path, share = true)) })
                            }
                            val photos = items.filter { !it.isVideo && Slides.canShow(it.path) }
                            if (photos.size > 1) {
                                DropdownMenuItem(text = { Text("Slideshow from here") }, onClick = {
                                    menu = false
                                    val from = photos.indexOfFirst { it.path == current.path }.coerceAtLeast(0)
                                    nav.push(Screen.Slideshow(photos.drop(from).map { it.path } + photos.take(from).map { it.path }))
                                })
                            }
                        }
                        if (source is Source.Dir) {
                            DropdownMenuItem(
                                text = { Text("Use as album cover") },
                                onClick = {
                                    menu = false
                                    Prefs.setCover(source.dir, file.path)
                                    Library.refilter()
                                    ops.say("This is now the cover of ${current.album}.")
                                },
                            )
                        }
                        HorizontalDivider()
                        if (!current.isVideo) {
                            DropdownMenuItem(text = { Text("Set as wallpaper or contact photo") }, onClick = { menu = false; Actions.setAs(ctx, file) })
                        }
                        DropdownMenuItem(text = { Text("Open with another app") }, onClick = { menu = false; Actions.openWith(ctx, file) })
                    }
                }
            }
        }

        // The button that plays a motion photo's clip, or closes it again.
        if (chrome && !pip && dragY == 0f && motion != null) {
            val playingClip = motionFile != null
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 68.dp, end = 12.dp)
                    .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.6f))
                    .clickable {
                        if (playingClip) motionFile = null
                        else {
                            val m = motion ?: return@clickable
                            val from = current.file
                            if (extracting == from.path) return@clickable
                            extracting = from.path
                            scope.launch {
                                val made = withContext(Dispatchers.IO) { motionClip(ctx, from, m) }
                                if (extracting == from.path) extracting = null
                                if (onShow != from.path) return@launch
                                if (made != null) motionFile = made else ops.say("The moving part of this photo could not be played.")
                            }
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(if (playingClip) Icons.Rounded.Close else Icons.Outlined.MotionPhotosOn, null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (playingClip) "Back to the photo" else "Play motion", color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }

        AnimatedVisibility(visible = chrome && !pip && dragY == 0f && motionFile == null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .navigationBarsPadding()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                val fav = Favs.isFav(current.path)
                ViewerAction(Icons.Outlined.Share, "Share") { ops.share(listOf(current.file)) }
                ViewerAction(
                    if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    "Favourite",
                    tint = if (fav) Gold else Color.White,
                    on = fav,
                ) { ops.favourite(listOf(current.path), !fav) }
                if (current.isVideo) ViewerAction(Icons.Outlined.ContentCut, "Trim") { nav.push(Screen.Trim(current.path)) }
                else if (canEdit(current.name, false)) ViewerAction(Icons.Outlined.Edit, "Edit") { nav.push(Screen.Edit(current.path)) }
                if (safe == false && report?.supported == true) {
                    ViewerAction(Icons.Outlined.Shield, "Make safe") { ops.makeSafe(listOf(current.file)) }
                }
                ViewerAction(Icons.Outlined.Info, "Details") { info = true }
                ViewerAction(Icons.Outlined.Delete, "Delete") { ops.delete(listOf(current.file)) }
            }
        }
    }

    if (info) DetailsSheet(current, report, policy, onTags = { info = false; ops.tags(listOf(current.file)) }, onMakeSafe = { info = false; ops.makeSafe(listOf(current.file)) }, onDismiss = { info = false })
}

@Composable
private fun ViewerAction(icon: ImageVector, label: String, tint: Color = Color.White, on: Boolean? = null, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(14.dp))
            .then(
                // For a switch like Favourite, whether it is on is said out loud as well as shown.
                if (on == null) Modifier.clickable(onClick = onClick)
                else Modifier.toggleable(value = on, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = { onClick() })
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
    }
}

// ------------------------------------------------------------------ Photos

/**
 * One photo that can be pinched, double-tapped and dragged about. It is
 * loaded larger than the screen, and larger again once you zoom well in, so
 * detail stays sharp without loading every 50 MP photo at full size.
 */
@Composable
fun ZoomableImage(
    data: Any,
    cacheKey: String,
    name: String,
    animated: Boolean,
    active: Boolean,
    onTap: () -> Unit,
    onZoomChange: (Boolean) -> Unit,
    onHdr: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var sharp by remember { mutableStateOf(false) }

    fun clamp(o: Offset, s: Float): Offset {
        val maxX = box.width * (s - 1f) / 2f
        val maxY = box.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    // Swiping to another photo puts this one back to normal size.
    LaunchedEffect(active) {
        if (!active && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }
    LaunchedEffect(scale > 1.01f, active) { if (active) onZoomChange(scale > 1.01f) }
    LaunchedEffect(scale > 1.6f) { if (scale > 1.6f) sharp = true }

    val transform = rememberTransformableState { zoom, pan, _ ->
        val s = (scale * zoom).coerceIn(1f, MAX_ZOOM)
        scale = s
        offset = if (s <= 1.01f) Offset.Zero else clamp(offset + pan, s)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { tap ->
                        val fromScale = scale
                        val fromOffset = offset
                        val toScale = if (scale > 1.01f) 1f else 2.5f
                        val centre = Offset(box.width / 2f, box.height / 2f)
                        val toOffset = if (toScale == 1f) Offset.Zero else clamp((centre - tap) * (toScale - 1f), toScale)
                        scope.launch {
                            animate(0f, 1f) { t, _ ->
                                scale = fromScale + (toScale - fromScale) * t
                                offset = fromOffset + (toOffset - fromOffset) * t
                            }
                        }
                    },
                )
            }
            .transformable(state = transform, canPan = { scale > 1.01f }),
        contentAlignment = Alignment.Center,
    ) {
        val layer = Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = offset.x
            translationY = offset.y
        }
        AsyncImage(
            model = remember(cacheKey) { ImageRequest.Builder(ctx).data(data).size(2048).build() },
            contentDescription = name,
            contentScale = ContentScale.Fit,
            onSuccess = { state ->
                if (Build.VERSION.SDK_INT >= 34) {
                    val bmp = (state.result.drawable as? BitmapDrawable)?.bitmap
                    onHdr(bmp?.hasGainmap() == true)
                }
            },
            modifier = layer,
        )
        if (sharp && !animated) {
            AsyncImage(
                model = remember(cacheKey) { ImageRequest.Builder(ctx).data(data).size(4096).crossfade(false).build() },
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = layer,
            )
        }
    }
}

private const val MAX_ZOOM = 8f

// ------------------------------------------------------------------ Videos

private val SPEEDS = floatArrayOf(0.5f, 1f, 1.25f, 1.5f, 2f)

private fun speedLabel(s: Float): String = if (s == s.toInt().toFloat()) "${s.toInt()}×" else "$s×"

/**
 * The built-in video player. It only exists for the page on screen; the
 * others show the video's first frame. Hold a finger on the picture for
 * double speed.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
@Composable
fun VideoPlayer(
    uri: Uri,
    poster: Any,
    active: Boolean,
    chrome: Boolean,
    /** The video's own file, when there is one; "Save frame" puts the picture beside it. */
    frameFrom: File?,
    ops: PhotoOps?,
    onTap: () -> Unit,
    /** Start straight away and keep going round, whatever the settings say (a motion photo's clip). */
    autoPlay: Boolean = false,
    loopAlways: Boolean = false,
    /** A Private album video: read through its decrypting source, and the album kept from locking while it plays. */
    privateId: String? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val pip = Pip.active

    if (!active) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        return
    }

    var playing by remember { mutableStateOf(false) }
    var firstFrame by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(0f) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1f) }
    var held by remember { mutableStateOf(false) }
    var loop by remember { mutableStateOf(Prefs.loopVideos || loopAlways) }
    var muted by remember { mutableStateOf(Prefs.startMuted) }
    var scrubbing by remember { mutableStateOf(false) }
    /** The frame last stepped to: its exact time in the file, and the player's position for it. */
    var frameAtUs by remember(uri) { mutableLongStateOf(-1L) }
    var frameAtMs by remember(uri) { mutableLongStateOf(-1L) }
    var stepping by remember(uri) { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    val player = remember(uri) {
        ExoPlayer.Builder(ctx).build().apply {
            if (privateId != null) setMediaSource(privateSource(privateId, uri)) else setMediaItem(ExoItem.fromUri(uri))
            repeatMode = if (Prefs.loopVideos || loopAlways) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            volume = if (Prefs.startMuted) 0f else 1f
            playWhenReady = Prefs.autoPlay || autoPlay
            prepare()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (privateId != null) uk.jj.torusgallery.vault.Private.keepAwake = isPlaying
            }

            override fun onRenderedFirstFrame() {
                firstFrame = true
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                failed = true
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
            if (privateId != null) uk.jj.torusgallery.vault.Private.keepAwake = false
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, player) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) player.pause() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    LaunchedEffect(player) {
        while (isActive) {
            if (!scrubbing) position = player.currentPosition.coerceAtLeast(0)
            duration = player.duration.takeIf { it > 0 } ?: 0L
            delay(200)
        }
    }
    LaunchedEffect(speed, held) { player.playbackParameters = PlaybackParameters(if (held) 2f else speed) }
    LaunchedEffect(loop) { player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF }
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }

    Box(
        modifier = Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures(
                onTap = { onTap() },
                onLongPress = { held = true },
                onPress = {
                    tryAwaitRelease()
                    held = false
                },
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            factory = { c -> SurfaceView(c).also { player.setVideoSurfaceView(it) } },
            onRelease = { player.clearVideoSurfaceView(it) },
            modifier = Modifier.fillMaxSize().wrapContentSize().then(if (ratio > 0f) Modifier.aspectRatio(ratio) else Modifier.fillMaxSize()),
        )
        if (!firstFrame) {
            AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        if (failed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                Text("Torus Gallery could not play this video.", color = Color.White)
                if (frameFrom != null) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { Actions.openWith(ctx, frameFrom) }) { Text("Open with another app") }
                }
            }
        }
        if (held) {
            Text(
                "2× speed",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 72.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        AnimatedVisibility(visible = (chrome || !playing) && !failed && !pip, enter = fadeIn(), exit = fadeOut()) {
            IconButton(
                onClick = {
                    if (player.isPlaying) player.pause()
                    else {
                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                        player.play()
                    }
                },
                modifier = Modifier.size(72.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape),
            ) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (playing) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(42.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = chrome && !failed && !pip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 76.dp)
                    .background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Timeline.duration(position), color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                        onValueChange = {
                            scrubbing = true
                            position = (it * duration).toLong()
                            player.seekTo(position)
                        },
                        onValueChangeFinished = { scrubbing = false },
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                    )
                    Text(Timeline.duration(duration), color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        speedLabel(speed),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .clickable { speed = SPEEDS[(SPEEDS.indexOfFirst { it == speed } + 1).mod(SPEEDS.size)] }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                    IconButton(onClick = { loop = !loop }) {
                        Icon(Icons.Rounded.Repeat, if (loop) "Stop repeating" else "Repeat", tint = if (loop) Accent else Color.White)
                    }
                    IconButton(onClick = { muted = !muted }) {
                        Icon(
                            if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            if (muted) "Sound on" else "Sound off",
                            tint = Color.White,
                        )
                    }
                    // Only the app's own main screen can shrink to a small window; the one opened from another app cannot.
                    if (frameFrom != null && ops != null && activity is MainActivity) {
                        // Carries on playing in a small window over other apps.
                        IconButton(onClick = {
                            try {
                                val r = if (ratio > 0f) ratio.coerceIn(0.42f, 2.38f) else 16f / 9f
                                val shape = android.util.Rational((r * 1000).roundToInt(), 1000)
                                val ok = activity.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().setAspectRatio(shape).build())
                                if (ok) player.play() else ops.say("This phone would not open the small window.")
                            } catch (e: Exception) {
                                ops.say("This phone would not open the small window.")
                            }
                        }) { Icon(Icons.Outlined.PictureInPictureAlt, "Play in a small window", tint = Color.White) }
                    }
                    if (frameFrom != null && ops != null && !playing) {
                        // One frame at a time while paused, to land on exactly the picture wanted.
                        // It goes by the frames that are really in the file, so nothing adds up to being out after a hundred of them.
                        fun step(by: Int) {
                            if (stepping) return
                            stepping = true
                            val from = if (player.currentPosition == frameAtMs) frameAtUs else -1L
                            val pos = player.currentPosition
                            scope.launch {
                                val to = withContext(Dispatchers.IO) { frameBeside(frameFrom, from, pos * 1000, by) }
                                stepping = false
                                if (to == null) return@launch
                                frameAtUs = to
                                frameAtMs = to / 1000
                                player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                                player.seekTo(frameAtMs)
                            }
                        }
                        IconButton(onClick = { step(-1) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Back one frame", tint = Color.White) }
                        IconButton(onClick = { step(1) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "On one frame", tint = Color.White) }
                    }
                    if (frameFrom != null && ops != null) {
                        IconButton(onClick = {
                            val at = if (player.currentPosition == frameAtMs) frameAtUs else player.currentPosition * 1000
                            player.pause()
                            scope.launch {
                                val made = withContext(Dispatchers.IO) { saveFrame(frameFrom, at) }
                                if (made != null) {
                                    Library.noteNew(listOf(made))
                                    Store.scan(ctx, listOf(made))
                                    ops.say("This frame was saved as a photo in the same album.")
                                } else ops.say("That frame could not be saved.")
                            }
                        }) { Icon(Icons.Rounded.PhotoCamera, "Save this frame as a photo", tint = Color.White) }
                    }
                }
            }
        }
    }
}

/**
 * The time of the frame before or after one, in millionths of a second, from the times written in the video itself. [fromUs] is
 * the frame on show when that is known exactly; otherwise it is the last one at or before [nearUs]. Null at either end.
 */
private fun frameBeside(video: File, fromUs: Long, nearUs: Long, by: Int): Long? {
    val ex = android.media.MediaExtractor()
    try {
        ex.setDataSource(video.absolutePath)
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return null
        ex.selectTrack(track)
        val at = if (fromUs >= 0) fromUs else nearUs
        // Frames are stored a little out of order, so the ones around this point are read and sorted: from a key picture before it to well past it.
        ex.seekTo((at - 1).coerceAtLeast(0), android.media.MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val times = java.util.TreeSet<Long>()
        var past = 0
        while (past < 24) {
            val t = ex.sampleTime
            if (t < 0) break
            times.add(t)
            if (t > at) past++
            if (!ex.advance()) break
        }
        val here = times.floor(at) ?: times.firstOrNull() ?: return null
        return if (by > 0) times.higher(here) else times.lower(here)
    } catch (_: Exception) {
        return null
    } finally {
        try { ex.release() } catch (_: Exception) {}
    }
}

/**
 * Saves the picture at [atUs] (millionths of a second) in a video beside it, at the video's full size. As a PNG (the setting's
 * default) every dot is kept exactly as the video decoder made it: nothing is lost a second time. As a
 * JPEG it is much smaller. Null if it could not be done.
 */
private fun saveFrame(video: File, atUs: Long): File? {
    val atMs = atUs / 1000
    val dir = video.parentFile ?: return null
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(video.absolutePath)
        val bmp = r.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        val taken = video.lastModified()
        val s = atMs / 1000
        val stamp = String.format(Locale.ROOT, "%02dm%02ds%03d", s / 60, s % 60, atMs % 1000)
        val png = Prefs.frameFormat == "png"
        val name = Naming.uniqueName(Naming.base(video.name) + "_frame_" + stamp + (if (png) ".png" else ".jpg")) { File(dir, it).exists() }
        val tmp = File(dir, Store.tempName(name))
        val out = File(dir, name)
        try {
            val ok = FileOutputStream(tmp).use { bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, if (png) 100 else 95, it) }
            if (!ok || !tmp.renameTo(out)) {
                tmp.delete()
                return null
            }
            // Beside the video in the timeline, not at today's date.
            if (taken > 0) out.setLastModified(taken + atMs)
        } finally {
            bmp.recycle()
        }
        return out
    } catch (e: Exception) {
        return null
    } finally {
        try { r.release() } catch (_: Exception) {}
    }
}

// ------------------------------------------------------------------ Details

private class Details(
    val width: Int,
    val height: Int,
    val camera: String?,
    val exposure: String?,
    val lat: Double?,
    val lon: Double?,
)

private fun readDetails(item: MediaItem): Details {
    var w = item.width
    var h = item.height
    var camera: String? = null
    var exposure: String? = null
    var lat: Double? = null
    var lon: Double? = null
    try {
        if (item.isVideo) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(item.path)
                if (w <= 0 || h <= 0) {
                    w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                }
                // "+53.4801-002.2431/" - latitude then longitude, each with its sign.
                val loc = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
                val m = loc?.let { Regex("([+-]\\d+\\.?\\d*)([+-]\\d+\\.?\\d*)").find(it) }
                if (m != null) {
                    lat = m.groupValues[1].toDoubleOrNull()
                    lon = m.groupValues[2].toDoubleOrNull()
                }
            } finally {
                try { r.release() } catch (_: Exception) {}
            }
        } else {
            if (w <= 0 || h <= 0) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(item.path, o)
                w = o.outWidth
                h = o.outHeight
            }
            val exif = ExifInterface(item.file)
            val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
            camera = when {
                model.isEmpty() -> make.ifEmpty { null }
                make.isEmpty() || model.startsWith(make, ignoreCase = true) -> model
                else -> "$make $model"
            }
            val parts = ArrayList<String>()
            exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { parts.add("f/" + trim1(it)) }
            exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let {
                parts.add(shutter(it))
            }
            exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 }?.let { parts.add("ISO $it") }
            exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { parts.add(trim1(it) + " mm") }
            if (parts.isNotEmpty()) exposure = parts.joinToString("  ·  ")
            exif.latLong?.let { lat = it[0]; lon = it[1] }
        }
    } catch (_: Throwable) {
    }
    return Details(w, h, camera, exposure, lat, lon)
}

/** "1/125 s" when that is what it is, and a plain "0.8 s" when no such fraction is near enough. */
internal fun shutter(s: Double): String {
    if (s >= 1) return trim1(s) + " s"
    val n = (1 / s).roundToInt().coerceAtLeast(1)
    return if (n > 1 && kotlin.math.abs(1.0 / n - s) / s < 0.03) "1/$n s" else String.format(Locale.UK, "%.2f", s).trimEnd('0').trimEnd('.') + " s"
}

private fun trim1(v: Double): String =
    if (v == Math.floor(v)) v.toInt().toString() else String.format(Locale.UK, "%.1f", v)

/** Everything about one photo: the plain facts, then what is hidden inside the file. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailsSheet(item: MediaItem, report: Report?, policy: Policy, onTags: () -> Unit, onMakeSafe: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val ops = LocalOps.current
    var details by remember { mutableStateOf<Details?>(null) }
    LaunchedEffect(item.path, item.mtime) { details = withContext(Dispatchers.IO) { readDetails(item) } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 28.dp),
        ) {
            val date = remember(item.time) { SimpleDateFormat("EEEE d MMMM yyyy", Locale.UK).format(Date(item.time)) }
            val time = remember(item.time) { SimpleDateFormat("HH:mm", Locale.UK).format(Date(item.time)) }
            Text(date, style = MaterialTheme.typography.titleLarge)
            Text(time, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))

            // Stars can be set right here; tags and the note open their own sheet.
            val meta = Meta.of(item.path)
            Row(verticalAlignment = Alignment.CenterVertically) {
                StarRow(meta.rating, size = 26) { n -> ops.saveMeta(listOf(item.file), quiet = true) { uk.jj.torusgallery.data.PhotoMeta(it.tags, it.note, n) } }
                Spacer(Modifier.weight(1f))
                AssistChip(onClick = onTags, label = { Text("Tags and note", maxLines = 1) })
            }
            if (meta.tags.isNotEmpty()) {
                Text(meta.tags.joinToString("   ") { "#$it" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
            }
            if (meta.note.isNotBlank()) Text(meta.note, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(12.dp))

            val d = details
            Fact("Name", item.name)
            val mp = if (d != null && d.width > 0 && d.height > 0) d.width.toLong() * d.height / 1_000_000.0 else 0.0
            val size = buildString {
                if (d != null && d.width > 0 && d.height > 0) {
                    if (!item.isVideo && mp >= 0.95) append(trim1(mp)).append(" MP  ·  ")
                    append("%,d × %,d".format(d.width, d.height)).append("  ·  ")
                }
                if (item.isVideo && item.duration > 0) append(Timeline.duration(item.duration)).append("  ·  ")
                append(Timeline.sizeText(item.size))
            }
            Fact("Size", size)
            Fact("Album", Store.shortPath(item.dir))
            if (d?.camera != null) Fact("Taken with", d.camera + (d.exposure?.let { "\n$it" } ?: ""))
            else if (d?.exposure != null) Fact("Settings", d.exposure)
            val lat = d?.lat
            val lon = d?.lon
            if (lat != null && lon != null) {
                val text = String.format(Locale.UK, "%.5f, %.5f", lat, lon)
                val town = uk.jj.torusgallery.data.Places.name(item)
                Fact("Where", if (town != null && town.first().isLetter()) "Near $town\n$text" else text)
                Row(Modifier.padding(start = 96.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { Actions.openMap(ctx, lat, lon) }, label = { Text("Open in maps", maxLines = 1) })
                    AssistChip(onClick = { Actions.copyText(ctx, "Coordinates", text) }, label = { Text("Copy", maxLines = 1) })
                }
            }

            // What Torus Gallery made out in the picture, which is what Search looks through.
            val seen = Indexer.of(item)
            if (seen != null && (seen.text.isNotEmpty() || seen.labels.isNotEmpty())) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(16.dp))
                Text("In this picture", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                if (seen.labels.isNotEmpty()) Fact("Shows", seen.labels.split(',').joinToString(", "))
                if (seen.text.isNotEmpty()) {
                    Fact("Words", if (seen.text.length > 240) seen.text.take(240).trimEnd() + "…" else seen.text)
                    Row(Modifier.padding(start = 96.dp, bottom = 6.dp)) {
                        AssistChip(onClick = { Actions.copyText(ctx, "Words in the photo", seen.text) }, label = { Text("Copy the words", maxLines = 1) })
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(16.dp))
            Text("Hidden in this file", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            when {
                report == null -> Text("Reading the file…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                !report.supported -> Text(
                    "Torus Gallery cannot read inside this kind of file (RAW, GIF and a few others), so it cannot say " +
                        "what it holds or clean it. It never gets the Safe pill.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                report.findings.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
                    SafePill()
                    Spacer(Modifier.width(10.dp))
                    Text("Nothing but the picture.", style = MaterialTheme.typography.bodyLarge)
                }
                else -> {
                    val safe = report.safeUnder(policy)
                    if (safe) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SafePill()
                            Spacer(Modifier.width(10.dp))
                            Text("Only what your Privacy settings allow.", style = MaterialTheme.typography.bodyLarge)
                        }
                    } else {
                        Text(
                            "Anyone you send this file to can read the things marked \"Would go\" below, " +
                                "unless you use Share safe.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    for (f in report.findings.sortedBy { Cat.ALL.indexOf(it.cat) }) {
                        val allowed = policy.mask and f.cat != 0
                        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.Top) {
                            Column(Modifier.weight(1f)) {
                                Text(Cat.label(f.cat), style = MaterialTheme.typography.bodyLarge)
                                Text(f.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                if (allowed) "Kept" else "Would go",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (allowed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                    if (!safe) {
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onMakeSafe, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Make this file safe") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}


/** Copies the video part of a motion photo out to a scratch file so it can be played. Null if it could not be done. */
private fun motionClip(ctx: android.content.Context, photo: File, clip: Motion.Clip): File? = try {
    val dir = File(ctx.cacheDir, "motion")
    dir.mkdirs()
    // One at a time is plenty; the last one played is cleared away.
    dir.listFiles()?.forEach { it.delete() }
    val out = File(dir, "clip_" + photo.lastModified() + ".mp4")
    java.io.RandomAccessFile(photo, "r").use { raf ->
        raf.seek(clip.start)
        FileOutputStream(out).use { os ->
            val buf = ByteArray(1 shl 16)
            var left = clip.length
            while (left > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n <= 0) break
                os.write(buf, 0, n)
                left -= n
            }
        }
    }
    if (out.length() > 0) out else null
} catch (e: Exception) {
    null
}


@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun privateSource(id: String, uri: Uri): androidx.media3.exoplayer.source.MediaSource =
    androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory { uk.jj.torusgallery.vault.PrivateDataSource(id) }
        .createMediaSource(ExoItem.fromUri(uri))
