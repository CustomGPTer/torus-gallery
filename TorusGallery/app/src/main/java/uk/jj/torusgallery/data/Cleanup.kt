// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import uk.jj.torusgallery.core.Look
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Finds photos and videos that are probably not worth keeping. Nothing here
 * deletes anything: it only makes lists for the Clean-up screens, and what
 * the user then chooses goes to the 30-day bin.
 */
object Cleanup {
    enum class Kind(val title: String, val detail: String) {
        DUPLICATES("Exact duplicates", "The very same file, saved more than once."),
        SIMILAR("Look-alikes", "Shots of the same thing taken moments apart."),
        BLURRY("Possibly blurry", "The least sharp photos. Check each one before deleting."),
        BIG_VIDEOS("Big videos", "Videos over 50 MB, biggest first."),
        SCREENSHOTS("Old screenshots", "Screenshots more than a month old."),
    }

    /** Files that go together. The first is the one to keep. */
    class Group(val items: List<MediaItem>)

    class Found(val kind: Kind, val groups: List<Group>, val loose: List<MediaItem>) {
        /** What would be deleted if the suggestion were taken as it stands. */
        val spare: List<MediaItem> get() = if (groups.isNotEmpty()) groups.flatMap { it.items.drop(1) } else loose
        val count: Int get() = spare.size
        val bytes: Long get() = spare.sumOf { it.size }
    }

    const val BIG_VIDEO = 50L * 1024 * 1024
    const val OLD_DAYS = 30

    /** A quick fingerprint of a file's contents. Big files are sampled in three places: enough to tell most apart, never enough to call them the same. */
    private fun digest(f: File): String? = try {
        val md = MessageDigest.getInstance("MD5")
        val len = f.length()
        val chunk = 4L * 1024 * 1024
        RandomAccessFile(f, "r").use { raf ->
            val buf = ByteArray(1 shl 16)
            fun feed(from: Long, count: Long) {
                raf.seek(from)
                var left = count
                while (left > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n <= 0) break
                    md.update(buf, 0, n)
                    left -= n
                }
            }
            if (len <= chunk * 4) feed(0, len) else {
                feed(0, chunk)
                feed(len / 2, chunk)
                feed(len - chunk, chunk)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (e: Exception) {
        null
    }

    /** A fingerprint of every byte. Null when the file cannot be read to its end, or changes while it is being read. */
    private fun whole(f: File): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        val len = f.length()
        val time = f.lastModified()
        var read = 0L
        f.inputStream().use { inp ->
            val buf = ByteArray(1 shl 18)
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                if (Thread.interrupted()) return null
                md.update(buf, 0, n)
                read += n
            }
        }
        if (read != len || f.length() != len || f.lastModified() != time) null else md.digest().joinToString("") { "%02x".format(it) }
    } catch (e: Exception) {
        null
    }

    /** Files with exactly the same contents. Only files of the same size are ever compared. */
    fun duplicates(list: List<MediaItem>): Found {
        val groups = ArrayList<Group>()
        for (same in list.groupBy { it.size }.values) {
            if (same.size < 2) continue
            val byHash = same.groupBy { digest(it.file) }.filter { it.key != null && it.value.size > 1 }.values
                .flatMap { alike -> alike.groupBy { whole(it.file) }.entries }
            for ((hash, twins) in byHash) {
                if (hash == null || twins.size < 2) continue
                // The oldest copy is the one kept; a copy in the Camera album wins a tie.
                groups.add(Group(twins.sortedWith(compareBy<MediaItem> { it.time }.thenBy { if (it.album == "Camera") 0 else 1 }.thenBy { it.name.length })))
            }
        }
        groups.sortByDescending { it.items.first().time }
        return Found(Kind.DUPLICATES, groups, emptyList())
    }

    /**
     * Shots that look alike and were taken close together. The best of each set is the one kept: the
     * sharpest, with open eyes and smiles counting too where faces have been found in them.
     */
    fun similar(list: List<MediaItem>): Found {
        val by = HashMap<String, MediaItem>()
        val shots = ArrayList<Look.Shot>()
        for (m in list) {
            val s = Indexer.of(m) ?: continue
            if (s.sharpness < 0f) continue
            by[m.path] = m
            shots.add(Look.Shot(m.path, s.hash, m.time))
        }
        val groups = Look.similar(shots).map { ids -> Group(best(ids.mapNotNull { by[it] })) }.filter { it.items.size > 1 }.sortedByDescending { it.items.first().time }
        return Found(Kind.SIMILAR, groups, emptyList())
    }

    /** The best of a burst, or null until every one of them has been measured: with one missing there is nothing fair to go by. */
    fun bestOf(items: List<MediaItem>): MediaItem? =
        if (items.any { (Indexer.of(it)?.sharpness ?: -1f) < 0f }) null else best(items).firstOrNull()

    /** A set of look-alikes, best first. */
    internal fun best(items: List<MediaItem>): List<MediaItem> {
        val sharp = items.associateWith { (Indexer.of(it)?.sharpness ?: 0f).coerceAtLeast(0f) }
        val top = sharp.values.maxOrNull()?.takeIf { it > 0f } ?: 1f
        return items.sortedByDescending { m -> 0.6f * (sharp[m]!! / top) + 0.4f * (Faces.quality(m.path) ?: 0.6f) }
    }

    /**
     * The least sharp photos: well under the sharpness that is usual for this
     * phone's own photos. Screenshots are left out (they are flat by nature).
     */
    fun blurry(list: List<MediaItem>): Found {
        val scored = list.mapNotNull { m ->
            if (Smart.SCREENSHOTS.test(m, 0)) return@mapNotNull null
            val s = Indexer.of(m)?.sharpness ?: return@mapNotNull null
            if (s < 0f) null else m to s
        }
        if (scored.size < 8) return Found(Kind.BLURRY, emptyList(), emptyList())
        val usual = scored.map { it.second }.sorted()[scored.size / 2]
        val limit = usual * 0.12f
        val soft = scored.filter { it.second < limit }.sortedBy { it.second }.take(300).map { it.first }
        return Found(Kind.BLURRY, emptyList(), soft)
    }

    fun bigVideos(list: List<MediaItem>): Found =
        Found(Kind.BIG_VIDEOS, emptyList(), list.filter { it.isVideo && it.size >= BIG_VIDEO }.sortedByDescending { it.size })

    fun oldScreenshots(list: List<MediaItem>, now: Long): Found {
        val cut = now - OLD_DAYS * 86_400_000L
        return Found(Kind.SCREENSHOTS, emptyList(), list.filter { Smart.SCREENSHOTS.test(it, 0) && it.time < cut })
    }

    fun find(kind: Kind, list: List<MediaItem>): Found = when (kind) {
        Kind.DUPLICATES -> duplicates(list)
        Kind.SIMILAR -> similar(list)
        Kind.BLURRY -> blurry(list)
        Kind.BIG_VIDEOS -> bigVideos(list)
        Kind.SCREENSHOTS -> oldScreenshots(list, System.currentTimeMillis())
    }
}
