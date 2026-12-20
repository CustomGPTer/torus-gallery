// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.jj.torusgallery.core.ForegroundRule.End
import uk.jj.torusgallery.core.ForegroundRule.Kind

class ForegroundRuleTest {
    private val t0 = 1_000_000L

    @Test fun staysOnWhileCameraIsOpen() {
        val r = ForegroundRule(t0)
        assertEquals(End.NONE, r.check(null, true, t0 + 500))
        assertEquals(End.NONE, r.check(Kind.CAMERA, true, t0 + 1000))
        for (s in 2..600) assertEquals(End.NONE, r.check(Kind.CAMERA, true, t0 + s * 1000L))
    }

    @Test fun endsSoonAfterCameraCloses() {
        val r = ForegroundRule(t0)
        r.check(Kind.CAMERA, true, t0 + 1000)
        assertEquals(End.NONE, r.check(Kind.OTHER, true, t0 + 5000))
        assertEquals(End.NONE, r.check(Kind.OTHER, true, t0 + 6000))
        assertEquals(End.CAMERA_CLOSED, r.check(Kind.OTHER, true, t0 + 7500))
    }

    @Test fun briefHopAwayDoesNotEndIt() {
        val r = ForegroundRule(t0)
        r.check(Kind.CAMERA, true, t0 + 1000)
        assertEquals(End.NONE, r.check(Kind.OTHER, true, t0 + 5000))
        assertEquals(End.NONE, r.check(Kind.CAMERA, true, t0 + 6000))
        assertEquals(End.NONE, r.check(Kind.OTHER, true, t0 + 9000))
        assertEquals(End.NONE, r.check(Kind.OTHER, true, t0 + 10_000))
    }

    @Test fun systemPopUpOverCameraIsIgnored() {
        val r = ForegroundRule(t0)
        r.check(Kind.CAMERA, true, t0 + 1000)
        for (s in 2..60) assertEquals(End.NONE, r.check(Kind.NEUTRAL, true, t0 + s * 1000L))
    }

    @Test fun otherAppBeforeCameraOpensDoesNotEndIt() {
        val r = ForegroundRule(t0)
        // Torus Gallery's own screen is still showing for a moment before the camera appears.
        assertEquals(End.NONE, r.check(Kind.OTHER, true, t0 + 500))
        assertEquals(End.NONE, r.check(Kind.OTHER, true, t0 + 4000))
        assertEquals(End.NONE, r.check(Kind.CAMERA, true, t0 + 5000))
    }

    @Test fun endsIfCameraNeverOpens() {
        val r = ForegroundRule(t0)
        assertEquals(End.NONE, r.check(Kind.OTHER, true, t0 + 19_000))
        assertEquals(End.CAMERA_NEVER_OPENED, r.check(Kind.OTHER, true, t0 + 20_000))
    }

    @Test fun shortScreenOffIsFineLongOneEnds() {
        val r = ForegroundRule(t0)
        r.check(Kind.CAMERA, true, t0 + 1000)
        assertEquals(End.NONE, r.check(Kind.CAMERA, false, t0 + 10_000))
        assertEquals(End.NONE, r.check(Kind.CAMERA, false, t0 + 40_000))
        assertEquals(End.NONE, r.check(Kind.CAMERA, true, t0 + 45_000))
        assertEquals(End.NONE, r.check(Kind.CAMERA, false, t0 + 50_000))
        assertEquals(End.SCREEN_OFF, r.check(Kind.CAMERA, false, t0 + 110_000))
    }

    @Test fun neverRunsForever() {
        val r = ForegroundRule(t0)
        r.check(Kind.CAMERA, true, t0 + 1000)
        assertEquals(End.TOO_LONG, r.check(Kind.CAMERA, true, t0 + 3 * 60 * 60 * 1000L))
    }
}
