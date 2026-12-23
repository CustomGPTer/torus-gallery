// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Environment
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ActivityScenario
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowEnvironment
import uk.jj.torusgallery.data.ColourEmbedder
import uk.jj.torusgallery.data.Db
import uk.jj.torusgallery.data.Faces
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Meta
import uk.jj.torusgallery.data.Places
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.SquareFinder
import java.io.File
import java.io.FileOutputStream

/**
 * Stage 3 on the real screens: perspective and curves, blurring before sharing, resize and convert,
 * renaming by date, bursts and the slideshow, with a made-up phone.
 * Pictures of each screen are saved to app/build/test-output/screens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi", shadows = [AllFilesEnvironment::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StageThreeScreensTest {
    @get:Rule val rule = createEmptyComposeRule()

    private lateinit var storage: File
    private var scenario: ActivityScenario<MainActivity>? = null
    private val out = File("build/test-output/screens").apply { mkdirs() }
    private val day = 86_400_000L
    private var n = 0

    private fun photo(file: File, time: Long, faces: IntArray = intArrayOf(), at: Pair<Double, Double>? = null) {
        file.parentFile?.mkdirs()
        val w = 900; val h = 600
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val palette = listOf(0xFF1B4965.toInt() to 0xFF62B6CB.toInt(), 0xFF2D6A4F.toInt() to 0xFF95D5B2.toInt(), 0xFF6B705C.toInt() to 0xFFDDBEA9.toInt())
        val (a, b) = palette[n % palette.size]
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, b, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        faces.forEachIndexed { i, col ->
            p.isAntiAlias = false
            p.color = SquareFinder.COLOURS[col]
            val x = 80f + i * 400f
            c.drawRect(x, 150f, x + 240f, 390f, p)
        }
        n++
        p.color = Color.rgb(n * 37 % 256, n * 91 % 256, n * 53 % 256)
        c.drawRect(4f, h - 12f, 10f + n % 7, h - 4f, p)
        // PNG keeps the face colours exact for the stand-in face finder; trips need JPEG for the GPS.
        if (at == null) {
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } else {
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            ExifInterface(file.path).apply { setLatLong(at.first, at.second); saveAttributes() }
        }
        bmp.recycle()
        file.setLastModified(time)
    }

    @Before fun setUp() {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        storage = Environment.getExternalStorageDirectory()
        storage.deleteRecursively()
        storage.mkdirs()
        val now = System.currentTimeMillis()
        for (i in 0 until 4) photo(File(storage, "DCIM/Camera/site_$i.jpg"), now - (i + 1) * 3_600_000L, at = 53.6 to -2.1)
        photo(File(storage, "DCIM/Camera/street.jpg"), now - 6 * 3_600_000L, intArrayOf(0), at = 53.6 to -2.1)
        // A burst: four shots in one second, a day ago.
        val burst = (now - day) / 1000 * 1000
        for (i in 0 until 4) photo(File(storage, "DCIM/Camera/burst_$i.jpg"), burst + i * 200L, at = 53.6 to -2.1)
        Robolectric.setupContentProvider(FakeMedia::class.java, "media")
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        coil.Coil.setImageLoader(coil.ImageLoader.Builder(app).crossfade(false).build())
        Prefs.updateIntroDone(true)
        Prefs.updateColumns(4)
        Prefs.updateTheme(Prefs.THEME_DARK)
        Prefs.updateStartTab(Prefs.TAB_PHOTOS)
        Prefs.updateLockOn(false)
        Prefs.updateFaces(true)
        Meta.clearForTests(app)
        try {
            val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null)
            (cache as MutableMap<*, *>).clear()
        } catch (_: Throwable) {
        }
        Places.clearForTests()
        Places.useGazetteer(null)
        Faces.clearForTests()
        Db.get(app).forgetAllFaces()
        for (e in Db.get(app).binList()) Db.get(app).binRemove(e.id)
        Faces.finderFactory = { SquareFinder() }
        // Stand-ins for the face finder and text reader used by Blur: one face and one number plate.
        uk.jj.torusgallery.data.Redact.faces = { listOf(android.graphics.RectF(80f, 150f, 320f, 390f)) }
        uk.jj.torusgallery.data.Redact.lines = {
            listOf(uk.jj.torusgallery.data.ReadLine("AB12 CDE", android.graphics.RectF(500f, 450f, 760f, 510f)))
        }
        Faces.embedderFactory = { ColourEmbedder() }
        // The real picture reader needs a phone; this stand-in sees nothing.
        uk.jj.torusgallery.data.Indexer.clearForTests()
        uk.jj.torusgallery.data.Indexer.reader = object : uk.jj.torusgallery.data.PictureReader {
            override fun read(picture: Bitmap, rotation: Int): Pair<String, List<String>> = "" to emptyList()
        }
    }

    private val realFaces = uk.jj.torusgallery.data.Redact.faces
    private val realLines = uk.jj.torusgallery.data.Redact.lines

    @After fun tearDown() {
        uk.jj.torusgallery.data.Redact.faces = realFaces
        uk.jj.torusgallery.data.Redact.lines = realLines
        scenario?.close()
        Db.get(org.robolectric.RuntimeEnvironment.getApplication()).forgetAllFaces()
        storage.deleteRecursively()
    }

    private fun settle(ms: Long = 1500) {
        val end = System.currentTimeMillis() + ms
        rule.mainClock.autoAdvance = false
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            rule.mainClock.advanceTimeBy(40)
            Thread.sleep(30)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.mainClock.advanceTimeByFrame()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val end = System.currentTimeMillis() + 15_000
        while (!Library.loaded && System.currentTimeMillis() < end) settle(200)
        assertTrue("The library never finished loading", Library.loaded)
        settle(3000)
    }

    private fun windows(): List<android.view.View> {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val field = global.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return (field.get(instance) as List<android.view.View>).filter { it.width > 0 && it.height > 0 && it.isShown }
    }

    private fun snap(name: String) {
        settle(600)
        val all = windows()
        val base = all.first()
        val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.BLACK)
        for (v in all) {
            val at = IntArray(2)
            v.getLocationOnScreen(at)
            canvas.save()
            canvas.translate(at[0].toFloat(), at[1].toFloat())
            v.draw(canvas)
            canvas.restore()
        }
        FileOutputStream(File(out, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    @Test fun perspectiveCurvesAndBlurBeforeSharing() {
        launch()
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val target = Library.all.first { it.name == "site_0.jpg" }
        rule.onAllNodesWithContentDescription(target.name).onFirst().performClick()
        settle(2000)
        rule.onNodeWithText("Edit").performClick()
        settle(3000)
        // Perspective, in the Crop tool.
        rule.onNodeWithText("Perspective").performClick()
        settle(800)
        rule.onNodeWithContentDescription("Upright").performSemanticsAction(SemanticsActions.SetProgress) { it(0.6f) }
        settle(2000)
        rule.onNodeWithText("+60").assertExists()
        snap("t01_perspective")
        // Curves.
        rule.onNodeWithText("Curves").performClick()
        settle(800)
        rule.onNodeWithContentDescription("Tone curve").assertExists()
        rule.onNodeWithText("Strong contrast").performClick()
        settle(2000)
        snap("t02_curves")
        rule.onNodeWithText("Save").performClick()
        settle(1200)
        rule.onAllNodesWithText("Save").onLast().performClick()
        settle(4000)
        val made = File(target.file.parentFile, "site_0_edit.jpg")
        assertTrue("The edited copy was not saved", made.exists())
        rule.onNodeWithContentDescription("Back").performClick()
        settle(1500)

        // Blur faces and plates, then share.
        val street = Library.all.first { it.name == "street.jpg" }
        rule.onAllNodesWithContentDescription(street.name).onFirst().performClick()
        settle(2000)
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Blur faces and plates, then share").performClick()
        settle(4000)
        rule.onNodeWithText("Blur, then share").assertExists()
        rule.onNodeWithText("Find faces").assertExists()
        rule.onNodeWithText("Remove the last box").assertExists()
        snap("t03_blur_share")
        val before = street.file.readBytes()
        rule.onNodeWithText("Share").performClick()
        settle(4000)
        val started = shadowOf(app).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_CHOOSER, started?.action)
        val shared = File(app.cacheDir, "share").listFiles()!!.filter { it.name.startsWith("Photo_") }
        assertEquals(1, shared.size)
        assertTrue(before.contentEquals(street.file.readBytes()))
        // The face area in the shared copy is blocks, not the pure red square.
        val sent = android.graphics.BitmapFactory.decodeFile(shared[0].path)
        assertTrue(sent.getPixel(90, 160) != SquareFinder.COLOURS[0])
    }

    @Test fun resizeConvertAndRenameBySet() {
        launch()
        val a = Library.all.first { it.name == "site_0.jpg" }
        val b = Library.all.first { it.name == "site_1.jpg" }
        rule.onAllNodesWithContentDescription(a.name).onFirst().performTouchInput { longClick() }
        settle(800)
        rule.onAllNodesWithContentDescription(b.name).onFirst().performClick()
        settle(600)
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Resize or convert").performClick()
        settle(800)
        rule.onNodeWithText("Make copies").assertExists()
        rule.onNodeWithText("720 px").performClick()
        rule.onNodeWithText("PNG (lossless)").performClick()
        settle(600)
        snap("t04_resize_convert")
        rule.onNodeWithText("Make copies").performClick()
        settle(4000)
        val dir = a.file.parentFile!!
        for (n in listOf("site_0_720.png", "site_1_720.png")) {
            val f = File(dir, n)
            assertTrue("$n was not made", f.exists())
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            assertEquals(720, o.outWidth)
            assertEquals(480, o.outHeight)
        }
        assertTrue(a.file.exists() && b.file.exists())

        // Rename the two by the date and time they were taken.
        rule.onAllNodesWithContentDescription(a.name).onFirst().performTouchInput { longClick() }
        settle(800)
        rule.onAllNodesWithContentDescription(b.name).onFirst().performClick()
        settle(600)
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Rename as a set").performClick()
        settle(800)
        rule.onNodeWithText("Date and time taken").performClick()
        settle(600)
        snap("t05_rename_set")
        rule.onNodeWithText("Rename").performClick()
        settle(2500)
        assertTrue(!a.file.exists() && !b.file.exists())
        val renamed = dir.listFiles()!!.filter { Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}\\.\\d{2}\\.\\d{2}\\.jpg$").matches(it.name) }
        assertEquals(2, renamed.size)
    }

    @Test fun burstsAndTheSlideshow() {
        launch()
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        rule.onNodeWithText("Albums").performClick()
        settle(2500)
        rule.onNodeWithText("Bursts").performClick()
        settle(2500)
        rule.onNodeWithText("4 shots", substring = true).assertExists()
        rule.onNodeWithText("Best").assertExists()
        snap("t06_bursts")
        rule.onNodeWithText("Keep the best").performClick()
        settle(2500)
        assertEquals(3, Db.get(app).binList().size)
        assertEquals(1, Library.all.count { it.name.startsWith("burst_") })
        rule.onNodeWithContentDescription("Back").performClick()
        settle(1200)

        // A slideshow of the Camera album.
        rule.onNodeWithText("Camera").performClick()
        settle(2000)
        rule.onNodeWithContentDescription("Slideshow").performClick()
        settle(2500)
        val first = Library.items(uk.jj.torusgallery.data.Source.Dir(File(storage, "DCIM/Camera").path)).first { !it.isVideo }
        rule.onAllNodesWithContentDescription(first.name).onFirst().performClick()
        settle(1500)
        rule.onNodeWithText("Choose music").assertExists()
        rule.onNodeWithText("Slideshow", substring = true).assertExists()
        snap("t07_slideshow")
        fun shown(): Int {
            val t = rule.onNodeWithText("Slideshow  ·", substring = true).fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text }
            return Regex("(\\d+) of").find(t)!!.groupValues[1].toInt()
        }
        rule.onNodeWithContentDescription("Pause").performClick()
        settle(600)
        val was = shown()
        rule.onNodeWithContentDescription("Next photo").performClick()
        settle(1500)
        assertEquals(was % 6 + 1, shown())
        // Paused, it stays put.
        settle(6000)
        assertEquals(was % 6 + 1, shown())
        rule.onNodeWithContentDescription("Play").performClick()
        settle(600)
        rule.onNodeWithContentDescription("Pause").assertExists()
        rule.onNodeWithContentDescription("Close the slideshow").performClick()
        settle(1200)
        rule.onNodeWithContentDescription("Slideshow").assertExists()
    }
}
