// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Environment
import android.os.Looper
import android.view.WindowManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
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
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Meta
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.vault.FakeChip
import uk.jj.torusgallery.vault.Kdf
import uk.jj.torusgallery.vault.KdfParams
import uk.jj.torusgallery.vault.PState
import uk.jj.torusgallery.vault.Private
import uk.jj.torusgallery.vault.PrivatePicFetcher
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * The Private album on the real screens: setting it up, moving photos in from the gallery,
 * opening one, locking, a wrong PIN, the right one, its settings, and moving a photo back out.
 * Pictures of each screen are saved to app/build/test-output/screens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi", shadows = [AllFilesEnvironment::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrivateScreensTest {
    @get:Rule val rule = createEmptyComposeRule()

    private lateinit var storage: File
    private var scenario: ActivityScenario<MainActivity>? = null
    private val out = File("build/test-output/screens").apply { mkdirs() }
    private val chip = FakeChip()

    private fun picture(file: File, a: Int, b: Int, time: Long, n: Int) {
        file.parentFile?.mkdirs()
        val w = if (n % 3 == 0) 600 else 800
        val h = if (n % 3 == 0) 800 else 600
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, b, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = Color.argb(70, 255, 255, 255)
        c.drawCircle(w * 0.7f, h * 0.35f, minOf(w, h) * 0.22f, p)
        p.color = Color.rgb(n * 37 % 256, n * 91 % 256, n * 53 % 256)
        c.drawRect(4f, h - 12f, 10f + n % 7, h - 4f, p)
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
        )
        for (n in 0 until 14) {
            val (a, b) = palette[n % palette.size]
            val dir = if (n < 9) "DCIM/Camera" else "Pictures/Holiday"
            picture(File(storage, "$dir/2026${1000 + n}_101500.jpg"), a, b, now - n * 3_600_000L, n)
        }
        Robolectric.setupContentProvider(FakeMedia::class.java, "media")
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        coil.Coil.setImageLoader(
            coil.ImageLoader.Builder(app).components {
                add(PrivatePicFetcher.Factory())
                add(PrivatePicFetcher.Key())
            }.crossfade(false).build()
        )
        Prefs.updateIntroDone(true)
        Prefs.updateColumns(4)
        Prefs.updateTheme(Prefs.THEME_DARK)
        Prefs.updateStartTab(Prefs.TAB_PHOTOS)
        Prefs.updateLockOn(false)
        Meta.clearForTests(app)
        HomeTabs.tab = Prefs.TAB_PHOTOS
        try {
            val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null)
            (cache as MutableMap<*, *>).clear()
        } catch (_: Throwable) {
        }
        // The phone's security chip, and a quicker Argon2 so the test does not crawl.
        Kdf.forTests = KdfParams(8192, 1, 1)
        Private.init(app)
        Private.bioKeyRemover = {}
        Private.binderFactory = { FakeChip() }
        Private.deleteAll()
        Private.reload()
        Private.binderFactory = { chip }
        Private.thumbMaker = { f, _ ->
            val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 })
            bmp?.let { ByteArrayOutputStream().also { o -> it.compress(Bitmap.CompressFormat.JPEG, 85, o) }.toByteArray() }
        }
        PrivateUi.newCode = null
        PrivateUi.offerBio = false
        PrivateUi.pending = emptyList()
        PrivateUi.selected = emptySet()
        PrivateUi.notice = null
    }

    @After fun tearDown() {
        scenario?.close()
        Private.binderFactory = { FakeChip() }
        Private.deleteAll()
        Kdf.forTests = null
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
        settle(4000)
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

    private fun typePin(pin: String) {
        for (d in pin) rule.onNodeWithText(d.toString()).performClick()
        rule.onNodeWithContentDescription("OK").performClick()
        settle(1200)
    }

    /** The phone may offer fingerprint unlock after the recovery code: say not now. */
    private fun skipFingerprintOffer() {
        if (rule.onAllNodesWithText("Not now").fetchSemanticsNodes().isNotEmpty()) {
            snap("p04b_fingerprint_offer")
            rule.onNodeWithText("Not now").performClick()
            settle(800)
        }
    }

    private fun secureWindow(): Boolean {
        var on = false
        scenario!!.onActivity { on = it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0 }
        return on
    }

    private fun setUpAlbum(pin: String) {
        rule.onAllNodesWithText("Private").onFirst().performClick()
        settle(1000)
        rule.onNodeWithText("Set up the Private album").performClick()
        settle(800)
        rule.onNodeWithText("Uninstalling", substring = true).performClick()
        rule.onNodeWithText("Nobody can reset", substring = true).performClick()
        rule.onNodeWithText("Copies already", substring = true).performClick()
        settle(400)
        rule.onNodeWithText("Continue").performClick()
        settle(800)
        typePin(pin)
        typePin(pin)
        val end = System.currentTimeMillis() + 15_000
        while (PrivateUi.newCode == null && System.currentTimeMillis() < end) settle(300)
    }

    @Test fun settingUpMovingPhotosInLockingAndMovingOneBack() {
        launch()
        assertFalse("The gallery itself is not blocked from screenshots", secureWindow())
        val before = Library.all.size

        rule.onAllNodesWithText("Private").onFirst().performClick()
        settle(1000)
        rule.onNodeWithText("Set up the Private album").assertExists()
        assertTrue("The Private tab is kept out of screenshots and recent apps", secureWindow())
        snap("p01_private_intro")

        rule.onNodeWithText("Set up the Private album").performClick()
        settle(800)
        snap("p02_before_you_start")
        rule.onNodeWithText("Uninstalling", substring = true).performClick()
        rule.onNodeWithText("Nobody can reset", substring = true).performClick()
        rule.onNodeWithText("Copies already", substring = true).performClick()
        settle(400)
        rule.onNodeWithText("Continue").performClick()
        settle(800)
        for (d in "48291") rule.onNodeWithText(d.toString()).performClick()
        settle(300)
        snap("p03_choose_pin")
        rule.onNodeWithText("5").performClick()
        rule.onNodeWithContentDescription("OK").performClick()
        settle(1000)
        typePin("482915")
        val end = System.currentTimeMillis() + 15_000
        while (PrivateUi.newCode == null && System.currentTimeMillis() < end) settle(300)
        val code = PrivateUi.newCode
        assertTrue("No recovery code was shown", code != null)
        assertEquals(PState.OPEN, Private.state)
        settle(600)
        for ((i, g) in code!!.split("-").withIndex()) rule.onNodeWithText(if (i < 3) "$g-" else g).assertExists()
        snap("p04_recovery_code")
        rule.onNodeWithText("I have written it down somewhere safe").performClick()
        settle(300)
        rule.onNodeWithText("Done").performClick()
        settle(1200)
        skipFingerprintOffer()
        assertFalse(uk.jj.torusgallery.vault.PrivatePrefs.codePending)
        rule.onNodeWithText("Nothing in here yet").assertExists()
        snap("p05_empty_album")

        // Tick three photos in the gallery and move them in.
        rule.onNodeWithText("Photos").performClick()
        settle(1500)
        val chosen = Library.all.take(3)
        rule.onAllNodesWithContentDescription(chosen[0].name).onFirst().performTouchInput { longClick() }
        settle(500)
        rule.onAllNodesWithContentDescription(chosen[1].name).onFirst().performClick()
        rule.onAllNodesWithContentDescription(chosen[2].name).onFirst().performClick()
        settle(500)
        rule.onNodeWithText("3 selected").assertExists()
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        // On a busy build computer the menu can take longer than that to lay out.
        repeat(10) { if (rule.onAllNodesWithText("Move to Private").fetchSemanticsNodes().isEmpty()) settle(500) }
        rule.onNodeWithText("Move to Private").performClick()
        settle(1500)
        rule.onNodeWithText("Move 3 items into Private?").assertExists()
        snap("p06_move_in_question")
        rule.onNodeWithText("Move").performClick()
        val end2 = System.currentTimeMillis() + 20_000
        while (Private.index.value.items.size < 3 && System.currentTimeMillis() < end2) settle(300)
        settle(2500)
        assertEquals(3, Private.index.value.items.size)
        for (m in chosen) assertFalse("${m.name} is still in the gallery folder", m.file.exists())
        assertEquals(before - 3, Library.all.size)
        assertTrue(Library.all.none { it.path in chosen.map { c -> c.path } })
        rule.onNodeWithText("3 items moved into Private.").assertExists()
        rule.onNodeWithText("OK").performClick()
        settle(800)
        snap("p07_private_grid")

        // Open one.
        val first = Private.index.value.items.sortedByDescending { it.taken }.first()
        rule.onAllNodesWithContentDescription(first.name).onFirst().performClick()
        settle(1500)
        assertTrue(secureWindow())
        snap("p08_private_viewer")
        rule.onNodeWithContentDescription("Back").performClick()
        settle(800)

        // Lock, a wrong PIN, then the right one.
        rule.onNodeWithContentDescription("Lock").performClick()
        settle(1000)
        assertEquals(PState.LOCKED, Private.state)
        rule.onNodeWithText("Enter your PIN.").assertExists()
        snap("p09_locked")
        typePin("111111")
        settle(1500)
        rule.onNodeWithText("Wrong PIN.").assertExists()
        snap("p10_wrong_pin")
        typePin("482915")
        val end3 = System.currentTimeMillis() + 10_000
        while (Private.state != PState.OPEN && System.currentTimeMillis() < end3) settle(300)
        assertEquals(PState.OPEN, Private.state)
        settle(1000)
        rule.onAllNodesWithContentDescription(first.name).onFirst().assertExists()

        // Its settings.
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Private album settings").performClick()
        settle(1200)
        rule.onNodeWithText("Set up a decoy PIN or password").assertExists()
        snap("p11_private_settings")
        rule.onNodeWithContentDescription("Back").performClick()
        settle(800)

        // The break-in log has the wrong try.
        rule.onNodeWithContentDescription("More").performClick()
        settle(600)
        rule.onNodeWithText("Break-in log").performClick()
        settle(1500)
        rule.onNodeWithText("A wrong PIN was typed").assertExists()
        snap("p12_break_in_log")
        rule.onNodeWithContentDescription("Back").performClick()
        settle(800)

        // Move one back: it goes to the folder it came from, unchanged.
        val back = Private.index.value.items.first { it.name == chosen[0].name }
        val wantSize = back.size
        rule.onAllNodesWithContentDescription(back.name).onFirst().performTouchInput { longClick() }
        settle(600)
        rule.onNodeWithContentDescription("Move back to the gallery").performClick()
        val end4 = System.currentTimeMillis() + 10_000
        while (!chosen[0].file.exists() && System.currentTimeMillis() < end4) settle(300)
        settle(1500)
        assertTrue(chosen[0].file.exists())
        assertEquals(wantSize, chosen[0].file.length())
        assertEquals(2, Private.index.value.items.size)
        snap("p13_moved_back")
        rule.onNodeWithText("OK").performClick()
        settle(600)

        // Leaving the Private tab lifts the screenshot block again.
        rule.onNodeWithText("Photos").performClick()
        settle(1200)
        assertFalse(secureWindow())
        assertTrue(Library.all.any { it.path == chosen[0].path })
    }

    @Test fun theRecoveryCodeOpensItWhenThePinIsForgotten() {
        launch()
        setUpAlbum("739204")
        val code = PrivateUi.newCode!!
        rule.onNodeWithText("I have written it down somewhere safe").performClick()
        rule.onNodeWithText("Done").performClick()
        settle(800)
        skipFingerprintOffer()
        Private.lock()
        settle(1000)
        rule.onNodeWithText("Forgot it?").performClick()
        settle(800)
        snap("p14_recovery_page")
        rule.onNodeWithText("Recovery code").performTextInput(code)
        settle(300)
        rule.onAllNodesWithText("Open").onFirst().performClick()
        val end = System.currentTimeMillis() + 10_000
        while (Private.state != PState.OPEN && System.currentTimeMillis() < end) settle(300)
        settle(1000)
        assertTrue(Private.mustSetNewSecret)
        rule.onNodeWithText("Choose a new PIN").assertExists()
        snap("p15_new_pin_after_recovery")
        typePin("905172")
        typePin("905172")
        settle(1500)
        assertFalse(Private.mustSetNewSecret)
        rule.onNodeWithText("Nothing in here yet").assertExists()
    }
}
