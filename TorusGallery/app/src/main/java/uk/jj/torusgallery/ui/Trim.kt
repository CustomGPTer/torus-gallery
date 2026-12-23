// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.net.Uri
import android.view.SurfaceView
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Timeline
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.data.VideoEdit
import java.io.File
import androidx.media3.common.MediaItem as ExoItem

/** Cuts a video shorter and can take its sound off. The result is a new video; the original is left alone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimScreen(path: String, nav: Nav) {
    val ctx = LocalContext.current
    val ops = LocalOps.current
    val file = remember(path) { File(path) }
    var duration by remember { mutableLongStateOf(0L) }
    var from by remember { mutableFloatStateOf(0f) }
    var to by remember { mutableFloatStateOf(1f) }
    var mute by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(0f) }
    var firstFrame by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    val player = remember(path) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(ExoItem.fromUri(Uri.fromFile(file)))
            // Makes way for a call or another player, as any player should.
            setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            playWhenReady = false
            prepare()
        }
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onRenderedFirstFrame() {
                firstFrame = true
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                failed = true
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
            }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.release()
        }
    }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner, player) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) player.pause() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    LaunchedEffect(player, failed) {
        while (isActive && !failed) {
            val d = player.duration
            if (d > 0) duration = d
            // Playing stops at the end of the part being kept.
            if (duration > 0 && player.isPlaying && player.currentPosition >= (if (to >= 1f) duration else (to * duration).toLong())) {
                player.pause()
                player.seekTo((from * duration).toLong())
            }
            delay(100)
        }
    }
    LaunchedEffect(mute) { player.volume = if (mute) 0f else 1f }

    // One pair of times for what is shown, what is played and what is saved.
    val startMs = if (from <= 0f) 0L else (from * duration).toLong()
    val endMs = if (to >= 1f) duration else (to * duration).toLong()
    val changed = startMs > 0 || endMs < duration || mute
    val begins by androidx.compose.runtime.produceState(0L, startMs) {
        delay(150)
        value = withContext(Dispatchers.IO) { VideoEdit.realStart(file, startMs) }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.back() }) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
            Text("Trim video", color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Button(
                enabled = changed && duration > 0 && !failed,
                onClick = {
                    player.pause()
                    val a = startMs
                    val b = if (endMs < duration) endMs else 0L
                    val silent = mute
                    ops.work("Saving the video…") {
                        val out = VideoEdit.cut(file, a, b, silent)
                        withContext(Dispatchers.Main) {
                            if (out == null) ops.say("That video could not be cut. The original has not been changed.")
                            else {
                                Library.noteNew(listOf(out))
                                Store.scan(ctx, listOf(out))
                                ops.say("Saved as ${out.name}, next to the original.")
                                nav.back()
                            }
                        }
                    }
                },
                modifier = Modifier.padding(end = 8.dp),
            ) { Text("Save") }
        }

        Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { c -> SurfaceView(c).also { player.setVideoSurfaceView(it) } },
                onRelease = { player.clearVideoSurfaceView(it) },
                modifier = Modifier.fillMaxSize().wrapContentSize().then(if (ratio > 0f) Modifier.aspectRatio(ratio) else Modifier.fillMaxSize()),
            )
            if (failed) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.background(Color.Black.copy(alpha = 0.7f), CircleShape).padding(32.dp)) {
                    Text("This video could not be opened, so it cannot be cut here. It has not been changed.", color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.material3.OutlinedButton(onClick = { failed = false; player.prepare() }) { Text("Try again") }
                        androidx.compose.material3.OutlinedButton(onClick = { nav.back() }) { Text("Back") }
                    }
                }
                return@Box
            }
            if (!firstFrame) AsyncImage(model = file, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            IconButton(
                onClick = {
                    if (player.isPlaying) player.pause() else {
                        if (player.currentPosition < startMs || player.currentPosition >= endMs - 200) player.seekTo(startMs)
                        player.play()
                    }
                },
                modifier = Modifier.size(64.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape),
            ) {
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play the part being kept", tint = Color.White, modifier = Modifier.size(38.dp))
            }
        }

        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Start " + Timeline.duration(startMs), color = Color.White, style = MaterialTheme.typography.labelLarge)
                Text("Keeps " + Timeline.duration((endMs - startMs).coerceAtLeast(0)), color = Accent, style = MaterialTheme.typography.labelLarge)
                Text("End " + Timeline.duration(endMs), color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
            RangeSlider(
                enabled = duration > 0 && !failed,
                value = from..to,
                onValueChange = { r ->
                    val a = r.start.coerceIn(0f, 1f)
                    val b = r.endInclusive.coerceIn(0f, 1f)
                    if (b - a < 0.01f) return@RangeSlider
                    // Show the frame at whichever end is being moved.
                    if (duration > 0) player.seekTo(((if (a != from) a else b) * duration).toLong())
                    from = a
                    to = b
                },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "The part of the video to keep" },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Remove the sound", color = Color.White, style = MaterialTheme.typography.bodyLarge)
                    Text("The saved video is silent.", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = mute, onCheckedChange = { mute = it })
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Saved as a new video at full quality; the original is not changed. A video can only be cut at certain points" +
                    (if (startMs - begins > 40) ", so this one will really start ${String.format(java.util.Locale.UK, "%.1f", (startMs - begins) / 1000.0)} seconds earlier than you set it." else "."),
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
