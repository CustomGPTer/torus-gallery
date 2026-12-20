// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LookTest {
    /** A made-up scene: a smooth slope of light with a few blobs on it. */
    private fun scene(seed: Int, w: Int, h: Int, shift: Int = 0, lift: Int = 0): IntArray {
        val r = Random(seed)
        // Placed as fractions of the picture, so the same seed at another size is the same scene.
        val bx = IntArray(4) { (r.nextDouble() * w).toInt() }
        val by = IntArray(4) { (r.nextDouble() * h).toInt() }
        val amp = IntArray(4) { 60 + r.nextInt(120) }
        return IntArray(w * h) { i ->
            val x = (i % w) + shift * w / 180
            val y = i / w
            var v = 40.0 + 60.0 * x / w + 30.0 * y / h
            for (k in 0 until 4) {
                val d = Math.hypot((x - bx[k]).toDouble() / w, (y - by[k]).toDouble() / h)
                v += amp[k] * Math.exp(-d * d * 18)
            }
            (v.toInt() + lift).coerceIn(0, 255)
        }
    }

    private fun shrink(src: IntArray, w: Int, h: Int, tw: Int, th: Int): IntArray =
        IntArray(tw * th) { i ->
            val x0 = (i % tw) * w / tw; val x1 = ((i % tw) + 1) * w / tw
            val y0 = (i / tw) * h / th; val y1 = ((i / tw) + 1) * h / th
            var s = 0; var n = 0
            for (y in y0 until y1) for (x in x0 until x1) { s += src[y * w + x]; n++ }
            s / n
        }

    private fun print(seed: Int, shift: Int = 0, lift: Int = 0, w: Int = 180, h: Int = 160): Long =
        Look.fingerprint(shrink(scene(seed, w, h, shift, lift), w, h, Look.HASH_W, Look.HASH_H))

    @Test fun greyFollowsBrightness() {
        assertEquals(0, Look.grey(0xFF000000.toInt()))
        assertEquals(255, Look.grey(0xFFFFFFFF.toInt()))
        assertTrue(Look.grey(0xFF00FF00.toInt()) > Look.grey(0xFFFF0000.toInt()))
        assertTrue(Look.grey(0xFFFF0000.toInt()) > Look.grey(0xFF0000FF.toInt()))
    }

    @Test fun theSameSceneHasNearlyTheSameFingerprint() {
        for (seed in 1..20) {
            val a = print(seed)
            assertEquals(0, Look.distance(a, print(seed)))
            // A little brighter, a slightly different size, nudged sideways: still the same picture.
            assertTrue(Look.distance(a, print(seed, lift = 12)) <= 3)
            assertTrue(Look.distance(a, print(seed, w = 360, h = 320)) <= 6)
            assertTrue(Look.distance(a, print(seed, shift = 2)) <= 8)
        }
    }

    @Test fun differentScenesHaveDifferentFingerprints() {
        var close = 0
        var pairs = 0
        for (a in 1..30) for (b in a + 1..30) {
            pairs++
            if (Look.distance(print(a), print(b)) <= 6) close++
        }
        // Out of 435 pairs of unrelated scenes, hardly any should be mistaken for look-alikes.
        assertTrue("$close of $pairs unrelated pairs looked alike", close <= pairs / 40)
    }

    @Test fun aBlurredPictureScoresLowerThanASharpOne() {
        val w = 96; val h = 96
        val r = Random(7)
        val sharp = IntArray(w * h) { if (((it % w) / 6 + (it / w) / 6) % 2 == 0) 220 else 30 + r.nextInt(10) }
        fun blur(src: IntArray): IntArray = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            var s = 0; var n = 0
            for (dy in -3..3) for (dx in -3..3) {
                val xx = x + dx; val yy = y + dy
                if (xx in 0 until w && yy in 0 until h) { s += src[yy * w + xx]; n++ }
            }
            s / n
        }
        val soft = blur(sharp)
        val softer = blur(soft)
        assertTrue(Look.sharpness(sharp, w, h) > Look.sharpness(soft, w, h) * 5)
        assertTrue(Look.sharpness(soft, w, h) > Look.sharpness(softer, w, h))
        assertEquals(0f, Look.sharpness(IntArray(w * h) { 128 }, w, h), 0.0001f)
    }

    @Test fun lookAlikesTakenCloseTogetherAreGrouped() {
        val min = 60_000L
        val a = print(1)
        val shots = listOf(
            Look.Shot("a1", a, 0),
            Look.Shot("a2", print(1, lift = 10), 20_000),
            Look.Shot("a3", print(1, shift = 1), 45_000),
            Look.Shot("b1", print(2), 50_000),
            // The same scene again the next day: not a burst, so not grouped with the first three.
            Look.Shot("a4", a, 24 * 60 * min),
            Look.Shot("c1", print(3), 30 * min),
            Look.Shot("c2", print(3), 31 * min),
        )
        val groups = Look.similar(shots)
        assertEquals(listOf(listOf("a1", "a2", "a3"), listOf("c1", "c2")), groups)
        assertEquals(0, Look.similar(listOf(Look.Shot("x", 1L, 0))).size)
    }

    @Test fun textIsTidiedForSearching() {
        assertEquals("total £12.50 thank you", Look.tidyText("  TOTAL   £12.50\nThank\tYou "))
        assertEquals(600, Look.tidyText("ab ".repeat(900)).length)
        assertEquals("", Look.tidyText("  \n "))
    }
}
