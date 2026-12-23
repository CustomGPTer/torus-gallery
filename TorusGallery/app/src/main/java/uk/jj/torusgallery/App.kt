// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.VideoFrameDecoder
import coil.memory.MemoryCache
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.AutoStamp
import uk.jj.torusgallery.data.Favs
import uk.jj.torusgallery.data.Meta
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.session.CameraLauncher
import uk.jj.torusgallery.session.Perms
import uk.jj.torusgallery.session.SessionBus
import uk.jj.torusgallery.session.SessionService
import uk.jj.torusgallery.ui.MainActivity

class App : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        SessionService.createChannels(this)
        Favs.load(this)
        Meta.load(this)
        // The Private album: open it lazily, lock it when the screen goes off, and forget its pictures when it locks.
        uk.jj.torusgallery.vault.Private.init(this)
        uk.jj.torusgallery.vault.Private.onLock += {
            try { coil.Coil.imageLoader(this).memoryCache?.clear() } catch (_: Exception) {}
            // A recovery code or fingerprint offer on screen is not left showing over a locked album.
            uk.jj.torusgallery.ui.PrivateUi.newCode = null
            uk.jj.torusgallery.ui.PrivateUi.offerBio = false
        }
        try {
            registerReceiver(object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { uk.jj.torusgallery.vault.Private.onScreenOff() }
            }, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        } catch (_: Exception) {
        }
        uk.jj.torusgallery.ui.cleanShared(this)
        // Faces: looked for in the background while the phone charges.
        FaceJob.schedule(this)
    }

    /**
     * Picture loader: photos, the first frame of a video, and moving GIFs.
     * Pictures only ever come from files on the phone; there is no network
     * side to it at all.
     */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(uk.jj.torusgallery.vault.PrivatePicFetcher.Factory())
                add(uk.jj.torusgallery.vault.PrivatePicFetcher.Key())
                add(VideoFrameDecoder.Factory())
                add(ImageDecoderDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.28).build() }
            .diskCache(null)
            .crossfade(120)
            .build()
}

/** Starting a session: one place, used by the app, the shortcut and the tile. */
object Shoot {
    /**
     * Opens the camera, with shots going to [dir] (empty or the Camera album
     * itself means "leave them where the camera puts them"). Returns null if
     * it worked, else why not.
     */
    fun begin(ctx: Context, dir: String): String? {
        val camera = Store.cameraDir.path
        val target = dir.ifEmpty { camera }
        // A session is only needed when there is something to do to the shots.
        val needed = target != camera || AutoStamp.on || Prefs.cleansInto(target)
        if (!CameraLauncher.available(ctx)) return "The camera app could not be opened."
        if (needed) {
            if (!Perms.allFiles()) return "Torus Gallery needs \"All files access\" before it can file photos."
            try {
                SessionService.start(ctx, target)
            } catch (e: Exception) {
                return "The phone would not start the session."
            }
        } else {
            Prefs.useShootDir(target)
        }
        if (!CameraLauncher.launch(ctx)) {
            if (needed) SessionService.stop(ctx, justAsked = true)
            return "The camera app could not be opened."
        }
        return null
    }
}

/**
 * A screen with nothing on it. The home-screen shortcut and the quick-settings
 * tile open this; it starts the session, opens the camera and closes itself.
 */
class ShootActivity : Activity() {
    private var done = false

    override fun onResume() {
        super.onResume()
        if (done) return
        done = true
        Prefs.init(this)
        val problem = Shoot.begin(this, Prefs.lastShootDir)
        if (problem != null) {
            Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}

/** The quick-settings tile: tap to shoot into the album used last, tap again to stop. */
class ShootTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        Prefs.init(this)
        val s = SessionBus.state.value
        if (s.active) {
            tile.state = Tile.STATE_ACTIVE
            tile.subtitle = "Tap to stop"
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.subtitle = Naming.leaf(Prefs.lastShootDir).ifEmpty { "Camera" }
        }
        tile.label = "Torus Gallery"
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (SessionBus.state.value.active) {
            SessionService.stop(this)
            return
        }
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val i = Intent(this, ShootActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this, 10, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(i)
            }
        } catch (_: Exception) {
        }
    }
}

/** The "Shoot" shortcut: on the app icon's long-press menu, and as a home-screen icon if asked for. */
object Shortcuts {
    private const val ID = "shoot"

    private fun build(ctx: Context): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(ctx, ID)
            .setShortLabel("Shoot")
            .setLongLabel("Shoot into the last album")
            .setIcon(IconCompat.createWithResource(ctx, R.drawable.ic_shortcut))
            .setIntent(Intent(ctx, ShootActivity::class.java).setAction(Intent.ACTION_VIEW))
            .build()

    /** Asks the home screen to add a "Shoot" icon. */
    fun pin(ctx: Context): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) return false
        return try {
            ShortcutManagerCompat.requestPinShortcut(ctx, build(ctx), null)
        } catch (e: Exception) {
            false
        }
    }

    fun refresh(ctx: Context) {
        try {
            ShortcutManagerCompat.setDynamicShortcuts(ctx, listOf(build(ctx)))
        } catch (_: Exception) {
        }
    }
}
