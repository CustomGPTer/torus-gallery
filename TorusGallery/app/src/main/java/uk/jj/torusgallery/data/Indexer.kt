// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Look
import uk.jj.torusgallery.core.Naming
import java.io.File

/** Something that can read the words in a picture and name the things in it. */
interface PictureReader {
    /** [rotation] is how far the picture must be turned clockwise to be upright: 0, 90, 180 or 270. */
    fun read(picture: Bitmap, rotation: Int): Pair<String, List<String>>
}

/**
 * Looks at every photo once, in the background while Torus Gallery is open, and
 * remembers what it saw: the words in it and the things in it (for search),
 * a fingerprint (for finding look-alikes) and how sharp it is (for finding
 * blurry shots). Everything is worked out on the phone and kept in the app's
 * own database. Videos, GIFs and RAW files are not looked at.
 */
object Indexer {
    val seen = mutableStateMapOf<String, Seen>()

    /** How far the current pass has got, for the line shown on the Search tab. */
    var done by mutableIntStateOf(0); private set
    var total by mutableIntStateOf(0); private set
    var running by mutableStateOf(false); private set
    /** Goes up each time something new has been learnt or forgotten, for screens that list photos by what is in them. */
    var rev by mutableIntStateOf(0); private set

    /** False while Torus Gallery is not on screen; the work waits rather than run the battery down. */
    @Volatile var onScreen = true

    /** What does the reading. Tests put a stand-in here. */
    @Volatile var reader: PictureReader? = null

    /** Set when the reader keeps failing, so the pass carries on with fingerprints only. */
    @Volatile private var readerBroken = false
    @Volatile private var brokenAt = 0L
    private const val REST_MS = 10 * 60 * 1000L

    /** A reader that kept failing is given a rest, then a fresh start: it may only have been short of memory. */
    private fun reviveReader() {
        if (!readerBroken || android.os.SystemClock.elapsedRealtime() - brokenAt < REST_MS) return
        if (reader is MlReader) reader = null
        readerBroken = false
    }

    private fun readerFailed() {
        readerBroken = true
        brokenAt = android.os.SystemClock.elapsedRealtime()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var loaded = false

    private const val MAX_SIDE = 1280
    private const val SHARP_SIDE = 480f

    private suspend fun ensureLoaded(ctx: Context) {
        if (loaded) return
        val all = withContext(Dispatchers.IO) {
            // Off, and yet something is still written down (the phone stopped before it was cleared): cleared now.
            if (!Prefs.searchInside) try { Db.get(ctx).clearSeenText() } catch (_: android.database.SQLException) {}
            Db.get(ctx).seen()
        }
        withContext(Dispatchers.Main) {
            if (!loaded) {
                seen.putAll(all)
                rev++
                loaded = true
            }
        }
    }

    fun wanted(m: MediaItem): Boolean = !m.isVideo && !Naming.isGif(m.name) && !Naming.isRaw(m.name)

    private fun fresh(v: Seen?, m: MediaItem, wantText: Boolean): Boolean =
        v != null && v.size == m.size && v.mtime == m.mtime && (v.read || !wantText)

    /** What was seen in a photo, or null if it has not been looked at since it last changed. */
    fun of(m: MediaItem): Seen? {
        val v = seen[m.path] ?: return null
        return if (v.size == m.size && v.mtime == m.mtime) v else null
    }

    /** The words and things in a photo, lower-case, for searching. */
    fun extra(m: MediaItem): String {
        if (!Prefs.searchInside) return ""
        val v = of(m) ?: return ""
        return if (v.labels.isEmpty()) v.text else v.text + "\n" + v.labels
    }

    fun hasLabel(m: MediaItem, label: String): Boolean {
        if (!Prefs.searchInside) return false
        val v = of(m) ?: return false
        return v.labels.split(',').any { it == label }
    }

    /** Looks, in the background, at every photo in [items] not yet looked at. Newest first. */
    fun request(ctx: Context, items: List<MediaItem>) {
        val app = ctx.applicationContext
        val wantText = Prefs.searchInside
        job?.cancel()
        job = scope.launch {
            ensureLoaded(app)
            reviveReader()
            val snapshot = withContext(Dispatchers.Main) { HashMap(seen) }
            val pool = items.filter { wanted(it) }
            val todo = pool.filter { !fresh(snapshot[it.path], it, wantText && !readerBroken) }
            withContext(Dispatchers.Main) {
                total = pool.size
                done = pool.size - todo.size
                running = todo.isNotEmpty()
            }
            if (todo.isEmpty()) return@launch
            val batch = HashMap<String, Seen>()
            var last = System.currentTimeMillis()
            var failures = 0
            var stuck = false
            suspend fun flush() {
                if (batch.isEmpty()) return
                // Switched off while this was running: what was read is not kept.
                val copy = HashMap(if (Prefs.searchInside) batch else batch.mapValues { (_, v) -> Seen(v.size, v.mtime, "", "", v.hash, v.sharpness, 0) })
                batch.clear()
                try { Db.get(app).saveSeen(copy) } catch (e: android.database.SQLException) { stuck = true }
                withContext(Dispatchers.Main) {
                    seen.putAll(copy)
                    rev++
                    done = (done + copy.size).coerceAtMost(total)
                }
            }
            try {
                for (m in todo) {
                    ensureActive()
                    // The phone cannot save any more (full, most likely): stop here and try again another time.
                    if (stuck) break
                    while (!onScreen) delay(1000)
                    val r = if (wantText && !readerBroken) readerFor(app) else null
                    val one = look(m, r)
                    if (one != null) {
                        batch[m.path] = one
                        if (r != null) {
                            if (one.read) failures = 0
                            else if (++failures >= 5) readerFailed()
                        }
                    } else {
                        // Could not be opened as a picture: remember that, so it is not tried again and again.
                        batch[m.path] = Seen(m.size, m.mtime, "", "", 0L, -1f, if (wantText) 1 else 0)
                    }
                    val now = System.currentTimeMillis()
                    if (batch.size >= 12 || now - last > 1500) {
                        flush()
                        last = now
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    flush()
                    withContext(Dispatchers.Main) { running = false }
                }
            }
        }
    }

    private fun readerFor(ctx: Context): PictureReader? {
        reader?.let { return it }
        return try {
            MlReader(ctx).also { reader = it }
        } catch (e: Throwable) {
            readerFailed()
            null
        }
    }

    /** Opens one photo at a modest size and takes its measurements. Null if it will not open. */
    private fun look(m: MediaItem, r: PictureReader?): Seen? {
        val bmp = try { decode(m.file) } catch (e: Throwable) { null } ?: return null
        try {
            val tiny = Bitmap.createScaledBitmap(bmp, Look.HASH_W, Look.HASH_H, true)
            val px = IntArray(Look.HASH_W * Look.HASH_H)
            tiny.getPixels(px, 0, Look.HASH_W, 0, 0, Look.HASH_W, Look.HASH_H)
            if (tiny !== bmp) tiny.recycle()
            val hash = Look.fingerprint(IntArray(px.size) { Look.grey(px[it]) })

            // Sharpness is judged on a fair-sized copy: shrink a photo far enough and any blur disappears.
            val scale = minOf(1f, SHARP_SIDE / maxOf(bmp.width, bmp.height))
            val sw = (bmp.width * scale).toInt().coerceAtLeast(3)
            val sh = (bmp.height * scale).toInt().coerceAtLeast(3)
            val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
            val sp = IntArray(sw * sh)
            small.getPixels(sp, 0, sw, 0, 0, sw, sh)
            if (small !== bmp) small.recycle()
            val sharp = Look.sharpness(IntArray(sp.size) { Look.grey(sp[it]) }, sw, sh)

            var text = ""
            var labels = ""
            var flags = 0
            if (r != null) {
                try {
                    // A mirrored photo's words read backwards: it is made upright first (a copy, let go after).
                    val o = Export.orientationOf(m.file)
                    val (t, l) = if (Export.isMirrored(o)) {
                        val up = Export.upright(bmp.copy(Bitmap.Config.ARGB_8888, false), o)
                        try { r.read(up, 0) } finally { up.recycle() }
                    } else r.read(bmp, rotationOf(m.file))
                    text = Look.tidyText(t)
                    labels = l.map { it.lowercase().replace(',', ' ').trim() }.filter { it.isNotEmpty() }.distinct().joinToString(",")
                    flags = 1
                } catch (e: Throwable) {
                    flags = 0
                }
            }
            return Seen(m.size, m.mtime, text, labels, hash, sharp, flags)
        } finally {
            bmp.recycle()
        }
    }

    private fun decode(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.path, opts)
    }

    private fun rotationOf(file: File): Int = try {
        when (ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
            ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180
            ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
            else -> 0
        }
    } catch (e: Throwable) {
        0
    }

    /** "Search inside photos" was switched off: the words and things found so far are thrown away. */
    fun forgetText(ctx: Context) {
        val app = ctx.applicationContext
        val running = job
        scope.launch {
            // The reader is let finish first, or the last of what it read could be written back afterwards.
            running?.cancel()
            running?.join()
            try { Db.get(app).clearSeenText() } catch (_: android.database.SQLException) {}
            withContext(Dispatchers.Main) {
                for ((p, v) in seen.toMap()) seen[p] = Seen(v.size, v.mtime, "", "", v.hash, v.sharpness, 0)
                rev++
            }
        }
    }

    /** A file changed size without its picture changing (tags written into it): what was seen still holds. */
    fun resized(ctx: Context, path: String, oldSize: Long, newSize: Long) {
        val app = ctx.applicationContext
        post {
            val v = seen[path] ?: return@post
            if (v.size != oldSize) return@post
            val on = Prefs.searchInside
            val moved = Seen(newSize, v.mtime, if (on) v.text else "", if (on) v.labels else "", v.hash, v.sharpness, if (on) v.flags else 0)
            seen[path] = moved
            scope.launch { try { Db.get(app).saveSeen(mapOf(path to moved)) } catch (_: android.database.SQLException) {} }
        }
    }

    /** For the tests, which each start with no photo looked at. */
    internal fun clearForTests() {
        job?.cancel()
        seen.clear()
        readerBroken = false
        running = false
        done = 0
        total = 0
    }

    private fun post(block: () -> Unit) {
        val main = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == main) block() else android.os.Handler(main).post(block)
    }

    fun moved(old: String, new: String) = post {
        val v = seen.remove(old) ?: return@post
        seen[new] = v
    }

    fun folderMoved(oldDir: String, newDir: String) = post {
        val hit = seen.keys.filter { it.startsWith("$oldDir/") }
        for (p in hit) seen.remove(p)?.let { seen[Naming.rebase(p, oldDir, newDir)] = it }
    }
}
