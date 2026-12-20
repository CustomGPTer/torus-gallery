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
import android.provider.MediaStore
import android.view.View
import android.widget.RemoteViews
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.Export
import uk.jj.torusgallery.data.OnThisDay
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Smart
import uk.jj.torusgallery.session.Perms
import uk.jj.torusgallery.ui.MainActivity
import java.io.File
import java.util.Calendar
import kotlin.concurrent.thread

/**
 * The On this day widget: a photo taken on today's date in an earlier year, with the year under it,
 * changed every hour. A tap opens all of them. On a day with none it says so. Like the photo widget, it
 * shows no photo while the app lock or the screenshot block is on.
 */
class OnThisDayWidget : AppWidgetProvider() {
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

    /** One photo the widget may show: its path and when it was taken (milliseconds). */
    class Found(val path: String, val taken: Long)

    companion object {
        /** Photos from today's date in earlier years, from the phone's own index (the app may not be open). */
        fun candidates(ctx: Context, now: Long): List<Found> {
            val out = ArrayList<Found>()
            val hidden = Prefs.excluded
            try {
                ctx.contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Images.Media.DATA, MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_MODIFIED),
                    null, null, null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        val path = c.getString(0) ?: continue
                        val taken = if (!c.isNull(1) && c.getLong(1) > 0) c.getLong(1) else c.getLong(2) * 1000
                        if (!OnThisDay.test(taken, now)) continue
                        val name = path.substringAfterLast('/')
                        if (!Naming.isMedia(name, includeVideo = false) || Naming.isGif(name) || Naming.isRaw(name)) continue
                        val dir = path.substringBeforeLast('/')
                        if (hidden.any { Naming.isInside(dir, it) }) continue
                        out.add(Found(path, taken))
                    }
                }
            } catch (_: Exception) {
            }
            return out
        }

        /** The photo for this hour: it moves on by one each hour, so every one gets a turn through the day. */
        fun pick(list: List<Found>, now: Long): Found? =
            if (list.isEmpty()) null else list.sortedBy { it.path }[((now / 3_600_000L) % list.size).toInt()]

        /** "2023", or "2023 · 3 years ago". */
        fun caption(taken: Long, now: Long): String {
            val c = Calendar.getInstance()
            c.timeInMillis = now
            val thisYear = c.get(Calendar.YEAR)
            c.timeInMillis = taken
            val year = c.get(Calendar.YEAR)
            val ago = thisYear - year
            return "$year  ·  " + if (ago == 1) "1 year ago" else "$ago years ago"
        }

        private fun draw(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
            Prefs.init(ctx)
            val now = System.currentTimeMillis()
            val hidden = Prefs.lockOn || Prefs.secureScreen
            val found = if (hidden || !Perms.allFiles()) null else pick(candidates(ctx, now), now)
            val bmp = found?.let { Export.loadScaled(File(it.path), 640) }
            for (id in ids) {
                val views = RemoteViews(ctx.packageName, R.layout.widget_on_this_day)
                val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (bmp != null && found != null) {
                    views.setImageViewBitmap(R.id.otd_image, bmp)
                    views.setViewVisibility(R.id.otd_image, View.VISIBLE)
                    views.setViewVisibility(R.id.otd_caption, View.VISIBLE)
                    views.setViewVisibility(R.id.otd_empty, View.GONE)
                    views.setTextViewText(R.id.otd_years, caption(found.taken, now))
                    open.putExtra(MainActivity.EXTRA_OPEN_SMART, Smart.ON_THIS_DAY.id)
                } else {
                    views.setViewVisibility(R.id.otd_image, View.GONE)
                    views.setViewVisibility(R.id.otd_caption, View.GONE)
                    views.setViewVisibility(R.id.otd_empty, View.VISIBLE)
                    views.setTextViewText(
                        R.id.otd_text,
                        if (hidden) "Torus Gallery is locked" else ctx.getString(R.string.widget_otd_none),
                    )
                }
                val tap = PendingIntent.getActivity(
                    ctx, 50_000 + id, open.setData(android.net.Uri.parse("torusgallery://onthisday/$id/" + (found?.path?.substringAfterLast('/') ?: ""))),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.otd_root, tap)
                manager.updateAppWidget(id, views)
            }
        }

        /** Redraws every On this day widget now (after the lock setting changes). */
        fun refresh(ctx: Context) {
            try {
                val app = ctx.applicationContext
                val manager = AppWidgetManager.getInstance(app) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(app, OnThisDayWidget::class.java))
                if (ids.isEmpty()) return
                thread { try { draw(app, manager, ids) } catch (_: Throwable) {} }
            } catch (_: Throwable) {
            }
        }
    }
}
