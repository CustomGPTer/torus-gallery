// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JunkTest {
    private val s = "/storage/emulated/0"

    @Test fun realPhotosAreNotJunk() {
        assertFalse(Junk.isJunk("$s/DCIM/Camera/20261119_101500.jpg"))
        assertFalse(Junk.isJunk("$s/DCIM/Screenshots/Screenshot_1.png"))
        assertFalse(Junk.isJunk("$s/Pictures/Holiday/a.jpg"))
        assertFalse(Junk.isJunk("$s/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-1.jpg"))
        assertFalse(Junk.isJunk("$s/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-1.mp4"))
        assertFalse(Junk.isJunk("$s/Download/photo.jpg"))
        // A dot at the start of the FILE's name is not this rule's business.
        assertFalse(Junk.isJunk("$s/Pictures/Cache of mine/a.jpg"))
    }

    @Test fun clutterIsJunk() {
        // The folder from the screenshots: 1,889 thumbnails shown as an album.
        assertTrue(Junk.isJunk("$s/DCIM/.thumbnails/1234.jpg"))
        assertTrue(Junk.isJunk("$s/Pictures/.TorusGallery/bin/1_0_a.jpg"))
        assertTrue(Junk.isJunk("$s/Android/data/com.some.app/files/pic.jpg"))
        assertTrue(Junk.isJunk("$s/Android/obb/com.game/art.png"))
        assertTrue(Junk.isJunk("$s/Android/media/com.whatsapp/WhatsApp/Media/.Statuses/s.jpg"))
        assertTrue(Junk.isJunk("$s/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers/s.webp"))
        assertTrue(Junk.isJunk("$s/SomeApp/cache/tmp.jpg"))
        assertTrue(Junk.isJunk("$s/SomeApp/Cache/deeper/tmp.jpg"))
    }

    @Test fun thePhonesOwnFoldersAreProtected() {
        assertTrue(Junk.isSystemFolder(s, "$s/DCIM/Camera"))
        assertTrue(Junk.isSystemFolder(s, "$s/DCIM"))
        assertTrue(Junk.isSystemFolder(s, "$s/Pictures"))
        assertTrue(Junk.isSystemFolder(s, "$s/Download"))
        assertTrue(Junk.isSystemFolder(s, s))
        assertFalse(Junk.isSystemFolder(s, "$s/Pictures/Holiday"))
        assertFalse(Junk.isSystemFolder(s, "$s/DCIM/Camera/Trip"))
        assertFalse(Junk.isSystemFolder(s, "$s/DCIM/Plainshot"))
    }
}
