// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

/** One photo as the burst finder sees it. [time] is when it was taken, in milliseconds. */
class Shot(val path: String, val name: String, val dir: String, val time: Long)

/**
 * Finds burst shots: runs of photos taken one after another, with the shutter held down. A Pixel marks
 * them in the file name (…BURST…); other phones do not, so any run of at least [MIN] photos in one album
 * taken no more than [GAP] milliseconds apart counts too.
 */
object Bursts {
    const val GAP = 1_000L
    const val MIN = 3

    private val TAG = Regex("BURST(\\d{8,})", RegexOption.IGNORE_CASE)

    /** The bursts found, each oldest first; the bursts themselves newest first. */
    fun find(shots: List<Shot>): List<List<Shot>> {
        val out = ArrayList<List<Shot>>()
        val named = HashSet<String>()
        // Marked in the name: everything sharing one BURST number is one burst, whatever the timing.
        shots.mapNotNull { s -> TAG.find(s.name)?.let { s.dir + "/" + it.groupValues[1] to s } }
            .groupBy({ it.first }, { it.second })
            .values.filter { it.size >= 2 }
            .forEach { g -> out.add(g.sortedBy { it.time }); g.forEach { named.add(it.path) } }
        // Not marked: by timing, album by album.
        for ((_, inDir) in shots.filter { it.path !in named && it.time > 0 }.groupBy { it.dir }) {
            val sorted = inDir.sortedWith(compareBy<Shot> { it.time }.thenBy { it.name })
            var run = ArrayList<Shot>()
            for (s in sorted) {
                if (run.isNotEmpty() && s.time - run.last().time > GAP) {
                    if (run.size >= MIN) out.add(run)
                    run = ArrayList()
                }
                run.add(s)
            }
            if (run.size >= MIN) out.add(run)
        }
        return out.sortedByDescending { g -> g.maxOf { it.time } }
    }
}
