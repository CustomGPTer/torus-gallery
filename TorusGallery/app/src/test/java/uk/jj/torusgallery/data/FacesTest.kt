// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jj.torusgallery.core.FaceMath
import java.io.File
import java.io.FileOutputStream

/**
 * A stand-in for ML Kit: a "face" is a square of one pure colour. It reports where the square is and where its
 * eyes, nose and mouth would be. A square with a black bar across its top half has its eyes shut.
 */
class SquareFinder : FaceFinder {
    override fun find(picture: Bitmap): List<FoundFace> {
        val out = ArrayList<FoundFace>()
        for (c in COLOURS) {
            var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1
            for (y in 0 until picture.height step 2) for (x in 0 until picture.width step 2) {
                if (picture.getPixel(x, y) == c) { l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); b = maxOf(b, y) }
            }
            if (r < 0) continue
            val w = (r - l).toFloat(); val h = (b - t).toFloat()
            val pts = floatArrayOf(
                l + 0.3f * w, t + 0.35f * h, l + 0.7f * w, t + 0.35f * h, l + 0.5f * w, t + 0.55f * h,
                l + 0.35f * w, t + 0.78f * h, l + 0.65f * w, t + 0.78f * h,
            )
            val shut = picture.getPixel(l + (w * 0.5f).toInt(), t + (h * 0.1f).toInt()) == Color.BLACK
            out.add(FoundFace(RectF(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat()), pts, if (shut) 0.05f else 0.95f, 0.5f))
        }
        return out
    }

    companion object {
        val COLOURS = intArrayOf(Color.rgb(230, 30, 30), Color.rgb(30, 30, 230), Color.rgb(30, 200, 30))
    }
}

/** A stand-in for the recogniser: describes a lined-up face by its average colour. Two different colours are strangers. */
class ColourEmbedder : FaceEmbedder {
    var calls = 0
    override fun embed(rgb: FloatArray): FloatArray {
        calls++
        val plane = FaceMath.SIZE * FaceMath.SIZE
        // Only the middle of the lined-up face: the background round a lined-up face is not part of it.
        var r = 0f; var g = 0f; var b = 0f; var n = 0
        for (y in 40 until 80) for (x in 36 until 76) {
            val i = y * FaceMath.SIZE + x
            r += rgb[i]; g += rgb[plane + i]; b += rgb[2 * plane + i]; n++
        }
        r /= n; g /= n; b /= n
        val v = FloatArray(128)
        // Strongest colour wins its own direction; a white (unlined) middle gives a direction of its own too.
        v[0] = maxOf(0f, r - (g + b) / 2); v[1] = maxOf(0f, g - (r + b) / 2); v[2] = maxOf(0f, b - (r + g) / 2)
        v[3] = minOf(r, g, b) / 4f
        return v
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FacesTest {
    private lateinit var dir: File
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val embedder = ColourEmbedder()

    @Before fun setUp() {
        dir = File(app.cacheDir, "faces").apply { deleteRecursively(); mkdirs() }
        Faces.clearForTests()
        Db.get(app).forgetAllFaces()
        Faces.finderFactory = { SquareFinder() }
        Faces.embedderFactory = { embedder }
    }

    @After fun tearDown() {
        Db.get(app).forgetAllFaces()
        dir.deleteRecursively()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** A photo with a face of each given colour (index into [SquareFinder.COLOURS]); [shut] closes the first face's eyes. */
    private fun photo(name: String, vararg colours: Int, shut: Boolean = false): Pair<File, Long> {
        val bmp = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val p = Paint()
        colours.forEachIndexed { i, col ->
            p.color = SquareFinder.COLOURS[col]
            val x = 80f + i * 400f
            c.drawRect(x, 150f, x + 240f, 390f, p)
            if (shut && i == 0) { p.color = Color.BLACK; c.drawRect(x + 60f, 155f, x + 180f, 175f, p) }
        }
        val f = File(dir, name)
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f to f.lastModified() / 1000
    }

    @Test fun facesAreFoundGroupedIntoPeopleNamedAndCorrected() {
        val photos = listOf(
            photo("a1.png", 0), photo("a2.png", 0), photo("a3.png", 0), photo("a4.png", 0, shut = true),
            photo("b1.png", 1), photo("b2.png", 1), photo("b3.png", 1),
            photo("ab.png", 0, 1),
            photo("g1.png", 2), photo("g2.png", 2),
            photo("empty.png"),
        )
        assertEquals(11, Faces.scan(app, photos))
        idle()
        assertEquals(11, embedder.calls)
        // Red and blue are three or more photos each: two people. Green is only in two: not yet anyone.
        assertEquals(2, Faces.people.size)
        val red = Faces.people.first { "a1.png" in it.paths.joinToString() }
        val blue = Faces.people.first { it.id != red.id }
        assertEquals(setOf("a1.png", "a2.png", "a3.png", "a4.png", "ab.png"), red.paths.map { File(it).name }.toSet())
        assertEquals(setOf("b1.png", "b2.png", "b3.png", "ab.png"), blue.paths.map { File(it).name }.toSet())
        assertEquals(11, Faces.scannedCount)
        assertNotNull("Each person has a small picture of their face", Faces.thumb(app, red.coverPath, red.coverN))

        // Looking again finds nothing new to do.
        assertEquals(0, Faces.scan(app, photos))

        // A third green photo makes green a person.
        val more = photos + photo("g3.png", 2)
        Faces.scan(app, more)
        idle()
        assertEquals(3, Faces.people.size)

        // Names, and search by name.
        Faces.rename(app, red.id, "Anna")
        idle()
        val ab = File(dir, "ab.png").path
        assertEquals(listOf("Anna"), Faces.namesIn(ab))
        assertTrue(Faces.extra(ab).contains("anna"))
        assertEquals("Anna", Faces.people.first().name)

        // A photo that is not Anna is taken out, and stays out when faces are grouped again.
        val a1 = File(dir, "a1.png").path
        Faces.notThisPerson(app, red.id, listOf(a1))
        idle()
        assertTrue(a1 !in Faces.person(red.id)!!.paths)
        Faces.groupLoose(Db.get(app)); Faces.forget(app); idle()
        assertTrue(a1 !in Faces.person(red.id)!!.paths)

        // Blue is Anna too: put together, keeping her name.
        Faces.merge(app, blue.id, red.id)
        idle()
        assertEquals(2, Faces.people.size)
        assertEquals(7, Faces.person(red.id)!!.count)
        assertNull(Faces.person(blue.id))

        // Open eyes make a better shot.
        assertTrue(Faces.quality(File(dir, "a2.png").path)!! > Faces.quality(File(dir, "a4.png").path)!!)
        assertNull(Faces.quality(File(dir, "empty.png").path))

        // A photo leaving the gallery takes its faces with it.
        Store.forgetGone(app, listOf(File(dir, "a2.png")))
        idle()
        assertTrue(Faces.person(red.id)!!.paths.none { it.endsWith("a2.png") })

        Faces.forgetAll(app)
        idle()
        assertTrue(Faces.people.isEmpty())
    }

    @Test fun theBestLookAlikeIsTheOneWithOpenEyes() {
        val photos = listOf(photo("x1.png", 0, shut = true), photo("x2.png", 0), photo("x3.png", 0))
        Faces.scan(app, photos)
        idle()
        val items = photos.map { MediaItem.of(it.first) }
        val best = Cleanup.best(items)
        assertTrue(best.first().name != "x1.png")
        assertEquals("x1.png", best.last().name)
    }
}
