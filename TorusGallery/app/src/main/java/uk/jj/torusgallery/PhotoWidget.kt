// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.Db
import uk.jj.torusgallery.data.Export
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.session.Perms
import uk.jj.torusgallery.ui.MainActivity
import java.io.File
import kotlin.concurrent.thread

/**
 * The home-screen widget: one photo, changed every half hour, that opens in
 * Torus Gallery when tapped. It shows favourites if there are any, otherwise the
 * newest camera photos. With the app lock or the screenshot block on it shows
 * no photo at all, only the Torus Gallery mark, because a home screen can be seen
 * by anyone holding the phone.
 */
class PhotoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        thread {
            try {
                draw(app, manager, ids)
            } catch (_: Throwable) {
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Which photos the widget may show, best first. Videos, GIFs and RAW files are left out. */
        fun candidates(ctx: Context): List<File> {
            fun ok(f: File) = uk.jj.torusgallery.data.Library.mayShow(f.path) && f.isFile && !Naming.isVideo(f.name) && !Naming.isGif(f.name) && !Naming.isRaw(f.name)
            val favs = try { Db.get(ctx).favs().map { File(it) }.filter { ok(it) } } catch (e: Exception) { emptyList() }
            if (favs.isNotEmpty()) return favs
            return Store.cameraDirs.flatMap { d -> d.listFiles()?.filter { ok(it) && Naming.isMedia(it.name) } ?: emptyList() }
                .sortedByDescending { it.lastModified() }.take(40)
        }

        /** The photo for this half hour: it moves on by one each time, so every favourite gets a turn. */
        fun pick(list: List<File>, now: Long): File? =
            if (list.isEmpty()) null else list.sortedBy { it.path }[((now / 1_800_000L) % list.size).toInt()]

        private fun draw(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
            Prefs.init(ctx)
            val hidden = Prefs.lockOn || Prefs.secureScreen
            val photo = if (hidden || !Perms.allFiles()) null else pick(candidates(ctx), System.currentTimeMillis())
            val bmp = photo?.let { Export.loadScaled(it, 640) }
            for (id in ids) {
                val views = RemoteViews(ctx.packageName, R.layout.widget_photo)
                val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (bmp != null && photo != null) {
                    views.setImageViewBitmap(R.id.widget_image, bmp)
                    views.setViewVisibility(R.id.widget_image, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_empty, View.GONE)
                    open.putExtra(MainActivity.EXTRA_OPEN_PHOTO, photo.path)
                } else {
                    views.setViewVisibility(R.id.widget_image, View.GONE)
                    views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
                    views.setTextViewText(R.id.widget_text, if (hidden) "Torus Gallery is locked" else "Torus Gallery")
                }
                // A different request number for each widget and photo, so a tap opens the photo that is showing.
                val tap = PendingIntent.getActivity(
                    ctx, id, open.setData(android.net.Uri.parse("torusgallery://widget/$id/" + (photo?.name ?: ""))),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.widget_root, tap)
                manager.updateAppWidget(id, views)
            }
        }

        /** Redraws every Torus Gallery widget now (after favourites or the lock setting change). */
        fun refresh(ctx: Context) {
            try {
                val app = ctx.applicationContext
                val manager = AppWidgetManager.getInstance(app) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(app, PhotoWidget::class.java))
                if (ids.isEmpty()) return
                thread { try { draw(app, manager, ids) } catch (_: Throwable) {} }
            } catch (_: Throwable) {
            }
        }
    }
}
