// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.vault

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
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
import org.robolectric.annotation.Config
import uk.jj.torusgallery.data.MediaItem
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Stands in for the phone's security chip: one AES key that lives as long as the test. */
class FakeChip : DeviceBinder {
    private val key = SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES")
    var destroyed = false
    override fun wrap(data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        return c.iv + c.doFinal(data)
    }
    override fun unwrap(data: ByteArray): ByteArray {
        check(!destroyed)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        return c.doFinal(data, 12, data.size - 12)
    }
    override fun destroy() { destroyed = true }
}

/**
 * The Private album's engine: setting up, the PIN, the decoy, the recovery code, moving photos in and out,
 * the backup file, and what is (and is not) left readable on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrivateTest {
    private lateinit var dir: File
    private val chip = FakeChip()

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        Kdf.forTests = KdfParams(8192, 1, 1)
        Private.init(app)
        Private.bioKeyRemover = {}
        Private.thumbMaker = { f, _ -> "thumb of ${f.name}".toByteArray() }
        Private.binderFactory = { FakeChip() }
        Private.deleteAll()
        Private.reload()
        Private.binderFactory = { chip }
        dir = File(app.cacheDir, "gallery").apply { deleteRecursively(); mkdirs() }
    }

    @After fun tearDown() {
        Private.deleteAll()
        Kdf.forTests = null
        dir.deleteRecursively()
    }

    private fun photo(name: String, size: Int = 300_000, seed: Int = 1): File {
        val bytes = ByteArray(size) { ((it * 31 + seed * 7) xor (it shr 3)).toByte() }
        // A marker that must never appear in the encrypted store.
        "PLAINTEXT-MARKER-$name".toByteArray().copyInto(bytes, 100)
        return File(dir, name).apply { writeBytes(bytes); setLastModified(1_700_000_000_000L) }
    }

    @Test fun settingUpGivesARecoveryCodeAndOpensTheAlbum() {
        assertEquals(PState.NONE, Private.state)
        val code = Private.create("PIN", "482915".toCharArray())
        assertTrue(Regex("[0-9A-Z]{5}(-[0-9A-Z]{5}){3}").matches(code))
        assertEquals(PState.OPEN, Private.state)
        assertFalse(Private.decoyOpen)
        Private.lock()
        assertEquals(PState.LOCKED, Private.state)
        // Starting the app again finds it locked.
        Private.reload()
        assertEquals(PState.LOCKED, Private.state)
    }

    @Test fun theRightPinOpensItAndWrongOnesAreCountedAndMadeToWait() {
        Private.create("PIN", "482915".toCharArray())
        Private.lock()
        var photoAsked = 0
        repeat(3) { assertEquals(Unlock.Wrong, Private.unlock("111111".toCharArray()) { photoAsked++ }) }
        assertEquals(3, photoAsked)
        assertEquals(3, Private.failCount)
        assertEquals(0L, Private.remainingWaitMs())
        assertEquals(Unlock.Ok, Private.unlock("482915".toCharArray()))
        assertEquals(0, Private.failCount)
        Private.lock()
        repeat(4) { Private.unlock("000001".toCharArray()) }
        assertTrue(Private.remainingWaitMs() > 25_000)
        // Even the right PIN has to wait.
        assertTrue(Private.unlock("482915".toCharArray()) is Unlock.Wait)
        // Every wrong try is in the break-in log, which only the open album can read.
        assertEquals(7, Private.intruderCount())
    }

    @Test fun weakPinsAndShortPasswordsAreTurnedDown() {
        assertNotNull(Private.secretProblem("PIN", "1234".toCharArray()))
        assertNotNull(Private.secretProblem("PIN", "111111".toCharArray()))
        assertNotNull(Private.secretProblem("PIN", "123456".toCharArray()))
        assertNotNull(Private.secretProblem("PIN", "12a456".toCharArray()))
        assertNotNull(Private.secretProblem("Password", "short".toCharArray()))
        assertNull(Private.secretProblem("PIN", "482915".toCharArray()))
        assertNull(Private.secretProblem("Password", "correct horse".toCharArray()))
    }

    @Test fun lockingPartWayThroughAMoveLeavesTheRestInTheGallery() {
        Private.create("PIN", "482915".toCharArray())
        val files = (1..11).map { photo("IMG_%04d.jpg".format(it), size = 20_000, seed = it) }
        // Locks as the tenth one starts: the first batch of eight is in, the ninth is in a batch that never got listed.
        val r = Private.add(files.map { Intake.ofItem(MediaItem.of(it)) }) { i, _ -> if (i == 9) Private.lock() }
        assertEquals(8, r.added)
        assertEquals(3, r.stopped)
        assertTrue(r.failed.isEmpty())
        files.take(8).forEach { assertFalse(it.exists()) }
        files.drop(8).forEach { assertTrue("${it.name} must stay in the gallery", it.exists()) }
        Private.unlock("482915".toCharArray())
        assertEquals(8, Private.index.value.items.size)
    }

    @Test fun sittingIdleDoesNotLockWhileFilesAreBeingMoved() {
        Private.create("PIN", "482915".toCharArray())
        val idle = PrivatePrefs.idleSeconds
        try {
            PrivatePrefs.updateIdle(1)
            Private.working = true
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(30))
            Private.checkIdle()
            assertTrue(Private.isOpen)
            Private.working = false
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(30))
            Private.checkIdle()
            assertFalse(Private.isOpen)
        } finally {
            Private.working = false
            PrivatePrefs.updateIdle(idle)
        }
    }

    @Test fun photosMovedInAreEncryptedAndTheOriginalsGo() {
        Private.create("PIN", "482915".toCharArray())
        val a = photo("IMG_0001.jpg", seed = 1)
        val b = photo("IMG_0002.jpg", seed = 2)
        val want = a.readBytes()
        val r = Private.add(listOf(Intake.ofItem(MediaItem.of(a)), Intake.ofItem(MediaItem.of(b))))
        assertEquals(2, r.added)
        assertTrue(r.failed.isEmpty())
        assertEquals(setOf(a, b), r.removed.toSet())
        assertFalse(a.exists())
        assertFalse(b.exists())
        val item = Private.index.value.items.first { it.name == "IMG_0001.jpg" }
        assertEquals(want.size.toLong(), item.size)
        assertEquals(a.path, item.origPath)
        assertTrue(item.hasThumb)
        assertArrayEquals(want, Private.openStream(item.id).use { it.readBytes() })
        assertArrayEquals("thumb of IMG_0001.jpg".toByteArray(), Private.thumb(item.id))
        // Nothing readable is left on the phone: not in the stored files, not in the list of names.
        val root = Private.real.files.root
        root.walkTopDown().filter { it.isFile }.forEach { f ->
            val text = String(f.readBytes(), Charsets.ISO_8859_1)
            assertFalse("${f.name} holds the photo unencrypted", text.contains("PLAINTEXT-MARKER"))
            assertFalse("${f.name} holds a file name", text.contains("IMG_0001"))
        }
    }

    @Test fun movingBackPutsTheSameFileWhereItWas() {
        Private.create("PIN", "482915".toCharArray())
        val a = photo("IMG_0003.jpg", seed = 3)
        val want = a.readBytes()
        Private.add(listOf(Intake.ofItem(MediaItem.of(a))))
        val item = Private.index.value.items.single()
        Private.writeOut(item, a)
        assertArrayEquals(want, a.readBytes())
        assertEquals(1_700_000_000_000L, a.lastModified())
        assertFalse(File(dir, ".making_IMG_0003.jpg").exists())
    }

    @Test fun aLockedAlbumCannotBeRead() {
        Private.create("PIN", "482915".toCharArray())
        Private.add(listOf(Intake.ofItem(MediaItem.of(photo("x.jpg")))))
        val id = Private.index.value.items.single().id
        Private.lock()
        assertTrue(Private.index.value.items.isEmpty())
        assertNull(Private.thumb(id))
        assertTrue(runCatching { Private.openStream(id) }.isFailure)
    }

    @Test fun theDecoyPinOpensASeparateAlbumAndIsLogged() {
        Private.create("PIN", "482915".toCharArray())
        Private.add(listOf(Intake.ofItem(MediaItem.of(photo("real.jpg")))))
        assertNotNull("The decoy must differ", Private.setDecoy("PIN", "482915".toCharArray()))
        assertNull(Private.setDecoy("PIN", "739204".toCharArray()))
        assertTrue(Private.hasDecoy)
        Private.lock()

        assertEquals(Unlock.Ok, Private.unlock("739204".toCharArray()))
        assertTrue(Private.decoyOpen)
        assertTrue("The decoy shows nothing from the real album", Private.index.value.items.isEmpty())
        // From the decoy, the real album's secrets are out of reach.
        assertTrue(Private.readIntruders().isEmpty())
        assertTrue(runCatching { Private.newRecoveryCode() }.isFailure)
        Private.add(listOf(Intake.ofItem(MediaItem.of(photo("harmless.jpg")))))
        // The decoy cannot be given the real PIN.
        assertNotNull(Private.changeSecret("PIN", "482915".toCharArray()))
        Private.lock()

        assertEquals(Unlock.Ok, Private.unlock("482915".toCharArray()))
        assertFalse(Private.decoyOpen)
        assertEquals(listOf("real.jpg"), Private.index.value.items.map { it.name })
        assertTrue(Private.readIntruders().any { it.source.contains("decoy") })
        // Changing the decoy PIN keeps what is in it.
        assertNull(Private.setDecoy("PIN", "905172".toCharArray()))
        Private.lock()
        assertEquals(Unlock.Wrong, Private.unlock("739204".toCharArray()))
        assertEquals(Unlock.Ok, Private.unlock("905172".toCharArray()))
        assertEquals(listOf("harmless.jpg"), Private.index.value.items.map { it.name })
        Private.lock()
        assertEquals(Unlock.Ok, Private.unlock("482915".toCharArray()))
        Private.removeDecoy()
        assertFalse(Private.hasDecoy)
        Private.lock()
        assertEquals(Unlock.Wrong, Private.unlock("905172".toCharArray()))
    }

    @Test fun theRecoveryCodeOpensItAndANewPinMustBeChosen() {
        val code = Private.create("PIN", "482915".toCharArray())
        Private.lock()
        assertEquals(Unlock.Wrong, Private.unlockWithRecovery("AAAAA-AAAAA-AAAAA-AAAAA"))
        // Lower case and look-alike letters are accepted.
        assertEquals(Unlock.Ok, Private.unlockWithRecovery(code.lowercase().replace('0', 'o')))
        assertTrue(Private.mustSetNewSecret)
        assertNull(Private.changeSecret("Password", "a long new password".toCharArray()))
        assertFalse(Private.mustSetNewSecret)
        assertEquals("Password", Private.realMethod)
        Private.lock()
        assertEquals(Unlock.Wrong, Private.unlock("482915".toCharArray()))
        assertEquals(Unlock.Ok, Private.unlock("a long new password".toCharArray()))
        // A new code replaces the old one.
        val newer = Private.newRecoveryCode()
        Private.lock()
        assertEquals(Unlock.Wrong, Private.unlockWithRecovery(code))
        assertEquals(Unlock.Ok, Private.unlockWithRecovery(newer))
    }

    @Test fun withoutThePhonesOwnKeyThePinIsNotEnough() {
        Private.create("PIN", "482915".toCharArray())
        Private.lock()
        // A copy of the storage on another phone: a different security chip.
        Private.binderFactory = { FakeChip() }
        assertTrue(Private.unlock("482915".toCharArray()) is Unlock.Failed)
        // The recovery code is not tied to the phone, so it still works.
        Private.binderFactory = { chip }
    }

    @Test fun theBinKeepsThingsUntilEmptied() {
        Private.create("PIN", "482915".toCharArray())
        Private.add(listOf(Intake.ofItem(MediaItem.of(photo("a.jpg"))), Intake.ofItem(MediaItem.of(photo("b.jpg", seed = 9)))))
        val ids = Private.index.value.items.map { it.id }
        Private.trash(listOf(ids[0]))
        assertNotNull(Private.index.value.items.first { it.id == ids[0] }.deletedAt)
        Private.untrash(listOf(ids[0]))
        assertNull(Private.index.value.items.first { it.id == ids[0] }.deletedAt)
        Private.trash(listOf(ids[0]))
        Private.deleteForever(listOf(ids[0]))
        assertEquals(listOf(ids[1]), Private.index.value.items.map { it.id })
        assertFalse(File(Private.real.files.blobs, ids[0]).exists())
    }

    @Test fun aBackupFileRestoresEverythingOnANewPhone() {
        Private.create("PIN", "482915".toCharArray())
        val a = photo("holiday.jpg", seed = 4)
        val want = a.readBytes()
        Private.add(listOf(Intake.ofItem(MediaItem.of(a))))
        val out = ByteArrayOutputStream()
        Private.backupTo(out, "backup password".toCharArray())
        val file = out.toByteArray()
        assertFalse(String(file, Charsets.ISO_8859_1).contains("PLAINTEXT-MARKER"))
        assertNotNull(Private.index.value.lastBackup)

        // A new phone: nothing there, a different security chip.
        Private.deleteAll()
        val newChip = FakeChip()
        Private.binderFactory = { newChip }
        assertEquals(PState.NONE, Private.state)
        assertTrue(runCatching { Private.restoreFrom(ByteArrayInputStream(file), "wrong password".toCharArray(), file.size.toLong()) }.isFailure)
        val mk = Private.restoreFrom(ByteArrayInputStream(file), "backup password".toCharArray(), file.size.toLong())
        Private.create("PIN", "650318".toCharArray(), mk)
        val item = Private.index.value.items.single()
        assertEquals("holiday.jpg", item.name)
        assertArrayEquals(want, Private.openStream(item.id).use { it.readBytes() })
        Private.lock()
        assertEquals(Unlock.Ok, Private.unlock("650318".toCharArray()))
    }

    @Test fun aBackupMadeRightAfterRestoringCanBeRestoredAgain() {
        Private.create("PIN", "482915".toCharArray())
        val a = photo("first.jpg")
        val want = a.readBytes()
        Private.add(listOf(Intake.ofItem(MediaItem.of(a))))
        val one = ByteArrayOutputStream().also { Private.backupTo(it, "backup password".toCharArray()) }.toByteArray()

        Private.deleteAll()
        val chip2 = FakeChip()
        Private.binderFactory = { chip2 }
        val mk = Private.restoreFrom(ByteArrayInputStream(one), "backup password".toCharArray(), one.size.toLong())
        Private.create("PIN", "650318".toCharArray(), mk)
        // The screen clears its own copy of the key once it is done with it.
        mk.fill(0)
        val b = photo("second.jpg", seed = 9)
        val wantB = b.readBytes()
        Private.add(listOf(Intake.ofItem(MediaItem.of(b))))
        val two = ByteArrayOutputStream().also { out -> Private.backupTo(out, "another password".toCharArray(), reopen = { ByteArrayInputStream(out.toByteArray()) }) }.toByteArray()
        Private.lock()
        assertEquals(Unlock.Ok, Private.unlock("650318".toCharArray()))

        Private.deleteAll()
        val chip3 = FakeChip()
        Private.binderFactory = { chip3 }
        val mk2 = Private.restoreFrom(ByteArrayInputStream(two), "another password".toCharArray(), two.size.toLong())
        Private.create("PIN", "111222".toCharArray(), mk2)
        val items = Private.index.value.items.associateBy { it.name }
        assertArrayEquals(want, Private.openStream(items["first.jpg"]!!.id).use { it.readBytes() })
        assertArrayEquals(wantB, Private.openStream(items["second.jpg"]!!.id).use { it.readBytes() })
    }

    @Test fun lockingPartWayThroughNeverLeavesABrokenBackupThatLooksWhole() {
        Private.create("PIN", "482915".toCharArray())
        for (i in 0 until 4) Private.add(listOf(Intake.ofItem(MediaItem.of(photo("p$i.jpg", seed = i)))))
        val out = ByteArrayOutputStream()
        val done = runCatching { Private.backupTo(out, "backup password".toCharArray(), progress = { d, _ -> if (d > 0) Private.lock() }) }
        if (done.isSuccess) {
            // Finished from its own copy of the key: then every photo is in it.
            Private.deleteAll()
            val file = out.toByteArray()
            val mk = Private.restoreFrom(ByteArrayInputStream(file), "backup password".toCharArray(), file.size.toLong())
            Private.create("PIN", "650318".toCharArray(), mk)
            assertEquals(4, Private.index.value.items.size)
        }
    }

    @Test fun deletingItAllLeavesNothing() {
        Private.create("PIN", "482915".toCharArray())
        Private.add(listOf(Intake.ofItem(MediaItem.of(photo("a.jpg")))))
        Private.setDecoy("PIN", "739204".toCharArray())
        Private.deleteAll()
        assertEquals(PState.NONE, Private.state)
        assertFalse(Private.hasDecoy)
        assertFalse(File(Private.app.filesDir, "private").exists())
        assertTrue(chip.destroyed)
    }

    @Test fun theBackupReminderComesAfterAWeekThenMonthly() {
        Private.create("PIN", "482915".toCharArray())
        assertFalse("Nothing in it yet", Private.backupDue())
        Private.add(listOf(Intake.ofItem(MediaItem.of(photo("a.jpg")))))
        val day = 24L * 3600 * 1000
        val now = System.currentTimeMillis()
        assertFalse(Private.backupDue(now + 6 * day))
        assertTrue(Private.backupDue(now + 8 * day))
        Private.backupTo(ByteArrayOutputStream(), "backup password".toCharArray())
        assertFalse(Private.backupDue(now + 20 * day))
        assertTrue(Private.backupDue(now + 32 * day))
        PrivatePrefs.snoozeReminder(now + 40 * day)
        assertFalse(Private.backupDue(now + 33 * day))
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test fun videosAreReadFromAnyPointWithoutDecryptingTheWholeFile() {
        Private.create("PIN", "482915".toCharArray())
        val v = photo("clip.mp4", size = 3_500_000, seed = 5)
        val want = v.readBytes()
        Private.add(listOf(Intake.ofItem(MediaItem.of(v))))
        val id = Private.index.value.items.single().id
        val src = PrivateDataSource(id)
        // Jump to 2.2 MB in, past the first two encrypted pieces, and read 300 KB.
        val len = src.open(DataSpec.Builder().setUri(Uri.parse("x://y")).setPosition(2_200_000).setLength(300_000).build())
        assertEquals(300_000L, len)
        val got = ByteArray(300_000)
        var n = 0
        while (n < got.size) {
            val r = src.read(got, n, got.size - n)
            if (r < 0) break
            n += r
        }
        src.close()
        assertArrayEquals(want.copyOfRange(2_200_000, 2_500_000), got)
    }

    @Test fun autoLockLocksWhenLeftAndWhenTheScreenGoesOff() {
        Private.create("PIN", "482915".toCharArray())
        PrivatePrefs.updateLeave(0)
        Private.onAppStop()
        assertEquals(PState.LOCKED, Private.state)
        Private.unlock("482915".toCharArray())
        // Choosing a backup file hands over to the phone for a moment: that does not lock it.
        Private.holdOpen = true
        Private.onAppStop()
        assertEquals(PState.OPEN, Private.state)
        Private.onAppStart()
        Private.onScreenOff()
        assertEquals(PState.LOCKED, Private.state)
    }
}
