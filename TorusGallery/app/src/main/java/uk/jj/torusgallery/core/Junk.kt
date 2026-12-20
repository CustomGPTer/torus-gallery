// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.util.Locale

/**
 * Decides which folders are clutter rather than photos anyone took or saved:
 * hidden folders, other apps' private stores, thumbnail and sticker stores.
 * These are left out of the gallery unless "Show junk folders" is switched on.
 */
object Junk {
    private val NAMES = setOf("cache", "caches", "stickers", "sticker", "whatsapp stickers", "emoji", "thumbs", "thumbnails")

    fun isJunk(path: String): Boolean {
        val lower = path.lowercase(Locale.ROOT)
        if (lower.contains("/android/data/") || lower.contains("/android/obb/")) return true
        // Every folder on the way down to the file (the file's own name is not looked at).
        val end = lower.lastIndexOf('/')
        if (end <= 0) return false
        var i = 0
        while (i < end) {
            val next = lower.indexOf('/', i + 1).let { if (it < 0 || it > end) end else it }
            val seg = lower.substring(i + 1, next)
            if (seg.startsWith(".") || seg in NAMES) return true
            i = next
        }
        return false
    }

    /** Folders the phone itself relies on. They can be looked at but not renamed or removed. */
    fun isSystemFolder(storage: String, dir: String): Boolean {
        val rel = dir.removePrefix(storage).trim('/').lowercase(Locale.ROOT)
        return rel in setOf(
            "", "dcim", "dcim/camera", "dcim/screenshots", "dcim/screen recordings", "dcim/expert raw",
            "pictures", "pictures/screenshots", "download", "downloads", "movies", "documents", "android",
        )
    }
}
