// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.session.SessionBus
import uk.jj.torusgallery.session.SessionService
import uk.jj.torusgallery.ui.AlbumList
import uk.jj.torusgallery.ui.GalleryTheme

/**
 * The "Switch album" sheet, opened from the notification while the camera is
 * open. Pick an album and it closes, leaving you back in the camera.
 */
class SwitchAlbumActivity : ComponentActivity() {
    private var unlocked by androidx.compose.runtime.mutableStateOf(false)

    /** The album list has names and covers in it, so it keeps to the app lock like everything else. */
    private fun unlock() = uk.jj.torusgallery.ui.Lock.ask(this, "Unlock Torus Gallery") {
        uk.jj.torusgallery.ui.Lock.passed()
        unlocked = true
        Library.start(this)
    }

    override fun onStop() {
        if (unlocked) uk.jj.torusgallery.ui.Lock.left()
        super.onStop()
        // Not left open behind another app with the albums on show.
        if (unlocked && !isChangingConfigurations) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val session = SessionBus.state.value
        if (!session.active || session.finishing) {
            finish()
            return
        }
        if (Prefs.secureScreen) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        unlocked = !uk.jj.torusgallery.ui.Lock.needed()
        if (unlocked) Library.start(this) else unlock()
        setContent {
            GalleryTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .pointerInput(Unit) { detectTapGestures { finish() } },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Surface(
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) { detectTapGestures { } },
                    ) {
                        Column(Modifier.navigationBarsPadding().padding(vertical = 20.dp)) {
                            Text("Switch album", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Shots you take from now on go to the album you pick. " +
                                    "The ones already taken stay with the first album.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 24.dp),
                            )
                            Spacer(Modifier.height(8.dp))
                            if (!unlocked) androidx.compose.foundation.layout.Row(Modifier.padding(horizontal = 16.dp)) {
                                androidx.compose.material3.TextButton(onClick = { unlock() }) { Text("Unlock to see your albums") }
                                androidx.compose.material3.TextButton(onClick = { SessionService.stop(this@SwitchAlbumActivity); finish() }) { Text("Stop shooting") }
                            } else AlbumList(
                                exclude = null,
                                withCamera = true,
                                current = session.folderRel,
                                modifier = Modifier.heightIn(max = 420.dp),
                                onNew = null,
                                onPick = {
                                    if (it.path != session.folderRel) SessionService.switch(this@SwitchAlbumActivity, it.path)
                                    finish()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
