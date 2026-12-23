// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import uk.jj.torusgallery.core.Media
import uk.jj.torusgallery.core.Policy
import uk.jj.torusgallery.core.Report
import java.io.File

/**
 * Decides which photos earn the "Safe" pill. Every file is opened and read;
 * nothing is taken on trust. The answer is remembered against the file's size
 * and date, so a photo that is changed later is read again.
 */
object Scanner {
    /** Path -> what was found. Screens that read this redraw when it changes. */
    val verdicts = mutableStateMapOf<String, Verdict>()

    /** Goes up each time something new has been read, for screens that list photos by what is in them. */
    var rev by androidx.compose.runtime.mutableIntStateOf(0); private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var loaded = false

    private suspend fun ensureLoaded(ctx: Context) {
        if (loaded) return
        val all = withContext(Dispatchers.IO) { Db.get(ctx).verdicts() }
        withContext(Dispatchers.Main) {
            if (!loaded) {
                verdicts.putAll(all)
                rev++
                loaded = true
            }
        }
    }

    private fun fresh(v: Verdict?, m: MediaItem, p: Policy): Boolean {
        if (v == null || v.size != m.size || v.mtime != m.mtime) return false
        // A look that stopped early is only good while the file is still plainly not clean.
        return v.complete || !v.supported || !p.permits(v.cats)
    }

    /** True: safe. False: not safe. Null: not read yet. */
    fun isSafe(m: MediaItem, p: Policy): Boolean? {
        val v = verdicts[m.file.path] ?: return null
        if (v.size != m.size || v.mtime != m.mtime) return null
        if (!v.supported) return false
        if (!p.permits(v.cats)) return false
        return if (v.complete) true else null
    }

    /** The kinds of information the file was found to hold (see Cat), or 0 when it has not been read yet. */
    fun catsOf(m: MediaItem): Int {
        val v = verdicts[m.file.path] ?: return 0
        return if (v.size == m.size && v.mtime == m.mtime) v.cats else 0
    }

    /** A file was moved or renamed without being changed: what is known about it follows it. */
    fun moved(old: String, new: String) {
        val v = verdicts.remove(old) ?: return
        verdicts[new] = v
    }

    /** Reads, in the background, every file in [items] not yet read. Newest first. */
    fun request(ctx: Context, items: List<MediaItem>) {
        val app = ctx.applicationContext
        val policy = Prefs.policy
        job?.cancel()
        job = scope.launch {
            ensureLoaded(app)
            val snapshot = withContext(Dispatchers.Main) { HashMap(verdicts) }
            val todo = items.filter { !fresh(snapshot[it.file.path], it, policy) }
            if (todo.isEmpty()) return@launch
            val batch = HashMap<String, Verdict>()
            var last = System.currentTimeMillis()
            var stuck = false
            suspend fun flush() {
                if (batch.isEmpty()) return
                val copy = HashMap(batch)
                batch.clear()
                // The phone cannot save (full, most likely): what was found still counts for now, and is looked for again another time.
                try { Db.get(app).saveVerdicts(copy) } catch (e: android.database.SQLException) { stuck = true }
                withContext(Dispatchers.Main) { verdicts.putAll(copy); rev++ }
            }
            try {
                for (m in todo) {
                    ensureActive()
                    if (stuck) break
                    val r = Media.inspect(m.file, policy)
                    // Keyed to the size and date the list gave, so the two always agree.
                    batch[m.file.path] = Verdict(m.size, m.mtime, r.supported, r.complete, r.cats)
                    val now = System.currentTimeMillis()
                    if (batch.size >= 40 || now - last > 350) {
                        flush()
                        last = now
                    }
                }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) { flush() }
            }
        }
    }

    /** Records what a file was just found to hold (straight after cleaning it). */
    fun put(ctx: Context, file: File, r: Report) {
        val v = Verdict(file.length(), file.lastModified() / 1000, r.supported, r.complete, r.cats)
        val path = file.path
        scope.launch {
            ensureLoaded(ctx.applicationContext)
            try { Db.get(ctx.applicationContext).saveVerdicts(mapOf(path to v)) } catch (_: android.database.SQLException) {}
            withContext(Dispatchers.Main) { verdicts[path] = v; rev++ }
        }
    }

    fun forget(ctx: Context, paths: Collection<String>) {
        if (paths.isEmpty()) return
        scope.launch {
            try { Db.get(ctx.applicationContext).forgetVerdicts(paths) } catch (_: android.database.SQLException) {}
            withContext(Dispatchers.Main) { for (p in paths) verdicts.remove(p); rev++ }
        }
    }
}
