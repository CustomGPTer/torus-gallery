// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import kotlin.math.max

/**
 * Perspective correction in the editor: buildings that lean in when the camera pointed up, or a sign shot
 * from one side. Each setting runs from -1 to 1. The part of the picture inside a four-sided shape is
 * stretched out to fill the whole frame, so the corners are never left empty; what lies outside the shape
 * is lost, as with a crop.
 */
object Keystone {
    /** At full strength an edge is pulled in by this much of the picture's width or height, at each end. */
    const val MOST = 0.2f

    fun isFlat(upright: Float, sideways: Float): Boolean = upright == 0f && sideways == 0f

    /**
     * The four corners, in the picture's own pixels, of the part that is stretched to fill it: top-left,
     * top-right, bottom-right, bottom-left, as x, y pairs. [upright] above 0 widens the top (for walls
     * that lean in towards the top); below 0 widens the bottom. [sideways] above 0 lengthens the left
     * edge; below 0 the right.
     */
    fun quad(w: Float, h: Float, upright: Float, sideways: Float): FloatArray {
        val u = upright.coerceIn(-1f, 1f)
        val s = sideways.coerceIn(-1f, 1f)
        val top = max(u, 0f) * MOST * w
        val bottom = max(-u, 0f) * MOST * w
        val left = max(s, 0f) * MOST * h
        val right = max(-s, 0f) * MOST * h
        return floatArrayOf(
            top, left,
            w - top, right,
            w - bottom, h - right,
            bottom, h - left,
        )
    }

    /** The whole picture's four corners, in the same order. */
    fun frame(w: Float, h: Float): FloatArray = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
}
