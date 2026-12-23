// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import uk.jj.torusgallery.core.Junk
import uk.jj.torusgallery.core.Naming
import java.io.File

/** One file that was moved, so the move can be undone. */
class Moved(val from: File, val to: File)

/**
 * Everything Torus Gallery does to files on the phone: moving, copying, renaming,
 * albums, and the 30-day bin. Photos stay ordinary files in ordinary folders;
 * Torus Gallery keeps no copies of its own.
 */
object Store {
    private const val HIDE_MARKER = ".nomedia"

    val storage: File get() = Environment.getExternalStorageDirectory()

    /** Torus Gallery's own hidden folder. Only the bin lives here. */
    val homeDir: File get() = File(storage, "Pictures/.TorusGallery")
    val binDir: File get() = File(homeDir, "bin")

    /** New albums are made here unless another place is picked. */
    val albumsRoot: File get() = File(storage, "Pictures")

    /** Where the camera saves. Only folders that exist are watched. */
    val cameraDirs: List<File>
        get() = listOf(File(storage, "DCIM/Camera"), File(storage, "DCIM/Expert RAW"))

    val cameraDir: File get() = File(storage, "DCIM/Camera")

    fun isSystemFolder(dir: String): Boolean = Junk.isSystemFolder(storage.path, dir)

    /** "Pictures/Holiday" - a folder's place on the phone, for showing to the user. */
    fun shortPath(dir: String): String = dir.removePrefix(storage.path).trim('/').ifEmpty { "Internal storage" }

    // ---------- Files ----------

    fun scan(ctx: Context, files: Collection<File>) {
        if (files.isEmpty()) return
        val app = ctx.applicationContext
        try {
            MediaScannerConnection.scanFile(app, files.map { it.absolutePath }.toTypedArray(), null) { _, _ ->
                Library.refresh(app)
            }
        } catch (_: Exception) {
        }
    }

    /** Every scratch file made here carries this and a number nobody else would use, so only our own are ever cleared away. */
    private val SCRATCH = Regex("^\\.torus-(making|old)-[0-9a-f]{12}-.+")

    private fun number(): String = "%012x".format(java.security.SecureRandom().nextLong() and 0xFFFFFFFFFFFFL)

    /** The hidden name a file has while it is being written, so no gallery ever shows it half-done. Different every time, so two jobs never share one. */
    fun tempName(name: String): String = ".torus-making-${number()}-$name"

    private val locks = Array(64) { Any() }

    /** One change at a time to any one photo: a second one waits for the first to finish. */
    fun <T> changing(file: File, job: () -> T): T = synchronized(locks[(file.path.hashCode() and 0x7fffffff) % locks.size], job)

    /** Moves a file. A straight rename when possible, otherwise copy, check, delete. */
    fun moveFile(src: File, dest: File): Boolean {
        if (!src.exists() || dest.exists()) return false
        dest.parentFile?.mkdirs()
        if (src.renameTo(dest)) return true
        return try {
            if (!copyFile(src, dest)) return false
            // A move is only a move once the old one has gone. If it will not go, the copy is taken away again.
            if (src.delete() || !src.exists()) true else {
                dest.delete()
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Copies a file, keeping its date. The copy appears only once it is complete. */
    private fun copyFile(src: File, dest: File): Boolean {
        val dir = dest.parentFile ?: return false
        dir.mkdirs()
        val tmp = File(dir, tempName(dest.name))
        return try {
            java.io.FileOutputStream(tmp).use { o ->
                src.inputStream().use { it.copyTo(o, 256 * 1024) }
                o.fd.sync()
            }
            if (dest.exists() || tmp.length() != src.length()) {
                tmp.delete()
                return false
            }
            tmp.setLastModified(src.lastModified())
            if (!tmp.renameTo(dest)) {
                tmp.delete()
                false
            } else true
        } catch (e: Exception) {
            tmp.delete()
            false
        }
    }

    /**
     * Puts a finished new version ([tmp], in the same folder) in place of
     * [file]. If it cannot be done the original is left where it was.
     */
    fun swapIn(tmp: File, file: File): Boolean {
        if (tmp.renameTo(file)) return true
        val bak = File(file.parentFile, ".torus-old-${number()}-" + file.name)
        if (!file.renameTo(bak)) return false
        if (!tmp.renameTo(file)) {
            bak.renameTo(file)
            return false
        }
        bak.delete()
        return true
    }

    private fun followed(ctx: Context, old: File, new: File) {
        try {
            Db.get(ctx).pathChanged(old.path, new.path)
        } catch (_: Exception) {
        }
        Favs.moved(old.path, new.path)
        Scanner.moved(old.path, new.path)
        Meta.moved(old.path, new.path)
        Places.moved(old.path, new.path)
        Indexer.moved(old.path, new.path)
        Faces.refreshSoon(ctx)
    }

    /** Moves photos into another album, keeping their names. Returns what moved, so it can be undone. */
    fun moveInto(ctx: Context, files: List<File>, dir: File): List<Moved> {
        dir.mkdirs()
        val done = ArrayList<Moved>()
        for (f in files) {
            if (f.parentFile == dir) continue
            val dest = File(dir, Naming.uniqueName(f.name) { File(dir, it).exists() })
            if (moveFile(f, dest)) {
                followed(ctx, f, dest)
                done.add(Moved(f, dest))
            }
        }
        announce(ctx, done.map { it.from }, done.map { it.to })
        return done
    }

    /** Puts moved photos back where they were. Returns how many went back. */
    fun moveBack(ctx: Context, moves: List<Moved>): Int = moveAllBack(ctx, moves).size

    /** The same, giving each move undone and where the photo ended up. Last first, so that a name one photo took from another is free again when it is needed. */
    fun moveAllBack(ctx: Context, moves: List<Moved>): List<Pair<Moved, File>> {
        val back = ArrayList<Pair<Moved, File>>()
        for (m in moves.asReversed()) {
            val dir = m.from.parentFile ?: continue
            val dest = if (m.from.exists()) File(dir, Naming.uniqueName(m.from.name) { File(dir, it).exists() }) else m.from
            if (moveFile(m.to, dest)) {
                followed(ctx, m.to, dest)
                back.add(m to dest)
            }
        }
        announce(ctx, back.map { it.first.to }, back.map { it.second })
        return back
    }

    /** What became of a photo put in the bin, kept with its bin entry: a new photo that takes its old name never gets its tags. */
    private fun binName(b: File, stamp: Long, i: Int, name: String): File {
        var n = i
        while (true) {
            val f = File(b, "${stamp}_${n}_$name")
            if (!f.exists()) return f
            n += 1000
        }
    }

    /** Copies photos into another album. Returns the copies. */
    fun copyInto(ctx: Context, files: List<File>, dir: File): List<File> {
        dir.mkdirs()
        val made = ArrayList<File>()
        for (f in files) {
            val dest = File(dir, Naming.uniqueName(f.name) { File(dir, it).exists() })
            if (copyFile(f, dest)) made.add(dest)
        }
        announce(ctx, emptyList(), made)
        return made
    }

    /** Gives a photo a new name. The ending (.jpg) always stays. Returns the renamed file, or why not. */
    fun rename(ctx: Context, file: File, rawName: String): Result<File> {
        val name = Naming.sanitizeFileName(rawName, file.name)
        if (name.isEmpty()) return Result.failure(Exception("Type a name for it."))
        if (name == file.name) return Result.success(file)
        val dir = file.parentFile ?: return Result.failure(Exception("That file cannot be renamed."))
        val dest = File(dir, name)
        // Phone storage treats "Photo.jpg" and "photo.JPG" as the same name, so the check does too.
        if (clash(dir, name, file)) return Result.failure(Exception("There is already a file called \"$name\" in this album."))
        if (!file.renameTo(dest)) return Result.failure(Exception("The phone would not rename that file."))
        followed(ctx, file, dest)
        announce(ctx, listOf(file), listOf(dest))
        return Result.success(dest)
    }

    /**
     * Gives a run of photos the same name with a number: "Site visit 001.jpg",
     * "Site visit 002.jpg"... in the order given. Each keeps its own ending.
     * Returns what was renamed, so it can be undone.
     */
    fun renameMany(
        ctx: Context, files: List<File>, rawBase: String,
        style: uk.jj.torusgallery.core.RenameStyle = uk.jj.torusgallery.core.RenameStyle.NUMBERED,
        takenOf: (File) -> Long = { it.lastModified() },
    ): List<Moved> {
        val base = Naming.sanitizeFolderName(rawBase)
        if (base.isEmpty() && style.needsName) return emptyList()
        val digits = maxOf(3, files.size.toString().length)
        val done = ArrayList<Moved>()
        var n = 1
        for (f in files) {
            val dir = f.parentFile ?: continue
            val ext = f.name.substringAfterLast('.', "")
            var dest: File
            // A number (or, by date and time, a second) already taken in this album is stepped over.
            var extra = 1
            while (true) {
                val stem = style.name(base, n, digits, takenOf(f))
                val name = (if (style.needsName || extra == 1) stem else "$stem $extra") + (if (ext.isEmpty()) "" else ".$ext")
                dest = File(dir, name)
                if (style.needsName) n++ else extra++
                if (!clash(dir, name, f)) break
            }
            if (dest.name == f.name) continue
            if (f.renameTo(dest)) {
                followed(ctx, f, dest)
                done.add(Moved(f, dest))
            }
        }
        announce(ctx, done.map { it.from }, done.map { it.to })
        return done
    }

    /**
     * Files that have left the gallery for the Private album: everything Torus Gallery knew about them
     * (favourite, tags, the words read in them, where they were taken) is forgotten, and the phone's
     * own index is told they are gone.
     */
    fun forgetGone(ctx: Context, files: List<File>) {
        if (files.isEmpty()) return
        val db = Db.get(ctx)
        for (f in files) db.forget(f.path)
        Faces.forget(ctx)
        val paths = files.map { it.path }
        runOnMain {
            Favs.forget(paths)
            Meta.forget(paths)
        }
        announce(ctx, files, emptyList())
    }

    /** Tells the screen and the phone's index what just changed. */
    private fun announce(ctx: Context, gone: List<File>, made: List<File>) {
        if (gone.isEmpty() && made.isEmpty()) return
        runOnMain {
            Library.noteGone(gone.map { it.path })
            Library.noteNew(made)
        }
        scan(ctx, gone + made)
    }

    private fun runOnMain(block: () -> Unit) {
        val main = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == main) block() else android.os.Handler(main).post(block)
    }

    // ---------- Albums ----------

    private fun clash(parent: File, name: String, except: File?): Boolean =
        (parent.listFiles() ?: emptyArray()).any { it.name.equals(name, ignoreCase = true) && it != except }

    /** Makes a new, empty album. [parent] is the folder it is made in. */
    fun createAlbum(parent: File, rawName: String): Result<File> {
        val name = Naming.sanitizeFolderName(rawName)
        if (name.isEmpty()) return Result.failure(Exception("Type a name for the album."))
        if (clash(parent, name, null)) return Result.failure(Exception("There is already a folder called \"$name\" there."))
        val d = File(parent, name)
        if (!d.mkdirs()) return Result.failure(Exception("The phone would not create that folder."))
        Prefs.setCreated(d.path, true)
        runOnMain { Library.refilter() }
        return Result.success(d)
    }

    fun renameAlbum(ctx: Context, dir: File, rawName: String): Result<File> {
        if (isSystemFolder(dir.path)) return Result.failure(Exception("The phone uses this folder itself, so it cannot be renamed."))
        val name = Naming.sanitizeFolderName(rawName)
        if (name.isEmpty()) return Result.failure(Exception("Type a name for the album."))
        if (name == dir.name) return Result.success(dir)
        val parent = dir.parentFile ?: return Result.failure(Exception("That album cannot be renamed."))
        if (clash(parent, name, dir)) return Result.failure(Exception("There is already a folder called \"$name\" there."))
        val before = mediaUnder(dir)
        val to = File(parent, name)
        if (!dir.renameTo(to)) return Result.failure(Exception("The phone would not rename that folder."))
        try {
            Db.get(ctx).prefixChanged(dir.path, to.path)
        } catch (_: Exception) {
        }
        Faces.refreshSoon(ctx)
        val after = mediaUnder(to)
        runOnMain {
            Favs.folderMoved(dir.path, to.path)
            Meta.folderMoved(dir.path, to.path)
            Places.folderMoved(dir.path, to.path)
            Indexer.folderMoved(dir.path, to.path)
            Prefs.folderMoved(dir.path, to.path)
            Library.noteGone(before.map { it.path })
            Library.noteNew(after)
        }
        scan(ctx, before + after)
        return Result.success(to)
    }

    /**
     * Removes an album: its photos go to the bin (and can be put back for 30
     * days), then the folder itself is removed if nothing else is left in it.
     * Folders inside it are not touched.
     */
    fun deleteAlbum(ctx: Context, dir: File, media: List<File> = albumFiles(dir)): List<BinEntry> {
        if (isSystemFolder(dir.path)) return emptyList()
        val binned = toBin(ctx, media)
        val left = dir.listFiles() ?: emptyArray()
        if (left.all { it.isFile && (it.name == HIDE_MARKER || SCRATCH.matches(it.name)) }) {
            left.forEach { it.delete() }
            dir.delete()
        }
        if (!dir.exists()) runOnMain { Prefs.folderGone(dir.path); Library.refilter() }
        return binned
    }

    /** The photos and videos really in an album's folder, whether or not Torus Gallery is showing them. */
    fun albumFiles(dir: File): List<File> =
        (dir.listFiles { f -> f.isFile && Naming.isMedia(f.name) } ?: emptyArray()).sortedBy { it.name }

    private fun mediaUnder(d: File): List<File> =
        d.walkTopDown().filter { it.isFile && Naming.isMedia(it.name) }.toList()

    /** Folders sitting directly inside [dir] that hold photos or are albums made here. */
    fun childAlbums(dir: String, albums: List<Album>): List<Album> =
        albums.filter { it.dir.startsWith("$dir/") && !it.dir.substring(dir.length + 1).contains('/') }

    // ---------- Filing shots from the camera ----------

    /**
     * Where a shot from the camera folder is filed, and under what name.
     * [pairNames] is kept for one session so a RAW file and its JPG, which
     * share a name in the camera folder, share the new name too.
     */
    fun filedDest(
        srcDir: String,
        name: String,
        mtime: Long,
        targetDir: String,
        pairNames: MutableMap<String, String>,
    ): File {
        val target = File(targetDir)
        target.mkdirs()
        if (Prefs.naming == Prefs.NAMING_ORIGINAL) {
            return File(target, Naming.uniqueName(name) { File(target, it).exists() })
        }
        val ext = Naming.ext(name)
        val key = "$srcDir|${Naming.base(name)}|$targetDir"
        var newBase = pairNames[key]
        if (newBase == null || File(target, "$newBase.$ext").exists()) {
            val prefix = Naming.filePrefix(Naming.leaf(targetDir))
            val stamp = Naming.stampFrom(name, mtime)
            do {
                newBase = Naming.filedBase(prefix, stamp, Prefs.nextSeq(targetDir))
            } while (File(target, "$newBase.$ext").exists())
            pairNames[key] = newBase!!
        }
        return File(target, "$newBase.$ext")
    }

    /** Shots left in the camera folder by a session the phone cut short. */
    fun strandedShots(from: Long, to: Long, includeVideo: Boolean): List<File> {
        val out = ArrayList<File>()
        for (d in cameraDirs) {
            val files = d.listFiles() ?: continue
            for (f in files) {
                if (!f.isFile || !Naming.isMedia(f.name, includeVideo)) continue
                val t = f.lastModified()
                if (t >= from - 2000 && t <= to) out.add(f)
            }
        }
        return out.sortedBy { it.lastModified() }
    }

    /** One shot left behind, the album it was meant for, and (when it had already been moved) where it is. */
    class Stranded(val file: File, val dir: String, val moved: File? = null)

    /** [unclean]: filed, but still holding details that should have been taken out. [left]: still in the camera folder. */
    class Filed(val done: Int, val unclean: List<File>, val left: List<Stranded>)

    fun fileStranded(ctx: Context, shots: List<File>, targetDir: String): Int = fileStranded(ctx, shots.map { Stranded(it, targetDir) }).done

    /** Finishes a cut-short session: files, stamps and cleans what it left behind, each shot into its own album. */
    fun fileStranded(ctx: Context, shots: List<Stranded>): Filed {
        val pairNames = HashMap<String, String>()
        val gone = ArrayList<File>()
        val made = ArrayList<File>()
        val unclean = ArrayList<File>()
        val left = ArrayList<Stranded>()
        var n = 0
        for (s in shots) {
            val f = s.file
            val before = s.moved
            if (before != null && !f.exists()) {
                // Moved just before the phone cut in: only the cleaning can be missing (stamping again would print the date twice).
                if (before.isFile && !cleaned(ctx, before, s.dir)) unclean.add(before)
                if (before.isFile) { made.add(before); n++ }
                continue
            }
            if (!f.exists()) continue
            val inPlace = f.parent == s.dir
            val dest = if (inPlace) f else filedDest(f.parent ?: "", f.name, f.lastModified(), s.dir, pairNames)
            if (inPlace || moveFile(f, dest)) {
                AutoStamp.apply(ctx, dest)
                if (!cleaned(ctx, dest, s.dir)) unclean.add(dest)
                if (!inPlace) gone.add(f)
                made.add(dest)
                n++
            } else left.add(s)
        }
        announce(ctx, gone, made)
        return Filed(n, unclean, left)
    }

    /** Takes the hidden details out of a filed shot if its album asks for that. False when it should have been cleaned and is not. */
    fun cleaned(ctx: Context, file: File, dir: String): Boolean {
        if (!Prefs.cleansInto(dir)) return true
        return try {
            val r = Work.inPlace(ctx, file)
            r.file != null && r.safe
        } catch (_: Throwable) {
            false
        }
    }

    // ---------- 30-day bin ----------

    const val BIN_DAYS = 30

    private fun ensureBin(): File {
        val b = binDir
        b.mkdirs()
        val marker = File(homeDir, HIDE_MARKER)
        if (!marker.exists()) try { marker.createNewFile() } catch (_: Exception) {}
        return b
    }

    /** Moves files to the bin. Returns what went in, so the delete can be undone. */
    fun toBin(ctx: Context, files: List<File>): List<BinEntry> {
        if (files.isEmpty()) return emptyList()
        val b = ensureBin()
        val db = Db.get(ctx)
        val gone = ArrayList<File>()
        val out = ArrayList<BinEntry>()
        val stamp = System.currentTimeMillis()
        for ((i, f) in files.withIndex()) {
            val dest = binName(b, stamp, i, f.name)
            // Written down first: if the phone stops part way, the bin still knows where the photo came from.
            val entry = try { db.binAdd(dest.absolutePath, f.absolutePath) } catch (_: Exception) { null }
            if (entry == null || entry.id <= 0) continue
            if (moveFile(f, dest)) {
                // Its tags and favourite go into the bin with it.
                followed(ctx, f, dest)
                out.add(entry)
                gone.add(f)
            } else {
                try { db.binRemove(entry.id) } catch (_: Exception) {}
            }
        }
        announce(ctx, gone, emptyList())
        return out
    }

    fun restore(ctx: Context, entries: List<BinEntry>): Int {
        val db = Db.get(ctx)
        val back = ArrayList<File>()
        for (e in entries) {
            val src = File(e.binPath)
            val orig = File(e.originalPath)
            val parent = orig.parentFile ?: continue
            parent.mkdirs()
            val dest = File(parent, Naming.uniqueName(orig.name) { File(parent, it).exists() })
            if (!moveFile(src, dest)) continue
            // Only what went into the bin with it comes back. A newer photo under the old name keeps its own tags.
            if (db.knows(src.path)) followed(ctx, src, dest)
            db.binRemove(e.id)
            back.add(dest)
        }
        announce(ctx, emptyList(), back)
        return back.size
    }

    /** Deletes one for good. False when the phone would not: it then stays in the bin's list, to be tried again. */
    fun deleteForever(ctx: Context, e: BinEntry): Boolean {
        val f = File(e.binPath)
        // Not there and the bin itself out of reach (storage not ready) is not the same as gone.
        if (!f.delete() && (f.exists() || !binDir.isDirectory)) return false
        val db = Db.get(ctx)
        db.binRemove(e.id)
        db.forget(e.binPath)
        runOnMain { Favs.forget(listOf(e.binPath)); Meta.forget(listOf(e.binPath)) }
        // From before tags went into the bin with a photo: forgotten too, unless another photo now has that name.
        if (!File(e.originalPath).exists()) db.forget(e.originalPath)
        return true
    }

    fun binBytes(ctx: Context): Long = Db.get(ctx).binList().sumOf { File(it.binPath).length() }

    /** Clears anything that has been in the bin longer than 30 days. */
    fun purgeBin(ctx: Context) {
        val cutoff = System.currentTimeMillis() - BIN_DAYS * 24L * 60 * 60 * 1000
        if (!binDir.isDirectory) return
        val db = Db.get(ctx)
        val known = HashSet<String>()
        for (e in db.binList()) {
            val f = File(e.binPath)
            known.add(f.name)
            if (!f.exists()) {
                if (db.knows(e.binPath) && File(e.originalPath).exists()) followed(ctx, f, File(e.originalPath))
                db.binRemove(e.id)
            } else if (e.deletedAt < cutoff) deleteForever(ctx, e)
        }
        // A photo in the bin's folder that the list does not know (an older version was stopped part way): back on the list, so it can be put back.
        for (f in binDir.listFiles().orEmpty()) {
            if (!f.isFile || f.name in known) continue
            val m = BIN_NAME.matchEntire(f.name) ?: continue
            // Asked again, because something may have been deleted since the list was read. (It goes on the list before the file is moved.)
            if (db.binHas(f.absolutePath)) continue
            db.binAdd(f.absolutePath, File(albumsRoot, "Put back/${m.groupValues[1]}").absolutePath)
        }
    }

    private val BIN_NAME = Regex("^\\d{12,14}_\\d+_(.+)$")

    /** Where zips and PDF reports are saved: Internal storage/Documents/Torus Gallery. */
    val exportDir: File get() = File(storage, "Documents/Torus Gallery")

    /** Clears out copies left in the app's own scratch space by sharing and by playing motion photos. */
    fun purgeScratch(ctx: Context) {
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        for (name in listOf("in", "share", "motion")) {
            File(ctx.cacheDir, name).listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
        }
    }
}
