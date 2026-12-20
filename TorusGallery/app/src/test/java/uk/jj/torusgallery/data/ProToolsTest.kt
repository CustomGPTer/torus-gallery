// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Environment
import android.os.Looper
import androidx.exifinterface.media.ExifInterface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import uk.jj.torusgallery.OnThisDayWidget
import uk.jj.torusgallery.core.Curve
import uk.jj.torusgallery.core.RenameStyle
import java.io.File
import java.io.FileOutputStream

/** Stage 3's tools on real pictures and files: perspective, curves, blurring for sharing, resize and convert, rename by date. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProToolsTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private lateinit var storage: File

    @Before fun setUp() {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        storage = Environment.getExternalStorageDirectory()
        storage.deleteRecursively()
        storage.mkdirs()
        Prefs.init(ctx)
        Meta.clearForTests(ctx)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private val realFaces = Redact.faces
    private val realLines = Redact.lines

    @After fun tearDown() {
        storage.deleteRecursively()
        Redact.faces = realFaces
        Redact.lines = realLines
    }

    /** A picture with a white border, a grey middle and a red square, so changes can be measured. */
    private fun picture(w: Int = 400, h: Int = 300): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.WHITE)
        val p = Paint()
        p.color = Color.rgb(100, 100, 100)
        c.drawRect(40f, 40f, w - 40f, h - 40f, p)
        p.color = Color.RED
        c.drawRect(w / 2f - 30f, h / 2f - 30f, w / 2f + 30f, h / 2f + 30f, p)
        return b
    }

    private fun jpeg(name: String, w: Int = 400, h: Int = 300, date: String = "2025:06:01 10:20:30"): File {
        val f = File(storage, "DCIM/Camera/$name")
        f.parentFile!!.mkdirs()
        FileOutputStream(f).use { picture(w, h).compress(Bitmap.CompressFormat.JPEG, 95, it) }
        ExifInterface(f.path).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
            setLatLong(53.5, -2.2)
            saveAttributes()
        }
        return f
    }

    @Test fun perspectiveFillsTheFrameAndStretchesTheTop() {
        val src = picture()
        val out = Editing.render(src, EditSpec(upright = 1f))
        assertEquals(400, out.width)
        assertEquals(300, out.height)
        // No empty corners: the top corners now show what was a little way in from them.
        assertEquals(255, Color.alpha(out.getPixel(1, 1)))
        assertEquals(255, Color.alpha(out.getPixel(398, 1)))
        // The top is stretched wider: at the top, the grey starts further from the left edge than it did.
        fun firstGrey(b: Bitmap, y: Int): Int = (0 until b.width).indexOfFirst { Color.red(b.getPixel(it, y)) < 160 }
        val was = firstGrey(src, 150)
        val now = firstGrey(out, 150)
        assertTrue("grey started at $was, now at $now", now in 0 until was)
        // Nothing changes when it is left at zero.
        val same = Editing.render(src, EditSpec())
        assertEquals(src.getPixel(200, 150), same.getPixel(200, 150))
    }

    @Test fun theToneCurveDarkensShadowsAndBrightensHighlights() {
        val src = picture()
        val strong = Curve.PRESETS.first { it.name == "Strong contrast" }.ys
        val out = Editing.render(src, EditSpec(curve = strong))
        val before = Color.red(src.getPixel(60, 60))
        val after = Color.red(out.getPixel(60, 60))
        assertTrue("grey 100 should go darker, was $after", after < before - 10)
        assertEquals(255, Color.red(out.getPixel(5, 5)))
        // Big pictures are done in bands: the last rows are changed too.
        val tall = Bitmap.createBitmap(3000, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(100, 100, 100)) }
        val done = Editing.render(tall, EditSpec(curve = strong))
        assertEquals(Color.red(done.getPixel(5, 5)), Color.red(done.getPixel(2995, 199)))
        assertTrue(Color.red(done.getPixel(2995, 199)) < 90)
    }

    @Test fun facesAndPlatesAreFoundAndBlurredInTheSharedCopyOnly() {
        val f = jpeg("street.jpg")
        Redact.faces = { listOf(RectF(170f, 120f, 230f, 180f)) }
        Redact.lines = {
            listOf(
                ReadLine("AB12 CDE", RectF(40f, 230f, 160f, 260f)),
                ReadLine("SALE", RectF(250f, 50f, 330f, 80f)),
            )
        }
        val stage = Editing.render(BitmapFactory.decodeFile(f.path), EditSpec(), cropped = false)
        val faces = Redact.findFaces(stage)
        val plates = Redact.findPlates(stage)
        assertEquals(1, faces.size)
        assertEquals(1, plates.size)
        // Made a little bigger than what was found.
        assertTrue(faces[0].l < 170f / 400f && faces[0].r > 230f / 400f)
        // Finding again adds nothing twice.
        assertTrue(Redact.fresh(faces + plates, Redact.findFaces(stage)).isEmpty())

        val before = f.readBytes()
        val shared = Editing.forSharing(ctx, f, EditSpec(blurs = faces + plates))
        assertNotNull(shared)
        shared!!
        // The photo itself is untouched.
        assertTrue(before.contentEquals(f.readBytes()))
        // The copy has a plain name and nothing hidden in it.
        assertTrue(shared.name.startsWith("Photo_"))
        val exif = ExifInterface(shared.path)
        assertNull(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertNull(exif.latLong)
        // The red square under the face box is blurred into blocks with its surroundings: not pure red any more at its edge.
        val out = BitmapFactory.decodeFile(shared.path)
        val edge = out.getPixel(172, 150)
        assertTrue("the face's edge should be blurred", Color.green(edge) > 30)
        shared.delete()
    }

    @Test fun resizeAndConvertMakeCopiesBesideTheOriginal() {
        val f = jpeg("big.jpg", 800, 600)
        Meta.save(ctx, listOf(f)) { PhotoMeta(tags = listOf("site")) }
        shadowOf(Looper.getMainLooper()).idle()
        val png = Convert.one(ctx, f, "png", 400, 90)
        assertNotNull(png)
        png!!
        assertEquals("big_400.png", png.name)
        assertEquals(f.parentFile, png.parentFile)
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(png.path, b)
        assertEquals(400, b.outWidth)
        assertEquals(300, b.outHeight)
        assertTrue(f.isFile)
        assertEquals(listOf("site"), Meta.of(png.path).tags)
        // A size bigger than the photo keeps the photo's own size.
        val webp = Convert.one(ctx, f, "webp", 3840, 80)!!
        BitmapFactory.decodeFile(webp.path, b)
        assertEquals(800, b.outWidth)
        assertEquals("big.webp", webp.name)
        // JPEG keeps the date and place.
        val jpg = Convert.one(ctx, f, "jpg", 720, 90)!!
        val exif = ExifInterface(jpg.path)
        assertEquals("2025:06:01 10:20:30", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertNotNull(exif.latLong)
        // Videos and GIFs are not offered.
        assertTrue(!Convert.canConvert("clip.mp4") && !Convert.canConvert("fun.gif") && Convert.canConvert("x.heic"))
    }

    @Test fun copiesAreTurnedAndMirroredTheWayTheCameraSays() {
        fun marked(name: String, orientation: Int): File {
            val f = File(storage, "DCIM/Camera/$name")
            f.parentFile!!.mkdirs()
            val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawColor(Color.WHITE)
            c.drawRect(0f, 0f, 60f, 60f, Paint().apply { color = Color.BLUE })
            FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            ExifInterface(f.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString()); saveAttributes() }
            return f
        }
        fun blueAt(f: File): String {
            val b = BitmapFactory.decodeFile(f.path)
            assertEquals(300, b.width)
            assertEquals(400, b.height)
            fun blue(x: Int, y: Int) = Color.blue(b.getPixel(x, y)) > 200 && Color.red(b.getPixel(x, y)) < 60
            return when {
                blue(10, 10) -> "top left"
                blue(289, 10) -> "top right"
                blue(10, 389) -> "bottom left"
                blue(289, 389) -> "bottom right"
                else -> "none"
            }
        }
        assertEquals("top right", blueAt(Convert.one(ctx, marked("r90.png", ExifInterface.ORIENTATION_ROTATE_90), "png", 0, 90)!!))
        assertEquals("top left", blueAt(Convert.one(ctx, marked("tp.png", ExifInterface.ORIENTATION_TRANSPOSE), "png", 0, 90)!!))
        assertEquals("bottom right", blueAt(Convert.one(ctx, marked("tv.png", ExifInterface.ORIENTATION_TRANSVERSE), "png", 0, 90)!!))
        assertEquals("bottom left", blueAt(Convert.one(ctx, marked("r270.png", ExifInterface.ORIENTATION_ROTATE_270), "png", 0, 90)!!))
    }

    @Test fun aMirroredPhotoIsEditedAndBlurredTheWayItWasShown() {
        // Stored 400 x 300 with a fine red and blue check in its top-left corner, and noted as "transposed"
        // (mirrored and on its side): shown 300 x 400 with the check still top left.
        val f = File(storage, "DCIM/Camera/mirrored.jpg")
        f.parentFile!!.mkdirs()
        val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.WHITE)
        for (x in 0 until 80) for (y in 0 until 80) b.setPixel(x, y, if ((x / 2 + y / 2) % 2 == 0) Color.RED else Color.BLUE)
        FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ExifInterface(f.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_TRANSPOSE.toString()); saveAttributes() }
        val shown = Export.loadScaled(f, 2000)!!
        assertEquals(300, shown.width)
        assertEquals(400, shown.height)
        fun checked(p: Int) = (Color.red(p) > 200 && Color.blue(p) < 60) || (Color.blue(p) > 200 && Color.red(p) < 60)
        assertTrue(checked(shown.getPixel(10, 10)))

        // Blurring the top-left corner as shown blurs the check, in the shared copy.
        val shared = Editing.forSharing(ctx, f, EditSpec(blurs = listOf(Box(0f, 0f, 0.3f, 0.25f))))!!
        val out = BitmapFactory.decodeFile(shared.path)
        assertEquals(300, out.width)
        assertEquals(400, out.height)
        // Blurred into big blocks: neighbouring dots inside a block are the same colour, where the check
        // changes from red to blue every two dots.
        fun near(a: Int, b: Int) = Math.abs(Color.red(a) - Color.red(b)) + Math.abs(Color.blue(a) - Color.blue(b)) < 60
        assertTrue("the check is not in the top-left corner", Color.green(out.getPixel(19, 19)) < 150)
        assertTrue("the check was not blurred", (18..21).all { near(out.getPixel(it, 19), out.getPixel(18, 19)) })
        assertTrue("something other than the check was blurred", Color.green(out.getPixel(10, 390)) > 230 && Color.green(out.getPixel(290, 10)) > 230)
        assertTrue(!near(shown.getPixel(18, 19), shown.getPixel(20, 19)))
        // White stays white where nothing was blurred.
        assertTrue(Color.green(out.getPixel(250, 350)) > 230)
        shared.delete()

        // A saved edit comes out the same way up as it was shown.
        val saved = Editing.save(ctx, f, EditSpec(brightness = 0.01f), Editing.SaveOptions(format = "png"))!!
        val s = BitmapFactory.decodeFile(saved.path)
        assertEquals(300, s.width)
        assertEquals(400, s.height)
        assertTrue(checked(s.getPixel(10, 10)))
        assertTrue(!checked(s.getPixel(10, 390)) && !checked(s.getPixel(290, 10)))
    }

    @Test fun onlyTheCamerasPhotosCanBeBursts() {
        val t = 1_700_000_000_000L
        fun item(dir: String, name: String, time: Long) = MediaItem(File(storage, "$dir/$name"), false, time, time / 1000, 1000, File(storage, dir).path, dir.substringAfterLast('/'))
        val list = (0 until 4).map { item("DCIM/Camera", "c$it.jpg", t + it * 100) } +
            (0 until 6).map { item("Download", "d$it.jpg", t) } +
            (0 until 5).map { item("Pictures/WhatsApp", "w$it.jpg", t + 5000) } +
            (0 until 2).map { item("Pictures/Old", "00000IMG_0000${it}_BURST20231021101010.jpg", t + 9000 + it) }
        val found = BurstList.find(list)
        assertEquals(2, found.size)
        assertTrue(found.all { b -> b.all { it.dir.contains("DCIM/Camera") || it.name.contains("BURST") } })
    }

    @Test fun aSetIsRenamedByTheDateAndTimeTaken() {
        val a = jpeg("IMG_1.jpg")
        val b = jpeg("IMG_2.jpg")
        val c = jpeg("IMG_3.jpg")
        val t = java.util.Calendar.getInstance().apply { set(2026, 11, 17, 14, 32, 5); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        val taken = mapOf(a.path to t, b.path to t, c.path to t + 61_000)
        val done = Store.renameMany(ctx, listOf(a, b, c), "", RenameStyle.DATE_TIME) { taken[it.path]!! }
        assertEquals(
            listOf("2026-12-17 14.32.05.jpg", "2026-12-17 14.32.05 2.jpg", "2026-12-17 14.33.06.jpg"),
            done.map { it.to.name },
        )
        // A name is needed for the numbered styles.
        assertTrue(Store.renameMany(ctx, done.map { it.to }, "  ", RenameStyle.DATE_NAME).isEmpty())
    }

    @Test fun theOnThisDayWidgetMovesOnEachHourAndSaysHowLongAgo() {
        val now = java.util.Calendar.getInstance().apply { set(2026, 11, 17, 9, 0, 0) }.timeInMillis
        val two = java.util.Calendar.getInstance().apply { set(2024, 11, 17, 12, 0, 0) }.timeInMillis
        val list = listOf(OnThisDayWidget.Found("/a.jpg", two), OnThisDayWidget.Found("/b.jpg", two - 365L * 86_400_000))
        val first = OnThisDayWidget.pick(list, now)!!
        val next = OnThisDayWidget.pick(list, now + 3_600_000)!!
        assertTrue(first.path != next.path)
        assertNull(OnThisDayWidget.pick(emptyList(), now))
        assertEquals("2024  ·  2 years ago", OnThisDayWidget.caption(two, now))
    }
}
