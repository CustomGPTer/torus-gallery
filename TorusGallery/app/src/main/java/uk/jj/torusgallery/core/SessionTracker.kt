// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

/** Size and time of a file as last seen. */
data class FileStat(val size: Long, val mtime: Long)

/** One new shot the camera saved while a session was running. */
class Tracked(
    val dir: String,
    val name: String,
    /** Folder the shot goes to, as a full path. Fixed at the moment it was first seen. */
    val targetRel: String,
    var size: Long,
    var mtime: Long,
    /** When size and time last changed. The shot is "settled" once this is old enough. */
    var stableSince: Long,
) {
    /** Full path of the filed copy, once moved. */
    var filedAs: String? = null

    /** True while the file is sitting in the camera folder waiting to be moved. */
    var pending: Boolean = true

    /** How many times moving it has failed. */
    var failures: Int = 0

    /** It could not be moved after several tries. Only a new version from the camera starts it off again. */
    var gaveUp: Boolean = false

    /** What tells this shot from any other: when the camera says it was taken. Read before anything is cleaned out of it. */
    var shotId: String? = null

    /**
     * Set when the shot was dealt with where it sits (cleaned or stamped
     * without being moved): the file's size and time as we left it. While the
     * file still looks like this it is ours, not a new version from the camera.
     */
    var doneStat: FileStat? = null

    val key: String get() = "$dir/$name"
    val isVideo: Boolean get() = Naming.isVideo(name)
}

/**
 * Works out which files in the camera folder belong to the running session and
 * when each one is safe to move. Pure Kotlin - no Android - so it is unit tested.
 *
 * A file belongs to the session when it was not in the folder when the session
 * started and its time is not older than the session. A file is safe to move
 * once its size and time have stopped changing for [settleMs]; the Samsung
 * camera can rewrite a photo a moment after saving it, and a video grows while
 * it records.
 */
class SessionTracker(
    private val startTime: Long,
    private val settleMs: Long,
    private val includeVideo: Boolean,
    snapshot: Map<String, Set<String>>,
) {
    private val before: Map<String, Set<String>> = snapshot
    private val items = LinkedHashMap<String, Tracked>()

    /** Once closed, no new files are taken on; ones already seen are still followed. */
    var acceptNew: Boolean = true

    val all: List<Tracked> get() = items.values.toList()
    val detectedCount: Int get() = items.size
    val filedCount: Int get() = items.values.count { it.filedAs != null }
    val pendingCount: Int get() = items.values.count { it.pending }

    /** Shots seen but never finished with: still being written when time ran out, say. */
    val unfinished: List<Tracked> get() = items.values.filter { it.pending }

    /**
     * Feed in the current file names of one camera folder.
     * [stat] returns null when the file is not there.
     */
    fun observe(
        dir: String,
        names: Collection<String>,
        stat: (String) -> FileStat?,
        now: Long,
        currentTarget: String,
        /** The album in use when a file was taken, from its name and date, when that can be told. */
        targetFor: (String, Long) -> String = { _, _ -> currentTarget },
    ) {
        val existing = before[dir] ?: emptySet()
        val present = if (names is Set<String>) names else names.toHashSet()

        if (acceptNew) {
            for (name in present) {
                if (name in existing) continue
                if (!Naming.isMedia(name, includeVideo)) continue
                val key = "$dir/$name"
                if (items.containsKey(key)) continue
                val st = stat(name) ?: continue
                if (st.mtime < startTime - CLOCK_SLACK_MS) continue
                items[key] = Tracked(dir, name, targetFor(name, st.mtime), st.size, st.mtime, now)
            }
        }

        for (t in items.values) {
            if (t.dir != dir) continue
            val here = t.name in present
            if (!t.pending) {
                // Already filed. If the camera writes the same name again (its
                // finished version of the photo), take that one too.
                if (here) {
                    val st = stat(t.name) ?: continue
                    if (t.gaveUp) {
                        if (st.size == t.size && st.mtime == t.mtime) continue
                        t.gaveUp = false
                        t.failures = 0
                    }
                    if (t.doneStat != null && st == t.doneStat) continue
                    t.doneStat = null
                    t.pending = true
                    t.size = st.size
                    t.mtime = st.mtime
                    t.stableSince = now
                }
                continue
            }
            if (!here) {
                // Gone before we moved it (deleted in the camera's own preview).
                t.pending = false
                continue
            }
            val st = stat(t.name) ?: continue
            if (st.size != t.size || st.mtime != t.mtime) {
                t.size = st.size
                t.mtime = st.mtime
                t.stableSince = now
            }
        }
    }

    /** Shots that have stopped changing and can be moved now. */
    fun ready(now: Long, photosOnly: Boolean = false): List<Tracked> =
        items.values.filter {
            it.pending && it.size > 0 && it.failures < MAX_FAILURES &&
                now - it.stableSince >= settleMs && !(photosOnly && it.isVideo)
        }

    fun markFiled(t: Tracked, destPath: String) {
        t.filedAs = destPath
        t.pending = false
    }

    /** The shot was dealt with without leaving the camera folder; [after] is how the file looks now. */
    fun markDoneInPlace(t: Tracked, after: FileStat) {
        t.filedAs = t.key
        t.doneStat = after
        t.pending = false
    }

    fun markFailed(t: Tracked) {
        t.failures++
        if (t.failures >= MAX_FAILURES) {
            t.pending = false
            t.gaveUp = true
        }
    }

    /** Shots that could not be moved after several tries. */
    val failed: List<Tracked> get() = items.values.filter { it.gaveUp }

    companion object {
        const val CLOCK_SLACK_MS = 2000L
        const val MAX_FAILURES = 5
    }
}
