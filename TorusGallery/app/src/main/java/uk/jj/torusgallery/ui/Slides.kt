// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.MusicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.Prefs
import java.io.File

object Slides {
    /** Photos only: videos are left out of a slideshow, and RAW files (which open slowly) too. */
    fun canShow(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return Naming.isMedia(name, includeVideo = false) && !Naming.isRaw(name)
    }

    val SECONDS = listOf(3, 5, 8, 12)

    /** The slow zoom for the [n]th photo: in or out, towards one of four corners, so no two in a row move alike. */
    fun drift(n: Int): FloatArray {
        val zoomIn = n % 2 == 0
        val dx = if ((n / 2) % 2 == 0) 1f else -1f
        val dy = if ((n / 4) % 2 == 0) 1f else -1f
        return floatArrayOf(if (zoomIn) 1f else 1.12f, if (zoomIn) 1.12f else 1f, dx, dy)
    }
}

/**
 * A slideshow: the photos one after another, fading into each other, with a slow zoom and the music
 * chosen (any sound file on the phone; it is only played, never copied). Tap for the controls.
 */
@Composable
fun SlideshowScreen(paths: List<String>, nav: Nav) {
    val ctx = LocalContext.current
    val activity = LocalActivity.current as? ComponentActivity
    if (paths.isEmpty()) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    var index by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var controls by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(Prefs.slideSeconds) }
    var motion by remember { mutableStateOf(Prefs.slideMotion) }
    var music by remember { mutableStateOf(Prefs.slideMusic) }
    var musicName by remember { mutableStateOf(Prefs.slideMusicName) }
    var musicOn by remember { mutableStateOf(Prefs.slideMusic.isNotEmpty()) }
    /** Counts every move, forward or back, so each photo's zoom starts fresh. */
    var step by remember { mutableIntStateOf(0) }

    // Full screen with the screen kept on, for as long as the slideshow is open.
    DisposableEffect(activity) {
        val w = activity?.window
        val bars = w?.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            bars?.show(WindowInsetsCompat.Type.systemBars())
            w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun go(by: Int) {
        index = Math.floorMod(index + by, paths.size)
        step++
    }

    // Out of sight, everything waits: the photos, the zoom and the music. Pressing Pause does the same.
    var away by remember { mutableStateOf(false) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) away = true
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) away = false
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val going = playing && !away

    // The clock that moves the photos on. A pause stops it where it is; it carries on from there.
    val shownFor = remember(step) { longArrayOf(0L) }
    LaunchedEffect(step, going, seconds) {
        if (!going) return@LaunchedEffect
        val since = android.os.SystemClock.elapsedRealtime()
        try {
            delay((seconds * 1000L - shownFor[0]).coerceAtLeast(0))
        } finally {
            shownFor[0] += android.os.SystemClock.elapsedRealtime() - since
        }
        go(1)
    }

    // The music: played on a loop while the slideshow plays, paused with it, let go when it closes. The player opens the
    // file away from the screen's own thread (one kept in an online drive can take a while to arrive), and makes way for a call.
    val player = remember { mutableStateOf<androidx.media3.exoplayer.ExoPlayer?>(null) }
    var musicGone by remember { mutableStateOf(false) }
    DisposableEffect(music, musicOn) {
        val p = if (!musicOn || music.isEmpty()) null else androidx.media3.exoplayer.ExoPlayer.Builder(ctx).build().apply {
            setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
            addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    musicOn = false
                    musicGone = true
                }
            })
            setMediaItem(androidx.media3.common.MediaItem.fromUri(Uri.parse(music)))
            prepare()
        }
        player.value = p
        onDispose {
            player.value = null
            p?.release()
        }
    }
    LaunchedEffect(going, player.value) { player.value?.let { if (going) it.play() else it.pause() } }

    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            music = uri.toString()
            musicName = "Music"
            musicGone = false
            musicOn = true
            scope.launch {
                val name = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    } catch (e: Exception) { null }
                } ?: "Music"
                if (music == uri.toString()) {
                    musicName = Naming.base(name)
                    Prefs.updateSlideMusic(music, musicName)
                }
            }
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTapGestures(onTap = { controls = !controls })
        },
    ) {
        Crossfade(targetState = step to index, animationSpec = tween(900), label = "slides") { (n, i) ->
            val zoom = remember(n) { Animatable(Slides.drift(n)[0]) }
            val d = Slides.drift(n)
            LaunchedEffect(n, motion, going) {
                // Stopped part way by a pause, it goes on from there in the time that was left.
                val left = ((d[1] - zoom.value) / (d[1] - d[0])).coerceIn(0f, 1f)
                if (motion && going) zoom.animateTo(d[1], tween(((seconds * 1000 + 900) * left).toInt(), easing = LinearEasing))
            }
            val path = paths[i]
            AsyncImage(
                model = remember(path) { ImageRequest.Builder(ctx).data(File(path)).size(2048).build() },
                contentDescription = File(path).name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val z = if (motion) zoom.value else 1f
                    scaleX = z
                    scaleY = z
                    translationX = (z - 1f) * size.width * 0.25f * d[2]
                    translationY = (z - 1f) * size.height * 0.25f * d[3]
                },
            )
        }

        AnimatedVisibility(visible = controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Close the slideshow", tint = Color.White) }
                Text(
                    "Slideshow  ·  ${index + 1} of ${paths.size}",
                    color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }

        AnimatedVisibility(visible = controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Column(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    IconButton(onClick = { go(-1) }) { Icon(Icons.Rounded.SkipPrevious, "Previous photo", tint = Color.White) }
                    IconButton(
                        onClick = { playing = !playing },
                        modifier = Modifier.size(60.dp).background(Color.White.copy(alpha = 0.15f), CircleShape),
                    ) {
                        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    IconButton(onClick = { go(1) }) { Icon(Icons.Rounded.SkipNext, "Next photo", tint = Color.White) }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (s in Slides.SECONDS) {
                        FilterChip(
                            selected = seconds == s,
                            onClick = { seconds = s; Prefs.updateSlides(s, motion) },
                            label = { Text("$s s", color = Color.White) },
                        )
                    }
                    FilterChip(
                        selected = motion,
                        onClick = { motion = !motion; Prefs.updateSlides(seconds, motion) },
                        label = { Text("Slow zoom", color = Color.White) },
                    )
                    if (music.isNotEmpty()) {
                        IconButton(onClick = { musicOn = !musicOn }) {
                            Icon(if (musicOn) Icons.Rounded.MusicNote else Icons.Rounded.MusicOff, if (musicOn) "Music off" else "Music on", tint = Color.White)
                        }
                    }
                    AssistChip(
                        onClick = { pick.launch(arrayOf("audio/*")) },
                        label = { Text(if (musicGone) "That music cannot be opened. Choose another" else if (music.isEmpty()) "Choose music" else musicName.ifEmpty { "Music" }, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
    }
}
