// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.GregorianCalendar
import java.util.TimeZone

class FindTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val nov2025 = GregorianCalendar(utc).apply { clear(); set(2025, 10, 14, 9, 30, 0) }.timeInMillis

    private fun hit(text: String, name: String = "20251114_093000.jpg", album: String = "Camera"): Boolean =
        Find.matches(Find.words(text), name, album, nov2025, utc)

    @Test fun wordsAreSplitAndLowered() {
        assertEquals(listOf("nov", "2025"), Find.words("  Nov,  2025 "))
        assertEquals(emptyList<String>(), Find.words("   "))
    }

    @Test fun nothingTypedMatchesEverything() {
        assertTrue(hit(""))
    }

    @Test fun fileAndAlbumNames() {
        assertTrue(hit("0930"))
        assertTrue(hit("camera"))
        assertTrue(hit("CAM"))
        assertTrue(hit("whats", album = "WhatsApp Images"))
        assertFalse(hit("holiday"))
    }

    @Test fun monthsAndYears() {
        assertTrue(hit("november"))
        assertTrue(hit("nov"))
        assertTrue(hit("nov 2025"))
        assertTrue(hit("2025"))
        assertFalse(hit("october"))
        assertFalse(hit("nov 2024", name = "IMG_1.jpg"))
        // Two letters are not enough to mean a month.
        assertFalse(hit("no", name = "IMG_1.jpg", album = "Pictures"))
        assertEquals(5, Find.monthOf("may"))
        assertEquals(0, Find.monthOf("ma"))
        assertEquals(3, Find.monthOf("marc"))
    }

    @Test fun everyWordHasToMatch() {
        assertTrue(hit("camera nov"))
        assertFalse(hit("camera october"))
        assertTrue(hit("screenshot 2025", name = "Screenshot_1.png", album = "Screenshots"))
    }

    @Test fun tagsNotesAndWhatIsInThePicture() {
        val extra = "kitchen\nbefore\ncrack in the left wall\ntotal £12.50 thank you\ndog,grass,sky"
        fun hit(text: String) = Find.matches(Find.words(text), "IMG_1.jpg", "Camera", nov2025, utc, extra)
        assertTrue(hit("kitchen"))
        assertTrue(hit("crack wall"))
        assertTrue(hit("£12.50"))
        assertTrue(hit("dog nov"))
        assertFalse(hit("cat"))
        assertFalse(hit("dog december"))
    }
}
