// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * The arithmetic behind faces and people. No Android in it, so all of it is tested on the build computer.
 *
 * A face is described by 128 numbers (from the face recogniser). Two faces of the same person point in
 * nearly the same direction; the cosine of the angle between them is their likeness, from -1 to 1.
 */
object FaceMath {
    const val SIZE = 112
    /** A face joins a person when it is at least this like them. */
    const val JOIN = 0.40f
    /** Faces not yet anyone's are grouped together when at least this alike (a little stricter). */
    const val GROUP = 0.45f
    /** Two unnamed people this alike are the same person and are put together. */
    const val MERGE = 0.55f
    /** A new person is made once this many faces look alike. */
    const val MIN_FACES = 3

    /**
     * Where the eyes, nose and mouth corners sit in the 112 x 112 picture the recogniser expects
     * (left eye, right eye, nose, left and right mouth corners, as seen in the picture).
     */
    val REFERENCE = floatArrayOf(
        38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f,
    )

    fun pack(v: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (x in v) bb.putFloat(x)
        return bb.array()
    }

    fun unpack(b: ByteArray): FloatArray {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.size / 4) { bb.getFloat() }
    }

    fun normalised(v: FloatArray): FloatArray {
        var s = 0.0
        for (x in v) s += x.toDouble() * x
        val n = sqrt(s).toFloat()
        return if (n <= 0f) v.copyOf() else FloatArray(v.size) { v[it] / n }
    }

    /** Likeness of two faces already [normalised]. */
    fun likeness(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    /** The middle of a set of normalised faces, normalised again. */
    fun centre(faces: List<FloatArray>): FloatArray {
        val n = faces.firstOrNull()?.size ?: return FloatArray(0)
        val sum = FloatArray(n)
        for (f in faces) for (i in 0 until n) sum[i] += f[i]
        return normalised(sum)
    }

    /**
     * The turn, size change and shift that best lays [points] (five x,y pairs) over [REFERENCE], by least
     * squares. Returned as [a, b, tx, ty]: x' = a x - b y + tx, y' = b x + a y + ty.
     */
    fun similarity(points: FloatArray, target: FloatArray = REFERENCE): FloatArray {
        val n = points.size / 2
        var mx = 0.0; var my = 0.0; var ux = 0.0; var uy = 0.0
        for (i in 0 until n) { mx += points[2 * i]; my += points[2 * i + 1]; ux += target[2 * i]; uy += target[2 * i + 1] }
        mx /= n; my /= n; ux /= n; uy /= n
        var sxx = 0.0; var num1 = 0.0; var num2 = 0.0
        for (i in 0 until n) {
            val x = points[2 * i] - mx; val y = points[2 * i + 1] - my
            val u = target[2 * i] - ux; val v = target[2 * i + 1] - uy
            sxx += x * x + y * y
            num1 += x * u + y * v
            num2 += x * v - y * u
        }
        val a = if (sxx > 0) num1 / sxx else 1.0
        val b = if (sxx > 0) num2 / sxx else 0.0
        val tx = ux - (a * mx - b * my)
        val ty = uy - (b * mx + a * my)
        return floatArrayOf(a.toFloat(), b.toFloat(), tx.toFloat(), ty.toFloat())
    }

    /**
     * Puts five points in the order the recogniser expects: the eye further left in the picture first,
     * then the other eye, the nose, then the mouth corners left to right.
     */
    fun ordered(leftEye: FloatArray, rightEye: FloatArray, nose: FloatArray, mouthA: FloatArray, mouthB: FloatArray): FloatArray {
        val (e1, e2) = if (leftEye[0] <= rightEye[0]) leftEye to rightEye else rightEye to leftEye
        val (m1, m2) = if (mouthA[0] <= mouthB[0]) mouthA to mouthB else mouthB to mouthA
        return floatArrayOf(e1[0], e1[1], e2[0], e2[1], nose[0], nose[1], m1[0], m1[1], m2[0], m2[1])
    }

    /** The best person for a face, or null when nobody is alike enough. [avoid] is a person it was taken out of. */
    fun bestPerson(face: FloatArray, people: Map<Long, FloatArray>, avoid: Long = 0L, join: Float = JOIN): Long? {
        var best: Long? = null
        var bestScore = join
        for ((id, c) in people) {
            if (id == avoid) continue
            val s = likeness(face, c)
            if (s >= bestScore) { bestScore = s; best = id }
        }
        return best
    }

    /**
     * Groups faces nobody has yet: each joins the first group whose middle it is alike enough to,
     * otherwise starts a group. Returns the groups as lists of indexes into [faces].
     */
    fun group(faces: List<FloatArray>, threshold: Float = GROUP): List<List<Int>> {
        val groups = ArrayList<MutableList<Int>>()
        val centres = ArrayList<FloatArray>()
        val sums = ArrayList<FloatArray>()
        for ((i, f) in faces.withIndex()) {
            var best = -1
            var bestScore = threshold
            for (g in centres.indices) {
                val s = likeness(f, centres[g])
                if (s >= bestScore) { bestScore = s; best = g }
            }
            if (best < 0) {
                groups.add(mutableListOf(i)); sums.add(f.copyOf()); centres.add(f.copyOf())
            } else {
                groups[best].add(i)
                val sum = sums[best]
                for (k in sum.indices) sum[k] += f[k]
                centres[best] = normalised(sum)
            }
        }
        return groups
    }

    /** How good a shot is for its faces: open eyes count most, then smiles. Null when it has no faces. */
    fun shotScore(eyes: List<Float>, smiles: List<Float>): Float? {
        val e = eyes.filter { it >= 0f }
        if (e.isEmpty()) return null
        val s = smiles.filter { it >= 0f }
        return 0.8f * e.minOrNull()!! + 0.2f * (if (s.isEmpty()) 0.5f else s.average().toFloat())
    }
}
