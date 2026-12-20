// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import uk.jj.torusgallery.core.Gazetteer
import uk.jj.torusgallery.core.Land
import kotlin.math.abs

/** What part of the world is on screen: the middle, how many pixels wide the whole world would be, and the picture's size. */
class MapView(val cx: Double, val cy: Double, val world: Double, val w: Int, val h: Int) {
    fun sx(x: Double): Float = ((x - cx) * world + w / 2.0).toFloat()
    fun sy(y: Double): Float = ((y - cy) * world + h / 2.0).toFloat()
    fun wx(sx: Float): Double = (sx - w / 2.0) / world + cx
    fun wy(sy: Float): Double = (sy - h / 2.0) / world + cy
}

/**
 * Draws the offline map: sea, land, borders and town names, from outlines and
 * a list of towns that are inside the app. There are no map tiles and nothing
 * is fetched, so it shows countries, coasts and towns but not streets.
 */
object MapRender {
    private val lands = arrayOfNulls<Land>(3)
    private val FILES = arrayOf("map/land_110.bin", "map/land_50.bin", "map/land_10.bin")

    private fun land(ctx: Context, level: Int): Land {
        lands[level]?.let { return it }
        synchronized(this) {
            lands[level]?.let { return it }
            val l = try {
                Land.read(ctx.applicationContext.assets.open(FILES[level]).use { it.readBytes() })
            } catch (e: Exception) {
                Land(emptyArray(), emptyArray())
            }
            lands[level] = l
            return l
        }
    }

    /** Which set of outlines suits a zoom: rough for the whole world, fine close in. */
    fun levelFor(world: Double): Int = if (world < 3500) 0 else if (world < 40000) 1 else 2

    /** The fewest people a town needs to be named at a zoom. */
    fun townFloor(world: Double, density: Float): Int {
        val w = world / density
        return when {
            w < 1500 -> 4_000_000
            w < 4000 -> 1_200_000
            w < 10000 -> 400_000
            w < 25000 -> 120_000
            w < 60000 -> 40_000
            w < 150000 -> 12_000
            else -> 0
        }
    }

    class Colours(val sea: Int, val land: Int, val line: Int, val dot: Int, val text: Int, val halo: Int)

    val DARK = Colours(0xFF0A131B.toInt(), 0xFF1D2631.toInt(), 0xFF3A4757.toInt(), 0xFF8E99A8.toInt(), 0xFFCDD3DC.toInt(), 0xFF0A131B.toInt())
    val LIGHT = Colours(0xFFCCE0EF.toInt(), 0xFFF5F2EA.toInt(), 0xFFB5AFA2.toInt(), 0xFF6B7280.toInt(), 0xFF2B3038.toInt(), 0xFFF5F2EA.toInt())

    fun render(ctx: Context, v: MapView, dark: Boolean, density: Float, towns: Gazetteer?): Bitmap =
        draw(land(ctx, levelFor(v.world)), v, if (dark) DARK else LIGHT, density, towns)

    /** The drawing itself, given the outlines to use. */
    fun draw(land: Land, v: MapView, c: Colours, density: Float, towns: Gazetteer?): Bitmap {
        val bmp = Bitmap.createBitmap(v.w.coerceAtLeast(1), v.h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(c.sea)
        val left = v.wx(0f).toFloat()
        val right = v.wx(v.w.toFloat()).toFloat()
        val top = v.wy(0f).toFloat()
        val bottom = v.wy(v.h.toFloat()).toFloat()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.land; style = Paint.Style.FILL }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.line; style = Paint.Style.STROKE; strokeWidth = density * 0.9f; strokeJoin = Paint.Join.ROUND }
        val path = Path()
        val outline = Path()
        val world = v.world
        for (i in land.rings.indices) {
            val b = land.boxes[i]
            if (b[2] < left || b[0] > right || b[3] < top || b[1] > bottom) continue
            // An island smaller than a dot is not worth drawing.
            if ((b[2] - b[0]) * world < 1.2 && (b[3] - b[1]) * world < 1.2) continue
            val pts = land.rings[i]
            var lastX = v.sx(pts[0].toDouble())
            var lastY = v.sy(pts[1].toDouble())
            path.moveTo(lastX, lastY)
            outline.moveTo(lastX, lastY)
            var j = 2
            while (j < pts.size) {
                val x = v.sx(pts[j].toDouble())
                val y = v.sy(pts[j + 1].toDouble())
                // Points that land on the same dot of the screen add nothing.
                if (abs(x - lastX) >= 0.7f || abs(y - lastY) >= 0.7f) {
                    path.lineTo(x, y)
                    outline.lineTo(x, y)
                    lastX = x
                    lastY = y
                }
                j += 2
            }
            path.close()
            outline.close()
        }
        canvas.drawPath(path, fill)
        canvas.drawPath(outline, line)

        if (towns != null) {
            val floor = townFloor(world, density)
            val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.dot }
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = c.text
                textSize = 12f * density
                typeface = Typeface.DEFAULT
            }
            val halo = Paint(text).apply {
                color = c.halo
                style = Paint.Style.STROKE
                strokeWidth = 3f * density
                strokeJoin = Paint.Join.ROUND
            }
            val taken = ArrayList<RectF>()
            var shown = 0
            // Biggest first, so a city's name is placed before the towns around it compete for the space.
            for (t in towns.towns) {
                if (t.population < floor) break
                if (t.x < left || t.x > right || t.y < top || t.y > bottom) continue
                val x = v.sx(t.x)
                val y = v.sy(t.y)
                val wide = text.measureText(t.name)
                val box = RectF(x - 4 * density, y - 9 * density, x + 8 * density + wide, y + 7 * density)
                if (taken.any { RectF.intersects(it, box) }) continue
                taken.add(box)
                canvas.drawCircle(x, y, 2.4f * density, dot)
                canvas.drawText(t.name, x + 6 * density, y + 4 * density, halo)
                canvas.drawText(t.name, x + 6 * density, y + 4 * density, text)
                if (++shown >= 70) break
            }
        }
        return bmp
    }
}
