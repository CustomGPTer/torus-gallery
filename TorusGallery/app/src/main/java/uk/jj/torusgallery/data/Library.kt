// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Cat
import uk.jj.torusgallery.core.Find
import uk.jj.torusgallery.core.Junk
import uk.jj.torusgallery.core.Naming
import java.io.File
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/** One photo or video on the phone. */
class MediaItem(
    val file: File,
    val isVideo: Boolean,
    /** When it was taken, in milliseconds: the date inside the photo if it has one, else the file's own date. */
    val time: Long,
    /** The file's own date, in whole seconds. */
    val mtime: Long,
    val size: Long,
    /** The folder it sits in, as a full path, and that folder's name. */
    val dir: String,
    val album: String,
    val width: Int = 0,
    val height: Int = 0,
    /** A video's length in milliseconds. */
    val duration: Long = 0,
    /** When it arrived on the phone, in whole seconds. */
    val added: Long = 0,
) {
    val path: String get() = file.path
    val name: String get() = file.name

    companion object {
        /** Built straight from the file, for one that the phone's index has not caught up with yet. */
        fun of(f: File): MediaItem {
            val t = f.lastModified()
            val dir = f.parent ?: ""
            return MediaItem(f, Naming.isVideo(f.name), t, t / 1000, f.length(), dir, Naming.leaf(dir), added = t / 1000)
        }
    }
}

/** A folder of photos. */
class Album(
    val dir: String,
    val name: String,
    val count: Int,
    val videos: Int,
    val cover: MediaItem?,
    val newest: Long,
    val bytes: Long,
)

/** Albums Torus Gallery puts together by itself. */
enum class Smart(val id: String, val title: String) {
    ON_THIS_DAY("onthisday", "On this day"),
    FAVOURITES("favourites", "Favourites"),
    STARRED("starred", "Four and five stars"),
    RECENT("recent", "Recently added"),
    VIDEOS("videos", "Videos"),
    SELFIES("selfies", "Selfies"),
    SCREENSHOTS("screenshots", "Screenshots"),
    RECORDINGS("recordings", "Screen recordings"),
    DOWNLOADS("downloads", "Downloads"),
    MOTION("motion", "Motion photos"),
    LOCATED("located", "With a location"),
    GIFS("gifs", "GIFs"),
    RAW("raw", "RAW"),
    LARGE("large", "Large files");

    fun test(m: MediaItem, nowSec: Long): Boolean = when (this) {
        ON_THIS_DAY -> OnThisDay.test(m.time, nowSec * 1000)
        FAVOURITES -> Favs.isFav(m.path)
        STARRED -> Meta.of(m.path).rating >= 4
        SELFIES -> !m.isVideo && Indexer.hasLabel(m, "selfie")
        RECENT -> m.added > 0 && nowSec - m.added < RECENT_DAYS * 86_400L
        VIDEOS -> m.isVideo
        SCREENSHOTS -> !m.isVideo && (m.album.equals("Screenshots", true) || m.name.startsWith("Screenshot", true))
        RECORDINGS -> m.isVideo && (m.album.equals("Screen recordings", true) || m.name.startsWith("Screen_Recording", true))
        DOWNLOADS -> m.path.contains("/Download/", true) || m.path.contains("/Downloads/", true)
        MOTION -> !m.isVideo && (Scanner.catsOf(m) and Cat.MOTION) != 0
        LOCATED -> (Scanner.catsOf(m) and Cat.LOCATION) != 0
        GIFS -> Naming.isGif(m.name)
        RAW -> Naming.isRaw(m.name)
        LARGE -> m.size >= LARGE_BYTES
    }

    companion object {
        const val RECENT_DAYS = 7
        const val LARGE_BYTES = 50L * 1024 * 1024
        fun byId(id: String): Smart? = entries.firstOrNull { it.id == id }
    }
}

/** Photos taken on today's date in earlier years. */
object OnThisDay {
    private val cal = ThreadLocal.withInitial { java.util.Calendar.getInstance() }

    fun test(takenMs: Long, nowMs: Long): Boolean {
        if (takenMs <= 0 || nowMs <= 0) return false
        val c = cal.get()!!
        c.timeInMillis = nowMs
        val y = c.get(java.util.Calendar.YEAR); val m = c.get(java.util.Calendar.MONTH); val d = c.get(java.util.Calendar.DAY_OF_MONTH)
        c.timeInMillis = takenMs
        return c.get(java.util.Calendar.YEAR) < y && c.get(java.util.Calendar.MONTH) == m && c.get(java.util.Calendar.DAY_OF_MONTH) == d
    }

    /** "From 2024 and 2021", for the card on the Photos tab. */
    fun years(items: List<MediaItem>): String {
        val years = items.map { java.util.Calendar.getInstance().apply { timeInMillis = it.time }.get(java.util.Calendar.YEAR) }.distinct().sortedDescending()
        return when (years.size) {
            0 -> ""
            1 -> "From ${years[0]}"
            2 -> "From ${years[0]} and ${years[1]}"
            else -> "From ${years.dropLast(1).joinToString(", ")} and ${years.last()}"
        }
    }
}

/** Favourites, kept in the app's own database. */
object Favs {
    private val set = mutableStateMapOf<String, Boolean>()
    @Volatile private var loaded = false
    /** One at a time, in the order they were asked for: the last choice is the one that is kept. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val unsaved = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var app: Context? = null

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val app = ctx.applicationContext
        this.app = app
        scope.launch {
            val all = Db.get(app).favs()
            withContext(Dispatchers.Main) { for (p in all) set[p] = true }
        }
    }

    fun isFav(path: String): Boolean = set[path] == true

    /** Every favourite's path, for the backup file. */
    fun all(): Set<String> = set.keys.toSet()
    val count: Int get() = set.size

    fun set(ctx: Context, paths: Collection<String>, on: Boolean) {
        for (p in paths) if (on) set[p] = true else set.remove(p)
        val app = ctx.applicationContext
        val copy = paths.toList()
        unsaved.incrementAndGet()
        scope.launch {
            val failed = ArrayList<String>()
            unsaved.decrementAndGet()
            for (p in copy) try { Db.get(app).setFav(p, on) } catch (_: android.database.SQLException) { failed.add(p) }
            if (failed.isEmpty()) return@launch
            // Not saved, so not shown as if it were.
            withContext(Dispatchers.Main) {
                for (p in failed) if (on) set.remove(p) else set[p] = true
                android.widget.Toast.makeText(app, "The phone could not save that. It may be out of space.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    fun moved(old: String, new: String) {
        val was = set.remove(old) != null
        if (was) set[new] = true
        // A choice still waiting to be saved was made under the old name: put right once it has been.
        val ctx = app
        if (unsaved.get() > 0 && ctx != null) scope.launch {
            try { Db.get(ctx).setFav(old, false); Db.get(ctx).setFav(new, was) } catch (_: android.database.SQLException) {}
        }
    }

    fun forget(paths: Collection<String>) {
        for (p in paths) set.remove(p)
    }

    fun folderMoved(oldDir: String, newDir: String) {
        val hit = set.keys.filter { it.startsWith("$oldDir/") }
        for (p in hit) {
            set.remove(p)
            set[Naming.rebase(p, oldDir, newDir)] = true
        }
    }
}

/** Search filters that can be switched on beside the words typed. */
enum class Filter(val label: String) {
    PHOTOS("Photos"), VIDEOS("Videos"), FAVOURITES("Favourites"), SCREENSHOTS("Screenshots"),
    TAGGED("Tagged"), LOCATED("With a location"), NOT_SAFE("Not safe"), SAFE("Safe"), GIFS("GIFs"), RAW("RAW"),
}

/** Where a grid or the viewer gets its photos from. */
sealed interface Source {
    data object All : Source
    data class Dir(val dir: String) : Source
    data class Auto(val smart: Smart) : Source
    data class Search(val text: String, val filters: Set<Filter>) : Source
    /** Every photo carrying one tag. */
    data class Tag(val tag: String) : Source
    class Paths(val paths: List<String>, val title: String = "") : Source
}

/**
 * Every photo and video on the phone, as the phone's own media index lists
 * them, kept up to date while the app is open. Nothing is copied or uploaded;
 * this is only a list held in memory.
 */
object Library {
    /** Everything shown in Torus Gallery, newest first. */
    var all by mutableStateOf<List<MediaItem>>(emptyList()); private set
    var albums by mutableStateOf<List<Album>>(emptyList()); private set
    /** False until the first read of the phone's index has finished. */
    var loaded by mutableStateOf(false); private set

    /** True when the phone's list of photos could not be read the last time it was asked for. What was there before stays on screen. */
    var trouble by mutableStateOf(false); private set

    private var raw: List<MediaItem> = emptyList()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var observer: ContentObserver? = null

    /** Files Torus Gallery has just moved or deleted; the index can take a moment to notice. */
    private val gone = ConcurrentHashMap<String, Long>()
    /** Files Torus Gallery has just made or moved in; shown at once, before the index knows them. */
    private val fresh = ConcurrentHashMap<String, Long>()
    private const val OVERLAY_MS = 90_000L

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (observer == null) {
            val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = refresh(app)
            }
            try {
                app.contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, o)
                observer = o
            } catch (_: Exception) {
            }
        }
        refresh(app, quick = true)
    }

    /** Reads the phone's index again, a moment from now (several calls close together make one read). */
    fun refresh(ctx: Context, quick: Boolean = false) {
        val app = ctx.applicationContext
        job?.cancel()
        job = scope.launch {
            if (!quick) delay(350)
            var list: List<MediaItem>? = null
            // The phone's list can be busy for a moment (a card being put in, a big rescan): it is asked three times before giving up.
            for (turn in 0 until 3) {
                list = try { query(app) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                if (list != null) break
                delay(1500L * (turn + 1))
            }
            if (list == null) {
                withContext(Dispatchers.Main) { trouble = true }
                return@launch
            }
            val merged = overlay(list)
            withContext(Dispatchers.Main) {
                raw = merged
                refilter()
                loaded = true
                trouble = false
            }
        }
    }

    /** Applies the settings that decide what is shown. Call after changing them. */
    fun refilter() {
        val showJunk = Prefs.showJunk
        val excluded = Prefs.excluded
        val own = Store.homeDir.path
        val list = raw.filter { m ->
            if (Naming.isInside(m.dir, own)) return@filter false
            if (!showJunk && Junk.isJunk(m.path)) return@filter false
            if (excluded.isNotEmpty() && excluded.any { Naming.isInside(m.dir, it) }) return@filter false
            true
        }
        all = list
        albums = buildAlbums(list)
    }

    /** Whether a photo may be shown anywhere outside the lists too (on a widget, say): not one in a hidden folder, the bin or a junk folder. */
    fun mayShow(path: String): Boolean {
        val dir = path.substringBeforeLast('/')
        return !Naming.isInside(dir, Store.homeDir.path) && Prefs.excluded.none { Naming.isInside(dir, it) } && (Prefs.showJunk || !Junk.isJunk(path))
    }

    /** Takes files off the screen now, before the phone's index has caught up. */
    fun noteGone(paths: Collection<String>) {
        if (paths.isEmpty()) return
        val now = System.currentTimeMillis()
        val set = paths.toHashSet()
        for (p in set) { gone[p] = now; fresh.remove(p) }
        raw = raw.filter { it.path !in set }
        refilter()
    }

    /** Puts new files on the screen now, before the phone's index has caught up. */
    fun noteNew(files: Collection<File>) {
        if (files.isEmpty()) return
        val now = System.currentTimeMillis()
        val have = raw.mapTo(HashSet()) { it.path }
        val add = ArrayList<MediaItem>()
        for (f in files) {
            gone.remove(f.path)
            fresh[f.path] = now
            if (f.path !in have && f.isFile) add.add(MediaItem.of(f))
        }
        if (add.isNotEmpty()) raw = (raw + add).sortedWith(ORDER)
        refilter()
    }

    /** Files were rewritten where they stand (tags written into them): pick up their new size now. */
    fun noteChanged(files: Collection<File>) {
        if (files.isEmpty()) return
        val byPath = files.associateBy { it.path }
        var hit = false
        val next = raw.map { m ->
            val f = byPath[m.path]
            if (f != null && f.isFile && (f.length() != m.size || f.lastModified() / 1000 != m.mtime)) {
                hit = true
                MediaItem(m.file, m.isVideo, m.time, f.lastModified() / 1000, f.length(), m.dir, m.album, m.width, m.height, m.duration, m.added)
            } else m
        }
        if (hit) {
            raw = next
            refilter()
        }
    }

    private val ORDER = compareByDescending<MediaItem> { it.time }.thenByDescending { it.name }

    private fun overlay(list: List<MediaItem>): List<MediaItem> {
        val now = System.currentTimeMillis()
        gone.entries.removeIf { now - it.value > OVERLAY_MS }
        fresh.entries.removeIf { now - it.value > OVERLAY_MS }
        if (gone.isEmpty() && fresh.isEmpty()) return list
        val out = ArrayList<MediaItem>(list.size + fresh.size)
        val seen = HashSet<String>()
        for (m in list) {
            if (gone.containsKey(m.path) && !m.file.exists()) continue
            out.add(m)
            seen.add(m.path)
        }
        var added = false
        for (p in fresh.keys) {
            if (p in seen) continue
            val f = File(p)
            if (f.isFile) { out.add(MediaItem.of(f)); added = true }
        }
        if (added) out.sortWith(ORDER)
        return out
    }

    private fun query(ctx: Context): List<MediaItem> {
        val out = ArrayList<MediaItem>(4096)
        val uri = MediaStore.Files.getContentUri("external")
        val cols = arrayOf(
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.WIDTH,
            MediaStore.Files.FileColumns.HEIGHT,
            MediaStore.Files.FileColumns.DURATION,
            MediaStore.Files.FileColumns.DATE_ADDED,
        )
        val where = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (" +
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + "," + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")"
        val names = HashMap<String, String>()
        (ctx.contentResolver.query(uri, cols, where, null, null) ?: throw java.io.IOException("No answer from the phone's index")).use { c ->
            while (c.moveToNext()) {
                val path = c.getString(0) ?: continue
                val slash = path.lastIndexOf('/')
                if (slash <= 0) continue
                if (path.startsWith(".", slash + 1)) continue
                val size = c.getLong(1)
                if (size <= 0) continue
                val mtime = c.getLong(2)
                val taken = if (c.isNull(3)) 0L else c.getLong(3)
                val dir = path.substring(0, slash)
                val album = names.getOrPut(dir) { Naming.leaf(dir) }
                out.add(
                    MediaItem(
                        file = File(path),
                        isVideo = c.getInt(4) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                        time = if (taken > 0) taken else mtime * 1000L,
                        mtime = mtime,
                        size = size,
                        dir = dir,
                        album = album,
                        width = c.getInt(5),
                        height = c.getInt(6),
                        duration = if (c.isNull(7)) 0L else c.getLong(7),
                        added = c.getLong(8),
                    )
                )
            }
        }
        out.sortWith(ORDER)
        return out
    }

    private fun buildAlbums(list: List<MediaItem>): List<Album> {
        class Acc(var count: Int = 0, var videos: Int = 0, var newest: MediaItem? = null, var bytes: Long = 0)
        val by = LinkedHashMap<String, Acc>()
        for (m in list) {
            val a = by.getOrPut(m.dir) { Acc() }
            a.count++
            if (m.isVideo) a.videos++
            a.bytes += m.size
            if (a.newest == null) a.newest = m // the list is newest first
        }
        val covers = Prefs.covers
        val out = ArrayList<Album>(by.size + 4)
        val byPath = if (covers.isEmpty()) null else list.associateBy { it.path }
        for ((dir, a) in by) {
            val chosen = covers[dir]?.let { byPath?.get(it) }?.takeIf { it.dir == dir }
            out.add(Album(dir, Naming.leaf(dir), a.count, a.videos, chosen ?: a.newest, a.newest?.time ?: 0L, a.bytes))
        }
        // Albums made in Torus Gallery that have nothing in them yet.
        for (dir in Prefs.created) {
            if (Prefs.excluded.any { Naming.isInside(dir, it) }) continue
            if (!by.containsKey(dir) && File(dir).isDirectory) out.add(Album(dir, Naming.leaf(dir), 0, 0, null, 0L, 0L))
        }
        return out
    }

    fun album(dir: String): Album? = albums.firstOrNull { it.dir == dir }

    /** Albums in the order the settings ask for, pinned ones first. */
    fun sortedAlbums(): List<Album> {
        val pinned = Prefs.pinned
        val base: Comparator<Album> = when (Prefs.albumSort) {
            Prefs.SORT_NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            Prefs.SORT_COUNT -> compareByDescending<Album> { it.count }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            else -> compareByDescending<Album> { it.newest }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        return albums.sortedWith(compareByDescending<Album> { it.dir in pinned }.then(base))
    }

    /** The photos a grid or the viewer should show. Reads state, so screens that call it redraw when things change. */
    fun items(source: Source): List<MediaItem> {
        val list = all
        return when (source) {
            Source.All -> list
            is Source.Dir -> sorted(list.filter { it.dir == source.dir })
            is Source.Auto -> {
                val now = System.currentTimeMillis() / 1000
                val hit = list.filter { source.smart.test(it, now) }
                if (source.smart == Smart.LARGE) hit.sortedByDescending { it.size }
                else if (source.smart == Smart.RECENT) hit.sortedByDescending { it.added }
                else hit
            }
            is Source.Search -> search(list, source)
            is Source.Tag -> list.filter { Meta.hasTag(it.path, source.tag) }
            is Source.Paths -> {
                val by = list.associateBy { it.path }
                source.paths.mapNotNull { p -> by[p] ?: File(p).takeIf { it.isFile }?.let { MediaItem.of(it) } }
            }
        }
    }

    private fun sorted(list: List<MediaItem>): List<MediaItem> = when (Prefs.itemSort) {
        Prefs.ITEMS_OLDEST -> list.asReversed()
        Prefs.ITEMS_NAME -> list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        Prefs.ITEMS_SIZE -> list.sortedByDescending { it.size }
        else -> list
    }

    private fun search(list: List<MediaItem>, q: Source.Search): List<MediaItem> {
        val typedWords = Find.words(q.text)
        if (typedWords.isEmpty() && q.filters.isEmpty()) return emptyList()
        // "#garden" is the tag garden, the way tags are shown. (A file really named with a # is still found by it.)
        val (hashed, words) = typedWords.partition { it.length > 1 && it.startsWith("#") }
        val zone = TimeZone.getDefault()
        val f = q.filters
        val policy = Prefs.policy
        return list.filter { m ->
            if (Filter.PHOTOS in f && m.isVideo) return@filter false
            if (Filter.VIDEOS in f && !m.isVideo) return@filter false
            if (Filter.FAVOURITES in f && !Favs.isFav(m.path)) return@filter false
            if (Filter.SCREENSHOTS in f && !Smart.SCREENSHOTS.test(m, 0)) return@filter false
            if (Filter.TAGGED in f && Meta.of(m.path).tags.isEmpty()) return@filter false
            if (Filter.GIFS in f && !Naming.isGif(m.name)) return@filter false
            if (Filter.RAW in f && !Naming.isRaw(m.name)) return@filter false
            if (Filter.LOCATED in f && (Scanner.catsOf(m) and Cat.LOCATION) == 0) return@filter false
            if (Filter.SAFE in f && Scanner.isSafe(m, policy) != true) return@filter false
            if (Filter.NOT_SAFE in f && Scanner.isSafe(m, policy) != false) return@filter false
            if (hashed.isNotEmpty()) {
                val tags = Meta.of(m.path).tags
                val name = m.name.lowercase(java.util.Locale.ROOT)
                if (!hashed.all { h -> val t = h.trimStart('#'); (t.isNotEmpty() && tags.any { it.lowercase(java.util.Locale.ROOT).contains(t) }) || name.contains(h) }) return@filter false
            }
            if (words.isEmpty()) return@filter true
            // What was typed about the photo, and what was seen in it.
            val typed = Meta.extra(m.path)
            val seen = Indexer.extra(m)
            val place = Places.extra(m)
            val people = Faces.extra(m.path)
            val extra = listOf(typed, seen, place, people).filter { it.isNotEmpty() }.joinToString("\n")
            Find.matches(words, m.name, m.album, m.time, zone, extra)
        }
    }
}
