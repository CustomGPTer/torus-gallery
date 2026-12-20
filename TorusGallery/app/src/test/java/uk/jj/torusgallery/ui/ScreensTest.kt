// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Environment
import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.core.app.ActivityScenario
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.Db
import uk.jj.torusgallery.data.Favs
import uk.jj.torusgallery.data.Indexer
import uk.jj.torusgallery.data.Meta
import uk.jj.torusgallery.data.PictureReader
import uk.jj.torusgallery.data.Smart
import uk.jj.torusgallery.data.Source
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import java.io.File
import java.io.FileOutputStream

/** A stand-in for the phone's media index: it lists whatever photo files are in the test's storage folder. */
class FakeMedia : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val cols = projection ?: arrayOf("_data")
        val c = MatrixCursor(cols)
        val root = Environment.getExternalStorageDirectory()
        root.walkTopDown().filter { it.isFile && Naming.isMedia(it.name) }.forEach { f ->
            val row = arrayOfNulls<Any>(cols.size)
            for ((i, col) in cols.withIndex()) {
                row[i] = when (col) {
                    "_data" -> f.path
                    "_size" -> f.length()
                    "date_modified", "date_added" -> f.lastModified() / 1000
                    "datetaken" -> null
                    "media_type" -> if (Naming.isVideo(f.name)) 3 else 1
                    "duration" -> if (Naming.isVideo(f.name)) 7000L else null
                    else -> 0
                }
            }
            c.addRow(row)
        }
        return c
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0
}

/**
 * Starts the real app on the build computer, with a made-up phone full of
 * photos, walks through its screens, checks what they show, and saves a
 * picture of each to app/build/test-output/screens for looking at.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi", shadows = [AllFilesEnvironment::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val rule = createEmptyComposeRule()

    private lateinit var storage: File
    private var scenario: ActivityScenario<MainActivity>? = null
    private var other: ActivityScenario<PickActivity>? = null
    private val out = File("build/test-output/screens").apply { mkdirs() }
    private val day = 86_400_000L

    private var drawn = 0

    private fun picture(file: File, w: Int, h: Int, a: Int, b: Int, time: Long) {
        file.parentFile?.mkdirs()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, b, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = Color.argb(70, 255, 255, 255)
        c.drawCircle(w * 0.7f, h * 0.35f, minOf(w, h) * 0.22f, p)
        p.color = Color.argb(60, 0, 0, 0)
        c.drawRect(0f, h * 0.72f, w.toFloat(), h.toFloat(), p)
        // A small mark of its own, so no two of these files are the same byte for byte.
        drawn++
        p.color = Color.rgb(drawn * 37 % 256, drawn * 91 % 256, drawn * 53 % 256)
        c.drawRect(4f, h - 12f, 4f + 6 + drawn % 7, h - 4f, p)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bmp.recycle()
        file.setLastModified(time)
    }

    @Before fun setUp() {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        storage = Environment.getExternalStorageDirectory()
        storage.deleteRecursively()
        storage.mkdirs()
        val now = System.currentTimeMillis()
        val palette = listOf(
            0xFF1B4965.toInt() to 0xFF62B6CB.toInt(), 0xFF9A031E.toInt() to 0xFFFB8B24.toInt(),
            0xFF2D6A4F.toInt() to 0xFF95D5B2.toInt(), 0xFF3A0CA3.toInt() to 0xFFF72585.toInt(),
            0xFF6B705C.toInt() to 0xFFDDBEA9.toInt(), 0xFF003049.toInt() to 0xFFFCBF49.toInt(),
            0xFF5F0F40.toInt() to 0xFFE36414.toInt(), 0xFF264653.toInt() to 0xFF2A9D8F.toInt(),
        )
        var n = 0
        fun add(dir: String, count: Int, daysAgo: Int) {
            repeat(count) { i ->
                val (a, b) = palette[n % palette.size]
                val tall = n % 3 == 0
                picture(
                    File(storage, "$dir/2026${1000 + n}_10${10 + i}00.jpg"),
                    if (tall) 600 else 800, if (tall) 800 else 600, a, b, now - daysAgo * day - i * 60_000L,
                )
                n++
            }
        }
        add("DCIM/Camera", 7, 0)
        add("DCIM/Camera", 5, 1)
        add("DCIM/Camera", 9, 4)
        add("DCIM/Camera", 6, 40)
        add("Pictures/Holiday", 8, 12)
        add("Pictures/Holiday/Day two", 3, 11)
        add("DCIM/Screenshots", 4, 2)
        add("Download", 2, 90)
        add("DCIM/.thumbnails", 5, 3)
        // A real camera photo with a location, a date and the phone's name inside it: not safe.
        val real = javaClass.classLoader!!.getResourceAsStream("full.jpg")!!.readBytes()
        for (i in 0 until 3) {
            File(storage, "DCIM/Camera/real_$i.jpg").apply { writeBytes(real); setLastModified(now - i * 90_000L - 30_000L) }
        }
        Robolectric.setupContentProvider(FakeMedia::class.java, "media")
        // Pictures appear at once here; on a phone they fade in over a tenth of a second.
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        coil.Coil.setImageLoader(
            coil.ImageLoader.Builder(app).components { add(coil.decode.VideoFrameDecoder.Factory()) }.crossfade(false).build()
        )
        Prefs.updateIntroDone(true)
        Prefs.updateColumns(4)
        Prefs.updateTheme(Prefs.THEME_DARK)
        Prefs.updateStartTab(Prefs.TAB_PHOTOS)
        Prefs.updateShowJunk(false)
        Prefs.updateLockOn(false)
        Prefs.updateShareMode(Prefs.SHARE_ASK)
        for (d in Prefs.excluded) Prefs.setExcluded(d, false)
        Prefs.updateSearchInside(true)
        Prefs.updateWriteMeta(true)
        Meta.clearForTests(app)
        // Each test has its own made-up storage folder; the part of Android that hands files to other apps
        // remembers the first one it saw unless it is made to forget.
        try {
            val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null)
            (cache as MutableMap<*, *>).clear()
        } catch (_: Throwable) {
        }
        Indexer.clearForTests()
        uk.jj.torusgallery.data.Places.clearForTests()
        uk.jj.torusgallery.data.Places.useGazetteer(null)
        // The real reader needs a phone. This stand-in "sees" an invoice and a dog in every upright
        // picture, sky in every wide one, and a selfie in the real camera photos.
        Indexer.reader = object : PictureReader {
            override fun read(picture: Bitmap, rotation: Int): Pair<String, List<String>> = when {
                picture.width == 600 && picture.height == 800 -> "invoice 2041\ntotal 48.20" to listOf("dog", "grass")
                picture.width == 800 && picture.height == 600 -> "" to listOf("sky")
                else -> "" to listOf("selfie", "person")
            }
        }
    }

    /** Has every photo looked at now, rather than waiting for the app to get round to it. */
    private fun readPhotos() {
        scenario!!.onActivity { Indexer.request(it, Library.all) }
        val end = System.currentTimeMillis() + 40_000
        do settle(300) while ((Indexer.running || Indexer.total == 0 || Indexer.done < Indexer.total) && System.currentTimeMillis() < end)
        assertEquals("Not every photo was looked at", Indexer.total, Indexer.done)
        settle(600)
    }

    @After fun tearDown() {
        scenario?.close()
        other?.close()
        storage.deleteRecursively()
    }

    private fun settle(ms: Long = 1500) {
        val end = System.currentTimeMillis() + ms
        // The clock is stepped by hand throughout. Left to run itself, the test would wait for things that
        // never finish on a build computer: a "working" spinner whose job needs this thread to report back,
        // or a box that was opened and closed before it was ever laid out.
        rule.mainClock.autoAdvance = false
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            // The app's own short waits (before reading files in the background, say) run on this clock.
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
        settle(4000)
    }

    /** Every window the app has open (the screen, then any sheet, menu or dialog over it), bottom first. */
    private fun windows(): List<android.view.View> {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val field = global.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return (field.get(instance) as List<android.view.View>).filter { it.width > 0 && it.height > 0 && it.isShown }
    }

    /** Saves a picture of what is on screen, drawn window by window. */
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

    /** Has every file's place read now, rather than waiting for the app to get round to it. */
    private fun readPlaces() {
        uk.jj.torusgallery.data.Places.request(org.robolectric.RuntimeEnvironment.getApplication(), Library.all)
        val end = System.currentTimeMillis() + 30_000
        do settle(300) while ((uk.jj.torusgallery.data.Places.running || Library.all.any { uk.jj.torusgallery.data.Places.spots[it.path] == null }) && System.currentTimeMillis() < end)
        settle(600)
    }

    @Test fun theLibraryLeavesOutJunkAndFindsEveryAlbum() {
        launch()
        // 44 drawn photos in real albums + 3 camera photos; the 5 in .thumbnails are left out.
        assertEquals(47, Library.all.size)
        assertFalse(Library.all.any { it.path.contains(".thumbnails") })
        val names = Library.albums.map { it.name }.toSet()
        assertEquals(setOf("Camera", "Holiday", "Day two", "Screenshots", "Download"), names)
        assertEquals(30, Library.album(File(storage, "DCIM/Camera").path)!!.count)
        // Newest first.
        assertTrue(Library.all.zipWithNext().all { (a, b) -> a.time >= b.time })
        // Every photo has been read: the drawn ones hold nothing and are safe, the camera ones are not.
        val policy = Prefs.policy
        println("VERDICTS " + uk.jj.torusgallery.data.Scanner.verdicts.size)
        assertEquals(44, Library.all.count { uk.jj.torusgallery.data.Scanner.isSafe(it, policy) == true })
        assertEquals(3, Library.all.count { uk.jj.torusgallery.data.Scanner.isSafe(it, policy) == false })
        snap("01_photos")
    }

    @Test fun photosTabShowsDateHeadingsAndOpensTheViewer() {
        launch()
        rule.onNodeWithText("Torus Gallery").assertExists()
        rule.onNodeWithText("Today").assertExists()
        rule.onNodeWithText("Yesterday").assertExists()
        val newest = Library.all.first()
        rule.onAllNodesWithContentDescription(newest.name).onFirst().performClick()
        settle(2000)
        rule.onNodeWithText("Details").assertExists()
        rule.onNodeWithText("Share").assertExists()
        snap("04_viewer")
        rule.onNodeWithText("Details").performClick()
        settle(1500)
        rule.onNodeWithText("Hidden in this file").assertExists()
        snap("05_details")
    }

    @Test fun aCameraPhotoIsNotSafeAndSaysWhatItHolds() {
        launch()
        val real = Library.all.first { it.name.startsWith("real_") }
        rule.onAllNodesWithContentDescription(real.name).onFirst().performClick()
        settle(2000)
        rule.onNodeWithText("Make safe").assertExists()
        rule.onNodeWithText("Details").performClick()
        settle(1500)
        rule.onNodeWithText("Location").assertExists()
        rule.onAllNodesWithText("Would go").onFirst().assertExists()
        snap("06_details_not_safe")
    }

    @Test fun albumsTabListsAlbumsAndOpensOne() {
        launch()
        rule.onNodeWithText("Albums").performClick()
        settle(1500)
        rule.onNodeWithText("Camera").assertExists()
        rule.onNodeWithText("Holiday").assertExists()
        rule.onAllNodesWithText("Screenshots").onFirst().assertExists()
        snap("02_albums")
        rule.onNodeWithText("Holiday").performClick()
        settle(1500)
        // The folder inside Holiday is offered at the top.
        rule.onNodeWithText("Day two").assertExists()
        rule.onNodeWithText("8 items  ·  Pictures/Holiday").assertExists()
        snap("03_album")
    }

    @Test fun searchFindsByAlbumNameAndMonth() {
        launch()
        rule.onNodeWithText("Search").performClick()
        settle(800)
        snap("07_search_empty")
        rule.onNodeWithText("Search your photos").performTextInput("holiday")
        settle(1500)
        rule.onNodeWithText("8 results").assertExists()
        snap("08_search_results")
    }

    @Test fun settingsPagesOpen() {
        launch()
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        // On a busy build computer the menu can take longer than that to lay out.
        repeat(10) { if (rule.onAllNodesWithText("Settings").fetchSemanticsNodes().isEmpty()) settle(500) }
        rule.onNodeWithText("Settings").performClick()
        settle(800)
        rule.onNodeWithText("Look and viewing").assertExists()
        rule.onNodeWithText("About and updates").assertExists()
        snap("09_settings")
        rule.onNodeWithText("Privacy").performClick()
        settle(800)
        rule.onNodeWithText("The Share button").assertExists()
        snap("10_privacy")
        shadowOf(Looper.getMainLooper()).idle()
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle(600)
        rule.onNodeWithText("About and updates").performClick()
        settle(800)
        assertTrue(rule.onAllNodesWithText(UPDATES_URL).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText("Copy link").assertExists()
        snap("11_about")
    }

    @Test fun selectingAndDeletingGoesToTheBinAndUndoPutsItBack() {
        launch()
        val before = Library.all.size
        val target = Library.all.first()
        rule.onAllNodesWithContentDescription(target.name).onFirst().performTouchInput { longClick() }
        settle(800)
        rule.onNodeWithText("1 selected").assertExists()
        snap("12_selection")
        rule.onNodeWithContentDescription("Delete").performClick()
        settle(1500)
        assertEquals(before - 1, Library.all.size)
        assertFalse(target.file.exists())
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        assertEquals(1, Db.get(ctx).binList().size)
        assertTrue(File(Db.get(ctx).binList()[0].binPath).exists())
        rule.onNodeWithText("1 item moved to the bin.").assertExists()
        snap("13_deleted_undo")
        rule.onNodeWithText("Undo").performClick()
        settle(1500)
        assertTrue(target.file.exists())
        assertEquals(before, Library.all.size)
        assertEquals(0, Db.get(ctx).binList().size)
    }

    @Test fun movingToAnotherAlbumKeepsFavouritesAndCanBeUndone() {
        launch()
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val target = Library.all.first { it.album == "Screenshots" }
        Favs.set(ctx, listOf(target.path), true)
        val holiday = File(storage, "Pictures/Holiday")
        val moved = Store.moveInto(ctx, listOf(target.file), holiday)
        settle(800)
        assertEquals(1, moved.size)
        assertTrue(File(holiday, target.name).exists())
        assertTrue(Favs.isFav(File(holiday, target.name).path))
        assertFalse(Favs.isFav(target.path))
        assertTrue(Library.all.any { it.path == File(holiday, target.name).path })
        assertEquals(1, Store.moveBack(ctx, moved))
        settle(800)
        assertTrue(target.file.exists())
        assertTrue(Favs.isFav(target.path))
    }

    @Test fun lightThemeAndBiggerGrid() {
        Prefs.updateTheme(Prefs.THEME_LIGHT)
        Prefs.updateColumns(3)
        launch()
        snap("14_light_three_across")
        Prefs.updateColumns(6)
        settle(1200)
        snap("15_six_across_by_month")
    }

    @Test fun firstRunShowsTheWelcomeScreen() {
        Prefs.updateIntroDone(false)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        settle(1200)
        rule.onNodeWithText("Welcome to Torus Gallery").assertExists()
        rule.onNodeWithText("Open my photos").assertExists()
        snap("00_welcome")
    }

    // ---- The jobs behind the buttons, run for real on real files ----

    @Test fun makeSafeTakesTheHiddenInformationOutAndKeepsThePhotoInPlace() {
        launch()
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val real = Library.all.first { it.name.startsWith("real_") }
        val sizeBefore = real.file.length()
        val dateBefore = real.file.lastModified()
        assertTrue(uk.jj.torusgallery.data.Work.look(real.file).findings.isNotEmpty())
        rule.onAllNodesWithContentDescription(real.name).onFirst().performClick()
        settle(1500)
        rule.onNodeWithText("Make safe").performClick()
        settle(800)
        rule.onNodeWithText("Make 1 item safe?").assertExists()
        snap("16_make_safe_question")
        rule.onAllNodesWithText("Make safe").onLast().performClick()
        settle(3000)
        // Same file, same place, same date; smaller, and nothing left in it that the settings do not allow.
        assertTrue(real.file.exists())
        assertTrue(real.file.length() < sizeBefore)
        assertEquals(dateBefore / 1000, real.file.lastModified() / 1000)
        assertTrue(uk.jj.torusgallery.data.Work.look(real.file).safeUnder(Prefs.policy))
        assertFalse(real.file.parentFile!!.list()!!.any { it.startsWith(".making_") || it.startsWith(".old_") })
        val exif = androidx.exifinterface.media.ExifInterface(real.file)
        assertEquals(null, exif.latLong)
        assertEquals(null, exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MODEL))
        assertEquals(47, Library.all.size)
        assertTrue(ctx.cacheDir.exists())
    }

    @Test fun keepTheOriginalMakesACleanCopyBesideIt() {
        launch()
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val real = Library.all.first { it.name.startsWith("real_") }
        val before = real.file.readBytes()
        val out = uk.jj.torusgallery.data.Work.copyBeside(ctx, real.file)
        assertTrue(out.safe)
        assertEquals(Naming.safeCopyName(real.name), out.file!!.name)
        assertTrue(before.contentEquals(real.file.readBytes()))
        assertTrue(uk.jj.torusgallery.data.Work.look(out.file!!).safeUnder(Prefs.policy))
    }

    @Test fun shareAsksAndOffersShareSafeFirst() {
        launch()
        val newest = Library.all.first()
        rule.onAllNodesWithContentDescription(newest.name).onFirst().performClick()
        settle(1500)
        rule.onNodeWithText("Share").performClick()
        settle(1200)
        rule.onNodeWithText("Share safe").assertExists()
        rule.onNodeWithText("Share with everything in it").assertExists()
        snap("17_share_question")
    }

    @Test fun shotsLeftBehindAreFiledIntoTheAlbumAndCleaned() {
        launch()
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val camera = File(storage, "DCIM/Camera")
        val holiday = File(storage, "Pictures/Holiday")
        val shot = File(camera, "20261119_180000.jpg")
        shot.writeBytes(javaClass.classLoader!!.getResourceAsStream("full.jpg")!!.readBytes())
        Prefs.updateCleanShots(true)
        Prefs.updateNaming(Prefs.NAMING_ALBUM)
        try {
            val n = Store.fileStranded(ctx, listOf(shot), holiday.path)
            assertEquals(1, n)
            assertFalse(shot.exists())
            val filed = holiday.listFiles()!!.single { it.name.startsWith("Holiday_20261119_180000_") }
            assertTrue(filed.name.endsWith(".jpg"))
            assertTrue(uk.jj.torusgallery.data.Work.look(filed).safeUnder(Prefs.policy))
        } finally {
            Prefs.updateCleanShots(false)
            Prefs.updateNaming(Prefs.NAMING_ORIGINAL)
        }
    }

    @Test fun albumsCanBeMadeRenamedAndDeleted() {
        launch()
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val made = Store.createAlbum(Store.albumsRoot, "  Site: visit ").getOrThrow()
        assertEquals("Site visit", made.name)
        settle(500)
        assertTrue(Library.albums.any { it.dir == made.path && it.count == 0 })
        assertTrue(Store.createAlbum(Store.albumsRoot, "site VISIT").isFailure)
        // The phone's own folders cannot be renamed or deleted.
        assertTrue(Store.renameAlbum(ctx, File(storage, "DCIM/Camera"), "Mine").isFailure)
        assertTrue(Store.deleteAlbum(ctx, File(storage, "DCIM/Camera")).isEmpty())
        assertEquals(30, File(storage, "DCIM/Camera").listFiles()!!.size)

        val holiday = File(storage, "Pictures/Holiday")
        val fav = holiday.listFiles()!!.first { it.isFile }
        Favs.set(ctx, listOf(fav.path), true)
        Prefs.setPinned(holiday.path, true)
        val renamed = Store.renameAlbum(ctx, holiday, "Spain").getOrThrow()
        settle(800)
        assertFalse(holiday.exists())
        assertTrue(Favs.isFav(File(renamed, fav.name).path))
        assertTrue(renamed.path in Prefs.pinned)
        assertEquals(8, Library.items(uk.jj.torusgallery.data.Source.Dir(renamed.path)).size)
        // The folder inside it came along too.
        assertEquals(3, Library.items(uk.jj.torusgallery.data.Source.Dir(File(renamed, "Day two").path)).size)

        val binned = Store.deleteAlbum(ctx, renamed)
        settle(800)
        assertEquals(8, binned.size)
        assertTrue(renamed.exists())               // "Day two" is still inside it, untouched
        assertEquals(3, File(renamed, "Day two").listFiles()!!.size)
        assertEquals(8, Store.restore(ctx, binned))
        settle(800)
        assertEquals(8, Library.items(uk.jj.torusgallery.data.Source.Dir(renamed.path)).size)
        Prefs.setPinned(renamed.path, false)
    }

    @Test fun renamingAPhotoKeepsItsEndingAndRefusesAClash() {
        launch()
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val items = Library.items(uk.jj.torusgallery.data.Source.Dir(File(storage, "DCIM/Screenshots").path))
        val a = items[0].file
        val b = items[1].file
        val renamed = Store.rename(ctx, a, "Receipt.png").getOrThrow()
        assertEquals("Receipt.png.jpg", renamed.name)
        assertFalse(a.exists())
        assertTrue(Store.rename(ctx, b, "receipt.PNG").isFailure)
        assertTrue(Store.rename(ctx, b, "   ").isFailure)
        assertTrue(b.exists())
    }

    @Test fun hidingAnAlbumTakesItOutOfLightboxWithoutTouchingIt() {
        launch()
        val shots = File(storage, "DCIM/Screenshots")
        Prefs.setExcluded(shots.path, true)
        Library.refilter()
        assertEquals(43, Library.all.size)
        assertFalse(Library.albums.any { it.name == "Screenshots" })
        assertEquals(4, shots.listFiles()!!.size)
        Prefs.setExcluded(shots.path, false)
        Library.refilter()
        assertEquals(47, Library.all.size)
    }

    @Test fun showJunkFoldersBringsTheThumbnailFolderBack() {
        launch()
        Prefs.updateShowJunk(true)
        Library.refilter()
        assertEquals(52, Library.all.size)
        assertTrue(Library.albums.any { it.name == ".thumbnails" })
        Prefs.updateShowJunk(false)
        Library.refilter()
        assertEquals(47, Library.all.size)
    }

    // ------------------------------------------------------------ Stage 2

    @Test fun tagsNoteAndStarsAreSavedAndGetTheirOwnAlbum() {
        launch()
        val target = Library.all.first { !it.name.startsWith("real_") }
        rule.onAllNodesWithContentDescription(target.name).onFirst().performClick()
        settle(2000)
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Tags, note and stars").performClick()
        settle(1200)
        rule.onNodeWithContentDescription("4 stars").performClick()
        rule.onNodeWithText("Add a tag").performTextInput("receipts, plot 14")
        rule.onNodeWithText("Note").performTextInput("Paid by card")
        settle(600)
        snap("20_tags_sheet")
        rule.onNodeWithText("Save").performClick()
        settle(2500)
        val meta = Meta.of(target.path)
        assertEquals(listOf("receipts", "plot 14"), meta.tags)
        assertEquals("Paid by card", meta.note)
        assertEquals(4, meta.rating)
        // Written into the photo itself too.
        assertEquals(4, uk.jj.torusgallery.core.XmpJpeg.readRating(target.file))
        // Tags written into the file are hidden information like any other, so the Safe pill goes
        // (Make safe would take them out of the file again; they stay in Torus Gallery either way).
        assertEquals(false, uk.jj.torusgallery.data.Scanner.isSafe(Library.all.first { it.path == target.path }, Prefs.policy))
        rule.onNodeWithText("Details").performClick()
        settle(1500)
        rule.onNodeWithText("#receipts   #plot 14").assertExists()
        rule.onNodeWithText("Paid by card").assertExists()
        snap("21_details_with_tags")
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle(600)
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle(800)
        rule.onNodeWithText("Albums").performClick()
        settle(1500)
        rule.onNodeWithText("receipts  1").assertExists()
        rule.onNodeWithText("Four and five stars").assertExists()
        snap("22_albums_with_tags")
        rule.onNodeWithText("receipts  1").performClick()
        settle(1200)
        rule.onNodeWithText("#receipts").assertExists()
        assertEquals(listOf(target.path), Library.items(Source.Tag("Receipts")).map { it.path })
        // Search finds it by tag and by note.
        assertEquals(1, Library.items(Source.Search("plot", emptySet())).size)
        assertEquals(1, Library.items(Source.Search("paid card", emptySet())).size)
    }

    @Test fun searchLooksInsideThePhotos() {
        launch()
        readPhotos()
        val upright = Library.all.count { it.width < it.height || run {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(it.path, o)
            o.outWidth == 600 && o.outHeight == 800
        } }
        assertTrue(upright in 10..20)
        rule.onNodeWithText("Search").performClick()
        settle(800)
        rule.onNodeWithText("Words in a photo").assertExists()
        snap("23_search_hints")
        rule.onNodeWithText("Search your photos").performTextInput("invoice")
        settle(1500)
        rule.onNodeWithText("$upright results").assertExists()
        snap("24_search_inside")
        assertEquals(upright, Library.items(Source.Search("dog", emptySet())).size)
        assertEquals(upright, Library.items(Source.Search("2041 total", emptySet())).size)
        assertEquals(0, Library.items(Source.Search("giraffe", emptySet())).size)
        // The three real camera photos were "recognised" as selfies and get their own album.
        assertEquals(3, Library.items(Source.Auto(Smart.SELFIES)).size)
        // Switching the feature off forgets what was read.
        Prefs.updateSearchInside(false)
        scenario!!.onActivity { Indexer.forgetText(it) }
        settle(2000)
        assertEquals(0, Library.items(Source.Search("invoice", emptySet())).size)
        assertEquals(0, Library.items(Source.Auto(Smart.SELFIES)).size)
    }

    @Test fun detailsShowWhatIsInThePicture() {
        launch()
        readPhotos()
        val target = Library.all.first { Indexer.extra(it).contains("invoice") }
        rule.onAllNodesWithContentDescription(target.name).onFirst().performClick()
        settle(2000)
        rule.onNodeWithText("Details").performClick()
        settle(1500)
        rule.onNodeWithText("In this picture").assertExists()
        rule.onNodeWithText("dog, grass").assertExists()
        rule.onNodeWithText("Copy the words").assertExists()
        snap("25_details_in_picture")
    }

    @Test fun cleanUpFindsDuplicatesAndLookAlikesAndBinsWhatIsTicked() {
        val now = System.currentTimeMillis()
        val camera = File(storage, "DCIM/Camera")
        val original = camera.listFiles()!!.first { it.name.startsWith("2026") }
        // The same file saved twice more, in other folders.
        val copyA = File(storage, "Download/" + original.name).apply { writeBytes(original.readBytes()); setLastModified(original.lastModified() + 7_200_000L) }
        val copyB = File(storage, "Pictures/Holiday/copy_" + original.name).apply { writeBytes(original.readBytes()); setLastModified(original.lastModified() + 3_600_000L) }
        // A burst: one scene shot three times a few seconds apart, saved at different strengths.
        val burst = (0 until 3).map { i ->
            val f = File(storage, "Pictures/Burst/burst_$i.jpg")
            picture(f, 800, 600, 0xFF004E64.toInt(), 0xFFF4D35E.toInt(), now - 20 * day - i * 4000L)
            f
        }
        // A screenshot from two months ago.
        picture(File(storage, "DCIM/Screenshots/Screenshot_old.jpg"), 600, 800, 0xFF222222.toInt(), 0xFF888888.toInt(), now - 60 * day)
        launch()
        readPhotos()
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Clean up").performClick()
        settle(3000)
        rule.onNodeWithText("Exact duplicates").assertExists()
        rule.onNodeWithText("Look-alikes").assertExists()
        rule.onNodeWithText("Old screenshots").assertExists()
        snap("26_cleanup")
        // Two sets: the copies made above, and the three real camera photos (which are one file three times).
        val dups = uk.jj.torusgallery.data.Cleanup.duplicates(Library.all)
        assertEquals(2, dups.groups.size)
        val mine = dups.groups.first { g -> g.items.any { it.path == original.path } }
        assertEquals(original.path, mine.items.first().path)
        // The oldest is the one kept; the copies follow in the order they were made.
        assertEquals(listOf(copyB.path, copyA.path), mine.items.drop(1).map { it.path })
        assertEquals(4, dups.count)
        val alike = uk.jj.torusgallery.data.Cleanup.similar(Library.all)
        assertTrue("The burst was not grouped", alike.groups.any { g -> g.items.map { it.path }.toSet() == burst.map { it.path }.toSet() })
        assertEquals(1, uk.jj.torusgallery.data.Cleanup.oldScreenshots(Library.all, now).loose.size)

        rule.onNodeWithText("Exact duplicates").performClick()
        settle(2500)
        assertEquals(2, rule.onAllNodesWithText("Keep").fetchSemanticsNodes().size)
        snap("27_cleanup_duplicates")
        rule.onNode(androidx.compose.ui.test.hasText("Move 4 items to the bin", substring = true)).performClick()
        settle(2500)
        assertTrue(original.exists())
        assertFalse(copyA.exists())
        assertFalse(copyB.exists())
        assertEquals(1, Library.all.count { it.name.startsWith("real_") })
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        assertEquals(4, Db.get(ctx).binList().size)
        rule.onNodeWithText("Nothing to clean here").assertExists()
    }

    @Test fun theEditorCropsFiltersAndSavesACopy() {
        launch()
        val target = Library.all.first { !it.name.startsWith("real_") }
        val before = target.file.readBytes()
        rule.onAllNodesWithContentDescription(target.name).onFirst().performClick()
        settle(2000)
        rule.onNodeWithText("Edit").performClick()
        settle(3000)
        rule.onNodeWithText("Straighten").assertExists()
        rule.onNodeWithText("Square").performClick()
        settle(1500)
        snap("28_editor_crop")
        rule.onNodeWithText("Adjust").performClick()
        settle(1200)
        rule.onNodeWithText("Brightness").assertExists()
        snap("29_editor_adjust")
        rule.onNodeWithText("Filters").performClick()
        settle(2500)
        rule.onNodeWithText("Cool").performClick()
        settle(2000)
        snap("30_editor_filters")
        rule.onNodeWithText("Text").performClick()
        settle(800)
        rule.onNodeWithText("Add text").performClick()
        settle(800)
        rule.onAllNodesWithText("Text").onLast().performTextInput("Plot 14")
        rule.onNodeWithText("Add").performClick()
        settle(2000)
        snap("31_editor_text")
        rule.onNodeWithText("Save").performClick()
        settle(1200)
        rule.onNodeWithText("Save as a copy").assertExists()
        rule.onNodeWithText("Replace the original").assertExists()
        snap("32_editor_save")
        rule.onAllNodesWithText("Save").onLast().performClick()
        settle(4000)
        val made = File(target.file.parentFile, Naming.base(target.name) + "_edit.jpg")
        assertTrue("The edited copy was not saved", made.exists())
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(made.path, o)
        assertEquals(o.outWidth, o.outHeight)
        // The Cool filter: the saved copy is bluer than the same square of the original.
        fun blueOverRed(b: Bitmap, top: Int, size: Int): Double {
            var red = 0L
            var blue = 0L
            for (x in 0 until size step 8) for (y in top until top + size step 8) {
                val px = b.getPixel(x, y)
                red += Color.red(px)
                blue += Color.blue(px)
            }
            return blue.toDouble() / red
        }
        val saved = android.graphics.BitmapFactory.decodeFile(made.path)
        val source = android.graphics.BitmapFactory.decodeFile(target.path)
        val side = minOf(source.width, source.height)
        assertEquals(side, saved.width)
        assertTrue(blueOverRed(saved, 0, side) > blueOverRed(source, (source.height - side) / 2, side) * 1.1)
        assertTrue(before.contentEquals(target.file.readBytes()))
        assertTrue(Library.all.any { it.path == made.path })
        // Back in the viewer.
        rule.onNodeWithText("Details").assertExists()
    }

    @Test fun aSelectionCanBeZippedReportedAndRenamedAsASet() {
        launch()
        val holiday = Library.items(Source.Dir(File(storage, "Pictures/Holiday").path))
        rule.onNodeWithText("Albums").performClick()
        settle(1500)
        rule.onNodeWithText("Holiday").performClick()
        settle(1500)
        rule.onAllNodesWithContentDescription(holiday[0].name).onFirst().performTouchInput { longClick() }
        settle(800)
        rule.onAllNodesWithContentDescription(holiday[1].name).onFirst().performClick()
        settle(600)
        rule.onNodeWithText("2 selected").assertExists()
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Rename as a set").assertExists()
        rule.onNodeWithText("Make a PDF report").assertExists()
        snap("33_selection_menu")
        rule.onNodeWithText("Save as a zip").performClick()
        settle(3000)
        rule.onNodeWithText("Zip made").assertExists()
        snap("34_zip_made")
        val zips = File(storage, "Documents/Torus Gallery").listFiles()!!.filter { it.name.endsWith(".zip") }
        assertEquals(1, zips.size)
        java.util.zip.ZipFile(zips[0]).use { z -> assertEquals(3, z.size()) }
        rule.onNodeWithText("Done").performClick()
        settle(600)

        // Rename the same two as a set.
        rule.onAllNodesWithContentDescription(holiday[0].name).onFirst().performTouchInput { longClick() }
        settle(800)
        rule.onAllNodesWithContentDescription(holiday[1].name).onFirst().performClick()
        settle(600)
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Rename as a set").performClick()
        settle(800)
        rule.onNodeWithText("Name for the set").performTextInput("Beach")
        rule.onNodeWithText("Rename").performClick()
        settle(2500)
        val dir = File(storage, "Pictures/Holiday")
        assertTrue(File(dir, "Beach 001.jpg").exists())
        assertTrue(File(dir, "Beach 002.jpg").exists())
        assertFalse(holiday[0].file.exists())
        rule.onNodeWithText("2 items renamed.").assertExists()
        rule.onNodeWithText("Undo").performClick()
        settle(2500)
        assertTrue(holiday[0].file.exists() && holiday[1].file.exists())
    }

    @Test fun librarySettingsHaveSearchTagsAndCleanUp() {
        launch()
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Settings").performClick()
        settle(800)
        rule.onNodeWithText("Library").performClick()
        settle(1000)
        rule.onNodeWithText("Search inside photos").assertExists()
        rule.onNodeWithText("Write tags, notes and stars into the photo").assertExists()
        rule.onNodeWithText("Clean up").assertExists()
        snap("35_settings_library")
    }

    // ------------------------------------------------------------ Stage 3

    @Test fun placesShowsTheMapThePinsAndTheTowns() {
        launch()
        readPlaces()
        val real = Library.all.filter { it.name.startsWith("real_") }
        assertEquals(3, real.count { uk.jj.torusgallery.data.Places.of(it) != null })
        assertEquals(3, Library.all.count { uk.jj.torusgallery.data.Places.of(it) != null })
        val town = uk.jj.torusgallery.data.Places.name(real[0])!!
        println("PLACE " + town)
        rule.onNodeWithText("Albums").performClick()
        settle(1500)
        rule.onNodeWithText("Places").assertExists()
        snap("36_albums_with_places")
        rule.onNodeWithText("Places").performClick()
        settle(4000)
        rule.onNodeWithText("Map: Natural Earth  ·  Towns: GeoNames").assertExists()
        rule.onNodeWithText("3 photos in 1 place").assertExists()
        rule.onNodeWithContentDescription("Map with 1 pins").assertExists()
        snap("37_places")
        rule.onNodeWithContentDescription("Zoom out").performClick()
        settle(600)
        rule.onNodeWithContentDescription("Zoom out").performClick()
        settle(600)
        rule.onNodeWithContentDescription("Zoom out").performClick()
        settle(2500)
        snap("38_places_zoomed_out")
        if (town.first().isLetter()) {
            val name = town.substringBefore(",")
            rule.onNodeWithText(name).performClick()
            settle(1500)
            rule.onNodeWithText(name).assertExists()
            rule.onNodeWithText("3 items").assertExists()
            // Search finds the photos by the town's name too.
            assertEquals(3, Library.items(Source.Search(name.lowercase(), emptySet())).size)
        }
    }

    @Test fun aBackupIsSavedFromSettingsAndCanBeRestored() {
        launch()
        val target = Library.all.first { !it.name.startsWith("real_") }
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        Favs.set(ctx, listOf(target.path), true)
        settle(600)
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Settings").performClick()
        settle(800)
        rule.onNodeWithText("Library").performClick()
        settle(1000)
        rule.onNodeWithText("Back up and restore").performClick()
        settle(1000)
        rule.onNodeWithText("Save a backup now").assertExists()
        snap("39_backup")
        rule.onNodeWithText("Save a backup now").performClick()
        settle(2500)
        rule.onNodeWithText("Backup saved").assertExists()
        val files = File(storage, "Documents/Torus Gallery").listFiles()!!.filter { it.name.startsWith("TorusGallery-backup-") }
        assertEquals(1, files.size)
        assertEquals(target.path, org.json.JSONObject(files[0].readText()).getJSONArray("favourites").getString(0))
        rule.onNodeWithText("Done").performClick()
        settle(1200)
        // The favourite is lost, then got back from the file.
        Favs.set(ctx, listOf(target.path), false)
        settle(600)
        rule.onNode(androidx.compose.ui.test.hasText("Backup made", substring = true)).performClick()
        settle(1000)
        rule.onNodeWithText("Restore this backup?").assertExists()
        snap("40_backup_restore")
        rule.onAllNodesWithText("Restore").onLast().performClick()
        settle(2500)
        assertTrue(Favs.isFav(target.path))
    }

    @Test fun moreAppsListsTheOtherApps() {
        launch()
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Settings").performClick()
        settle(800)
        rule.onNodeWithText("About and updates").performClick()
        settle(800)
        rule.onNodeWithText("More apps").performClick()
        settle(1000)
        // More apps now opens torusapps.com in the browser instead of a list.
        val started = org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals("https://torusapps.com/", started?.data?.toString())
    }

    @Test fun anotherAppCanAskLightboxForAPhoto() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val ask = android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).setType("image/*").setClass(ctx, PickActivity::class.java)
        rule.mainClock.autoAdvance = false
        val sc = ActivityScenario.launchActivityForResult<PickActivity>(ask)
        other = sc
        val end = System.currentTimeMillis() + 15_000
        while (!Library.loaded && System.currentTimeMillis() < end) settle(200)
        settle(3000)
        rule.onNodeWithText("Choose a photo").assertExists()
        rule.onNodeWithText("Hand over a safe copy").assertExists()
        snap("42_picker")
        val newest = Library.all.first()
        rule.onAllNodesWithContentDescription(newest.name).onFirst().performClick()
        settle(1500)
        val result = sc.result
        assertEquals(android.app.Activity.RESULT_OK, result.resultCode)
        val uri = result.resultData.data!!
        assertEquals("content", uri.scheme)
        assertTrue(uri.toString().endsWith(newest.name))
        assertTrue(result.resultData.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test fun thePickerCanHandOverACleanedCopyOfACameraPhoto() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val ask = android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).setType("image/*").setClass(ctx, PickActivity::class.java)
        rule.mainClock.autoAdvance = false
        val sc = ActivityScenario.launchActivityForResult<PickActivity>(ask)
        other = sc
        val end = System.currentTimeMillis() + 15_000
        while (!Library.loaded && System.currentTimeMillis() < end) settle(200)
        settle(3000)
        rule.onNodeWithText("Hand over a safe copy").performClick()
        settle(600)
        val real = Library.all.first { it.name.startsWith("real_") }
        val before = real.file.readBytes()
        rule.onAllNodesWithContentDescription(real.name).onFirst().performClick()
        settle(3000)
        val result = sc.result
        assertEquals(android.app.Activity.RESULT_OK, result.resultCode)
        val uri = result.resultData.data!!
        // What is handed over is a copy in Torus Gallery's own scratch space, with nothing hidden in it; the original is untouched.
        val handed = File(ctx.cacheDir, "share").listFiles()!!.single()
        assertTrue(uri.toString().endsWith(handed.name))
        assertTrue(uk.jj.torusgallery.data.Work.look(handed).safeUnder(Prefs.policy))
        assertFalse(uk.jj.torusgallery.data.Work.look(real.file).safeUnder(Prefs.policy))
        assertTrue(before.contentEquals(real.file.readBytes()))
    }
}
