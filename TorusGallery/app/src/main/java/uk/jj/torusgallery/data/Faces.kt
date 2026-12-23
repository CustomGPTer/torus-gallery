// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.exifinterface.media.ExifInterface
import uk.jj.torusgallery.core.FaceMath
import uk.jj.torusgallery.core.Junk
import uk.jj.torusgallery.core.Naming
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/** One person: a group of faces, named or not yet. */
class Person(
    val id: Long,
    val name: String,
    val hidden: Boolean,
    /** Photos they are in, newest first is up to the caller. */
    val paths: Set<String>,
    /** The face used as their picture: a photo's path and which face in it. */
    val coverPath: String,
    val coverN: Int,
) {
    val count: Int get() = paths.size
    val label: String get() = name.ifBlank { "Add a name" }
}

/**
 * Faces and people, all worked out on the phone. A face finder (ML Kit) finds each face and its eyes, nose
 * and mouth; the face is lined up and the recogniser (SFace) turns it into 128 numbers; faces whose numbers
 * are alike are the same person. Nothing is uploaded. It runs while the phone charges, or when asked.
 */
object Faces {
    var people by mutableStateOf<List<Person>>(emptyList()); private set
    /** Goes up whenever people change, for screens that need to notice. */
    var tick by mutableIntStateOf(0); private set
    var running by mutableStateOf(false); private set
    var done by mutableIntStateOf(0); private set
    var total by mutableIntStateOf(0); private set
    /** Photos looked at for faces so far, of all on the phone. */
    var scannedCount by mutableIntStateOf(0); private set

    var finderFactory: (Context) -> FaceFinder? = { try { MlFaceFinder() } catch (_: Throwable) { null } }
    var embedderFactory: (Context) -> FaceEmbedder? = { ctx -> try { OnnxEmbedder(ctx) } catch (_: Throwable) { null } }

    private val busy = AtomicBoolean(false)
    /** Changes when everything is forgotten: a run that began before then may not write another thing. */
    @Volatile private var age = 0
    private val writing = Any()

    @Volatile private var byPath: Map<String, List<Db.FaceRow>> = emptyMap()
    @Volatile private var namesById: Map<Long, String> = emptyMap()
    @Volatile var loaded = false
        private set

    private const val LONG_EDGE = 1600
    private const val MIN_FACE_PX = 40f
    private const val THUMB = 160

    // ---------- Reading what is known ----------

    fun load(ctx: Context, force: Boolean = false) {
        if (loaded && !force) return
        loaded = true
        rebuild(Db.get(ctx.applicationContext))
    }

    private fun rebuild(db: Db) {
        val rows = db.faces()
        val people = db.people()
        val scanned = db.scanned().values.count { it >= 0 }
        val byPathNew = rows.groupBy { it.path }
        val members = rows.filter { it.person > 0 }.groupBy { it.person }
        val list = people.mapNotNull { p ->
            val faces = members[p.id] ?: return@mapNotNull null
            val cover = faces.firstOrNull { "${it.path}#${it.n}" == p.cover }
                ?: faces.maxByOrNull { it.w * it.h * (if (it.eyes < 0f) 0.5f else 0.5f + it.eyes) }!!
            Person(p.id, p.name, p.hidden, faces.mapTo(HashSet()) { it.path }, cover.path, cover.n)
        }.sortedWith(compareBy<Person> { it.name.isBlank() }.thenByDescending { it.count })
        val names = people.associate { it.id to it.name }
        post {
            byPath = byPathNew
            namesById = names
            this.people = list
            scannedCount = scanned
            tick++
        }
    }

    /**
     * People as they may be shown: only by the photos that are on show. Someone found only in a hidden album or in the bin is
     * not listed, and a hidden photo is never anyone's picture. Everything known is still kept for when those photos are back.
     */
    fun shown(visible: Set<String>, list: List<Person> = people): List<Person> {
        val here = byPath
        return list.mapNotNull { p ->
            val paths = p.paths.filterTo(HashSet()) { it in visible }
            if (paths.isEmpty()) return@mapNotNull null
            if (p.coverPath in paths) return@mapNotNull Person(p.id, p.name, p.hidden, paths, p.coverPath, p.coverN)
            val face = paths.flatMap { here[it].orEmpty() }.filter { it.person == p.id }
                .maxByOrNull { it.w * it.h * (if (it.eyes < 0f) 0.5f else 0.5f + it.eyes) } ?: return@mapNotNull null
            Person(p.id, p.name, p.hidden, paths, face.path, face.n)
        }.sortedWith(compareBy<Person> { it.name.isBlank() }.thenByDescending { it.count })
    }

    fun person(id: Long): Person? = people.firstOrNull { it.id == id }

    /** The names of the people in a photo, for its details and for search. */
    fun namesIn(path: String): List<String> =
        byPath[path].orEmpty().mapNotNull { r -> namesById[r.person]?.takeIf { it.isNotBlank() } }.distinct()

    fun extra(path: String): String = namesIn(path).joinToString("\n").lowercase()

    /** How good a shot is for the faces in it (open eyes, smiles), or null when it has none or was not looked at. */
    fun quality(path: String): Float? {
        val rows = byPath[path] ?: return null
        return FaceMath.shotScore(rows.map { it.eyes }, rows.map { it.smile })
    }

    fun thumb(ctx: Context, path: String, n: Int): ByteArray? = Db.get(ctx).faceThumb(path, n)

    // ---------- Looking at photos ----------

    /** Every photo on the phone worth looking at for faces, newest first, as the phone's index lists them. */
    fun listPhotos(ctx: Context): List<Pair<File, Long>> {
        Prefs.init(ctx)
        val out = ArrayList<Pair<File, Long>>()
        val own = Store.homeDir.path
        val excluded = Prefs.excluded
        try {
            ctx.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media.DATA, MediaStore.Images.Media.DATE_MODIFIED),
                null, null, MediaStore.Images.Media.DATE_MODIFIED + " DESC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(0) ?: continue
                    val f = File(path)
                    val dir = f.parent ?: continue
                    if (Naming.isInside(dir, own) || Junk.isJunk(path)) continue
                    if (Naming.isGif(f.name) || Naming.isRaw(f.name) || Naming.isVideo(f.name)) continue
                    if (excluded.isNotEmpty() && excluded.any { Naming.isInside(dir, it) }) continue
                    out.add(f to c.getLong(1))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /**
     * Looks for faces in every photo in [photos] not looked at yet (or changed since), newest first,
     * until [stop] says to. Only one run at a time. Returns how many photos were looked at.
     */
    fun scan(ctx: Context, photos: List<Pair<File, Long>>, stop: () -> Boolean = { false }): Int {
        if (!busy.compareAndSet(false, true)) return 0
        val app = ctx.applicationContext
        val db = Db.get(app)
        var finder: FaceFinder? = null
        var embedder: FaceEmbedder? = null
        var looked = 0
        val mine = age
        // True while this run still counts: nothing has been forgotten since it began, and faces are still switched on.
        fun current() = age == mine && Prefs.faces
        try {
            val seen = db.scanned()
            val todo = photos.filter { (f, mtime) -> seen[f.path] != mtime }
            post { running = true; done = 0; total = todo.size }
            if (todo.isEmpty()) return 0
            finder = finderFactory(app) ?: return 0
            embedder = embedderFactory(app) ?: return 0
            var centres = centres(db)
            // Sorting everyone again takes longer the more faces there are: it is done every 25 photos for the
            // first 200 (so people appear quickly), then at most every 45 seconds, so a big library is not slowed to a crawl.
            var lastSort = SystemClock.elapsedRealtime()
            var failures = 0
            for ((i, item) in todo.withIndex()) {
                if (stop() || !current()) break
                val (f, mtime) = item
                // Null when it could not be looked at just now, which is not the same as having no faces in it.
                val rows = try { look(f, finder, embedder, centres) } catch (_: Throwable) { null }
                val saved = synchronized(writing) {
                    if (!current()) return@synchronized false
                    if (rows == null) {
                        val tries = (seen[f.path]?.takeIf { it < 0 }?.let { -it.toInt() } ?: 0) + 1
                        if (tries >= MAX_TRIES) db.faceGivenUp(f.path, mtime) else db.faceTries(f.path, tries)
                    } else {
                        val no = db.blockedIn(f.path)
                        db.saveFaces(f.path, mtime, if (no.isEmpty()) rows else rows.map { r -> keepBlock(r, no) })
                    }
                    true
                }
                if (!saved) break
                // Several in a row means the finder itself is in trouble (short of memory, say): the rest wait for the next run.
                if (rows == null) { if (++failures >= 5) break } else failures = 0
                looked++
                post { done = i + 1 }
                if (looked % 25 == 0 && (looked <= 200 || SystemClock.elapsedRealtime() - lastSort > 45_000L)) {
                    synchronized(writing) { if (current()) groupLoose(db) }
                    centres = centres(db)
                    rebuild(db)
                    lastSort = SystemClock.elapsedRealtime()
                }
            }
            synchronized(writing) { if (current()) groupLoose(db) }
            rebuild(db)
        } finally {
            try { finder?.close() } catch (_: Throwable) {}
            try { embedder?.close() } catch (_: Throwable) {}
            post { running = false }
            busy.set(false)
        }
        return looked
    }

    private const val MAX_TRIES = 3

    /** A face looked at again keeps what was said about it before: it is matched to the old one by where it is in the photo. */
    private fun keepBlock(r: Db.FaceRow, no: List<Pair<FloatArray, Long>>): Db.FaceRow {
        val hit = no.firstOrNull { (b, _) ->
            val w = min(r.x + r.w, b[0] + b[2]) - max(r.x, b[0])
            val h = min(r.y + r.h, b[1] + b[3]) - max(r.y, b[1])
            w > 0 && h > 0 && w * h > 0.4f * min(r.w * r.h, b[2] * b[3])
        } ?: return r
        return Db.FaceRow(r.path, r.n, r.x, r.y, r.w, r.h, r.emb, r.eyes, r.smile, if (r.person == hit.second) 0L else r.person, hit.second, r.thumb)
    }

    /** Each person's middle face, worked out from everyone already sorted. */
    private fun centres(db: Db): Map<Long, FloatArray> =
        db.faces().filter { it.person > 0 }.groupBy { it.person }.mapValues { (_, fs) -> FaceMath.centre(fs.map { it.emb }) }

    private fun look(f: File, finder: FaceFinder, embedder: FaceEmbedder, centres: Map<Long, FloatArray>): List<Db.FaceRow>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        // Not a picture this phone can open: there is nothing in it to find, now or later.
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return if (f.canRead()) emptyList() else null
        val bmp = decode(f) ?: return null
        try {
            val found = finder.find(bmp)
            val rows = ArrayList<Db.FaceRow>()
            for (face in found) {
                val pts = face.points ?: continue
                if (min(face.box.width(), face.box.height()) < MIN_FACE_PX) continue
                val emb = FaceMath.normalised(embedder.embed(lineUp(bmp, pts)))
                val person = FaceMath.bestPerson(emb, centres) ?: 0L
                rows.add(
                    Db.FaceRow(
                        f.path, rows.size,
                        face.box.left / bmp.width, face.box.top / bmp.height, face.box.width() / bmp.width, face.box.height() / bmp.height,
                        emb, face.eyes, face.smile, person, 0L, crop(bmp, face),
                    )
                )
            }
            return rows
        } finally {
            bmp.recycle()
        }
    }

    /** Lines the face up to the recogniser's 112 x 112 square and hands back its colours, red then green then blue, 0 to 255. */
    internal fun lineUp(bmp: Bitmap, points: FloatArray): FloatArray {
        val t = FaceMath.similarity(points)
        val out = Bitmap.createBitmap(FaceMath.SIZE, FaceMath.SIZE, Bitmap.Config.ARGB_8888)
        val m = Matrix()
        m.setValues(floatArrayOf(t[0], -t[1], t[2], t[1], t[0], t[3], 0f, 0f, 1f))
        Canvas(out).drawBitmap(bmp, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        val px = IntArray(FaceMath.SIZE * FaceMath.SIZE)
        out.getPixels(px, 0, FaceMath.SIZE, 0, 0, FaceMath.SIZE, FaceMath.SIZE)
        out.recycle()
        val plane = px.size
        val rgb = FloatArray(plane * 3)
        for (i in px.indices) {
            val c = px[i]
            rgb[i] = ((c shr 16) and 0xFF).toFloat()
            rgb[plane + i] = ((c shr 8) and 0xFF).toFloat()
            rgb[2 * plane + i] = (c and 0xFF).toFloat()
        }
        return rgb
    }

    /** A small square picture of the face, for the People screen. */
    private fun crop(bmp: Bitmap, face: FoundFace): ByteArray? = try {
        val side = max(face.box.width(), face.box.height()) * 1.5f
        val cx = face.box.centerX(); val cy = face.box.centerY()
        val l = (cx - side / 2).coerceIn(0f, bmp.width - 1f).toInt()
        val t = (cy - side / 2).coerceIn(0f, bmp.height - 1f).toInt()
        val s = min(side.toInt(), min(bmp.width - l, bmp.height - t)).coerceAtLeast(1)
        val part = Bitmap.createBitmap(bmp, l, t, s, s)
        val small = Bitmap.createScaledBitmap(part, THUMB, THUMB, true)
        // Squeezed first, let go of after. (When nothing needed cutting or shrinking these are one and the same picture.)
        val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        if (small !== part && small !== bmp) small.recycle()
        if (part !== bmp) part.recycle()
        bytes
    } catch (_: Throwable) {
        null
    }

    /** The photo, upright, no more than [LONG_EDGE] pixels on its long side. */
    private fun decode(f: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= LONG_EDGE) sample *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        return Export.upright(bmp, Export.orientationOf(f))
    }

    /**
     * Faces not yet anyone's: those now alike enough to a person join them; the rest are grouped, and a
     * group of [FaceMath.MIN_FACES] or more becomes a new person. Unnamed people who turn out alike are put together.
     */
    internal fun groupLoose(db: Db) {
        var centres = centres(db)
        val loose = db.faces().filter { it.person == 0L }
        val still = ArrayList<Db.FaceRow>()
        for (r in loose) {
            val p = FaceMath.bestPerson(r.emb, centres, avoid = r.blocked)
            if (p != null) db.setFacePerson(r.path, r.n, p) else still.add(r)
        }
        for (g in FaceMath.group(still.map { it.emb })) {
            if (g.size < FaceMath.MIN_FACES) continue
            val id = db.newPerson()
            for (i in g) db.setFacePerson(still[i].path, still[i].n, id)
        }
        // Two unnamed people this alike are one person seen twice.
        centres = centres(db)
        val named = db.people().associate { it.id to it.name }
        val ids = centres.keys.sorted()
        // Who has been said not to be whom: a group holding a face taken out of someone is never put back with them.
        val apart = HashSet<Pair<Long, Long>>()
        for (r in db.faces()) if (r.blocked != 0L && r.person > 0) { apart.add(r.person to r.blocked); apart.add(r.blocked to r.person) }
        val gone = HashSet<Long>()
        for (a in ids) for (b in ids) {
            if (a >= b || a in gone || b in gone || (a to b) in apart) continue
            if (named[a].orEmpty().isNotBlank() && named[b].orEmpty().isNotBlank()) continue
            if (FaceMath.likeness(centres[a]!!, centres[b]!!) >= FaceMath.MERGE) {
                val (keep, drop) = if (named[b].orEmpty().isNotBlank()) b to a else a to b
                db.movePeople(drop, keep)
                gone.add(drop)
                for (p in apart.filter { it.first == drop }) { apart.add(keep to p.second); apart.add(p.second to keep) }
            }
        }
        db.deletePeopleWithoutFaces()
    }

    // ---------- Changes the person asks for ----------

    fun rename(ctx: Context, id: Long, name: String) {
        val db = Db.get(ctx)
        db.updatePerson(id, name = name.trim())
        rebuild(db)
    }

    fun setHidden(ctx: Context, id: Long, hidden: Boolean) {
        val db = Db.get(ctx)
        db.updatePerson(id, hidden = hidden)
        rebuild(db)
    }

    fun setCover(ctx: Context, id: Long, path: String) {
        val db = Db.get(ctx)
        val face = db.faces().firstOrNull { it.path == path && it.person == id } ?: return
        db.updatePerson(id, cover = "${face.path}#${face.n}")
        rebuild(db)
    }

    /** [from] and [into] are the same person. The name kept is [into]'s, or [from]'s if [into] has none. */
    fun merge(ctx: Context, from: Long, into: Long) {
        if (from == into) return
        val db = Db.get(ctx)
        val names = db.people().associate { it.id to it.name }
        if (names[into].orEmpty().isBlank() && names[from].orEmpty().isNotBlank()) db.updatePerson(into, name = names[from])
        db.movePeople(from, into)
        rebuild(db)
    }

    /** These photos are not of [id]: their faces leave that person and will not be put back with them. */
    fun notThisPerson(ctx: Context, id: Long, paths: Collection<String>) {
        val db = Db.get(ctx)
        val set = paths.toSet()
        for (r in db.faces().filter { it.person == id && it.path in set }) db.setFacePerson(r.path, r.n, 0L, blocked = id)
        db.deletePeopleWithoutFaces()
        rebuild(db)
    }

    fun forgetAll(ctx: Context) {
        val db = Db.get(ctx)
        // Whatever is looking for faces right now is cut off first, so it cannot write one back afterwards.
        synchronized(writing) {
            age++
            db.forgetAllFaces()
        }
        rebuild(db)
    }

    private val refreshing = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Photos were moved or renamed: their faces have followed them in the database, so the people are
     * worked out again a moment later (once, however many photos moved), off the main thread.
     */
    fun refreshSoon(ctx: Context) {
        if (!loaded || !refreshing.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread {
            try {
                Thread.sleep(1500)
                refreshing.set(false)
                rebuild(Db.get(app))
            } catch (_: Throwable) {
                refreshing.set(false)
            }
        }.apply { name = "faces-refresh"; isDaemon = true }.start()
    }

    /** Photos that have left the gallery (into the Private album): their faces are gone from the database already. */
    fun forget(ctx: Context) = rebuild(Db.get(ctx))

    internal fun clearForTests() {
        byPath = emptyMap(); namesById = emptyMap(); people = emptyList(); loaded = false; busy.set(false)
    }

    private fun post(block: () -> Unit) {
        val main = Looper.getMainLooper()
        if (Looper.myLooper() == main) block() else Handler(main).post(block)
    }
}
