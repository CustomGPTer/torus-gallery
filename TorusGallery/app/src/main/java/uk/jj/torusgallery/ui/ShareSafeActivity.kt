// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.data.Work
import java.io.File

/**
 * "Share safe" in the phone's share menu. Another app (the Gallery, say) hands
 * photos or videos over; clean copies are made in Torus Gallery's own scratch
 * space and the share menu opens again with those. The originals are never
 * changed, and nothing is added to the gallery.
 */
class ShareSafeActivity : ComponentActivity() {
    private var status by mutableStateOf("Making safe…")
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        setContent {
            GalleryTheme {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(Modifier.padding(horizontal = 24.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.width(16.dp))
                            Text(status, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
        if (savedInstanceState == null && !started) {
            started = true
            run(incoming(intent))
        }
    }

    @Suppress("DEPRECATION")
    private fun incoming(i: Intent?): List<Uri> {
        if (i == null) return emptyList()
        val out = ArrayList<Uri>()
        when (i.action) {
            Intent.ACTION_SEND -> (i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)?.let { out.add(it) }
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { out.addAll(it) }
        }
        if (out.isEmpty()) {
            val clip = i.clipData
            if (clip != null) for (k in 0 until clip.itemCount) clip.getItemAt(k).uri?.let { out.add(it) }
        }
        return out
    }

    private fun run(uris: List<Uri>) {
        if (uris.isEmpty()) {
            Actions.toast(this, "There was nothing to share.")
            finish()
            return
        }
        lifecycleScope.launch {
            val ready = ArrayList<File>()
            var skipped = 0
            withContext(Dispatchers.IO) {
                Store.purgeScratch(this@ShareSafeActivity)
                for ((n, uri) in uris.withIndex()) {
                    if (uris.size > 1) status = "Making safe… ${n + 1} of ${uris.size}"
                    val out = try {
                        Work.forSharing(this@ShareSafeActivity, uri)
                    } catch (e: Throwable) {
                        null
                    }
                    // Only a copy that really is safe is passed on.
                    if (out?.file != null && out.safe) ready.add(out.file) else {
                        out?.file?.delete()
                        skipped++
                    }
                }
            }
            if (skipped > 0) {
                Actions.toast(
                    this@ShareSafeActivity,
                    if (ready.isEmpty()) "Torus Gallery could not make ${if (skipped == 1) "that" else "those"} safe, so nothing was shared."
                    else "$skipped could not be made safe and ${if (skipped == 1) "was" else "were"} left out.",
                )
            }
            if (ready.isNotEmpty()) Actions.share(this@ShareSafeActivity, ready)
            finish()
        }
    }
}
