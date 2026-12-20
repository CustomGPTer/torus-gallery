// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class NamingTest {
    private val utc = TimeZone.getTimeZone("UTC")

    @Test fun mediaTypes() {
        assertTrue(Naming.isMedia("20261117_060812.jpg"))
        assertTrue(Naming.isMedia("20261117_060812.HEIC"))
        assertTrue(Naming.isMedia("20261117_060812.dng"))
        assertTrue(Naming.isMedia("20261117_060812.mp4"))
        assertFalse(Naming.isMedia("20261117_060812.mp4", includeVideo = false))
        assertFalse(Naming.isMedia(".pending-123-20261117.jpg"))
        assertFalse(Naming.isMedia("20261117_060812.jpg.tmp"))
        assertFalse(Naming.isMedia(".nomedia"))
        assertFalse(Naming.isMedia("notes.txt"))
        assertFalse(Naming.isMedia(""))
    }

    @Test fun folderNamesAreMadeSafe() {
        assertEquals("Kitchen refit", Naming.sanitizeFolderName("  Kitchen   refit  "))
        assertEquals("Job 12 Plot 4", Naming.sanitizeFolderName("Job 12/Plot 4"))
        assertEquals("hidden", Naming.sanitizeFolderName("..hidden."))
        assertEquals("a b", Naming.sanitizeFolderName("a:*?\"<>|b"))
        assertEquals("", Naming.sanitizeFolderName("   "))
        assertEquals("", Naming.sanitizeFolderName("..."))
        assertEquals(60, Naming.sanitizeFolderName("x".repeat(200)).length)
    }

    @Test fun prefixFromFolder() {
        assertEquals("Kitchen", Naming.filePrefix("Kitchen"))
        assertEquals("Kitchen-refit", Naming.filePrefix("Kitchen refit"))
        assertEquals("Mum-Dad", Naming.filePrefix("Mum & Dad"))
        assertEquals("TorusGallery", Naming.filePrefix("!!!"))
        assertTrue(Naming.filePrefix("A very long folder name that goes on and on and on").length <= 30)
    }

    @Test fun stampComesFromCameraName() {
        assertEquals("20261117_060812", Naming.stampFrom("20261117_060812.jpg", 0L, utc))
        assertEquals("20261117_060812", Naming.stampFrom("20261117_060812(1).jpg", 0L, utc))
        assertEquals("20261117_060812", Naming.stampFrom("IMG_20261117_060812_001.jpg", 0L, utc))
    }

    @Test fun stampFallsBackToFileTime() {
        // 17 Nov 2026 06:08:12 UTC
        val t = 1794895692000L
        assertEquals("20261117_060812", Naming.stampFrom("photo.jpg", t, utc))
        // A name with an impossible date is ignored.
        assertEquals("20261117_060812", Naming.stampFrom("20269999_990000.jpg", t, utc))
    }

    @Test fun filedNames() {
        assertEquals("Kitchen_20261117_060812_001", Naming.filedBase("Kitchen", "20261117_060812", 1))
        assertEquals("Kitchen_20261117_060812_1234", Naming.filedBase("Kitchen", "20261117_060812", 1234))
    }

    @Test fun uniqueNames() {
        val taken = setOf("a.jpg", "a (2).jpg")
        assertEquals("b.jpg", Naming.uniqueName("b.jpg") { it in taken })
        assertEquals("a (3).jpg", Naming.uniqueName("a.jpg") { it in taken })
    }

    @Test fun paths() {
        assertEquals("Kitchen", Naming.leaf("/storage/emulated/0/Pictures/Kitchen"))
        assertEquals("Kitchen", Naming.leaf("/storage/emulated/0/Pictures/Kitchen/"))
        assertTrue(Naming.isInside("/p/Jobs/Kitchen", "/p/Jobs"))
        assertTrue(Naming.isInside("/p/Jobs", "/p/Jobs"))
        assertFalse(Naming.isInside("/p/Jobs2/Kitchen", "/p/Jobs"))
        assertEquals("/p/Work/Kitchen", Naming.rebase("/p/Jobs/Kitchen", "/p/Jobs", "/p/Work"))
        assertEquals("/p/Work", Naming.rebase("/p/Jobs", "/p/Jobs", "/p/Work"))
        assertEquals("/p/Jobs2/Kitchen", Naming.rebase("/p/Jobs2/Kitchen", "/p/Jobs", "/p/Work"))
    }

    @Test fun renamingKeepsTheEnding() {
        assertEquals("Beach.jpg", Naming.sanitizeFileName("Beach", "20261117_060812.jpg"))
        assertEquals("Beach.jpg", Naming.sanitizeFileName("Beach.jpg", "20261117_060812.jpg"))
        assertEquals("Beach.JPG", Naming.sanitizeFileName("Beach.jpg", "old.JPG"))
        // Typing a different ending does not turn a photo into something else.
        assertEquals("Beach.png.jpg", Naming.sanitizeFileName("Beach.png", "old.jpg"))
        assertEquals("a b.mp4", Naming.sanitizeFileName(" a/b ", "clip.mp4"))
        assertEquals("", Naming.sanitizeFileName("   ", "old.jpg"))
        assertEquals("", Naming.sanitizeFileName("...", "old.jpg"))
        assertEquals("hidden.jpg", Naming.sanitizeFileName(".hidden", "old.jpg"))
    }

    @Test fun safeCopiesAndSharedCopies() {
        assertEquals("IMG_1234_safe.jpg", Naming.safeCopyName("IMG_1234.jpg"))
        assertEquals("clip_safe.mp4", Naming.safeCopyName("clip.mp4"))
        assertEquals("noending_safe", Naming.safeCopyName("noending"))
        assertEquals("Photo_0007.jpg", Naming.forSharing(7, "jpg"))
    }

    @Test fun kinds() {
        assertTrue(Naming.isRaw("a.DNG"))
        assertTrue(Naming.isGif("a.gif"))
        assertTrue(Naming.isJpegName("a.JPEG"))
        assertFalse(Naming.isJpegName("a.heic"))
    }
}
