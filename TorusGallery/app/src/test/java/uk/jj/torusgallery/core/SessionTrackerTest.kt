// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTrackerTest {
    private val dir = "/storage/emulated/0/DCIM/Camera"
    private val start = 1_000_000L
    private val settle = 3000L

    /** A pretend camera folder. */
    private class Fs {
        val files = LinkedHashMap<String, FileStat>()
        fun put(name: String, size: Long, mtime: Long) { files[name] = FileStat(size, mtime) }
        fun stat(name: String): FileStat? = files[name]
    }

    private fun tracker(fs: Fs, includeVideo: Boolean = true) =
        SessionTracker(start, settle, includeVideo, mapOf(dir to fs.files.keys.toSet()))

    private fun SessionTracker.look(fs: Fs, now: Long, target: String = "Kitchen") =
        observe(dir, fs.files.keys.toList(), fs::stat, now, target)

    @Test fun photosAlreadyThereAreNeverTouched() {
        val fs = Fs()
        fs.put("old1.jpg", 100, start - 50_000)
        fs.put("old2.jpg", 100, start - 10)
        val t = tracker(fs)
        t.look(fs, start + 1000)
        t.look(fs, start + 10_000)
        assertEquals(0, t.detectedCount)
        assertTrue(t.ready(start + 10_000).isEmpty())
    }

    @Test fun newShotIsFiledOnceItSettles() {
        val fs = Fs()
        val t = tracker(fs)
        fs.put("20261117_060812.jpg", 500, start + 1000)
        t.look(fs, start + 1000)
        assertEquals(1, t.detectedCount)
        assertTrue("too early", t.ready(start + 2000).isEmpty())
        t.look(fs, start + 4000)
        val ready = t.ready(start + 4000)
        assertEquals(1, ready.size)
        assertEquals("Kitchen", ready[0].targetRel)
        t.markFiled(ready[0], "/x/Kitchen/a.jpg")
        assertEquals(1, t.filedCount)
        assertEquals(0, t.pendingCount)
    }

    @Test fun fileStillBeingWrittenWaits() {
        val fs = Fs()
        val t = tracker(fs)
        // A video that keeps growing.
        for (i in 1..10) {
            fs.put("clip.mp4", i * 1000L, start + i * 1000L)
            t.look(fs, start + i * 1000L)
            assertTrue(t.ready(start + i * 1000L).isEmpty())
        }
        t.look(fs, start + 13_000)
        assertEquals(1, t.ready(start + 13_000).size)
    }

    @Test fun emptyFileIsNotMoved() {
        val fs = Fs()
        val t = tracker(fs)
        fs.put("a.jpg", 0, start + 100)
        t.look(fs, start + 100)
        t.look(fs, start + 9000)
        assertTrue(t.ready(start + 9000).isEmpty())
    }

    @Test fun oldFileDroppedIntoFolderIsIgnored() {
        val fs = Fs()
        val t = tracker(fs)
        // Appears during the session but was taken long before (e.g. restored from the Gallery bin).
        fs.put("restored.jpg", 500, start - 86_400_000L)
        t.look(fs, start + 5000)
        assertEquals(0, t.detectedCount)
    }

    @Test fun videosCanBeLeftOut() {
        val fs = Fs()
        val t = tracker(fs, includeVideo = false)
        fs.put("clip.mp4", 500, start + 100)
        fs.put("shot.jpg", 500, start + 100)
        t.look(fs, start + 100)
        assertEquals(1, t.detectedCount)
        assertEquals("shot.jpg", t.all[0].name)
    }

    @Test fun switchingFolderOnlyAffectsLaterShots() {
        val fs = Fs()
        val t = tracker(fs)
        fs.put("a.jpg", 500, start + 100)
        t.look(fs, start + 100, "Kitchen")
        fs.put("b.jpg", 500, start + 2000)
        t.look(fs, start + 2000, "Bathroom")
        val byName = t.all.associateBy { it.name }
        assertEquals("Kitchen", byName["a.jpg"]!!.targetRel)
        assertEquals("Bathroom", byName["b.jpg"]!!.targetRel)
    }

    @Test fun camerasFinishedVersionIsPickedUpAgain() {
        val fs = Fs()
        val t = tracker(fs)
        fs.put("a.jpg", 500, start + 100)
        t.look(fs, start + 100)
        t.look(fs, start + 4000)
        val first = t.ready(start + 4000).single()
        fs.files.remove("a.jpg")
        t.markFiled(first, "/x/Kitchen/K_001.jpg")
        t.look(fs, start + 5000)
        assertEquals(0, t.pendingCount)

        // The camera writes the same name again.
        fs.put("a.jpg", 900, start + 6000)
        t.look(fs, start + 6000)
        assertEquals(1, t.pendingCount)
        assertTrue(t.ready(start + 7000).isEmpty())
        t.look(fs, start + 9500)
        val again = t.ready(start + 9500).single()
        assertEquals("/x/Kitchen/K_001.jpg", again.filedAs)
        assertEquals(1, t.detectedCount)
    }

    @Test fun shotDeletedInCameraIsDropped() {
        val fs = Fs()
        val t = tracker(fs)
        fs.put("a.jpg", 500, start + 100)
        t.look(fs, start + 100)
        fs.files.remove("a.jpg")
        t.look(fs, start + 1000)
        assertEquals(0, t.pendingCount)
        assertTrue(t.ready(start + 9000).isEmpty())
        assertNull(t.all[0].filedAs)
    }

    @Test fun nothingNewIsTakenOnAfterClosing() {
        val fs = Fs()
        val t = tracker(fs)
        fs.put("a.jpg", 500, start + 100)
        t.look(fs, start + 100)
        t.acceptNew = false
        fs.put("b.jpg", 500, start + 200)
        t.look(fs, start + 5000)
        assertEquals(1, t.detectedCount)
        assertEquals(1, t.ready(start + 5000).size)
    }

    @Test fun repeatedFailuresGiveUp() {
        val fs = Fs()
        val t = tracker(fs)
        fs.put("a.jpg", 500, start + 100)
        t.look(fs, start + 100)
        val item = t.all[0]
        repeat(SessionTracker.MAX_FAILURES) { t.markFailed(item) }
        assertTrue(t.ready(start + 60_000).isEmpty())
        assertEquals(1, t.failed.size)
        assertEquals(0, t.pendingCount)
        assertNotNull(t.failed[0])
    }

    // ---- Shots dealt with where they sit (shooting into the Camera album itself) ----

    @Test fun aShotCleanedInPlaceIsNotTakenForANewOne() {
        val t = SessionTracker(1000L, 3000L, true, mapOf("/c" to emptySet()))
        var stat = FileStat(500, 2000)
        t.observe("/c", listOf("a.jpg"), { stat }, 2000L, "/c")
        t.observe("/c", listOf("a.jpg"), { stat }, 6000L, "/c")
        val ready = t.ready(6000L)
        assertEquals(1, ready.size)
        // Torus Gallery cleans it where it is: the file is now smaller and newer.
        stat = FileStat(420, 6500)
        t.markDoneInPlace(ready[0], stat)
        assertEquals(0, t.pendingCount)
        assertEquals(1, t.filedCount)
        // Still there, looking exactly as we left it: nothing more to do, however long we watch.
        t.observe("/c", listOf("a.jpg"), { stat }, 7000L, "/c")
        t.observe("/c", listOf("a.jpg"), { stat }, 20000L, "/c")
        assertEquals(0, t.pendingCount)
        assertEquals(0, t.ready(20000L).size)
    }

    @Test fun theCamerasFinishedVersionOfAnInPlaceShotIsDoneAgain() {
        val t = SessionTracker(1000L, 3000L, true, mapOf("/c" to emptySet()))
        var stat = FileStat(500, 2000)
        t.observe("/c", listOf("a.jpg"), { stat }, 2000L, "/c")
        t.observe("/c", listOf("a.jpg"), { stat }, 6000L, "/c")
        stat = FileStat(420, 6500)
        t.markDoneInPlace(t.ready(6000L)[0], stat)
        // The camera writes its finished version over the top.
        stat = FileStat(900, 9000)
        t.observe("/c", listOf("a.jpg"), { stat }, 9000L, "/c")
        assertEquals(1, t.pendingCount)
        assertEquals(0, t.ready(10000L).size)   // not settled yet
        t.observe("/c", listOf("a.jpg"), { stat }, 12500L, "/c")
        assertEquals(1, t.ready(12500L).size)
    }
}
