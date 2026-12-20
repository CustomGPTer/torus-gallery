// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import uk.jj.torusgallery.core.Bursts
import uk.jj.torusgallery.core.Shot

/**
 * The library's burst shots, for the Bursts page. Only photos the camera took count: those in the camera
 * folders, or marked BURST in their name anywhere. Folders of downloads, saved chats or copied photos often
 * hold many files with the same time, and must never look like bursts. Videos and screenshots never count.
 */
object BurstList {
    private val MARKED = Regex("BURST\\d{8,}", RegexOption.IGNORE_CASE)

    fun fromCamera(m: MediaItem): Boolean =
        MARKED.containsMatchIn(m.name) || Store.cameraDirs.any { uk.jj.torusgallery.core.Naming.isInside(m.dir, it.path) }

    fun find(all: List<MediaItem>): List<List<MediaItem>> {
        val byPath = HashMap<String, MediaItem>()
        val shots = ArrayList<Shot>()
        for (m in all) {
            if (m.isVideo || !fromCamera(m) || Smart.SCREENSHOTS.test(m, 0)) continue
            byPath[m.path] = m
            shots.add(Shot(m.path, m.name, m.dir, m.time))
        }
        return Bursts.find(shots).map { g -> g.mapNotNull { byPath[it.path] } }.filter { it.size >= 2 }
    }
}
