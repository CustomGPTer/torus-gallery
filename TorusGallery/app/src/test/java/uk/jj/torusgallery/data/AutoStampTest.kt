// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jj.torusgallery.R
import uk.jj.torusgallery.core.Stamp
import java.io.File
import java.util.Locale
import java.util.TimeZone

/**
 * Stamps real picture files from start to finish, using Android's own picture
 * and lettering code, and measures where the letters landed against the
 * Samsung sample (a 1450 x 2576 photo whose watermark ran from 95 to 629
 * across and 2432 to 2463 down).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AutoStampTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var ctx: Context
    private lateinit var oldLocale: Locale
    private lateinit var oldZone: TimeZone

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        oldLocale = Locale.getDefault()
        oldZone = TimeZone.getDefault()
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
    }

    @After fun tearDown() {
        Locale.setDefault(oldLocale)
        TimeZone.setDefault(oldZone)
    }

    private fun resource(name: String, saveAs: String = name): File {
        val f = File(tmp.root, saveAs)
        javaClass.classLoader!!.getResourceAsStream(name)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    /** Kept so the result can be opened with ordinary picture tools after the tests. */
    private fun keep(f: File, name: String) {
        File("build/test-output").mkdirs()
        f.copyTo(File("build/test-output/$name"), overwrite = true)
    }

    private class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** The smallest box round every near-white dot in the given part of the stored picture. */
    private fun ink(f: File, x0: Int, y0: Int, x1: Int, y1: Int): Box? {
        val bmp = BitmapFactory.decodeFile(f.absolutePath)!!
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1
        val row = IntArray(x1 - x0)
        for (y in y0 until y1) {
            bmp.getPixels(row, 0, x1 - x0, x0, y, x1 - x0, 1)
            for (i in row.indices) {
                val p = row[i]
                if (((p shr 16) and 0xFF) > 235 && ((p shr 8) and 0xFF) > 235 && (p and 0xFF) > 235) {
                    val x = x0 + i
                    if (x < l) l = x
                    if (x > r) r = x
                    if (y < t) t = y
                    if (y > b) b = y
                }
            }
        }
        bmp.recycle()
        return if (r < 0) null else Box(l, t, r, b)
    }

    private fun near(what: String, want: Int, got: Int, slack: Int) =
        assertTrue("$what: wanted $want, got $got", Math.abs(want - got) <= slack)

    @Test fun theAppsOwnLetteringLoads() {
        assertNotNull(ctx.resources.getFont(R.font.roboto_bold))
    }

    @Test fun sameSizeAndPlaceAsTheSamsungWatermark() {
        val f = resource("stamp_portrait.jpg")
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, f, true, false, false))
        keep(f, "stamp-time.jpg")
        val box = ink(f, 0, 2200, 1450, 2576)!!
        near("left", 95, box.left, 2)
        near("right", 629, box.right, 3)
        near("top", 2432, box.top, 2)
        near("bottom", 2463, box.bottom, 2)
        // Nothing else on the photo was touched.
        assertNull(ink(f, 0, 0, 1450, 2200))
    }

    @Test fun photoKeepsItsSizeDetailsAndTime() {
        val f = resource("stamp_portrait.jpg")
        val before = Stamp.exifBlock(f)!!
        val time = 1_795_000_000_000L
        f.setLastModified(time)
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, f, true, true, false))
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, b)
        assertEquals(1450, b.outWidth)
        assertEquals(2576, b.outHeight)
        // The camera's details block is back on the front, byte for byte.
        assertArrayEquals(before, Stamp.exifBlock(f))
        val exif = ExifInterface(f)
        assertEquals("2026:11:18 05:56:12", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("samsung", exif.getAttribute(ExifInterface.TAG_MAKE))
        assertEquals(53.48012, exif.latLong!![0], 0.00001)
        assertEquals(-2.24310, exif.latLong!![1], 0.00001)
        assertEquals(time, f.lastModified())
        // Nothing left lying about in the folder.
        assertEquals(listOf(f.name), tmp.root.list()!!.toList())
    }

    @Test fun coordinatesGoOnASecondLineUnderneath() {
        val f = resource("stamp_portrait.jpg")
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, f, true, true, false))
        keep(f, "stamp-time-coords.jpg")
        // First line exactly where it was.
        val first = ink(f, 0, 2200, 1450, 2470)!!
        near("first line top", 2432, first.top, 2)
        near("first line left", 95, first.left, 2)
        // Second line below it, starting at the same place, and clear of the bottom edge.
        val second = ink(f, 0, 2475, 1450, 2576)!!
        near("second line left", 95, second.left, 4)
        assertTrue(second.top > 2470)
        assertTrue(second.bottom < 2560)
    }

    @Test fun coordinatesAloneTakeTheSamsungPlace() {
        val f = resource("stamp_portrait.jpg")
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, f, false, true, false))
        keep(f, "stamp-coords.jpg")
        val box = ink(f, 0, 2200, 1450, 2576)!!
        near("top", 2432, box.top, 2)
        near("left", 95, box.left, 4)
    }

    @Test fun photoWithNoLocationGetsTheTimeOnly() {
        val f = resource("stamp_wide_nogps.jpg")
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, f, true, true, false))
        keep(f, "stamp-wide.jpg")
        // A wide photo: same letter size, same gaps from the left and the bottom.
        val box = ink(f, 0, 0, 2576, 1450)!!
        near("left", 95, box.left, 2)
        near("right", 629, box.right, 3)
        near("top", 1450 - (2576 - 2432), box.top, 2)
        near("bottom", 1450 - (2576 - 2463), box.bottom, 2)
    }

    @Test fun coordinatesOnlyAndNoLocationLeavesThePhotoAlone() {
        val f = resource("stamp_wide_nogps.jpg")
        val before = f.readBytes()
        assertEquals(AutoStamp.Result.SKIPPED, AutoStamp.stamp(ctx, f, false, true, false))
        assertArrayEquals(before, f.readBytes())
    }

    @Test fun photoStoredOnItsSideIsStampedTheRightWayUp() {
        // Stored 2576 x 1450 with a note to turn it clockwise, so it is shown 1450 x 2576.
        val f = resource("stamp_sideways.jpg")
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, f, true, false, false))
        keep(f, "stamp-sideways.jpg")
        assertEquals(6, ExifInterface(f).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1))
        // Shown (x, y) is stored (y, 1450 - x): the letters run up the stored picture's right-hand end.
        val box = ink(f, 0, 0, 2576, 1450)!!
        near("stored left", 2432, box.left, 2)
        near("stored right", 2463, box.right, 2)
        near("stored top", 1450 - 629, box.top, 3)
        near("stored bottom", 1450 - 95, box.bottom, 2)
    }

    @Test fun twentyFourHourClockIsShorter() {
        val a = resource("stamp_portrait.jpg", "a.jpg")
        val b = resource("stamp_portrait.jpg", "b.jpg")
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, a, true, false, false))
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, b, true, false, true))
        assertTrue(ink(b, 0, 2200, 1450, 2576)!!.right < ink(a, 0, 2200, 1450, 2576)!!.right)
    }

    @Test fun motionPhotoIsLeftExactlyAsItWas() {
        val f = resource("stamp_portrait.jpg")
        f.appendBytes(ByteArray(50_000) { 5 } + "MotionPhoto_Data".toByteArray() + ByteArray(2000) { 6 })
        val before = f.readBytes()
        assertEquals(AutoStamp.Result.SKIPPED, AutoStamp.stamp(ctx, f, true, true, false))
        assertArrayEquals(before, f.readBytes())
    }

    @Test fun otherKindsOfFileAreLeftAlone() {
        val heic = resource("stamp_portrait.jpg", "photo.heic")
        val before = heic.readBytes()
        assertEquals(AutoStamp.Result.SKIPPED, AutoStamp.stamp(ctx, heic, true, true, false))
        assertArrayEquals(before, heic.readBytes())

        // A PNG wearing a .jpg name.
        val png = File(tmp.root, "really-png.jpg")
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        png.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val pngBefore = png.readBytes()
        assertEquals(AutoStamp.Result.SKIPPED, AutoStamp.stamp(ctx, png, true, true, false))
        assertArrayEquals(pngBefore, png.readBytes())

        val junk = File(tmp.root, "junk.jpg")
        junk.writeBytes("not a picture".toByteArray())
        assertEquals(AutoStamp.Result.SKIPPED, AutoStamp.stamp(ctx, junk, true, true, false))
        assertEquals(AutoStamp.Result.SKIPPED, AutoStamp.stamp(ctx, File(tmp.root, "missing.jpg"), true, true, false))
    }

    @Test fun photoTooBigToRedrawIsLeftAlone() {
        // Make the file claim to be 12000 x 9000 (108 MP) by changing the size written in its header.
        val f = resource("stamp_portrait.jpg")
        val b = f.readBytes()
        var i = 2
        while (true) {
            val m = b[i + 1].toInt() and 0xFF
            if (m == 0xC0 || m == 0xC2) break
            i += 2 + (((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF))
        }
        b[i + 5] = (9000 shr 8).toByte(); b[i + 6] = 9000.toByte()
        b[i + 7] = (12000 shr 8).toByte(); b[i + 8] = 12000.toByte()
        f.writeBytes(b)
        assertEquals(AutoStamp.Result.SKIPPED, AutoStamp.stamp(ctx, f, true, true, false))
        assertArrayEquals(b, f.readBytes())
    }

    @Test fun stampingTwiceStillLeavesAGoodPhoto() {
        // Not something the app does, but the file must survive it.
        val f = resource("stamp_portrait.jpg")
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, f, true, false, false))
        assertEquals(AutoStamp.Result.DONE, AutoStamp.stamp(ctx, f, true, false, false))
        assertEquals("2026:11:18 05:56:12", ExifInterface(f).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        near("left", 95, ink(f, 0, 2200, 1450, 2576)!!.left, 2)
    }
}
