// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.util.Locale
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Map arithmetic. The map is the usual flat "web" one: the whole world is a
 * square, 0 to 1 across and 0 to 1 down, with the far north and south cut off
 * at 85 degrees.
 */
object Geo {
    const val MAX_LAT = 85.0

    fun x(lon: Double): Double = (lon + 180.0) / 360.0

    fun y(lat: Double): Double {
        val l = lat.coerceIn(-MAX_LAT, MAX_LAT) * PI / 180.0
        return 0.5 - ln(tan(PI / 4 + l / 2)) / (2 * PI)
    }

    fun lon(x: Double): Double = x * 360.0 - 180.0

    fun lat(y: Double): Double = (2 * atan(exp((0.5 - y) * 2 * PI)) - PI / 2) * 180.0 / PI

    /** Distance between two points on the ground, in kilometres. */
    fun km(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = lat1 * PI / 180
        val p2 = lat2 * PI / 180
        val dp = p2 - p1
        val dl = (lon2 - lon1) * PI / 180
        val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 6371.0 * 2 * asin(min(1.0, sqrt(a)))
    }

    /** A sane pair of coordinates: on the globe, and not the "0, 0" some cameras write when they have no fix. */
    fun usable(lat: Double, lon: Double): Boolean =
        !lat.isNaN() && !lon.isNaN() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    /** "53.4810, -2.2374", the way coordinates are usually typed. */
    fun text(lat: Double, lon: Double): String = String.format(Locale.UK, "%.4f, %.4f", lat, lon)

    /**
     * The view that just holds all of [points] (latitude, longitude pairs) on
     * a screen [w] by [h] pixels with a margin: centre x, centre y, and how
     * many pixels the whole world is wide. Zoom is kept between [minWorld]
     * and [maxWorld].
     */
    fun fit(points: List<Pair<Double, Double>>, w: Int, h: Int, minWorld: Double, maxWorld: Double): Triple<Double, Double, Double> {
        if (points.isEmpty() || w <= 0 || h <= 0) return Triple(0.5, 0.42, minWorld)
        var x0 = 1.0; var x1 = 0.0; var y0 = 1.0; var y1 = 0.0
        for ((la, lo) in points) {
            val px = x(lo); val py = y(la)
            x0 = min(x0, px); x1 = max(x1, px); y0 = min(y0, py); y1 = max(y1, py)
        }
        val spanX = max(x1 - x0, 1e-9)
        val spanY = max(y1 - y0, 1e-9)
        val world = min(w * 0.7 / spanX, h * 0.7 / spanY).coerceIn(minWorld, maxWorld)
        return Triple((x0 + x1) / 2, (y0 + y1) / 2, world)
    }
}

/** Reads the numbers the map files are packed with. */
class Packed(private val data: ByteArray, var pos: Int = 0) {
    val done: Boolean get() = pos >= data.size

    fun varint(): Long {
        var n = 0L
        var shift = 0
        while (true) {
            val b = data[pos++].toInt() and 0xFF
            n = n or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return n
            shift += 7
        }
    }

    fun signed(): Long {
        val n = varint()
        return (n ushr 1) xor -(n and 1)
    }

    fun byte(): Int = data[pos++].toInt() and 0xFF

    fun int32(): Int = (byte() shl 24) or (byte() shl 16) or (byte() shl 8) or byte()

    fun string(len: Int): String {
        val s = String(data, pos, len, Charsets.UTF_8)
        pos += len
        return s
    }

    fun magic(want: String): Boolean = data.size >= 8 && string(4) == want
}

/** A town from the built-in list. */
class Town(val name: String, val country: String, val lat: Double, val lon: Double, val population: Int) {
    val x: Double = Geo.x(lon)
    val y: Double = Geo.y(lat)
}

/**
 * The built-in list of towns (from GeoNames): every town of 15,000 people or
 * more, and every place of 1,000 or more in Britain and Ireland, biggest
 * first. Used to give a photo's coordinates a name and to label the map.
 */
class Gazetteer(val towns: List<Town>) {
    private val cells = HashMap<Int, IntArray>()

    init {
        val build = HashMap<Int, ArrayList<Int>>()
        for ((i, t) in towns.withIndex()) build.getOrPut(cell(t.lat, t.lon)) { ArrayList() }.add(i)
        for ((k, v) in build) cells[k] = v.toIntArray()
    }

    private fun cell(lat: Double, lon: Double): Int = cellOf(Math.floor(lat * 2).toInt(), Math.floor(lon * 2).toInt())

    private fun cellOf(row: Int, col: Int): Int = (row + 400) * 2000 + Math.floorMod(col + 360, 720)

    /**
     * The town a point belongs to: the nearest one within [withinKm], with a
     * bigger town a little further off preferred over a hamlet next door
     * (people say "Manchester", not the suburb). -1 when nowhere is near.
     */
    fun nearest(lat: Double, lon: Double, withinKm: Double = 40.0): Int {
        val row = Math.floor(lat * 2).toInt()
        val col = Math.floor(lon * 2).toInt()
        // Half-degree squares are narrow near the poles, so look further sideways there.
        val reach = (1.0 / max(0.2, cos(lat * PI / 180))).toInt().coerceIn(1, 4)
        var best = -1
        var bestScore = Double.MAX_VALUE
        for (r in row - 1..row + 1) for (c in col - reach..col + reach) {
            val list = cells[cellOf(r, c)] ?: continue
            for (i in list) {
                val t = towns[i]
                val d = Geo.km(lat, lon, t.lat, t.lon)
                if (d > withinKm) continue
                // A town's pull reaches a little past its middle: about 1 km for 10,000 people, 6 km for a million.
                val score = d - min(6.0, ln(max(1000, t.population) / 1000.0) * 0.9)
                if (score < bestScore) {
                    bestScore = score
                    best = i
                }
            }
        }
        return best
    }

    companion object {
        fun read(bytes: ByteArray): Gazetteer {
            val p = Packed(bytes)
            if (!p.magic("LBT1")) return Gazetteer(emptyList())
            val n = p.int32()
            val list = ArrayList<Town>(n)
            repeat(n) {
                val lat = p.signed() / 10000.0
                val lon = p.signed() / 10000.0
                val pop = p.varint().toInt()
                val country = p.string(2)
                val name = p.string(p.byte())
                list.add(Town(name, country, lat, lon, pop))
            }
            return Gazetteer(list)
        }
    }
}

/**
 * The outlines of the world's countries at one level of detail. Each outline
 * is a closed line of points, already turned into map positions (0 to 1
 * across and down), with the box it fits in so outlines that are off screen
 * can be skipped without looking at their points.
 */
class Land(val rings: Array<FloatArray>, val boxes: Array<FloatArray>) {
    val points: Int get() = rings.sumOf { it.size / 2 }

    companion object {
        fun read(bytes: ByteArray): Land {
            val p = Packed(bytes)
            if (!p.magic("LBM1")) return Land(emptyArray(), emptyArray())
            val n = p.int32()
            val rings = ArrayList<FloatArray>(n)
            val boxes = ArrayList<FloatArray>(n)
            repeat(n) {
                val count = p.varint().toInt()
                val minLon = p.signed() / 10000.0
                val minLat = p.signed() / 10000.0
                val maxLon = p.signed() / 10000.0
                val maxLat = p.signed() / 10000.0
                val pts = FloatArray(count * 2)
                var lon = 0L
                var lat = 0L
                for (i in 0 until count) {
                    lon += p.signed()
                    lat += p.signed()
                    pts[i * 2] = Geo.x(lon / 10000.0).toFloat()
                    pts[i * 2 + 1] = Geo.y(lat / 10000.0).toFloat()
                }
                rings.add(pts)
                // North is the top of the map, so the largest latitude gives the smallest y.
                boxes.add(floatArrayOf(Geo.x(minLon).toFloat(), Geo.y(maxLat).toFloat(), Geo.x(maxLon).toFloat(), Geo.y(minLat).toFloat()))
            }
            return Land(rings.toTypedArray(), boxes.toTypedArray())
        }
    }
}
