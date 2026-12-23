// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class BinEntry(val id: Long, val binPath: String, val originalPath: String, val deletedAt: Long)

/**
 * What the last look inside a file found, remembered so the gallery does not
 * have to open every photo again. It only counts while the file's size and
 * date are still what they were.
 */
class Verdict(
    val size: Long,
    /** The file's date, in whole seconds. */
    val mtime: Long,
    val supported: Boolean,
    /** False when the look stopped early because the file was plainly not clean. */
    val complete: Boolean,
    val cats: Int,
)

/** The tags, note and stars put on one photo. */
class PhotoMeta(val tags: List<String> = emptyList(), val note: String = "", val rating: Int = 0) {
    val isEmpty: Boolean get() = tags.isEmpty() && note.isBlank() && rating <= 0
}

/**
 * What a look AT a picture found (as opposed to a look inside the file): the
 * words in it, the things in it, a fingerprint for spotting look-alikes, and
 * how sharp it is. Only counts while the file's size and date are unchanged.
 */
class Seen(
    val size: Long,
    /** The file's date, in whole seconds. */
    val mtime: Long,
    /** Words read in the picture, lower-case. Empty when there are none or reading is switched off. */
    val text: String,
    /** Things recognised in the picture, lower-case, separated by commas. */
    val labels: String,
    val hash: Long,
    val sharpness: Float,
    /** Bit 1: the text and things were looked for (so empty means "none", not "not looked"). */
    val flags: Int,
) {
    val read: Boolean get() = flags and 1 != 0
}

/** Where a photo or video says it was taken. Only counts while the file's size and date are unchanged. */
class Spot(val size: Long, val mtime: Long, val lat: Double, val lon: Double) {
    val located: Boolean get() = !lat.isNaN() && !lon.isNaN()

    /** Which town in the built-in list this is nearest to; -1 for none, -2 for "not worked out yet". */
    @Volatile var town: Int = -2
}

/** Small database: the 30-day bin, favourites, tags and notes, and what each photo was found to hold. */
class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "torusgallery.db", null, 5) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE bin (id INTEGER PRIMARY KEY AUTOINCREMENT, bin_path TEXT NOT NULL, " +
                "original_path TEXT NOT NULL, deleted_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE verdicts (path TEXT PRIMARY KEY, size INTEGER NOT NULL, mtime INTEGER NOT NULL, " +
                "flags INTEGER NOT NULL, cats INTEGER NOT NULL)"
        )
        db.execSQL("CREATE TABLE favs (path TEXT PRIMARY KEY, added INTEGER NOT NULL)")
        createV2(db)
        createV3(db)
        createV4(db)
    }

    /**
     * Added in Torus Gallery: faces. Each face found in a photo is a row (its place in the picture, the
     * numbers that describe it, how open the eyes are, and a small picture of it); people are the groups.
     * All of it stays in this database on the phone.
     */
    private fun createV4(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS faces (path TEXT NOT NULL, n INTEGER NOT NULL, x REAL NOT NULL, y REAL NOT NULL, " +
                "w REAL NOT NULL, h REAL NOT NULL, emb BLOB NOT NULL, eyes REAL NOT NULL, smile REAL NOT NULL, " +
                "person INTEGER NOT NULL, blocked INTEGER NOT NULL DEFAULT 0, thumb BLOB, PRIMARY KEY (path, n))"
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS facescan (path TEXT PRIMARY KEY, mtime INTEGER NOT NULL, count INTEGER NOT NULL)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS people (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL DEFAULT '', " +
                "hidden INTEGER NOT NULL DEFAULT 0, cover TEXT NOT NULL DEFAULT '')"
        )
    }

    // ---------- Faces and people ----------

    class FaceRow(
        val path: String, val n: Int, val x: Float, val y: Float, val w: Float, val h: Float,
        val emb: FloatArray, val eyes: Float, val smile: Float, val person: Long, val blocked: Long, val thumb: ByteArray?,
    )

    class PersonRow(val id: Long, val name: String, val hidden: Boolean, val cover: String)

    fun faces(withThumbs: Boolean = false): List<FaceRow> {
        val out = ArrayList<FaceRow>()
        readableDatabase.rawQuery(
            "SELECT path, n, x, y, w, h, emb, eyes, smile, person, blocked" + (if (withThumbs) ", thumb" else "") + " FROM faces", null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    FaceRow(
                        c.getString(0), c.getInt(1), c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5),
                        uk.jj.torusgallery.core.FaceMath.unpack(c.getBlob(6)), c.getFloat(7), c.getFloat(8), c.getLong(9), c.getLong(10),
                        if (withThumbs) c.getBlob(11) else null,
                    )
                )
            }
        }
        return out
    }

    fun faceThumb(path: String, n: Int): ByteArray? =
        readableDatabase.rawQuery("SELECT thumb FROM faces WHERE path = ? AND n = ?", arrayOf(path, n.toString())).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getBlob(0) else null
        }

    fun scanned(): Map<String, Long> {
        val out = HashMap<String, Long>()
        readableDatabase.rawQuery("SELECT path, mtime FROM facescan", null).use { c -> while (c.moveToNext()) out[c.getString(0)] = c.getLong(1) }
        return out
    }

    /** Saves what one photo held: its faces replace any found there before. */
    /** A photo that could not be looked at: how many times it has been tried (kept as a minus number where its date would go), what was known before staying put. */
    fun faceTries(path: String, tries: Int) {
        val cv = ContentValues()
        cv.put("path", path); cv.put("mtime", -tries.toLong()); cv.put("count", 0)
        writableDatabase.insertWithOnConflict("facescan", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Tried enough: left alone until the photo itself changes. */
    fun faceGivenUp(path: String, mtime: Long) {
        val cv = ContentValues()
        cv.put("path", path); cv.put("mtime", mtime); cv.put("count", 0)
        writableDatabase.insertWithOnConflict("facescan", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Which faces in a photo have been said not to be someone: where each is, and who. */
    fun blockedIn(path: String): List<Pair<FloatArray, Long>> {
        val out = ArrayList<Pair<FloatArray, Long>>()
        readableDatabase.rawQuery("SELECT x, y, w, h, blocked FROM faces WHERE path = ? AND blocked <> 0", arrayOf(path)).use { c ->
            while (c.moveToNext()) out.add(floatArrayOf(c.getFloat(0), c.getFloat(1), c.getFloat(2), c.getFloat(3)) to c.getLong(4))
        }
        return out
    }

    fun forgetSpot(path: String) { writableDatabase.delete("spots", "path = ?", arrayOf(path)) }

    fun saveFaces(path: String, mtime: Long, rows: List<FaceRow>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("faces", "path = ?", arrayOf(path))
            for (r in rows) {
                val cv = ContentValues()
                cv.put("path", r.path); cv.put("n", r.n)
                cv.put("x", r.x); cv.put("y", r.y); cv.put("w", r.w); cv.put("h", r.h)
                cv.put("emb", uk.jj.torusgallery.core.FaceMath.pack(r.emb))
                cv.put("eyes", r.eyes); cv.put("smile", r.smile)
                cv.put("person", r.person); cv.put("blocked", r.blocked)
                if (r.thumb != null) cv.put("thumb", r.thumb)
                db.insertWithOnConflict("faces", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val cv = ContentValues()
            cv.put("path", path); cv.put("mtime", mtime); cv.put("count", rows.size)
            db.insertWithOnConflict("facescan", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setFacePerson(path: String, n: Int, person: Long, blocked: Long? = null) {
        val cv = ContentValues()
        cv.put("person", person)
        if (blocked != null) cv.put("blocked", blocked)
        writableDatabase.update("faces", cv, "path = ? AND n = ?", arrayOf(path, n.toString()))
    }

    fun movePeople(from: Long, to: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE faces SET person = ? WHERE person = ?", arrayOf<Any>(to, from))
            // "Not this person" said about one of them now holds for the two as one.
            db.execSQL("UPDATE faces SET blocked = ? WHERE blocked = ? AND person <> ?", arrayOf<Any>(to, from, to))
            db.delete("people", "id = ?", arrayOf(from.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun people(): List<PersonRow> {
        val out = ArrayList<PersonRow>()
        readableDatabase.rawQuery("SELECT id, name, hidden, cover FROM people", null).use { c ->
            while (c.moveToNext()) out.add(PersonRow(c.getLong(0), c.getString(1), c.getInt(2) != 0, c.getString(3)))
        }
        return out
    }

    fun newPerson(): Long {
        val cv = ContentValues()
        cv.put("name", "")
        return writableDatabase.insert("people", null, cv)
    }

    fun updatePerson(id: Long, name: String? = null, hidden: Boolean? = null, cover: String? = null) {
        val cv = ContentValues()
        if (name != null) cv.put("name", name)
        if (hidden != null) cv.put("hidden", if (hidden) 1 else 0)
        if (cover != null) cv.put("cover", cover)
        if (cv.size() > 0) writableDatabase.update("people", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deletePeopleWithoutFaces() {
        writableDatabase.execSQL("DELETE FROM people WHERE name = '' AND id NOT IN (SELECT DISTINCT person FROM faces)")
    }

    fun forgetAllFaces() {
        val db = writableDatabase
        db.delete("faces", null, null)
        db.delete("facescan", null, null)
        db.delete("people", null, null)
    }

    /** Added in version 1.2: where each photo was taken. A row with no latitude means "looked, and it does not say". */
    private fun createV3(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS spots (path TEXT PRIMARY KEY, size INTEGER NOT NULL, mtime INTEGER NOT NULL, " +
                "lat REAL, lon REAL)"
        )
    }

    fun spots(): Map<String, Spot> {
        val out = HashMap<String, Spot>()
        readableDatabase.rawQuery("SELECT path, size, mtime, lat, lon FROM spots", null).use { c ->
            while (c.moveToNext()) {
                val none = c.isNull(3) || c.isNull(4)
                out[c.getString(0)] = Spot(c.getLong(1), c.getLong(2), if (none) Double.NaN else c.getDouble(3), if (none) Double.NaN else c.getDouble(4))
            }
        }
        return out
    }

    fun saveSpots(batch: Map<String, Spot>) {
        if (batch.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((path, v) in batch) {
                val cv = ContentValues()
                cv.put("path", path)
                cv.put("size", v.size)
                cv.put("mtime", v.mtime)
                if (v.located) {
                    cv.put("lat", v.lat)
                    cv.put("lon", v.lon)
                } else {
                    cv.putNull("lat")
                    cv.putNull("lon")
                }
                db.insertWithOnConflict("spots", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Added in version 1.1: tags, notes and stars; and what looking at each picture found. */
    private fun createV2(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS meta (path TEXT PRIMARY KEY, tags TEXT NOT NULL, note TEXT NOT NULL, " +
                "rating INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS seen (path TEXT PRIMARY KEY, size INTEGER NOT NULL, mtime INTEGER NOT NULL, " +
                "text TEXT NOT NULL, labels TEXT NOT NULL, hash INTEGER NOT NULL, sharp REAL NOT NULL, flags INTEGER NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createV2(db)
        if (oldVersion < 3) createV3(db)
        if (oldVersion < 4) createV4(db)
        // The look inside a file is stricter now (satellite times, comments, previews), so what older versions made of each is thrown away and done again.
        if (oldVersion < 5) db.execSQL("DELETE FROM verdicts")
    }

    // ---------- Tags, notes and stars ----------

    fun metas(): Map<String, PhotoMeta> {
        val out = HashMap<String, PhotoMeta>()
        readableDatabase.rawQuery("SELECT path, tags, note, rating FROM meta WHERE rating >= 0", null).use { c ->
            while (c.moveToNext()) {
                val tags = c.getString(1).split('\n').filter { it.isNotEmpty() }
                out[c.getString(0)] = PhotoMeta(tags, c.getString(2), c.getInt(3))
            }
        }
        return out
    }

    /** A row that says "taken off on purpose": a rating below nothing, which no real one has. */
    fun setMetaCleared(path: String) {
        val cv = ContentValues()
        cv.put("path", path); cv.put("tags", ""); cv.put("note", ""); cv.put("rating", -1)
        writableDatabase.insertWithOnConflict("meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun clearedMetas(): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery("SELECT path FROM meta WHERE rating < 0", null).use { c -> while (c.moveToNext()) out.add(c.getString(0)) }
        return out
    }

    fun setMeta(path: String, m: PhotoMeta) {
        if (m.isEmpty) {
            writableDatabase.delete("meta", "path = ?", arrayOf(path))
            return
        }
        val cv = ContentValues()
        cv.put("path", path)
        cv.put("tags", m.tags.joinToString("\n"))
        cv.put("note", m.note)
        cv.put("rating", m.rating)
        writableDatabase.insertWithOnConflict("meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---------- What looking at each picture found ----------

    fun seen(): Map<String, Seen> {
        val out = HashMap<String, Seen>()
        readableDatabase.rawQuery("SELECT path, size, mtime, text, labels, hash, sharp, flags FROM seen", null).use { c ->
            while (c.moveToNext()) {
                out[c.getString(0)] = Seen(c.getLong(1), c.getLong(2), c.getString(3), c.getString(4), c.getLong(5), c.getFloat(6), c.getInt(7))
            }
        }
        return out
    }

    fun saveSeen(batch: Map<String, Seen>) {
        if (batch.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((path, v) in batch) {
                val cv = ContentValues()
                cv.put("path", path)
                cv.put("size", v.size)
                cv.put("mtime", v.mtime)
                cv.put("text", v.text)
                cv.put("labels", v.labels)
                cv.put("hash", v.hash)
                cv.put("sharp", v.sharpness)
                cv.put("flags", v.flags)
                db.insertWithOnConflict("seen", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Forgets the words and things found in every picture (when "Search inside photos" is switched off). */
    fun clearSeenText() {
        writableDatabase.execSQL("UPDATE seen SET text = '', labels = '', flags = 0")
    }

    /** Everything known about a file that has gone for good. */
    fun forget(path: String) {
        val db = writableDatabase
        for (table in TABLES) db.delete(table, "path = ?", arrayOf(path))
    }

    // ---------- What each file holds ----------

    fun verdicts(): Map<String, Verdict> {
        val out = HashMap<String, Verdict>()
        readableDatabase.rawQuery("SELECT path, size, mtime, flags, cats FROM verdicts", null).use { c ->
            while (c.moveToNext()) {
                val flags = c.getInt(3)
                out[c.getString(0)] = Verdict(c.getLong(1), c.getLong(2), flags and 1 != 0, flags and 2 != 0, c.getInt(4))
            }
        }
        return out
    }

    fun saveVerdicts(batch: Map<String, Verdict>) {
        if (batch.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((path, v) in batch) {
                val cv = ContentValues()
                cv.put("path", path)
                cv.put("size", v.size)
                cv.put("mtime", v.mtime)
                cv.put("flags", (if (v.supported) 1 else 0) or (if (v.complete) 2 else 0))
                cv.put("cats", v.cats)
                db.insertWithOnConflict("verdicts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun forgetVerdicts(paths: Collection<String>) {
        if (paths.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (p in paths) db.delete("verdicts", "path = ?", arrayOf(p))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- Favourites ----------

    fun favs(): Set<String> {
        val out = HashSet<String>()
        readableDatabase.rawQuery("SELECT path FROM favs", null).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    fun setFav(path: String, on: Boolean) {
        if (on) {
            val cv = ContentValues()
            cv.put("path", path)
            cv.put("added", System.currentTimeMillis())
            writableDatabase.insertWithOnConflict("favs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } else {
            writableDatabase.delete("favs", "path = ?", arrayOf(path))
        }
    }

    // ---------- Keeping up with files that move ----------

    /** A photo was moved or renamed: what is known about it follows it. */
    /** Whether anything at all is written down about this path. */
    fun knows(path: String): Boolean = TABLES.any { t ->
        readableDatabase.rawQuery("SELECT 1 FROM $t WHERE path = ? LIMIT 1", arrayOf(path)).use { it.moveToFirst() }
    }

    fun pathChanged(old: String, new: String) {
        if (old == new) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (table in TABLES) {
                db.delete(table, "path = ?", arrayOf(new))
                db.execSQL("UPDATE $table SET path = ? WHERE path = ?", arrayOf(new, old))
            }
            // A person's chosen picture is written as "path#number": it follows too. (length() in the database counts an emoji as one, unlike Kotlin.)
            db.execSQL(
                "UPDATE people SET cover = ?1 || substr(cover, length(?2) + 1) WHERE substr(cover, 1, length(?2) + 1) = ?2 || '#' AND instr(substr(cover, length(?2) + 2), '/') = 0",
                arrayOf(new, old),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** A whole folder was renamed or moved. */
    fun prefixChanged(oldDir: String, newDir: String) {
        if (oldDir == newDir) return
        val db = writableDatabase
        val from = "$oldDir/"
        val to = "$newDir/"
        db.beginTransaction()
        try {
            // Lengths are measured by the database itself: it counts an emoji as one letter where Kotlin counts two.
            for (table in TABLES) {
                db.execSQL("UPDATE OR REPLACE $table SET path = ?1 || substr(path, length(?2) + 1) WHERE substr(path, 1, length(?2)) = ?2", arrayOf(to, from))
            }
            db.execSQL("UPDATE bin SET original_path = ?1 || substr(original_path, length(?2) + 1) WHERE substr(original_path, 1, length(?2)) = ?2", arrayOf(to, from))
            db.execSQL("UPDATE people SET cover = ?1 || substr(cover, length(?2) + 1) WHERE substr(cover, 1, length(?2)) = ?2", arrayOf(to, from))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- Bin ----------

    fun binAdd(binPath: String, originalPath: String): BinEntry {
        val now = System.currentTimeMillis()
        val cv = ContentValues()
        cv.put("bin_path", binPath)
        cv.put("original_path", originalPath)
        cv.put("deleted_at", now)
        val id = writableDatabase.insert("bin", null, cv)
        return BinEntry(id, binPath, originalPath, now)
    }

    fun binList(): List<BinEntry> {
        val out = ArrayList<BinEntry>()
        readableDatabase.rawQuery(
            "SELECT id, bin_path, original_path, deleted_at FROM bin ORDER BY deleted_at DESC, id DESC", null
        ).use { c ->
            while (c.moveToNext()) out.add(BinEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)))
        }
        return out
    }

    fun binHas(binPath: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM bin WHERE bin_path = ?", arrayOf(binPath)).use { it.moveToFirst() }

    fun binRemove(id: Long) {
        writableDatabase.delete("bin", "id = ?", arrayOf(id.toString()))
    }

    companion object {
        /** Every table keyed by a photo's path; all of them follow a photo when it moves. */
        private val TABLES = arrayOf("verdicts", "favs", "meta", "seen", "spots", "faces", "facescan")

        @Volatile private var instance: Db? = null
        fun get(ctx: Context): Db =
            instance ?: synchronized(this) {
                instance ?: Db(ctx.applicationContext).also { instance = it }
            }
    }
}
