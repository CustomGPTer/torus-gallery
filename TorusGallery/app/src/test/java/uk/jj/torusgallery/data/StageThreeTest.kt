// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Environment
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import uk.jj.torusgallery.PhotoWidget
import uk.jj.torusgallery.core.Gazetteer
import uk.jj.torusgallery.core.Geo
import uk.jj.torusgallery.core.Land
import uk.jj.torusgallery.core.XmpJpeg
import java.io.File
import java.io.FileOutputStream

/** Places, the offline map, the backup file and the widget's choice of photo, on real files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StageThreeTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private lateinit var storage: File

    @Before fun setUp() {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        storage = Environment.getExternalStorageDirectory()
        storage.deleteRecursively()
        storage.mkdirs()
        Prefs.init(ctx)
        Prefs.updateWriteMeta(true)
        Prefs.updateTheme(Prefs.THEME_DARK)
        Meta.clearForTests(ctx)
        Places.clearForTests()
        Places.useGazetteer(null)
        for (p in Favs.all()) Favs.set(ctx, listOf(p), false)
        idle()
    }

    @After fun tearDown() {
        storage.deleteRecursively()
    }

    private fun idle(ms: Long = 150) {
        val end = System.currentTimeMillis() + ms
        do {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(15)
        } while (System.currentTimeMillis() < end)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun jpeg(path: String, time: Long = 1_750_000_000_000L): File {
        val f = File(storage, path)
        f.parentFile!!.mkdirs()
        val b = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 160)) }
        FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        f.setLastModified(time)
        return f
    }

    private fun real(path: String): File {
        val f = File(storage, path)
        f.parentFile!!.mkdirs()
        f.writeBytes(javaClass.classLoader!!.getResourceAsStream("full.jpg")!!.readBytes())
        return f
    }

    private fun readPlaces(items: List<MediaItem>) {
        Places.request(ctx, items)
        val end = System.currentTimeMillis() + 15_000
        do idle(100) while ((Places.running || items.any { Places.spots[it.path] == null }) && System.currentTimeMillis() < end)
    }

    // ---------- Places ----------

    @Test fun aVideosPlaceIsReadFromItsOwnWayOfWritingIt() {
        assertEquals(53.4808 to -2.2426, Places.parseVideoPlace("+53.4808-002.2426/"))
        assertEquals(-33.8568 to 151.2153, Places.parseVideoPlace("-33.8568+151.2153+012.000/"))
        assertNull(Places.parseVideoPlace("+00.0000+000.0000/"))
        assertNull(Places.parseVideoPlace(null))
        assertNull(Places.parseVideoPlace("nonsense"))
    }

    @Test fun coordinatesAreReadFromAPhotoAndGivenATownsName() {
        val withPlace = MediaItem.of(real("DCIM/Camera/real.jpg"))
        val without = MediaItem.of(jpeg("DCIM/Camera/plain.jpg"))
        readPlaces(listOf(withPlace, without))
        val spot = Places.of(withPlace)
        assertNotNull("The camera photo's coordinates were not read", spot)
        assertTrue(Geo.usable(spot!!.lat, spot.lon))
        assertNull(Places.of(without))
        // Looked at, found nothing, and remembered so it is not read again.
        assertFalse(Places.spots[without.path]!!.located)
        // With a town a few kilometres away in the list, the photo takes its name and can be searched by it.
        Places.clearForTests()
        Places.useGazetteer(
            Gazetteer(listOf(uk.jj.torusgallery.core.Town("Testford", "GB", spot.lat + 0.02, spot.lon, 50_000), uk.jj.torusgallery.core.Town("Farville", "FR", spot.lat + 3, spot.lon, 900_000)))
        )
        readPlaces(listOf(withPlace, without))
        assertEquals("Testford, United Kingdom", Places.name(withPlace))
        assertTrue(Places.extra(withPlace).contains("testford") && Places.extra(withPlace).contains("united kingdom"))
        assertEquals("", Places.extra(without))
        val groups = Places.groups(listOf(withPlace, without))
        assertEquals(1, groups.size)
        assertEquals("Testford", groups[0].name)
        assertEquals(listOf(withPlace.path), groups[0].items.map { it.path })
        // A changed file is not trusted until it is read again.
        assertNull(Places.of(MediaItem(withPlace.file, false, 0, withPlace.mtime, withPlace.size + 1, withPlace.dir, withPlace.album)))
    }

    @Test fun photosFarFromAnyTownAreGroupedByRoughPosition() {
        val a = MediaItem.of(jpeg("DCIM/Camera/a.jpg"))
        val b = MediaItem.of(jpeg("DCIM/Camera/b.jpg"))
        Places.useGazetteer(Gazetteer(emptyList()))
        Places.spots[a.path] = Spot(a.size, a.mtime, 40.01, -40.02)
        Places.spots[b.path] = Spot(b.size, b.mtime, 40.03, -40.01)
        val groups = Places.groups(listOf(a, b))
        assertEquals(1, groups.size)
        assertEquals(2, groups[0].items.size)
        assertEquals("Away from any town", groups[0].country)
        assertEquals("40.0100, -40.0200", Places.name(a))
    }

    @Test fun tagsAnotherProgramWroteIntoAPhotoAreTakenIn() {
        val plain = jpeg("DCIM/Camera/src.jpg")
        val tagged = File(storage, "DCIM/Camera/tagged.jpg")
        assertTrue(XmpJpeg.rewrite(plain, tagged, listOf("Wedding", "family"), "Outside the church", 5))
        val mine = jpeg("DCIM/Camera/mine.jpg")
        Meta.save(ctx, listOf(mine)) { PhotoMeta(listOf("own"), "", 0) }
        idle()
        val before = tagged.readBytes()
        Places.useGazetteer(Gazetteer(emptyList()))
        readPlaces(listOf(MediaItem.of(tagged), MediaItem.of(mine), MediaItem.of(plain)))
        idle(300)
        val m = Meta.of(tagged.path)
        assertEquals(listOf("Wedding", "family"), m.tags)
        assertEquals("Outside the church", m.note)
        assertEquals(5, m.rating)
        // Nothing was written to the file, a photo with tags of its own was left alone, and a plain one got none.
        assertTrue(before.contentEquals(tagged.readBytes()))
        assertEquals(listOf("own"), Meta.of(mine.path).tags)
        assertTrue(Meta.of(plain.path).isEmpty)
        assertEquals(5, Db.get(ctx).metas()[tagged.path]!!.rating)
    }

    // ---------- The offline map ----------

    @Test fun theMapShowsLandAndSeaWhereTheyAre() {
        val land = Land.read(File("src/main/assets/map/land_110.bin").readBytes())
        val c = MapRender.DARK
        val world = MapView(0.5, 0.5, 1000.0, 1000, 1000)
        val bmp = MapRender.draw(land, world, c, 1f, null)
        fun at(v: MapView, lat: Double, lon: Double) = bmp.getPixel(v.sx(Geo.x(lon)).toInt(), v.sy(Geo.y(lat)).toInt())
        assertEquals(c.land, at(world, 15.0, 20.0))       // Chad
        assertEquals(c.land, at(world, 40.0, -100.0))     // Kansas
        assertEquals(c.land, at(world, -25.0, 135.0))     // Australia
        assertEquals(c.sea, at(world, 30.0, -40.0))       // mid-Atlantic
        assertEquals(c.sea, at(world, -40.0, 90.0))       // southern Indian Ocean
        assertEquals(c.sea, at(world, 0.0, -140.0))       // Pacific
        // The view's own arithmetic runs both ways.
        assertEquals(0.5, world.wx(500f), 1e-9)
        assertEquals(Geo.x(20.0), world.wx(world.sx(Geo.x(20.0))), 1e-6)
    }

    @Test fun closeInTheFinerOutlinesAreUsedAndTownsAreNamed() {
        assertEquals(0, MapRender.levelFor(1000.0))
        assertEquals(1, MapRender.levelFor(20_000.0))
        assertEquals(2, MapRender.levelFor(500_000.0))
        assertTrue(MapRender.townFloor(1000.0, 1f) > MapRender.townFloor(50_000.0, 1f))
        assertEquals(0, MapRender.townFloor(1_000_000.0, 1f))
        // Britain, with the finest outlines: the Midlands are land, the Irish Sea is sea.
        val land = Land.read(File("src/main/assets/map/land_10.bin").readBytes())
        val towns = Gazetteer.read(File("src/main/assets/map/towns.bin").readBytes())
        val v = MapView(Geo.x(-2.5), Geo.y(53.5), 60_000.0, 900, 900)
        val c = MapRender.LIGHT
        val plain = MapRender.draw(land, v, c, 1f, null)
        fun px(b: Bitmap, lat: Double, lon: Double) = b.getPixel(v.sx(Geo.x(lon)).toInt(), v.sy(Geo.y(lat)).toInt())
        assertEquals(c.land, px(plain, 52.6, -1.6))
        assertEquals(c.land, px(plain, 54.3, -2.3))
        assertEquals(c.sea, px(plain, 53.75, -4.95))
        assertEquals(c.sea, px(plain, 54.5, -0.2))
        // With the towns list, names and dots are added on top.
        val named = MapRender.draw(land, v, c, 1f, towns)
        var different = 0
        for (x in 0 until 900 step 3) for (y in 0 until 900 step 3) if (plain.getPixel(x, y) != named.getPixel(x, y)) different++
        assertTrue("No town names were drawn", different > 300)
    }

    // ---------- Backup ----------

    @Test fun aBackupHoldsFavouritesTagsAndSettingsAndPutsThemBack() {
        val a = jpeg("DCIM/Camera/a.jpg")
        val b = jpeg("DCIM/Camera/b.jpg")
        val c = jpeg("Pictures/Holiday/c.jpg")
        Favs.set(ctx, listOf(a.path, c.path), true)
        Meta.save(ctx, listOf(b)) { PhotoMeta(listOf("receipts"), "Paid by card", 4) }
        Meta.save(ctx, listOf(c)) { PhotoMeta(listOf("beach"), "", 0) }
        Prefs.updateColumns(6)
        Prefs.setPinned(File(storage, "Pictures/Holiday").path, true)
        Prefs.updateLockOn(true)
        idle()
        val saved = Backup.save(ctx)
        assertNotNull(saved)
        assertTrue(saved!!.name.startsWith("TorusGallery-backup-") && saved.path.contains("Documents/Torus Gallery"))
        assertEquals(listOf(saved.path), Backup.found().map { it.path })
        val text = saved.readText()
        val s = Backup.summary(text)!!
        assertEquals(2, s.favourites)
        assertEquals(2, s.tagged)
        // Only settings that have been changed from how the app comes are in the file.
        assertTrue(s.settings >= 3)
        // The app lock is never in a backup.
        assertFalse(text.contains("lockOn"))
        assertNull(Backup.summary("{\"app\":\"Something else\"}"))
        assertNull(Backup.summary("not a backup at all"))

        // A new phone: nothing known, one photo now lives in another folder, one is gone.
        for (p in Favs.all()) Favs.set(ctx, listOf(p), false)
        Meta.clearForTests(ctx)
        Prefs.updateColumns(3)
        Prefs.setPinned(File(storage, "Pictures/Holiday").path, false)
        Prefs.updateLockOn(false)
        val moved = File(storage, "Pictures/Trips/c.jpg").apply { parentFile!!.mkdirs() }
        assertTrue(c.renameTo(moved))
        assertTrue(a.delete())
        idle()
        val library = listOf(b, moved).map { MediaItem.of(it) }
        val r = Backup.restore(ctx, text, library, withSettings = true)!!
        idle(300)
        assertEquals(1, r.favourites)
        assertEquals(2, r.tagged)
        assertEquals(1, r.missing)
        assertTrue(Favs.isFav(moved.path))
        assertEquals(listOf("receipts"), Meta.of(b.path).tags)
        assertEquals(4, Meta.of(b.path).rating)
        assertEquals("Paid by card", Meta.of(b.path).note)
        assertEquals(listOf("beach"), Meta.of(moved.path).tags)
        assertEquals(4, XmpJpeg.readRating(b))
        assertEquals(6, Prefs.columns)
        assertTrue(File(storage, "Pictures/Holiday").path in Prefs.pinned)
        assertFalse(Prefs.lockOn)

        // Restoring again changes nothing, and what is typed since is kept over what the backup says.
        Meta.save(ctx, listOf(b)) { PhotoMeta(it.tags + "new", "My own note", 2) }
        Prefs.updateColumns(4)
        idle()
        Backup.restore(ctx, text, library, withSettings = false)
        idle(300)
        assertEquals(listOf("receipts", "new"), Meta.of(b.path).tags)
        assertEquals("My own note", Meta.of(b.path).note)
        assertEquals(2, Meta.of(b.path).rating)
        assertEquals(4, Prefs.columns)
        Prefs.updateColumns(4)
    }

    // ---------- Widget ----------

    @Test fun theWidgetShowsFavouritesFirstAndMovesOnEachHalfHour() {
        val cam = (1..3).map { jpeg("DCIM/Camera/cam_$it.jpg", 1_750_000_000_000L + it * 1000) }
        File(storage, "DCIM/Camera/clip.mp4").writeBytes(ByteArray(32))
        assertEquals(cam.map { it.path }.toSet(), PhotoWidget.candidates(ctx).map { it.path }.toSet())
        val fav = jpeg("Pictures/Holiday/fav.jpg")
        Favs.set(ctx, listOf(fav.path), true)
        idle(300)
        assertEquals(listOf(fav.path), PhotoWidget.candidates(ctx).map { it.path })
        val half = 1_800_000L
        val shown = (0 until 6).map { PhotoWidget.pick(cam, it * half)!!.name }
        assertEquals(listOf("cam_1.jpg", "cam_2.jpg", "cam_3.jpg", "cam_1.jpg", "cam_2.jpg", "cam_3.jpg"), shown)
        assertEquals(PhotoWidget.pick(cam, 5), PhotoWidget.pick(cam, half - 1))
        assertNull(PhotoWidget.pick(emptyList(), 0))
    }
}
