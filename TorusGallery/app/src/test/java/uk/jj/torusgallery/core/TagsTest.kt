// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TagsTest {
    @Test fun cleansTags() {
        assertEquals("kitchen refit", Tags.clean("  kitchen   refit "))
        assertEquals("before", Tags.clean("#before"))
        assertEquals("a b", Tags.clean("a,\nb"))
        assertEquals(40, Tags.clean("x".repeat(100)).length)
        assertEquals("", Tags.clean(" , "))
    }

    @Test fun parsesTypedList() {
        assertEquals(listOf("kitchen", "before"), Tags.parse("kitchen, before , ,"))
        assertEquals(listOf("one tag"), Tags.parse("one tag"))
        assertEquals(emptyList<String>(), Tags.parse("  "))
    }

    @Test fun mergeIgnoresCapitalsAndUsesKnownSpelling() {
        assertEquals(listOf("Kitchen", "before"), Tags.merge(listOf("Kitchen"), listOf("kitchen", "before")))
        assertEquals(listOf("Snagging"), Tags.merge(emptyList(), listOf("snagging"), known = listOf("Snagging", "Other")))
        assertEquals(listOf("a", "b"), Tags.merge(listOf("a"), listOf("b", "B", "A")))
    }

    @Test fun searchNeedsEveryWord() {
        val t = Tags.terms("Kitchen CRACK")
        assertTrue(Tags.matches(t, "Kitchen_20261117_060812_001.jpg", "Jobs/Kitchen", listOf("snag"), "Crack in wall"))
        assertFalse(Tags.matches(t, "Kitchen_20261117_060812_001.jpg", "Jobs/Kitchen", listOf("snag"), ""))
        assertTrue(Tags.matches(Tags.terms("#snag"), "a.jpg", "Jobs", listOf("Snag"), ""))
        assertTrue(Tags.matches(Tags.terms("20261117"), "Kitchen_20261117_060812_001.jpg", "", emptyList(), ""))
        assertTrue(Tags.matches(Tags.terms("  "), "a.jpg", "", emptyList(), ""))
    }

    @Test fun csv() {
        assertEquals("a,\"b,c\",\"say \"\"hi\"\"\",\"two\nlines\"", Tags.csvLine(listOf("a", "b,c", "say \"hi\"", "two\nlines")))
    }
}
