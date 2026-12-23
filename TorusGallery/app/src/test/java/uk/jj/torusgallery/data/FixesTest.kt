// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Environment
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import uk.jj.torusgallery.core.Timeline
import uk.jj.torusgallery.ui.INDEX
import uk.jj.torusgallery.ui.Routes
import uk.jj.torusgallery.ui.Screen
import uk.jj.torusgallery.ui.flipped
import uk.jj.torusgallery.ui.shutter
import uk.jj.torusgallery.ui.turned
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/** Things that once went wrong, and must not again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FixesTest {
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

    @After fun tearDown() { storage.deleteRecursively() }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun jpeg(name: String, dir: String = "DCIM/Camera", colour: Int = Color.WHITE): File {
        val f = File(storage, "$dir/$name")
        f.parentFile!!.mkdirs()
        val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        b.eraseColor(colour)
        FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        f.setLastModified(1_750_000_000_000L)
        return f
    }

    // ---------- A blurred box stays on what it covers ----------

    /** A white picture with one black dot, and where that dot ends up. */
    private fun dotAfter(spec: EditSpec, x: Float, y: Float): Pair<Float, Float> {
        val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.WHITE)
        c.drawCircle(x * 400, y * 300, 6f, Paint().apply { color = Color.BLACK })
        val out = Editing.render(b, spec)
        var n = 0; var sx = 0f; var sy = 0f
        for (j in 0 until out.height) for (i in 0 until out.width) if (Color.red(out.getPixel(i, j)) < 100) { n++; sx += i; sy += j }
        assertTrue("the dot can be seen", n > 20)
        return (sx / n / out.width) to (sy / n / out.height)
    }

    @Test fun aBoxFollowsThePictureWhenItIsStraightenedLater() {
        val box = Box(0.38f, 0.38f, 0.42f, 0.42f)
        for (spec in listOf(EditSpec(straighten = 14f), EditSpec(upright = 0.6f), EditSpec(sideways = -0.5f), EditSpec(straighten = -9f, upright = -0.4f, sideways = 0.7f))) {
            val dot = dotAfter(spec, 0.4f, 0.4f)
            val q = Editing.cornersNow(box, spec.lean, 400f, 300f)
            val cx = (q[0] + q[2] + q[4] + q[6]) / 4 / 400
            val cy = (q[1] + q[3] + q[5] + q[7]) / 4 / 300
            assertEquals(dot.first, cx, 0.01f)
            assertEquals(dot.second, cy, 0.01f)
        }
    }

    @Test fun aBoxDrawnWhileStraightenedCoversTheSameThingOnceItIsNot() {
        val leaning = EditSpec(straighten = 12f, upright = 0.3f)
        val (x, y) = dotAfter(leaning, 0.55f, 0.35f)
        val q = Editing.cornersNow(Box(x - 0.01f, y - 0.01f, x + 0.01f, y + 0.01f, leaning.lean), Lean.NONE, 400f, 300f)
        assertEquals(0.55f, (q[0] + q[2] + q[4] + q[6]) / 4 / 400, 0.01f)
        assertEquals(0.35f, (q[1] + q[3] + q[5] + q[7]) / 4 / 300, 0.01f)
    }

    @Test fun turningAndFlippingCarryALeaningBoxWithThem() {
        val b = Box(0.2f, 0.3f, 0.4f, 0.45f, Lean(8f, 0.4f, -0.3f))
        val flat = Editing.cornersNow(b, Lean.NONE, 400f, 300f)
        // A quarter turn to the right takes (x, y) to (height - y, x), and what was the bottom left corner comes first.
        val turned = Editing.cornersNow(b.turned(), Lean.NONE, 300f, 400f)
        val want = floatArrayOf(300 - flat[7], flat[6], 300 - flat[1], flat[0], 300 - flat[3], flat[2], 300 - flat[5], flat[4])
        assertArrayEquals(want, turned, 0.05f)
        val flipped = Editing.cornersNow(b.flipped(), Lean.NONE, 400f, 300f)
        assertArrayEquals(floatArrayOf(400 - flat[2], flat[3], 400 - flat[0], flat[1], 400 - flat[6], flat[7], 400 - flat[4], flat[5]), flipped, 0.05f)
    }

    @Test fun nothingUnderABoxSurvivesStraightening() {
        // Fine stripes under the box: once it is covered, only big plain blocks are left.
        val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        for (y in 0 until 300) for (x in 0 until 400) b.setPixel(x, y, if (x in 160..239 && y in 120..179 && x % 4 < 2) Color.BLACK else Color.WHITE)
        val open = Editing.render(b, EditSpec(straighten = 15f))
        val hidden = Editing.render(b, EditSpec(straighten = 15f, blurs = listOf(Box(0.39f, 0.39f, 0.61f, 0.61f))))
        fun detail(p: Bitmap): Int { var n = 0; for (y in 0 until p.height) for (x in 1 until p.width) if (abs(Color.red(p.getPixel(x, y)) - Color.red(p.getPixel(x - 1, y))) > 60) n++; return n }
        assertTrue(detail(open) > 2000)
        assertTrue("${detail(hidden)} of ${detail(open)}", detail(hidden) < detail(open) / 4)
    }

    // ---------- Notes, stars and favourites ----------

    @Test fun notesTakenOffDoNotComeBackFromTheFile() {
        val f = jpeg("a.jpg")
        Meta.save(ctx, listOf(f)) { PhotoMeta(listOf("site"), "Note", 3) }
        idle()
        Prefs.updateWriteMeta(false)
        Meta.save(ctx, listOf(f)) { PhotoMeta() }
        idle()
        assertTrue(Meta.of(f.path).isEmpty)
        Meta.adopt(ctx, mapOf(f.path to PhotoMeta(listOf("site"), "Note", 3)))
        idle()
        assertTrue("still off", Meta.of(f.path).isEmpty)
        assertTrue(f.path in Db.get(ctx).clearedMetas())
        assertFalse(Db.get(ctx).metas().containsKey(f.path))
        // New ones put on afterwards work as ever.
        Meta.save(ctx, listOf(f)) { PhotoMeta(listOf("new")) }
        idle()
        assertEquals(listOf("new"), Meta.of(f.path).tags)
        assertTrue(Db.get(ctx).clearedMetas().isEmpty())
    }

    @Test fun twoChangesInARowBuildOnEachOther() {
        val f = jpeg("a.jpg")
        // The screen has not caught up between these two.
        Meta.save(ctx, listOf(f)) { PhotoMeta(it.tags, it.note, 4) }
        Meta.save(ctx, listOf(f)) { PhotoMeta(it.tags + "roof", it.note, it.rating) }
        idle()
        assertEquals(4, Meta.of(f.path).rating)
        assertEquals(listOf("roof"), Meta.of(f.path).tags)
        assertEquals(4, Db.get(ctx).metas()[f.path]!!.rating)
    }

    @Test fun binnedPhotosTakeTheirTagsWithThem() {
        val f = jpeg("a.jpg")
        Meta.save(ctx, listOf(f)) { PhotoMeta(listOf("old"), "", 5) }
        idle()
        val entry = Store.toBin(ctx, listOf(f)).single()
        // A different photo takes the name while the first is in the bin.
        val other = jpeg("a.jpg", colour = Color.BLUE)
        idle()
        assertTrue(Meta.of(other.path).isEmpty)
        assertEquals(1, Store.restore(ctx, listOf(entry)))
        idle()
        assertTrue("the newer photo has no tags of the old one", Meta.of(other.path).isEmpty)
        val back = other.parentFile!!.listFiles()!!.single { it.name != "a.jpg" }
        assertEquals(listOf("old"), Meta.of(back.path).tags)
    }

    @Test fun aPhotoLostFromTheBinsListIsFoundAgainOnce() {
        val f = jpeg("lost.jpg")
        val e = Store.toBin(ctx, listOf(f)).single()
        Store.purgeBin(ctx)
        assertEquals(1, Db.get(ctx).binList().size)
        Db.get(ctx).binRemove(e.id)
        Store.purgeBin(ctx)
        Store.purgeBin(ctx)
        val again = Db.get(ctx).binList().single()
        assertEquals("lost.jpg", File(again.originalPath).name)
        assertTrue(File(again.binPath).exists())
    }

    @Test fun foldersWithEmojiInTheirNameKeepTheirTags() {
        val f = jpeg("img.jpg", "Pictures/\uD83D\uDCF7")
        Meta.save(ctx, listOf(f)) { PhotoMeta(listOf("x")) }
        idle()
        Db.get(ctx).prefixChanged(f.parent!!, storage.path + "/Pictures/After")
        assertEquals(listOf("x"), Db.get(ctx).metas()[storage.path + "/Pictures/After/img.jpg"]?.tags)
    }

    // ---------- Backups ----------

    private fun setting(k: String, t: String, v: Any) = JSONObject().put("k", k).put("t", t).put("v", v)

    @Test fun aDamagedSettingsListChangesNothing() {
        Prefs.updateShareMode(Prefs.SHARE_SAFE)
        val good = setting("shareMode", "s", Prefs.SHARE_AS_IS)
        assertEquals(-1, Prefs.importAll(JSONArray(listOf(good, setting("columns", "s", "four")))))
        assertEquals(-1, Prefs.importAll(JSONArray(listOf(good, setting("columns", "i", 4000)))))
        assertEquals(Prefs.SHARE_SAFE, Prefs.shareMode)
        assertEquals(1, Prefs.importAll(JSONArray(listOf(good, setting("lockOn", "b", true), setting("somethingElse", "b", true)))))
        assertEquals(Prefs.SHARE_AS_IS, Prefs.shareMode)
        assertFalse("a backup never locks anyone out", Prefs.lockOn)
        Prefs.updateShareMode(Prefs.SHARE_ASK)
    }

    @Test fun anotherPhotoOfTheSameNameDoesNotGetTheTags() {
        val a = jpeg("IMG_1.jpg", "DCIM/A", Color.RED)
        Meta.save(ctx, listOf(a)) { PhotoMeta(listOf("mine")) }
        idle()
        val text = Backup.build()
        a.delete()
        Meta.clearForTests(ctx)
        val b = jpeg("IMG_1.jpg", "DCIM/B", Color.GREEN)
        Backup.restore(ctx, text, listOf(MediaItem.of(b)), withSettings = false)
        idle()
        assertTrue(Meta.of(b.path).isEmpty)
    }

    @Test fun duplicatesAreComparedFromEndToEnd() {
        val one = File(storage, "DCIM/Camera/one.mp4").apply { parentFile!!.mkdirs() }
        val two = File(storage, "DCIM/Camera/two.mp4")
        val bytes = ByteArray(24 shl 20)
        one.writeBytes(bytes)
        // One byte different, well away from the ends and the middle.
        bytes[7_654_321] = 1
        two.writeBytes(bytes)
        assertTrue(Cleanup.duplicates(listOf(one, two).map { MediaItem.of(it) }).groups.isEmpty())
    }

    // ---------- Small sums and words ----------

    @Test fun exposureTimesAreTrue() {
        assertEquals("1/125 s", shutter(0.008))
        assertEquals("0.8 s", shutter(0.8))
        assertEquals("1/2 s", shutter(0.5))
        assertEquals("1/4000 s", shutter(0.00025))
        assertEquals("2 s", shutter(2.0))
    }

    @Test fun sizesAreNotRoundedUpPastThemselves() {
        assertEquals("1 KB", Timeline.sizeText(1024))
        assertEquals("2 KB", Timeline.sizeText(1025))
        assertEquals("1 KB", Timeline.sizeText(1))
    }

    @Test fun whereYouWereIsKeptButNeverThePrivateAlbum() {
        for (s in listOf(Screen.Home, Screen.Settings, Screen.Bin, Screen.AlbumView(Source.Dir("/x/y")), Screen.Viewer(Source.All, "/x/y/a.jpg"))) {
            assertEquals(Routes.write(s), Routes.write(Routes.read(Routes.write(s)!!)!!))
        }
        assertNull(Routes.write(Screen.PrivateSettings))
        assertNull(Routes.write(Screen.AlbumView(Source.Paths(listOf("/x/a.jpg"), "Trip"))))
        assertNull(Routes.write(Screen.Edit("/x/a.jpg", false)))
        assertNull(Routes.read("nonsense"))
    }

    @Test fun everySettingCanBeFoundByTheNameOnItsRow() {
        val names = INDEX.map { it.first }
        for (n in listOf("Theme", "Show the Safe pill", "Write tags, notes and stars into the photo", "Saving a frame from a video", "Move videos too", "Reset the file's date", "Ask again", "Places")) {
            assertTrue(n, n in names)
        }
        assertFalse("there is no widget setting", "Widget" in names)
    }

    @Test fun savingAnEditKeepsTheStarAndTheTags() {
        val f = jpeg("keep.jpg")
        Meta.save(ctx, listOf(f)) { PhotoMeta(listOf("site"), "", 2) }
        idle()
        Favs.load(ctx)
        val out = Editing.save(ctx, f, EditSpec(brightness = 0.1f), Editing.SaveOptions(asCopy = false))
        idle()
        assertNotNull(out)
        assertEquals(2, Meta.of(out!!.path).rating)
        assertTrue(abs(out.length()) > 0)
        assertEquals(1, Db.get(ctx).binList().size)
    }
}
