// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.core.Tags
import uk.jj.torusgallery.core.XmpJpeg
import java.io.File
import java.util.Locale

/**
 * Tags, notes and star ratings. They are kept in the app's own database for
 * every kind of file, and (when the switch in Settings is on) also written
 * into JPEG photos in the standard place other photo programs read them from.
 */
object Meta {
    private val map = mutableStateMapOf<String, PhotoMeta>()
    private val EMPTY = PhotoMeta()
    /** Changes are made here one after another, never two at once. */
    val queue = Dispatchers.IO.limitedParallelism(1)
    /** Saved but not yet on screen: the next change builds on these, not on what the screen still shows. */
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, PhotoMeta>()
    /** Photos whose notes were taken off here while the file itself still holds them. They are not read back in from the file. */
    private val cleared = java.util.Collections.synchronizedSet(HashSet<String>())

    fun wasCleared(path: String): Boolean = path in cleared
    @Volatile private var loaded = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Goes up whenever anything here changes, for screens that need to notice. */
    var tick by mutableIntStateOf(0); private set

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val app = ctx.applicationContext
        scope.launch {
            val all = Db.get(app).metas()
            cleared.addAll(Db.get(app).clearedMetas())
            withContext(Dispatchers.Main) {
                map.putAll(all)
                tick++
            }
        }
    }

    fun of(path: String): PhotoMeta = map[path] ?: EMPTY

    /** Everything typed about every photo, for the backup file. */
    fun all(): Map<String, PhotoMeta> = map.toMap()
    val count: Int get() = map.size

    /** Everything typed about a photo, lower-case, for searching. */
    fun extra(path: String): String {
        val m = map[path] ?: return ""
        return (m.tags.joinToString("\n") + "\n" + m.note).lowercase(Locale.ROOT)
    }

    /** Every tag in use, most used first, with how many photos carry it. */
    fun allTags(visible: Set<String>? = null): List<Pair<String, Int>> {
        val counts = LinkedHashMap<String, Int>()
        val shown = HashMap<String, String>()
        for ((p, m) in map) if (visible == null || p in visible) for (t in m.tags) {
            val k = Tags.key(t)
            counts[k] = (counts[k] ?: 0) + 1
            shown.putIfAbsent(k, t)
        }
        return counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { shown[it.key]!! to it.value }
    }

    fun hasTag(path: String, tag: String): Boolean {
        val k = Tags.key(tag)
        return map[path]?.tags?.any { Tags.key(it) == k } == true
    }

    /**
     * Saves what [change] makes of each photo's tags, note and stars. Run off
     * the main thread: writing into a photo file takes a moment. Returns how
     * many photos could not have it written into the file itself (it is still
     * saved in the app for those).
     */
    @Synchronized
    fun save(ctx: Context, files: List<File>, intoFiles: Boolean = Prefs.writeMeta, change: (PhotoMeta) -> PhotoMeta): Int {
        val db = Db.get(ctx)
        var notInFile = 0
        val updates = HashMap<String, PhotoMeta>()
        for (f in files) {
            val before = waiting[f.path] ?: map[f.path] ?: EMPTY
            val after = change(before).let { PhotoMeta(it.tags.map { t -> Tags.clean(t) }.filter { t -> t.isNotEmpty() }, it.note.trim(), it.rating.coerceIn(0, 5)) }
            db.setMeta(f.path, after)
            updates[f.path] = after
            waiting[f.path] = after
            val written = intoFiles && Naming.isJpegName(f.name) && writeInto(ctx, f, after)
            if (intoFiles && Naming.isJpegName(f.name) && !written) notInFile++
            // Taken off here but still in the file: remembered, or the next look through the photos would bring it back.
            if (after.isEmpty && !before.isEmpty && !written && Naming.isJpegName(f.name)) {
                cleared.add(f.path)
                db.setMetaCleared(f.path)
            } else cleared.remove(f.path)
        }
        post {
            for ((p, m) in updates) {
                if (m.isEmpty) map.remove(p) else map[p] = m
                waiting.remove(p, m)
            }
            tick++
        }
        return notInFile
    }

    /**
     * Writes the tags, note and stars into the photo itself. The new version
     * is built beside the photo, checked, then swapped in; the picture and
     * everything the camera wrote are untouched, and the file keeps its date.
     */
    private fun writeInto(ctx: Context, file: File, m: PhotoMeta): Boolean = Store.changing(file) { writeNow(ctx, file, m) }

    private fun writeNow(ctx: Context, file: File, m: PhotoMeta): Boolean {
        val dir = file.parentFile ?: return false
        val tmp = File(dir, Store.tempName(file.name))
        val time = file.lastModified()
        val sizeBefore = file.length()
        return try {
            if (!XmpJpeg.rewrite(file, tmp, m.tags, m.note, m.rating)) {
                tmp.delete()
                return false
            }
            val a = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, a)
            BitmapFactory.decodeFile(tmp.path, b)
            if (a.outWidth != b.outWidth || a.outHeight != b.outHeight || b.outWidth <= 0) {
                tmp.delete()
                return false
            }
            if (time > 0) tmp.setLastModified(time)
            if (!Store.swapIn(tmp, file)) {
                tmp.delete()
                return false
            }
            if (time > 0) file.setLastModified(time)
            // The picture has not changed, so what was learnt by looking at it still holds.
            Indexer.resized(ctx, file.path, sizeBefore, file.length())
            post { Library.noteChanged(listOf(file)) }
            Store.scan(ctx, listOf(file))
            true
        } catch (e: Throwable) {
            tmp.delete()
            false
        }
    }

    /**
     * Takes in tags, notes and stars found inside photos (written there by
     * another program, or by Torus Gallery before a reinstall). Nothing is written
     * to any file, and a photo Torus Gallery already has something for is left alone.
     */
    fun adopt(ctx: Context, found: Map<String, PhotoMeta>) {
        val db = Db.get(ctx)
        val fresh = HashMap<String, PhotoMeta>()
        for ((path, m) in found) {
            if (m.isEmpty || map[path] != null || waiting[path] != null || path in cleared) continue
            val clean = PhotoMeta(m.tags.map { Tags.clean(it) }.filter { it.isNotEmpty() }, m.note.trim(), m.rating.coerceIn(0, 5))
            if (clean.isEmpty) continue
            db.setMeta(path, clean)
            fresh[path] = clean
        }
        if (fresh.isEmpty()) return
        post {
            for ((p, m) in fresh) if (map[p] == null) map[p] = m
            tick++
        }
    }

    /** For the tests, which each start with nothing typed about any photo. */
    internal fun clearForTests(ctx: Context) {
        val db = Db.get(ctx)
        for (p in map.keys.toList()) db.setMeta(p, PhotoMeta())
        map.clear()
        tick++
    }

    private fun post(block: () -> Unit) {
        val main = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == main) block() else android.os.Handler(main).post(block)
    }

    fun moved(old: String, new: String) = post {
        if (cleared.remove(old)) cleared.add(new)
        val m = map.remove(old) ?: return@post
        map[new] = m
        tick++
    }

    fun forget(paths: Collection<String>) = post {
        var hit = false
        for (p in paths) if (map.remove(p) != null) hit = true
        if (hit) tick++
    }

    fun folderMoved(oldDir: String, newDir: String) = post {
        val hit = map.keys.filter { it.startsWith("$oldDir/") }
        for (p in hit) map.remove(p)?.let { map[Naming.rebase(p, oldDir, newDir)] = it }
        if (hit.isNotEmpty()) tick++
    }
}
