// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.util.Locale

/**
 * Sums a picture up in a few numbers, from a tiny grey version of it, so
 * look-alike shots and blurry shots can be found without comparing pictures
 * pixel by pixel. Pure arithmetic, so it is unit tested.
 */
object Look {
    const val HASH_W = 9
    const val HASH_H = 8

    /** How bright a colour looks, 0 to 255. */
    fun grey(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    /**
     * A 64-bit fingerprint of a picture shrunk to 9 x 8 grey squares: one bit
     * for each square, saying whether it is brighter than the square to its
     * right. Two shots of the same scene differ in only a few bits; resizing
     * or saving again barely changes it.
     */
    fun fingerprint(grey: IntArray): Long {
        require(grey.size == HASH_W * HASH_H)
        var bits = 0L
        var bit = 0
        for (y in 0 until HASH_H) {
            for (x in 0 until HASH_W - 1) {
                if (grey[y * HASH_W + x] > grey[y * HASH_W + x + 1]) bits = bits or (1L shl bit)
                bit++
            }
        }
        return bits
    }

    /** How many bits two fingerprints differ by: 0 is the same picture, 32 is unrelated. */
    fun distance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /**
     * How much fine detail a grey picture has (the spread of each square's
     * difference from its four neighbours). A sharp photo scores high; a
     * blurred or shaken one scores low. A plain wall also scores low, which
     * is why low scores are offered as "possibly blurry", never deleted unasked.
     */
    fun sharpness(grey: IntArray, w: Int, h: Int): Float {
        if (w < 3 || h < 3) return 0f
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val v = (4 * grey[i] - grey[i - 1] - grey[i + 1] - grey[i - w] - grey[i + w]).toDouble()
                sum += v
                sumSq += v * v
                n++
            }
        }
        val mean = sum / n
        return (sumSq / n - mean * mean).toFloat()
    }

    /** One photo, for grouping. */
    class Shot(val id: String, val hash: Long, val time: Long)

    /**
     * Groups look-alike shots: photos taken within [windowMs] of each other
     * whose fingerprints differ by [maxDistance] bits or fewer. Each group is
     * returned oldest first; photos with no look-alike are left out.
     */
    fun similar(shots: List<Shot>, maxDistance: Int = 6, windowMs: Long = 10 * 60_000L): List<List<String>> {
        val sorted = shots.sortedBy { it.time }
        val parent = IntArray(sorted.size) { it }
        fun find(i: Int): Int {
            var r = i
            while (parent[r] != r) r = parent[r]
            var c = i
            while (parent[c] != r) { val nx = parent[c]; parent[c] = r; c = nx }
            return r
        }
        for (i in sorted.indices) {
            var j = i + 1
            while (j < sorted.size && sorted[j].time - sorted[i].time <= windowMs) {
                if (distance(sorted[i].hash, sorted[j].hash) <= maxDistance) parent[find(j)] = find(i)
                j++
            }
        }
        val groups = LinkedHashMap<Int, MutableList<String>>()
        for (i in sorted.indices) groups.getOrPut(find(i)) { ArrayList() }.add(sorted[i].id)
        return groups.values.filter { it.size > 1 }
    }

    /** Tidies text read from a picture for searching: lower-case, single spaces, not too long. */
    fun tidyText(raw: String, max: Int = 600): String {
        val s = raw.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        return if (s.length > max) s.substring(0, max) else s
    }
}
