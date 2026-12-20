// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Environment
import android.os.Looper
import androidx.exifinterface.media.ExifInterface
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowEnvironment
import uk.jj.torusgallery.core.XmpJpeg
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import kotlin.math.abs

/** The editor, tags written into photos, zip and PDF, bulk rename and the clean-up finders, on real files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StageTwoTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private lateinit var storage: File

    @Before fun setUp() {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        storage = Environment.getExternalStorageDirectory()
        storage.deleteRecursively()
        storage.mkdirs()
        Prefs.init(ctx)
        Prefs.updateWriteMeta(true)
        Meta.clearForTests(ctx)
        for (e in Db.get(ctx).binList()) Db.get(ctx).binRemove(e.id)
    }

    @After fun tearDown() {
        storage.deleteRecursively()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** A picture with a different colour in each quarter: red, green, blue, white. */
    private fun quarters(w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint()
        p.color = Color.RED; c.drawRect(0f, 0f, w / 2f, h / 2f, p)
        p.color = Color.GREEN; c.drawRect(w / 2f, 0f, w.toFloat(), h / 2f, p)
        p.color = Color.BLUE; c.drawRect(0f, h / 2f, w / 2f, h.toFloat(), p)
        p.color = Color.WHITE; c.drawRect(w / 2f, h / 2f, w.toFloat(), h.toFloat(), p)
        return b
    }

    private fun jpeg(name: String, w: Int = 400, h: Int = 300, time: Long = 1_750_000_000_000L, dir: String = "DCIM/Camera"): File {
        val f = File(storage, "$dir/$name")
        f.parentFile!!.mkdirs()
        FileOutputStream(f).use { quarters(w, h).compress(Bitmap.CompressFormat.JPEG, 92, it) }
        f.setLastModified(time)
        return f
    }

    private fun near(colour: Int, r: Int, g: Int, b: Int, slack: Int = 40): Boolean =
        abs(Color.red(colour) - r) <= slack && abs(Color.green(colour) - g) <= slack && abs(Color.blue(colour) - b) <= slack

    // ---------- Editor ----------

    @Test fun turningSwapsTheSidesAndMovesTheCorners() {
        val out = Editing.render(quarters(400, 300), EditSpec(quarter = 1))
        assertEquals(300, out.width)
        assertEquals(400, out.height)
        // A quarter turn clockwise: what was top-left (red) is now top-right; bottom-left (blue) is top-left.
        assertTrue(near(out.getPixel(250, 50), 255, 0, 0))
        assertTrue(near(out.getPixel(50, 50), 0, 0, 255))
    }

    @Test fun flippingMirrorsLeftAndRight() {
        val out = Editing.render(quarters(400, 300), EditSpec(flip = true))
        assertTrue(near(out.getPixel(50, 50), 0, 255, 0))
        assertTrue(near(out.getPixel(350, 50), 255, 0, 0))
    }

    @Test fun croppingKeepsOnlyTheChosenPart() {
        val out = Editing.render(quarters(400, 300), EditSpec(crop = Box(0.5f, 0.5f, 1f, 1f)))
        assertEquals(200, out.width)
        assertEquals(150, out.height)
        assertTrue(near(out.getPixel(100, 75), 255, 255, 255))
        // The crop tool itself shows the whole picture.
        val whole = Editing.render(quarters(400, 300), EditSpec(crop = Box(0.5f, 0.5f, 1f, 1f)), cropped = false)
        assertEquals(400, whole.width)
        // A smaller size is honoured, keeping the shape.
        val small = Editing.render(quarters(400, 300), EditSpec(), maxSide = 100)
        assertEquals(100, small.width)
        assertEquals(75, small.height)
    }

    @Test fun straighteningLeavesNoEmptyCorners() {
        val out = Editing.render(quarters(400, 300), EditSpec(straighten = 20f))
        assertEquals(400, out.width)
        for ((x, y) in listOf(0 to 0, 399 to 0, 0 to 299, 399 to 299)) assertEquals(255, Color.alpha(out.getPixel(x, y)))
        assertTrue(Editing.coverZoom(400f, 300f, 20f) > 1f)
        assertEquals(1f, Editing.coverZoom(400f, 300f, 0f), 0.0001f)
    }

    @Test fun monoTakesTheColourOutAndBrightnessLightens() {
        val mono = Editing.render(quarters(400, 300), EditSpec(filter = "mono"))
        val p = mono.getPixel(50, 50)
        assertTrue(abs(Color.red(p) - Color.green(p)) <= 2 && abs(Color.green(p) - Color.blue(p)) <= 2)
        val bright = Editing.render(quarters(400, 300), EditSpec(brightness = 0.5f))
        assertTrue(Color.blue(bright.getPixel(50, 50)) > 20)
        assertFalse(EditSpec().changed)
        assertTrue(EditSpec(warmth = 0.1f).changed)
    }

    @Test fun aBlurredBoxHidesWhatIsInItAndNothingElse() {
        // Fine black and white stripes: readable detail.
        val src = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        for (x in 0 until 400) for (y in 0 until 300) src.setPixel(x, y, if ((x / 2) % 2 == 0) Color.BLACK else Color.WHITE)
        val out = Editing.render(src, EditSpec(blurs = listOf(Box(0f, 0f, 0.5f, 1f))))
        // Outside the box the stripes are untouched.
        assertEquals(src.getPixel(300, 100), out.getPixel(300, 100))
        assertEquals(src.getPixel(302, 100), out.getPixel(302, 100))
        // Inside, neighbouring stripes have been smeared into the same grey.
        val a = out.getPixel(100, 100)
        val b = out.getPixel(102, 100)
        assertTrue(abs(Color.red(a) - Color.red(b)) < 60)
        assertTrue(Color.red(a) in 40..215)
    }

    @Test fun drawingAndTextLandWhereTheyWerePut() {
        val black = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val line = Stroke(listOf(Pt(0.1f, 0.5f), Pt(0.9f, 0.5f)), Color.RED, 0.05f)
        val out = Editing.render(black, EditSpec(strokes = listOf(line)))
        assertTrue(near(out.getPixel(200, 150), 255, 0, 0))
        assertTrue(near(out.getPixel(200, 40), 0, 0, 0))
        // With a crop, the line stays on the same part of the picture.
        val cropped = Editing.render(black, EditSpec(strokes = listOf(line), crop = Box(0f, 0.25f, 1f, 0.75f)))
        assertEquals(150, cropped.height)
        assertTrue(near(cropped.getPixel(200, 75), 255, 0, 0))
        val text = Editing.render(black, EditSpec(labels = listOf(Label("HHHH", Pt(0.5f, 0.5f), 0.3f, Color.WHITE))))
        var lit = 0
        for (x in 100 until 300 step 4) for (y in 100 until 200 step 4) if (Color.red(text.getPixel(x, y)) > 200) lit++
        assertTrue("The text was not drawn", lit > 20)
    }

    @Test fun savingAsACopyLeavesTheOriginalExactlyAsItWas() {
        val f = jpeg("IMG_1.jpg")
        ExifInterface(f).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:05:01 10:20:30")
            setAttribute(ExifInterface.TAG_MAKE, "TestCam")
            saveAttributes()
        }
        f.setLastModified(1_750_000_000_000L)
        val before = f.readBytes()
        val out = Editing.save(ctx, f, EditSpec(crop = Box(0f, 0f, 0.5f, 1f), filter = "mono"), Editing.SaveOptions())
        idle()
        assertNotNull(out)
        assertEquals("IMG_1_edit.jpg", out!!.name)
        assertArrayEquals(before, f.readBytes())
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(out.path, o)
        assertEquals(200, o.outWidth)
        assertEquals(300, o.outHeight)
        // The date and the camera's name travel with the edit; it sits just after the original in the timeline.
        val exif = ExifInterface(out)
        assertEquals("2026:05:01 10:20:30", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("TestCam", exif.getAttribute(ExifInterface.TAG_MAKE))
        assertEquals(1_750_000_001_000L, out.lastModified())
        // A second edit does not overwrite the first.
        val again = Editing.save(ctx, f, EditSpec(flip = true), Editing.SaveOptions())
        idle()
        assertEquals("IMG_1_edit (2).jpg", again!!.name)
    }

    @Test fun aSidewaysPhotoIsSavedTheRightWayUp() {
        val f = jpeg("IMG_2.jpg", 400, 300)
        ExifInterface(f).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val out = Editing.save(ctx, f, EditSpec(brightness = 0.1f), Editing.SaveOptions())!!
        idle()
        val bmp = BitmapFactory.decodeFile(out.path)
        assertEquals(300, bmp.width)
        assertEquals(400, bmp.height)
        assertEquals(ExifInterface.ORIENTATION_NORMAL, ExifInterface(out).getAttributeInt(ExifInterface.TAG_ORIENTATION, -1))
    }

    @Test fun otherKindsAndSizesCanBeSaved() {
        val f = jpeg("IMG_3.jpg", 400, 300)
        val png = Editing.save(ctx, f, EditSpec(flip = true), Editing.SaveOptions(format = "png", maxSide = 200))!!
        idle()
        assertEquals("IMG_3_edit.png", png.name)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(png.path, o)
        assertEquals(200, o.outWidth)
        assertEquals("image/png", o.outMimeType)
        // Asking to replace a JPEG with a PNG cannot be done in place, so it becomes a copy.
        val other = Editing.save(ctx, f, EditSpec(flip = true), Editing.SaveOptions(asCopy = false, format = "webp"))!!
        idle()
        assertEquals("IMG_3_edit.webp", other.name)
        assertTrue(f.exists())
    }

    @Test fun replacingPutsTheOriginalInTheBinFirst() {
        val f = jpeg("IMG_4.jpg")
        val before = f.readBytes()
        val out = Editing.save(ctx, f, EditSpec(filter = "noir"), Editing.SaveOptions(asCopy = false))
        idle()
        assertEquals(f.path, out!!.path)
        assertFalse(before.contentEquals(f.readBytes()))
        val bin = Db.get(ctx).binList()
        assertEquals(1, bin.size)
        assertEquals(f.path, bin[0].originalPath)
        assertArrayEquals(before, File(bin[0].binPath).readBytes())
    }

    // ---------- Tags, notes and stars ----------

    @Test fun tagsNoteAndStarsAreWrittenIntoThePhotoAndComeBack() {
        val f = jpeg("IMG_5.jpg")
        val missed = Meta.save(ctx, listOf(f)) { PhotoMeta(listOf("Receipts", "plot 14"), "Paid by card", 4) }
        idle()
        assertEquals(0, missed)
        assertEquals(1_750_000_000_000L, f.lastModified())
        val read = XmpJpeg.read(f)!!
        assertEquals(listOf("Receipts", "plot 14"), read.first)
        assertEquals("Paid by card", read.second)
        assertEquals(4, XmpJpeg.readRating(f))
        assertEquals(4, Meta.of(f.path).rating)
        assertTrue(Meta.hasTag(f.path, "receipts"))
        assertTrue(Meta.extra(f.path).contains("paid by card"))
        assertEquals(setOf("Receipts" to 1, "plot 14" to 1), Meta.allTags().toSet())
        // The picture still opens and is the same size.
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        assertEquals(400, o.outWidth)
        // Clearing them takes them out of the file again.
        Meta.save(ctx, listOf(f)) { PhotoMeta() }
        idle()
        assertEquals(0, XmpJpeg.readRating(f))
        assertTrue(Meta.of(f.path).isEmpty)
        assertTrue(Meta.allTags().isEmpty())
    }

    @Test fun withTheSwitchOffNothingIsWrittenIntoThePhoto() {
        Prefs.updateWriteMeta(false)
        val f = jpeg("IMG_6.jpg")
        val before = f.readBytes()
        Meta.save(ctx, listOf(f)) { PhotoMeta(listOf("site"), "", 5) }
        idle()
        assertArrayEquals(before, f.readBytes())
        assertEquals(5, Meta.of(f.path).rating)
    }

    @Test fun tagsFollowAPhotoWhenItIsMovedOrRenamed() {
        val f = jpeg("IMG_7.jpg")
        Meta.save(ctx, listOf(f)) { PhotoMeta(listOf("keep"), "note", 3) }
        idle()
        val moved = Store.moveInto(ctx, listOf(f), File(storage, "Pictures/Other").apply { mkdirs() })
        idle()
        assertEquals(1, moved.size)
        assertTrue(Meta.hasTag(moved[0].to.path, "keep"))
        assertTrue(Meta.of(f.path).isEmpty)
        assertEquals(3, Db.get(ctx).metas()[moved[0].to.path]!!.rating)
    }

    @Test fun anEditedCopyCarriesTheTags() {
        val f = jpeg("IMG_8.jpg")
        Meta.save(ctx, listOf(f)) { PhotoMeta(listOf("fence"), "", 2) }
        idle()
        val out = Editing.save(ctx, f, EditSpec(flip = true), Editing.SaveOptions())!!
        idle()
        assertTrue(Meta.hasTag(out.path, "fence"))
        assertEquals(2, XmpJpeg.readRating(out))
    }

    // ---------- Rename as a set, zip, PDF ----------

    @Test fun renamingASetNumbersThemInOrderAndCanBeUndone() {
        val files = (1..3).map { jpeg("IMG_$it.jpg") }
        Meta.save(ctx, listOf(files[1])) { PhotoMeta(listOf("two"), "", 0) }
        idle()
        val done = Store.renameMany(ctx, files, "Site visit")
        idle()
        assertEquals(listOf("Site visit 001.jpg", "Site visit 002.jpg", "Site visit 003.jpg"), done.map { it.to.name })
        assertTrue(done.all { it.to.exists() && !it.from.exists() })
        assertTrue(Meta.hasTag(done[1].to.path, "two"))
        assertTrue(Store.renameMany(ctx, files, "  ").isEmpty())
        assertEquals(3, Store.moveBack(ctx, done))
        idle()
        assertTrue(files.all { it.exists() })
    }

    @Test fun aZipHoldsThePhotosAndAListOfTheirNotes() {
        val a = jpeg("IMG_1.jpg", time = 1_750_000_000_000L)
        val b = jpeg("IMG_2.jpg", time = 1_750_000_060_000L, dir = "Pictures/Holiday")
        Meta.save(ctx, listOf(a)) { PhotoMeta(listOf("roof", "before"), "North, side", 5) }
        idle()
        val zip = Export.zip("Torus Gallery photos", listOf(MediaItem.of(a), MediaItem.of(b))) {}
        assertNotNull(zip)
        assertTrue(zip!!.path.contains("Documents/Torus Gallery"))
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }.toSet()
            assertEquals(setOf("Camera/IMG_1.jpg", "Holiday/IMG_2.jpg", "notes.csv"), names)
            assertArrayEquals(a.readBytes(), z.getInputStream(z.getEntry("Camera/IMG_1.jpg")).readBytes())
            val csv = z.getInputStream(z.getEntry("notes.csv")).readBytes().toString(Charsets.UTF_8)
            assertTrue(csv.contains("roof; before"))
            assertTrue(csv.contains("\"North, side\""))
        }
    }

    @Test fun aPdfReportIsMadeFromThePhotosOnly() {
        val a = jpeg("IMG_1.jpg")
        val v = File(storage, "DCIM/Camera/clip.mp4").apply { writeBytes(ByteArray(64)) }
        val pdf = Export.pdf("Roof survey", listOf(MediaItem.of(a), MediaItem.of(v))) {}
        assertNotNull(pdf)
        assertTrue(pdf!!.name.startsWith("Roof_survey_report_") || pdf.name.contains("report"))
        val head = pdf.readBytes().copyOfRange(0, 5).toString(Charsets.US_ASCII)
        assertEquals("%PDF-", head)
        assertTrue(pdf.length() > 2000)
        assertEquals(null, Export.pdf("Nothing", listOf(MediaItem.of(v))) {})
    }

    // ---------- Clean up ----------

    @Test fun exactDuplicatesAreFoundAndTheOldestIsKept() {
        val first = jpeg("IMG_1.jpg", time = 1_750_000_000_000L)
        val copy = File(storage, "Download/IMG_1 (1).jpg").apply { parentFile!!.mkdirs(); writeBytes(first.readBytes()); setLastModified(1_750_000_900_000L) }
        val third = File(storage, "Pictures/WhatsApp/IMG-WA0001.jpg").apply { parentFile!!.mkdirs(); writeBytes(first.readBytes()); setLastModified(1_750_000_500_000L) }
        // Same size, different picture: not a duplicate.
        val other = File(storage, "DCIM/Camera/IMG_2.jpg").apply { writeBytes(first.readBytes().also { it[it.size - 3] = 7 }) }
        val lone = jpeg("IMG_3.jpg", 500, 300)
        val found = Cleanup.duplicates(listOf(first, copy, third, other, lone).map { MediaItem.of(it) })
        assertEquals(1, found.groups.size)
        assertEquals(listOf(first.path, third.path, copy.path), found.groups[0].items.map { it.path })
        assertEquals(setOf(third.path, copy.path), found.spare.map { it.path }.toSet())
        assertEquals(first.length() * 2, found.bytes)
        assertNotEquals(other.path, found.groups[0].items[0].path)
    }

    @Test fun bigVideosAndOldScreenshotsAreListed() {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        val oldShot = jpeg("Screenshot_1.jpg", time = now - 45 * day, dir = "DCIM/Screenshots")
        val newShot = jpeg("Screenshot_2.jpg", time = now - 2 * day, dir = "DCIM/Screenshots")
        val photo = jpeg("IMG_1.jpg", time = now - 400 * day)
        val shots = Cleanup.oldScreenshots(listOf(oldShot, newShot, photo).map { MediaItem.of(it) }, now)
        assertEquals(listOf(oldShot.path), shots.loose.map { it.path })
        fun video(name: String, size: Long) = MediaItem(File(storage, name), true, now, now / 1000, size, storage.path, "x")
        val vids = Cleanup.bigVideos(listOf(video("a.mp4", 60L shl 20), video("b.mp4", 10L shl 20), video("c.mp4", 900L shl 20)))
        assertEquals(listOf("c.mp4", "a.mp4"), vids.loose.map { it.name })
        assertEquals(960L shl 20, vids.bytes)
    }
}
