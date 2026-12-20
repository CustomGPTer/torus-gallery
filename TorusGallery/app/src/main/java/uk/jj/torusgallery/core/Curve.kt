// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The tone curve in the editor. Five points sit at fixed places along the bottom (black, shadows, middle,
 * light, white); each can be raised or lowered. A smooth line is drawn through them that never doubles
 * back, so brighter in always means at least as bright out, and that line becomes a table of 256 values
 * used on the red, green and blue of every dot.
 */
object Curve {
    /** Where the five points sit along the bottom. */
    val XS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

    /** The straight line: nothing changes. */
    val FLAT: List<Float> = XS.toList()

    class Preset(val name: String, val ys: List<Float>)

    val PRESETS = listOf(
        Preset("None", FLAT),
        Preset("Soft contrast", listOf(0f, 0.21f, 0.5f, 0.79f, 1f)),
        Preset("Strong contrast", listOf(0f, 0.16f, 0.5f, 0.85f, 1f)),
        Preset("Lift shadows", listOf(0f, 0.33f, 0.56f, 0.78f, 1f)),
        Preset("Soften highlights", listOf(0f, 0.25f, 0.49f, 0.70f, 0.94f)),
        Preset("Matte", listOf(0.08f, 0.27f, 0.5f, 0.74f, 0.95f)),
    )

    fun isFlat(ys: List<Float>): Boolean = ys.size != 5 || ys.indices.all { abs(ys[it] - XS[it]) < 0.002f }

    /**
     * The 256-step table for five heights. Monotone cubic (Fritsch and Carlson), so the line passes through
     * every point, has no bumps between them, and only goes down where the points themselves go down.
     */
    fun table(ys: List<Float>): IntArray {
        val out = IntArray(256)
        if (ys.size != 5) {
            for (i in 0..255) out[i] = i
            return out
        }
        val y = FloatArray(5) { ys[it].coerceIn(0f, 1f) }
        val n = 5
        val h = FloatArray(n - 1) { XS[it + 1] - XS[it] }
        val d = FloatArray(n - 1) { (y[it + 1] - y[it]) / h[it] }
        val m = FloatArray(n)
        m[0] = d[0]
        m[n - 1] = d[n - 2]
        for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
        for (i in 0 until n - 1) {
            if (d[i] == 0f) {
                m[i] = 0f
                m[i + 1] = 0f
                continue
            }
            val a = m[i] / d[i]
            val b = m[i + 1] / d[i]
            val s = a * a + b * b
            if (s > 9f) {
                val t = 3f / sqrt(s)
                m[i] = t * a * d[i]
                m[i + 1] = t * b * d[i]
            }
        }
        for (v in 0..255) {
            val x = v / 255f
            var k = 0
            while (k < n - 2 && x > XS[k + 1]) k++
            val t = (x - XS[k]) / h[k]
            val t2 = t * t
            val t3 = t2 * t
            val value = (2 * t3 - 3 * t2 + 1) * y[k] + (t3 - 2 * t2 + t) * h[k] * m[k] +
                (-2 * t3 + 3 * t2) * y[k + 1] + (t3 - t2) * h[k] * m[k + 1]
            out[v] = (value * 255f).roundToInt().coerceIn(0, 255)
        }
        return out
    }

    /** Uses [table] on a run of colours (0xAARRGGBB), in place. Transparency is left alone. */
    fun apply(pixels: IntArray, table: IntArray, from: Int = 0, to: Int = pixels.size) {
        for (i in from until to) {
            val c = pixels[i]
            pixels[i] = (c and 0xFF000000.toInt()) or (table[(c shr 16) and 0xFF] shl 16) or (table[(c shr 8) and 0xFF] shl 8) or table[c and 0xFF]
        }
    }

    /** A new height for one point, kept between 0 and 1. */
    fun moved(ys: List<Float>, index: Int, value: Float): List<Float> =
        ys.toMutableList().also { it[index] = value.coerceIn(0f, 1f) }
}
