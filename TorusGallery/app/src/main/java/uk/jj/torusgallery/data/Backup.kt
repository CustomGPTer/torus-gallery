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

    class Summary(val made: String, val version: String, val favourites: Int, val tagged: Int, val settings: Int)

    class Restored(val favourites: Int, val tagged: Int, val missing: Int, val settings: Int)

    /** The backup as text. */
    fun build(): String {
        val o = JSONObject()
        o.put("app", "Torus Gallery")
        o.put("format", 1)
        o.put("version", BuildConfig.VERSION_NAME)
        o.put("made", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.UK).format(Date()))
        o.put("favourites", JSONArray(Favs.all().sorted()))
        val meta = JSONArray()
        for ((path, m) in Meta.all().toSortedMap()) {
            if (m.isEmpty) continue
            meta.put(JSONObject().put("path", path).put("tags", JSONArray(m.tags)).put("note", m.note).put("rating", m.rating))
        }
        o.put("meta", meta)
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
        val o = parse(text) ?: return null
        return Summary(
            o.optString("made"), o.optString("version"),
            o.optJSONArray("favourites")?.length() ?: 0, o.optJSONArray("meta")?.length() ?: 0, o.optJSONArray("settings")?.length() ?: 0,
        )
    }

    /**
     * Puts a backup's contents in place. A photo is matched by where it was;
     * if it is no longer there but exactly one photo on the phone has the
     * same file name, that one is taken to be it. Photos that cannot be found
     * are counted and skipped. Tags are written into JPEG files as usual.
     */
    fun restore(ctx: Context, text: String, library: List<MediaItem>, withSettings: Boolean): Restored? {
        val o = parse(text) ?: return null
        val have = library.associateBy { it.path }
        val byName = library.groupBy { it.name }
        fun find(path: String): MediaItem? = have[path] ?: byName[path.substringAfterLast('/')]?.singleOrNull()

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
                Meta.save(ctx, listOf(m.file)) { now ->
                    PhotoMeta(
                        (now.tags + saved.tags.filter { t -> now.tags.none { it.equals(t, ignoreCase = true) } }),
                        now.note.ifBlank { saved.note },
                        if (now.rating > 0) now.rating else saved.rating,
                    )
                }
                tagged++
            }
        }
        val settings = if (withSettings) o.optJSONArray("settings")?.let { Prefs.importAll(it) } ?: 0 else 0
        return Restored(favs.size, tagged, missing, settings)
    }
}
