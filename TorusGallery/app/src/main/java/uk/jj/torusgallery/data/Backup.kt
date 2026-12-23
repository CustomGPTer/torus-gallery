// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import uk.jj.torusgallery.BuildConfig
import uk.jj.torusgallery.core.Naming
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One file holding everything Torus Gallery knows that is not in the photos
 * themselves: favourites, tags, notes, stars, pinned and hidden albums, album
 * covers and settings. No photos are in it. It is plain text (JSON), so it
 * can be read by eye, and restoring it adds to what is there; nothing is
 * taken away.
 */
object Backup {
    const val PREFIX = "TorusGallery-backup"

    /** [byContents]: it says what each photo holds as well as what it is called, so a moved photo can be told from another with the same name. */
    class Summary(val made: String, val version: String, val favourites: Int, val tagged: Int, val settings: Int, val byContents: Boolean = false)

    /**
     * [unsure]: photos with the right name in another place that could not be shown to be the same one, so nothing was put on them.
     * [notInFile]: notes kept in Torus Gallery only, because they could not be written into the photo. [settings] is -1 when they were damaged.
     */
    class Restored(val favourites: Int, val tagged: Int, val missing: Int, val settings: Int, val unsure: Int = 0, val notInFile: Int = 0)

    /** A backup read and checked once, ready to be described and put in place. */
    class Loaded internal constructor(internal val o: JSONObject) {
        val summary: Summary = Summary(
            o.optString("made").take(40), o.optString("version").take(20),
            o.optJSONArray("favourites")?.length() ?: 0, o.optJSONArray("meta")?.length() ?: 0, o.optJSONArray("settings")?.length() ?: 0,
            o.optJSONObject("ids") != null,
        )
    }

    /** Far bigger than any real backup (a hundred thousand notes), and small enough to be safe to open. */
    const val MOST = 24L * 1024 * 1024

    class TooBig : Exception("That file is far too big to be a Torus Gallery backup.")

    /** Reads a backup, stopping as soon as it is clearly too big. Null when it is not one of ours. Not for the main thread. */
    fun open(inp: java.io.InputStream, most: Long = MOST): Loaded? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = inp.read(buf)
            if (n < 0) break
            if (Thread.interrupted()) throw InterruptedException()
            // The first thing in every backup is a brace: a film or a zip is turned away at once.
            if (out.size() == 0 && n > 0 && buf[0] != '{'.code.toByte()) return null
            if (out.size() + n > most) throw TooBig()
            out.write(buf, 0, n)
        }
        return parse(out.toString(Charsets.UTF_8.name()))?.let { Loaded(it) }
    }

    /**
     * What a photo holds, as a short code: its size and a fingerprint of its two ends. Tags written into a photo change it,
     * so this only ever proves that two are the same, never that they are not.
     */
    fun idOf(f: File): String? = try {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val len = f.length()
        java.io.RandomAccessFile(f, "r").use { r ->
            val a = ByteArray(minOf(len, 128L * 1024).toInt())
            r.readFully(a); md.update(a)
            r.seek(len - a.size); r.readFully(a); md.update(a)
        }
        "$len:" + md.digest().take(16).joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        null
    }

    /** The backup as text. */
    fun build(): String {
        val o = JSONObject()
        o.put("app", "Torus Gallery")
        o.put("format", 1)
        o.put("version", BuildConfig.VERSION_NAME)
        o.put("made", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.UK).format(Date()))
        // What is in the bin is left out: it is not on show, and may be gone tomorrow.
        val bin = Store.binDir.path + "/"
        val favs = Favs.all().filter { !it.startsWith(bin) }.sorted()
        o.put("favourites", JSONArray(favs))
        val ids = JSONObject()
        fun note(path: String) { if (!ids.has(path)) idOf(File(path))?.let { ids.put(path, it) } }
        favs.forEach { note(it) }
        val meta = JSONArray()
        for ((path, m) in Meta.all().toSortedMap()) {
            if (m.isEmpty || path.startsWith(bin)) continue
            note(path)
            meta.put(JSONObject().put("path", path).put("tags", JSONArray(m.tags)).put("note", m.note).put("rating", m.rating))
        }
        o.put("meta", meta)
        o.put("ids", ids)
        o.put("settings", Prefs.exportAll())
        return o.toString(1)
    }

    /** Writes a backup into Documents/Torus Gallery. Returns the file, or null if it could not be written. */
    fun save(ctx: Context): File? = try {
        val dir = Store.exportDir
        dir.mkdirs()
        val name = PREFIX + "-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.UK).format(Date()) + ".json"
        val out = File(dir, Naming.uniqueName(name) { File(dir, it).exists() })
        out.writeText(build())
        Store.scan(ctx, listOf(out))
        out
    } catch (e: Exception) {
        null
    }

    /** Backups lying in the usual places, newest first. */
    fun found(): List<File> {
        val dirs = listOf(Store.exportDir, File(Store.exportDir.parentFile?.parentFile, "Download"))
        return dirs.flatMap { d -> d.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(".json") }?.toList() ?: emptyList() }
            .sortedByDescending { it.lastModified() }
    }

    private fun parse(text: String): JSONObject? = try {
        val o = JSONObject(text)
        if (o.optString("app") == "Torus Gallery" && o.optInt("format") == 1) o else null
    } catch (e: Exception) {
        null
    }

    /** What a backup holds, or null if the text is not a Torus Gallery backup. */
    fun summary(text: String): Summary? {
        return Loaded(parse(text) ?: return null).summary
    }

    fun restore(ctx: Context, text: String, library: List<MediaItem>, withSettings: Boolean, byName: Boolean = false): Restored? =
        parse(text)?.let { restore(ctx, Loaded(it), library, withSettings, byName) }

    /**
     * Puts a backup's contents in place. A photo is matched by where it was. One no longer there is looked for by what it
     * holds. A photo that only shares its name is left alone and counted, unless [byName] says that is good enough (for a
     * backup from an older version, which has names and nothing else). Photos that cannot be found are counted and skipped.
     * Tags are written into JPEG files only when both this phone's switch and the backup's say so.
     */
    fun restore(ctx: Context, from: Loaded, library: List<MediaItem>, withSettings: Boolean, byName: Boolean = false): Restored? {
        val o = from.o
        val have = library.associateBy { it.path }
        val names = library.groupBy { it.name }
        val sizes = library.groupBy { it.size }
        val ids = o.optJSONObject("ids")
        var unsure = 0
        val known = HashMap<String, String?>()
        fun find(path: String): MediaItem? {
            have[path]?.let { return it }
            val alike = names[path.substringAfterLast('/')].orEmpty()
            val id = ids?.optString(path).orEmpty()
            if (id.isNotEmpty()) {
                val size = id.substringBefore(':').toLongOrNull()
                (alike.filter { it.size == size } + sizes[size].orEmpty()).distinct()
                    .firstOrNull { m -> known.getOrPut(m.path) { idOf(m.file) } == id }?.let { return it }
            }
            val only = alike.singleOrNull() ?: return null
            if (byName) return only
            unsure++
            return null
        }
        val list = o.optJSONArray("settings")
        val intoFiles = Prefs.writeMeta && Prefs.inBackup(list, "writeMeta") != false
        var notInFile = 0

        var missing = 0
        val favs = ArrayList<String>()
        o.optJSONArray("favourites")?.let { a ->
            for (i in 0 until a.length()) {
                val m = find(a.optString(i))
                if (m == null) missing++ else favs.add(m.path)
            }
        }
        if (favs.isNotEmpty()) Favs.set(ctx, favs, true)

        var tagged = 0
        o.optJSONArray("meta")?.let { a ->
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                val m = find(e.optString("path"))
                if (m == null) {
                    missing++
                    continue
                }
                val tags = e.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.optString(it) } } ?: emptyList()
                val saved = PhotoMeta(tags, e.optString("note"), e.optInt("rating"))
                // What is on the phone now is kept; the backup fills in what is missing.
                notInFile += Meta.save(ctx, listOf(m.file), intoFiles) { now ->
                    PhotoMeta(
                        (now.tags + saved.tags.filter { t -> now.tags.none { it.equals(t, ignoreCase = true) } }),
                        now.note.ifBlank { saved.note },
                        if (now.rating > 0) now.rating else saved.rating,
                    )
                }
                tagged++
            }
        }
        val settings = if (withSettings) list?.let { useSettings(ctx, it) } ?: 0 else 0
        return Restored(favs.size, tagged, missing - unsure, settings, unsure, notInFile)
    }

    /** Settings from a file do everything that switching them by hand would. */
    private fun useSettings(ctx: Context, list: JSONArray): Int {
        val read = Prefs.searchInside
        val faces = Prefs.faces
        val n = Prefs.importAll(list)
        if (n < 0) return n
        if (read && !Prefs.searchInside) Indexer.forgetText(ctx)
        if (faces != Prefs.faces) uk.jj.torusgallery.FaceJob.schedule(ctx)
        return n
    }
}
