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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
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
 * Stage 2 on the real screens: People (found, named, opened), trips and On this day, with a made-up phone.
 * Pictures of each screen are saved to app/build/test-output/screens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi", shadows = [AllFilesEnvironment::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StageTwoScreensTest {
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
        // Anna (red) in five photos, Ben (blue) in three, one with both.
        for (i in 0 until 5) photo(File(storage, "DCIM/Camera/anna_$i.png"), now - (i + 1) * 3_600_000L, intArrayOf(0))
        for (i in 0 until 3) photo(File(storage, "DCIM/Camera/ben_$i.png"), now - (i + 7) * 3_600_000L, intArrayOf(1))
        photo(File(storage, "DCIM/Camera/both.png"), now - 11 * 3_600_000L, intArrayOf(0, 1))
        // On this day: one year and three years ago.
        photo(File(storage, "DCIM/Camera/lastyear.png"), now - 365 * day)
        photo(File(storage, "DCIM/Camera/threeyears.png"), now - (3 * 365 + 1) * day)
        // Home in Rochdale, and four days in Paris, two months ago.
        for (i in 0 until 10) photo(File(storage, "DCIM/Camera/home_$i.jpg"), now - (70 + i) * day, at = 53.617 to -2.155)
        for (i in 0 until 8) photo(File(storage, "DCIM/Camera/paris_$i.jpg"), now - 60 * day + i * 10 * 3_600_000L, at = 48.857 + i * 0.002 to 2.352)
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
        Faces.finderFactory = { SquareFinder() }
        Faces.embedderFactory = { ColourEmbedder() }
        // The real picture reader needs a phone; this stand-in sees nothing.
        uk.jj.torusgallery.data.Indexer.clearForTests()
        uk.jj.torusgallery.data.Indexer.reader = object : uk.jj.torusgallery.data.PictureReader {
            override fun read(picture: Bitmap, rotation: Int): Pair<String, List<String>> = "" to emptyList()
        }
    }

    @After fun tearDown() {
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

    @Test fun peopleTripsAndOnThisDay() {
        launch()
        val app = org.robolectric.RuntimeEnvironment.getApplication()

        // On this day, on the Photos tab.
        rule.onNodeWithText("On this day").assertExists()
        rule.onAllNodesWithText("2 photos", substring = true).onFirst().assertExists()
        snap("s01_on_this_day")

        // Faces: looked for (as the phone would while charging), then the People card on Albums.
        Faces.scan(app, Faces.listPhotos(app))
        settle(800)
        assertEquals(2, Faces.people.size)
        // Places, for trips.
        Places.request(app, Library.all)
        val end = System.currentTimeMillis() + 30_000
        do settle(300) while ((Places.running || Library.all.any { Places.spots[it.path] == null }) && System.currentTimeMillis() < end)
        rule.onNodeWithText("Albums").performClick()
        settle(1500)
        rule.onNodeWithText("People").assertExists()
        rule.onAllNodesWithText("Trips").onFirst().assertExists()
        rule.onAllNodesWithText("On this day").onFirst().assertExists()
        snap("s02_albums_people_trips")

        // The trip opens as an album of its eight photos.
        val trip = rule.onAllNodesWithText(", ", substring = true).fetchSemanticsNodes().size
        assertTrue(trip >= 1)
        rule.onAllNodesWithText("8 items").onFirst().performClick()
        settle(1500)
        rule.onAllNodesWithText("8 items", substring = true).onFirst().assertExists()
        snap("s03_trip")
        rule.onNodeWithContentDescription("Back").performClick()
        settle(800)

        // People: name the first person.
        rule.onNodeWithText("People").performClick()
        settle(1500)
        rule.onAllNodesWithText("Add a name").onFirst().assertExists()
        snap("s04_people")
        rule.onAllNodesWithText("Add a name").onFirst().performClick()
        settle(1500)
        snap("s05_person")
        rule.onNodeWithContentDescription("Name").assertExists()
        // The name box is a pop-up with a blinking cursor, which never lets the build computer's test settle, so
        // the name is saved the way its Save button saves it.
        val unnamed = Faces.people.first { it.name.isBlank() && it.count == 6 }
        Faces.rename(app, unnamed.id, "Anna")
        settle(1500)
        assertTrue(Faces.people.any { it.name == "Anna" })
        rule.onAllNodesWithText("Anna").onFirst().assertExists()
        snap("s06_person_named")

        // A photo that is not her comes out.
        val anna = Faces.people.first { it.name == "Anna" }
        val before = anna.count
        val one = Library.all.first { it.path in anna.paths }
        rule.onAllNodesWithContentDescription(one.name).onFirst().performTouchInput { longClick() }
        settle(800)
        rule.onNodeWithText("Not Anna").performClick()
        settle(1500)
        assertEquals(before - 1, Faces.people.first { it.name == "Anna" }.count)

        // Search finds her by name.
        rule.onNodeWithContentDescription("Back").performClick()
        settle(800)
        rule.onNodeWithContentDescription("Back").performClick()
        settle(800)
        rule.onNodeWithText("Search").performClick()
        settle(800)
        rule.onNodeWithText("Search your photos").performTextInput("anna")
        settle(1500)
        snap("s07_search_by_name")
    }
}
