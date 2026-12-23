// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.graphics.Color as AColor
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Source
import uk.jj.torusgallery.session.Perms
import java.io.File

/**
 * Opens a photo or video handed over by another app ("Open with Torus Gallery").
 * When the file is one of the phone's own, the full viewer opens on its album
 * so you can swipe on to its neighbours. When it is something only the other
 * app can reach (an attachment, say), just that one item is shown.
 */
class ViewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val dark = SystemBarStyle.dark(AColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = dark, navigationBarStyle = dark)
        if (Prefs.secureScreen) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }
        val name = uri.lastPathSegment ?: ""
        val said = intent.type

        setContent {
            GalleryTheme {
                // The other app may be slow to say what it has handed over, so it is asked away from the screen's own thread.
                val found by androidx.compose.runtime.produceState<Pair<Boolean, File?>?>(null, uri) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val type = said ?: try { contentResolver.getType(uri) } catch (_: Exception) { null }
                        (type?.startsWith("video/") == true || (type == null && Naming.isVideo(name))) to fileOf(uri)
                    }
                }
                val got = found
                if (got == null) {
                    BackHandler { finish() }
                    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.CircularProgressIndicator(strokeWidth = 3.dp)
                    }
                    return@GalleryTheme
                }
                val (isVideo, file) = got
                // With the app lock on, only the one item that was handed over is shown, never the album around it.
                val full = file != null && Perms.allFiles() && Prefs.introDone && !Prefs.lockOn
                if (full && file != null) {
                    val scope = rememberCoroutineScope()
                    val ops = remember { PhotoOps(applicationContext, scope) }
                    val stack = remember { mutableStateListOf<Entry>() }
                    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    // The viewer is at the bottom of the pile; the editor and the trimmer open on top of it, as they do in the app itself.
                    val nav = remember { Nav(stack, onGone = { holder.removeState(it) }, onEmpty = { finish() }).also { it.push(Screen.Home) } }
                    LaunchedEffect(Unit) { Library.start(this@ViewActivity) }
                    val loaded = Library.loaded
                    val all = Library.all
                    val source: Source? = remember(loaded, all) {
                        when {
                            !loaded -> null
                            all.any { it.path == file.path } -> Source.Dir(file.parent ?: "")
                            else -> Source.Paths(listOf(file.path))
                        }
                    }
                    BackHandler { nav.back() }
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        if (source != null) {
                            CompositionLocalProvider(LocalOps provides ops) {
                                val top = stack.lastOrNull() ?: return@CompositionLocalProvider
                                holder.SaveableStateProvider(top.id) {
                                    when (val s = top.screen) {
                                        is Screen.Edit -> EditorScreen(s.path, nav, s.share)
                                        is Screen.Trim -> TrimScreen(s.path, nav)
                                        else -> ViewerScreen(source, file.path, nav)
                                    }
                                }
                                OpsHost(ops)
                            }
                        }
                    }
                } else {
                    SingleView(uri, isVideo, name) { finish() }
                }
            }
        }
    }

    /**
     * The real file behind what was handed over, when it is one of the phone's own photos. Only the phone's own photo index is
     * believed about that: any other app could name whatever file it liked, and Delete or Share would then act on the wrong one.
     */
    private fun fileOf(uri: Uri): File? {
        try {
            if (uri.scheme == "file") return uri.path?.let { File(it) }?.takeIf { it.isFile }
            if (uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY) {
                contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val p = c.getString(0)
                        if (!p.isNullOrEmpty()) return File(p).takeIf { it.isFile && it.canRead() }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }
}

@Composable
private fun SingleView(uri: Uri, isVideo: Boolean, name: String, onClose: () -> Unit) {
    var chrome by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (isVideo) {
            VideoPlayer(uri = uri, poster = uri, active = true, chrome = chrome, frameFrom = null, ops = null, onTap = { chrome = !chrome })
        } else {
            ZoomableImage(
                data = uri,
                cacheKey = uri.toString(),
                name = name,
                animated = Naming.isGif(name),
                active = true,
                onTap = { chrome = !chrome },
                onZoomChange = {},
                onHdr = {},
            )
        }
        AnimatedVisibility(visible = chrome, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
                Text(name, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
    }
}
