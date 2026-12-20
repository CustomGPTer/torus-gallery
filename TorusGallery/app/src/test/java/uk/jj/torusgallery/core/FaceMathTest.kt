// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FaceMathTest {
    private fun random(seed: Int) = Random(seed).let { r -> FaceMath.normalised(FloatArray(128) { r.nextFloat() * 2 - 1 }) }

    /** A face like [base], with a little noise: the same person in another photo. */
    private fun near(base: FloatArray, seed: Int, noise: Float = 0.08f): FloatArray {
        val r = Random(seed)
        return FaceMath.normalised(FloatArray(base.size) { base[it] + (r.nextFloat() * 2 - 1) * noise })
    }

    @Test fun liningUpMatchesOpenCvsOwnArithmetic() {
        // OpenCV's estimateAffinePartial2D for these points gave [[0.58526, 0.00959, -80.7672], [-0.00959, 0.58526, -52.0725]].
        val t = FaceMath.similarity(floatArrayOf(200f, 180f, 260f, 182f, 231f, 215f, 205f, 250f, 255f, 251f))
        assertEquals(0.585255f, t[0], 1e-4f)
        assertEquals(-0.009590f, t[1], 1e-4f)
        assertEquals(-80.7672f, t[2], 1e-2f)
        assertEquals(-52.0725f, t[3], 1e-2f)
        // Points already where the recogniser wants them need no change.
        val same = FaceMath.similarity(FaceMath.REFERENCE)
        assertArrayEquals(floatArrayOf(1f, 0f, 0f, 0f), same, 1e-4f)
    }

    @Test fun eyesAndMouthCornersAreOrderedLeftToRight() {
        val p = FaceMath.ordered(floatArrayOf(80f, 50f), floatArrayOf(40f, 52f), floatArrayOf(60f, 70f), floatArrayOf(75f, 90f), floatArrayOf(45f, 91f))
        assertArrayEquals(floatArrayOf(40f, 52f, 80f, 50f, 60f, 70f, 45f, 91f, 75f, 90f), p, 0f)
    }

    @Test fun facesSurviveBeingStored() {
        val f = random(1)
        assertArrayEquals(f, FaceMath.unpack(FaceMath.pack(f)), 0f)
        assertEquals(1f, FaceMath.likeness(f, f), 1e-5f)
    }

    @Test fun alikeFacesGroupAndStrangersDoNot() {
        val anna = random(10); val ben = random(20); val cara = random(30)
        val faces = listOf(near(anna, 1), near(ben, 2), near(anna, 3), near(cara, 4), near(ben, 5), near(anna, 6), near(ben, 7))
        val groups = FaceMath.group(faces).map { it.toSet() }.toSet()
        assertEquals(setOf(setOf(0, 2, 5), setOf(1, 4, 6), setOf(3)), groups)
        // Random strangers are nowhere near alike.
        assertTrue(FaceMath.likeness(anna, ben) < 0.3f)
    }

    @Test fun aNewFaceGoesToThePersonItLooksLikeUnlessTakenOutOfThem() {
        val anna = random(10); val ben = random(20)
        val people = mapOf(1L to FaceMath.centre(listOf(near(anna, 1), near(anna, 2))), 2L to FaceMath.centre(listOf(near(ben, 3))))
        assertEquals(1L, FaceMath.bestPerson(near(anna, 9), people))
        assertEquals(2L, FaceMath.bestPerson(near(ben, 9), people))
        assertNull(FaceMath.bestPerson(random(99), people))
        assertNull("A face taken out of Anna is not put back with her", FaceMath.bestPerson(near(anna, 9), people, avoid = 1L))
    }

    @Test fun aShotWithOpenEyesBeatsOneWithClosedEyes() {
        val open = FaceMath.shotScore(listOf(0.95f, 0.9f), listOf(0.8f, 0.2f))!!
        val blink = FaceMath.shotScore(listOf(0.95f, 0.05f), listOf(0.9f, 0.9f))!!
        assertTrue(open > blink)
        assertNull(FaceMath.shotScore(emptyList(), emptyList()))
        assertNull(FaceMath.shotScore(listOf(-1f), listOf(-1f)))
    }
}
