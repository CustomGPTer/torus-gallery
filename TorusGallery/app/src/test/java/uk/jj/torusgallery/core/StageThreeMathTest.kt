// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StageThreeMathTest {
    @Test fun theStraightCurveChangesNothing() {
        val t = Curve.table(Curve.FLAT)
        for (v in 0..255) assertEquals(v, t[v])
        assertTrue(Curve.isFlat(Curve.FLAT))
        assertFalse(Curve.isFlat(Curve.PRESETS[1].ys))
    }

    @Test fun curvesPassThroughTheirPointsAndNeverDoubleBack() {
        for (p in Curve.PRESETS) {
            val t = Curve.table(p.ys)
            for (i in 1..255) assertTrue("${p.name} goes down at $i", t[i] >= t[i - 1])
            for (k in Curve.XS.indices) {
                val v = (Curve.XS[k] * 255).toInt()
                assertEquals("${p.name} misses point $k", p.ys[k] * 255f, t[v].toFloat(), 2.5f)
            }
        }
        // Contrast: shadows darker, highlights brighter, middle unchanged.
        val strong = Curve.table(Curve.PRESETS.first { it.name == "Strong contrast" }.ys)
        assertTrue(strong[64] < 64)
        assertTrue(strong[191] > 191)
        assertEquals(128f, strong[128].toFloat(), 2f)
        // A point dragged above the top stays at the top.
        assertEquals(1f, Curve.moved(Curve.FLAT, 2, 1.7f)[2])
    }

    @Test fun curveIsUsedOnEachColourAndLeavesTransparencyAlone() {
        val t = IntArray(256) { 255 - it }
        val px = intArrayOf(0x80102030.toInt())
        Curve.apply(px, t)
        assertEquals(0x80EFDFCF.toInt(), px[0])
    }

    @Test fun perspectiveKeepsInsideThePicture() {
        assertTrue(Keystone.isFlat(0f, 0f))
        val flat = Keystone.quad(400f, 300f, 0f, 0f)
        assertEquals(Keystone.frame(400f, 300f).toList(), flat.toList())
        for (u in listOf(-1f, -0.4f, 0.5f, 1f)) for (s in listOf(-1f, 0f, 0.7f)) {
            val q = Keystone.quad(400f, 300f, u, s)
            for (i in 0 until 4) {
                assertTrue(q[i * 2] in 0f..400f)
                assertTrue(q[i * 2 + 1] in 0f..300f)
            }
        }
        // Walls leaning in: the top of the part kept is narrower than the bottom.
        val up = Keystone.quad(400f, 300f, 1f, 0f)
        assertEquals(80f, up[0], 0.01f)
        assertEquals(320f, up[2], 0.01f)
        assertEquals(400f, up[4], 0.01f)
        assertEquals(0f, up[6], 0.01f)
    }

    @Test fun numberPlatesAreRecognised() {
        // British plates of every age, as the reader gives them.
        assertTrue(Plates.looksLike("AB12 CDE", 300f, 70f))
        assertTrue(Plates.looksLike("LV70 XYZ", 300f, 70f))
        assertTrue(Plates.looksLike("A123 BCD", 300f, 70f))
        assertTrue(Plates.looksLike("ABC 123D", 300f, 70f))
        assertTrue(Plates.looksLike("ABC 123", 260f, 70f))
        // The reader's usual slip: O for 0 among the numbers.
        assertTrue(Plates.looksLike("AB1O CDE", 300f, 70f))
        // Elsewhere: letters and numbers in a strip.
        assertTrue(Plates.looksLike("B-MW 4521", 340f, 70f))
        // Not plates.
        assertFalse(Plates.looksLike("SALE", 200f, 60f))
        assertFalse(Plates.looksLike("£12.99", 200f, 60f))
        assertFalse(Plates.looksLike("01234 567890", 400f, 60f))
        assertFalse(Plates.looksLike("AB12 CDE", 80f, 70f))
        assertFalse(Plates.looksLike("OPEN 24 HOURS", 400f, 60f))
    }

    @Test fun burstsAreFoundByTimingAndByName() {
        val t = 1_700_000_000_000L
        val shots = ArrayList<Shot>()
        // Four shots 200 ms apart: a burst.
        for (i in 0 until 4) shots.add(Shot("/c/a$i.jpg", "a$i.jpg", "/c", t + i * 200))
        // Two shots close together: too few.
        shots.add(Shot("/c/b0.jpg", "b0.jpg", "/c", t + 60_000))
        shots.add(Shot("/c/b1.jpg", "b1.jpg", "/c", t + 60_300))
        // Three shots a minute apart: not a burst.
        for (i in 0 until 3) shots.add(Shot("/c/c$i.jpg", "c$i.jpg", "/c", t + 120_000 + i * 60_000))
        // Close in time but in another album: not part of the first.
        shots.add(Shot("/d/x.jpg", "x.jpg", "/d", t + 100))
        // A Pixel burst, named.
        shots.add(Shot("/c/00000IMG_00000_BURST20231021101010_COVER.jpg", "00000IMG_00000_BURST20231021101010_COVER.jpg", "/c", t + 900_000))
        shots.add(Shot("/c/00001IMG_00001_BURST20231021101010.jpg", "00001IMG_00001_BURST20231021101010.jpg", "/c", t + 905_000))
        val found = Bursts.find(shots)
        assertEquals(2, found.size)
        assertEquals(2, found[0].size)
        assertTrue(found[0].first().name.contains("BURST"))
        assertEquals(listOf("a0.jpg", "a1.jpg", "a2.jpg", "a3.jpg"), found[1].map { it.name })
    }

    @Test fun renameStyles() {
        val t = java.util.Calendar.getInstance().apply { set(2026, 11, 17, 14, 32, 5) }.timeInMillis
        assertEquals("Site visit 007", RenameStyle.NUMBERED.name("Site visit", 7, 3, t))
        assertEquals("2026-12-17 Site visit 0012", RenameStyle.DATE_NAME.name("Site visit", 12, 4, t))
        assertEquals("2026-12-17 14.32.05", RenameStyle.DATE_TIME.name("", 1, 3, t))
        assertFalse(RenameStyle.DATE_TIME.needsName)
    }
}
