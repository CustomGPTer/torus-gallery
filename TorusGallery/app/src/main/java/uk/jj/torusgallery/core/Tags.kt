// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.util.Locale

/** Rules for tags and for matching a search. Pure Kotlin so it is unit tested. */
object Tags {
    private val SPACES = Regex("\\s+")

    /** Tidies one tag: no commas or line breaks, single spaces, at most 40 characters. */
    fun clean(raw: String): String {
        var s = raw.replace(',', ' ').replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        s = s.replace(SPACES, " ").trim().trimStart('#').trim()
        if (s.length > 40) s = s.substring(0, 40).trim()
        return s
    }

    /** "kitchen, before , " -> [kitchen, before] */
    fun parse(input: String): List<String> =
        input.split(',', '\n').map { clean(it) }.filter { it.isNotEmpty() }

    /**
     * Adds [more] to [current] without doubles, ignoring capitals. When a tag
     * already exists somewhere in the app ([known]) its spelling is used, so
     * "Kitchen" and "kitchen" never become two tags.
     */
    fun merge(current: List<String>, more: List<String>, known: Collection<String> = emptyList()): List<String> {
        val knownByKey = HashMap<String, String>()
        for (k in known) knownByKey.putIfAbsent(key(k), k)
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (t in current + more) {
            val c = clean(t)
            if (c.isEmpty()) continue
            val k = key(c)
            if (seen.add(k)) out.add(if (current.any { key(it) == k }) c else (knownByKey[k] ?: c))
        }
        return out
    }

    fun key(tag: String): String = tag.lowercase(Locale.ROOT)

    /** Words of a search, lower-cased. */
    fun terms(query: String): List<String> =
        query.lowercase(Locale.ROOT).split(SPACES).map { it.trim().trimStart('#') }.filter { it.isNotEmpty() }

    /**
     * True when every word of the search is found somewhere in the photo's
     * name, folder, tags or note.
     */
    fun matches(terms: List<String>, name: String, folder: String, tags: List<String>, note: String): Boolean {
        if (terms.isEmpty()) return true
        val hay = buildString {
            append(name.lowercase(Locale.ROOT)).append('\n')
            append(folder.lowercase(Locale.ROOT)).append('\n')
            for (t in tags) append(t.lowercase(Locale.ROOT)).append('\n')
            append(note.lowercase(Locale.ROOT))
        }
        return terms.all { hay.contains(it) }
    }

    /** One line of a CSV file. */
    fun csvLine(cells: List<String>): String =
        cells.joinToString(",") { c ->
            if (c.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + c.replace("\"", "\"\"") + "\"" else c
        }
}
