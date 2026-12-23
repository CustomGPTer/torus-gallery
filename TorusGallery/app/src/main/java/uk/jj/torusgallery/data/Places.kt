// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.media.MediaMetadataRetriever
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.core.Gazetteer
import uk.jj.torusgallery.core.Geo
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.core.Town
import uk.jj.torusgallery.core.XmpJpeg
import java.io.File
import java.util.Locale

/** Everything taken in or near one town. */
class PlaceGroup(val town: Town?, val name: String, val country: String, val lat: Double, val lon: Double, val items: List<MediaItem>)

/**
 * Where photos were taken. Each file's coordinates are read once, in the
 * background, and matched to the nearest town in a list that is built into
 * the app, so naming a place needs no internet. The same pass picks up tags,
 * notes and stars that another program wrote into a photo.
 */
object Places {
    val spots = mutableStateMapOf<String, Spot>()

    /** Goes up as coordinates are read, for screens that need to notice. */
    var tick by mutableIntStateOf(0); private set
    var running by mutableStateOf(false); private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var loaded = false
    @Volatile private var gaz: Gazetteer? = null

    /** The built-in list of towns. Read from the app's own files the first time it is wanted. */
    fun gazetteer(ctx: Context): Gazetteer {
        gaz?.let { return it }
        synchronized(this) {
            gaz?.let { return it }
            val g = try {
                Gazetteer.read(ctx.applicationContext.assets.open("map/towns.bin").use { it.readBytes() })
            } catch (e: Exception) {
                Gazetteer(emptyList())
            }
            gaz = g
            return g
        }
    }

    /** For the tests, which bring their own short list. */
    internal fun useGazetteer(g: Gazetteer?) {
        gaz = g
    }

    internal fun clearForTests() {
        job?.cancel()
        spots.clear()
        running = false
        tick++
    }

    /** Files cleaned a moment ago: a reading that began before then is out of date and is not kept. */
    private val cleaned = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** A file has had its place taken out of it. Its size and date may be just what they were, so what was read before is dropped here. */
    fun cleaned(ctx: Context, file: File) {
        val path = file.path
        cleaned[path] = System.nanoTime()
        try { Db.get(ctx.applicationContext).forgetSpot(path) } catch (_: android.database.SQLException) {}
        post { if (spots.remove(path) != null) tick++ }
    }

    /** Where a file was taken, or null if it does not say (or has not been read since it last changed). */
    fun of(m: MediaItem): Spot? {
        val s = spots[m.path] ?: return null
        return if (s.located && s.size == m.size && s.mtime == m.mtime) s else null
    }

    private fun townOf(s: Spot): Town? {
        val g = gaz ?: return null
        if (s.town == -2) s.town = g.nearest(s.lat, s.lon)
        return g.towns.getOrNull(s.town)
    }

    fun countryName(code: String): String =
        if (code.length != 2) "" else Locale("", code).getDisplayCountry(Locale.UK).ifEmpty { code }

    /** "Rochdale, United Kingdom", or the coordinates when nowhere in the list is near. */
    fun name(m: MediaItem): String? {
        val s = of(m) ?: return null
        val t = townOf(s) ?: return Geo.text(s.lat, s.lon)
        return t.name + ", " + countryName(t.country)
    }

    /** The town and country, lower-case, for searching. */
    fun extra(m: MediaItem): String {
        val s = of(m) ?: return ""
        val t = townOf(s) ?: return ""
        return (t.name + "\n" + countryName(t.country)).lowercase(Locale.ROOT)
    }

    /** [items] sorted into places, the one with the most photos first. */
    fun groups(items: List<MediaItem>): List<PlaceGroup> {
        val byTown = LinkedHashMap<Int, ArrayList<MediaItem>>()
        val loose = ArrayList<Pair<MediaItem, Spot>>()
        for (m in items) {
            val s = of(m) ?: continue
            townOf(s)
            if (s.town >= 0) byTown.getOrPut(s.town) { ArrayList() }.add(m) else loose.add(m to s)
        }
        val g = gaz
        val out = ArrayList<PlaceGroup>()
        for ((i, list) in byTown) {
            val t = g?.towns?.getOrNull(i) ?: continue
            out.add(PlaceGroup(t, t.name, countryName(t.country), t.lat, t.lon, list))
        }
        // Photos far from any town are gathered by rough position (about 50 km squares).
        for ((_, list) in loose.groupBy { (_, s) -> Math.round(s.lat * 2) to Math.round(s.lon * 2) }) {
            val lat = list.map { it.second.lat }.average()
            val lon = list.map { it.second.lon }.average()
            out.add(PlaceGroup(null, Geo.text(lat, lon), "Away from any town", lat, lon, list.map { it.first }))
        }
        out.sortWith(compareByDescending<PlaceGroup> { it.items.size }.thenBy { it.name })
        return out
    }

    private suspend fun ensureLoaded(ctx: Context) {
        if (loaded) return
        val all = withContext(Dispatchers.IO) { Db.get(ctx).spots() }
        withContext(Dispatchers.Main) {
            if (!loaded) {
                spots.putAll(all)
                loaded = true
                tick++
            }
        }
    }

    /** Reads, in the background, the coordinates of every file in [items] not yet read. */
    fun request(ctx: Context, items: List<MediaItem>) {
        val app = ctx.applicationContext
        job?.cancel()
        job = scope.launch {
            ensureLoaded(app)
            val g = gazetteer(app)
            val snapshot = withContext(Dispatchers.Main) { HashMap(spots) }
            // Towns for what was read on an earlier day are worked out here, off the main thread.
            for (s in snapshot.values) if (s.located && s.town == -2) s.town = g.nearest(s.lat, s.lon)
            val todo = items.filter { m -> snapshot[m.path].let { it == null || it.size != m.size || it.mtime != m.mtime } }
            if (todo.isEmpty()) {
                withContext(Dispatchers.Main) { tick++ }
                return@launch
            }
            withContext(Dispatchers.Main) { running = true }
            val batch = HashMap<String, Spot>()
            val readAt = HashMap<String, Long>()
            var stuck = false
            val found = HashMap<String, PhotoMeta>()
            suspend fun flush() {
                if (batch.isEmpty() && found.isEmpty()) return
                val copy = HashMap(batch.filterKeys { (cleaned[it] ?: Long.MIN_VALUE) < (readAt[it] ?: 0L) })
                val metas = HashMap(found)
                batch.clear()
                found.clear()
                try {
                    Db.get(app).saveSpots(copy)
                    if (metas.isNotEmpty()) Meta.adopt(app, metas)
                } catch (e: android.database.SQLException) {
                    // The phone cannot save (full, most likely). What was read still shows for now, and is read again another time.
                    stuck = true
                }
                withContext(Dispatchers.Main) {
                    spots.putAll(copy)
                    tick++
                }
            }
            try {
                var last = System.currentTimeMillis()
                for (m in todo) {
                    ensureActive()
                    if (stuck) break
                    readAt[m.path] = System.nanoTime()
                    val at = if (m.isVideo) videoSpot(m.file) else photoSpot(m.file)
                    val s = Spot(m.size, m.mtime, at?.first ?: Double.NaN, at?.second ?: Double.NaN)
                    if (s.located) s.town = g.nearest(s.lat, s.lon)
                    batch[m.path] = s
                    // Tags, a note or stars put into the photo by another program are taken in once, if Torus Gallery has none of its own.
                    if (!m.isVideo && Naming.isJpegName(m.name) && Meta.of(m.path).isEmpty && !Meta.wasCleared(m.path)) {
                        val read = try { XmpJpeg.read(m.file) } catch (e: Exception) { null }
                        val stars = try { XmpJpeg.readRating(m.file) } catch (e: Exception) { 0 }
                        if (read != null && (read.first.isNotEmpty() || read.second.isNotBlank()) || stars > 0) {
                            found[m.path] = PhotoMeta(read?.first ?: emptyList(), read?.second ?: "", stars)
                        }
                    }
                    val now = System.currentTimeMillis()
                    if (batch.size >= 200 || now - last > 1200) {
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

    private fun photoSpot(file: File): Pair<Double, Double>? = try {
        if (Naming.isGif(file.name)) null else {
            val ll = ExifInterface(file).latLong
            if (ll != null && Geo.usable(ll[0], ll[1])) ll[0] to ll[1] else null
        }
    } catch (e: Throwable) {
        null
    }

    private val ISO6709 = Regex("^([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)")

    /** Reads "+53.4808-002.2426/", the way a video's place is written. */
    internal fun parseVideoPlace(text: String?): Pair<Double, Double>? {
        val m = ISO6709.find(text?.trim() ?: return null) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        return if (Geo.usable(lat, lon)) lat to lon else null
    }

    private fun videoSpot(file: File): Pair<Double, Double>? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.path)
            parseVideoPlace(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
        } catch (e: Throwable) {
            null
        } finally {
            try { r.release() } catch (_: Throwable) {}
        }
    }

    private fun post(block: () -> Unit) {
        val main = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == main) block() else android.os.Handler(main).post(block)
    }

    fun moved(old: String, new: String) = post {
        val s = spots.remove(old) ?: return@post
        spots[new] = s
    }

    fun folderMoved(oldDir: String, newDir: String) = post {
        val hit = spots.keys.filter { it.startsWith("$oldDir/") }
        for (p in hit) spots.remove(p)?.let { spots[Naming.rebase(p, oldDir, newDir)] = it }
    }
}
