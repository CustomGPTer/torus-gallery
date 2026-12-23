// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.vault

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel
import java.security.MessageDigest

val J = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
enum class Kind { PHOTO, VIDEO }

/** One photo or video in the Private album. */
@Serializable
data class VItem(
    val id: String,
    val name: String,
    val mime: String,
    val size: Long,
    val kind: Kind,
    /** When it was moved in. */
    val added: Long,
    /** The file's own date, given back to it if it is moved out again. */
    val modified: Long,
    /** When it was taken, for the order of the grid. */
    val taken: Long = modified,
    /** Where it was in the gallery, so "Move back" can put it there again. */
    val origPath: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val favourite: Boolean = false,
    /** Set when it is in the Private album's own bin. Cleared after 30 days. */
    val deletedAt: Long? = null,
    val hasThumb: Boolean = false,
)

@Serializable
data class VaultIndex(
    val version: Int = 1,
    val items: List<VItem> = emptyList(),
    val sealPub: String? = null,
    val sealPriv: String? = null,
    val lastBackup: Long? = null,
)

class VaultFiles(val root: File) {
    val keys = File(root, "keys.json")
    val index = File(root, "index.bin")
    val indexBak = File(root, "index.bak")
    val indexTmp = File(root, "index.tmp")
    val blobs = File(root, "blobs")
    val thumbs = File(root, "thumbs")
    val intruder = File(root, "intruder")
    fun mkdirs() {
        root.mkdirs(); blobs.mkdirs(); thumbs.mkdirs(); intruder.mkdirs()
    }
    fun exists(): Boolean = keys.exists() || File(root, "keys.bak").exists()
}

/** Flushes to the storage chip before closing, so a finished write survives a sudden power cut. */
class SyncOnClose(private val fos: FileOutputStream) : FilterOutputStream(BufferedOutputStream(fos, 1 shl 16)) {
    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
    override fun close() {
        try {
            out.flush()
            try { fos.fd.sync() } catch (_: IOException) {}
        } finally {
            out.close()
        }
    }
}

class VaultStore(val files: VaultFiles, mk: ByteArray) {
    private val dataKey = Hkdf.derive(mk, "torusgallery/data/v1")
    private val sc = StreamCrypto(dataKey)
    private val _index = MutableStateFlow(VaultIndex())
    val index: StateFlow<VaultIndex> = _index
    private val lock = Any()

    /**
     * True when the newest list could not be read and the one before it was used. While it is, nothing is swept away:
     * files the older list does not mention may be the newest photos.
     */
    @Volatile var degraded = false
        private set

    @Volatile
    var closed = false
        private set

    private fun aadBlob(id: String) = "blob:$id".toByteArray()
    private fun aadThumb(id: String) = "thumb:$id".toByteArray()
    private val aadIndex = "index".toByteArray()

    fun load() {
        files.mkdirs()
        var primary = readIndex(files.index)
        // Stopped between putting the old list aside and naming the new one: the new one is complete and waiting.
        if (primary == null && !files.index.exists() && files.indexTmp.exists()) {
            primary = readIndex(files.indexTmp)
            if (primary != null) files.indexTmp.renameTo(files.index)
        }
        val loaded = primary ?: readIndex(files.indexBak)
        if (loaded == null && (files.index.exists() || files.indexBak.exists())) {
            throw IOException("The Private album's list could not be read. Nothing has been deleted.")
        }
        degraded = primary == null && loaded != null
        // An unreadable list is kept for a rescue, not written over.
        if (degraded && files.index.exists()) files.index.renameTo(File(files.root, "index.damaged-${System.currentTimeMillis()}"))
        _index.value = loaded ?: VaultIndex()
    }

    private fun readIndex(f: File): VaultIndex? {
        if (!f.exists()) return null
        return try {
            val bytes = sc.decryptFrom(BufferedInputStream(FileInputStream(f)), aadIndex).use { it.readBytes() }
            J.decodeFromString(VaultIndex.serializer(), String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    private fun persist(n: VaultIndex) {
        val bytes = J.encodeToString(VaultIndex.serializer(), n).toByteArray(Charsets.UTF_8)
        try {
            sc.encryptTo(SyncOnClose(FileOutputStream(files.indexTmp)), aadIndex).use { it.write(bytes) }
        } catch (e: IOException) {
            files.indexTmp.delete()
            throw e
        }
        val had = files.index.exists()
        if (had) {
            files.indexBak.delete()
            if (!files.index.renameTo(files.indexBak)) throw IOException("Could not save the album's list")
        }
        if (!files.indexTmp.renameTo(files.index)) {
            if (had) files.indexBak.renameTo(files.index)
            throw IOException("Could not save the album's list")
        }
    }

    fun update(f: (VaultIndex) -> VaultIndex): VaultIndex = synchronized(lock) {
        if (closed) throw IllegalStateException("Vault is locked")
        val n = f(_index.value)
        persist(n)
        _index.value = n
        n
    }

    /** A list encrypted for this album, for a backup file that leaves some items out. */
    fun sealList(n: VaultIndex): ByteArray = ByteArrayOutputStream().also { b ->
        sc.encryptTo(b, aadIndex).use { it.write(J.encodeToString(VaultIndex.serializer(), n).toByteArray(Charsets.UTF_8)) }
    }.toByteArray()

    /** Adds back stored files that the list does not mention. Used only after an older list had to be opened. Returns how many. */
    fun recoverOrphans(): Int {
        val known = _index.value.items.map { it.id }.toSet()
        val now = System.currentTimeMillis()
        val found = files.blobs.listFiles().orEmpty().filter { it.name !in known && ID.matches(it.name) }.mapNotNull { f ->
            try {
                var size = 0L
                val head = ByteArray(16)
                openBlob(f.name).use { inp ->
                    val buf = ByteArray(1 shl 18)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        if (size < 16) for (i in 0 until n) { val at = size + i; if (at >= 16) break; head[at.toInt()] = buf[i] }
                        size += n
                    }
                }
                val mime = sniff(head)
                val video = mime.startsWith("video/")
                VItem(id = f.name, name = Private.safeName("Recovered ${f.name.take(6)}", mime), mime = mime, size = size, kind = if (video) Kind.VIDEO else Kind.PHOTO,
                    added = now, modified = f.lastModified(), hasThumb = File(files.thumbs, f.name).exists())
            } catch (_: Exception) {
                null
            }
        }
        if (found.isNotEmpty()) update { it.copy(items = it.items + found) }
        return found.size
    }

    private fun sniff(h: ByteArray): String {
        fun at(i: Int, s: String) = String(h, i, s.length, Charsets.ISO_8859_1) == s
        return when {
            h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() -> "image/jpeg"
            at(1, "PNG") -> "image/png"
            at(0, "GIF8") -> "image/gif"
            at(0, "RIFF") && at(8, "WEBP") -> "image/webp"
            at(4, "ftyp") && (at(8, "heic") || at(8, "heix") || at(8, "mif1") || at(8, "msf1")) -> "image/heic"
            at(4, "ftyp") && (at(8, "avif") || at(8, "avis")) -> "image/avif"
            at(4, "ftyp") -> "video/mp4"
            h[0] == 0x1A.toByte() && h[1] == 0x45.toByte() -> "video/x-matroska"
            else -> "image/jpeg"
        }
    }

    /** Encrypts [input] into the vault, then reads it back and checks it matches before keeping it. Returns the plain size. */
    fun addBlob(id: String, input: InputStream, onProgress: (Long) -> Unit = {}): Long {
        if (closed) throw IllegalStateException("Vault is locked")
        val part = File(files.blobs, "$id.part")
        val md = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            sc.encryptTo(SyncOnClose(FileOutputStream(part)), aadBlob(id)).use { out ->
                val buf = ByteArray(1 shl 18)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    md.update(buf, 0, n)
                    out.write(buf, 0, n)
                    total += n
                    onProgress(total)
                }
            }
            val want = md.digest()
            val md2 = MessageDigest.getInstance("SHA-256")
            var back = 0L
            sc.decryptFrom(BufferedInputStream(FileInputStream(part), 1 shl 16), aadBlob(id)).use { inp ->
                val buf = ByteArray(1 shl 18)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    md2.update(buf, 0, n)
                    back += n
                }
            }
            if (back != total || !MessageDigest.isEqual(want, md2.digest())) throw IOException("Check after encrypting failed")
            if (!part.renameTo(File(files.blobs, id))) throw IOException("Could not store the file")
            return total
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    fun blobFile(id: String) = File(files.blobs, id)

    fun openBlob(id: String): InputStream {
        if (closed) throw IOException("Vault is locked")
        return sc.decryptFrom(BufferedInputStream(FileInputStream(blobFile(id)), 1 shl 16), aadBlob(id))
    }

    fun openSeekable(id: String): SeekableByteChannel {
        if (closed) throw IOException("Vault is locked")
        return sc.seekable(FileInputStream(blobFile(id)).channel, aadBlob(id))
    }

    fun writeThumb(id: String, bytes: ByteArray) {
        if (closed) return
        sc.encryptTo(FileOutputStream(File(files.thumbs, id)), aadThumb(id)).use { it.write(bytes) }
    }

    fun readThumb(id: String): ByteArray? {
        if (closed) return null
        val f = File(files.thumbs, id)
        if (!f.exists()) return null
        return try {
            sc.decryptFrom(BufferedInputStream(FileInputStream(f)), aadThumb(id)).use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
    }

    fun deleteBlob(id: String) {
        blobFile(id).delete()
        File(files.thumbs, id).delete()
    }

    /** Reads a stored file from start to end. True when every part decrypts and the size is right. */
    fun verifyBlob(item: VItem): Boolean = try {
        var n = 0L
        openBlob(item.id).use { inp ->
            val buf = ByteArray(1 shl 18)
            while (true) {
                val r = inp.read(buf)
                if (r < 0) break
                n += r
            }
        }
        n == item.size
    } catch (e: Exception) {
        false
    }

    /** Removes stored data that no entry points at (left by an interrupted import). Returns how many were removed. */
    fun removeOrphans(): Int {
        if (degraded) return 0
        val known = _index.value.items.map { it.id }.toSet()
        var n = 0
        files.blobs.listFiles()?.forEach { f ->
            val id = f.name.removeSuffix(".part")
            if (id !in known) { if (f.delete()) n++ }
        }
        files.thumbs.listFiles()?.forEach { f -> if (f.name !in known) f.delete() }
        return n
    }

    fun usedBytes(): Long = (files.blobs.listFiles()?.sumOf { it.length() } ?: 0L)

    fun close() {
        synchronized(lock) {
            closed = true
            dataKey.fill(0)
            _index.value = VaultIndex()
        }
    }
}

private val ID = Regex("^[0-9a-f]{32}$")

open class BadBackup(message: String) : Exception(message)
class WrongBackupPassword : BadBackup("Wrong password, or the backup file is damaged")

/**
 * One file holding the whole vault. Layout: magic, Argon2id settings and salt in the clear, then a single
 * AES-256-GCM stream keyed from the backup password that holds the main key and every stored file.
 */
object Backup {
    private val MAGIC = "TGPB1\n".toByteArray()
    private const val T_KEY = 1
    private const val T_FILE = 2
    private const val T_END = 9
    private val NAME_OK = Regex("^(index\\.bin|blobs/[0-9a-f]{32}|thumbs/[0-9a-f]{32})$")

    /** Writes the whole of [store], leaving out (and naming) anything that no longer opens. [whenMade] goes into the file as its backup date. */
    fun write(out: OutputStream, password: CharArray, mk: ByteArray, store: VaultStore, whenMade: Long, progress: (Long, Long) -> Unit = { _, _ -> }): Private.BackupResult {
        val files = store.files
        val list = store.index.value
        if (store.closed) throw IllegalStateException("Locked")
        // Each item is opened from start to end before it is trusted to the backup.
        val total = list.items.sumOf { it.size }.coerceAtLeast(1) * 2
        var done = 0L
        val good = ArrayList<VItem>()
        val left = ArrayList<String>()
        for (item in list.items) {
            val ok = store.verifyBlob(item)
            if (store.closed) throw IllegalStateException("Locked")
            if (ok) good.add(item) else left.add(item.name)
            done += item.size
            progress(done, total)
        }
        val salt = Rng.bytes(16)
        val (params, key) = Kdf.deriveAdaptive(password, salt)
        val header = ByteArrayOutputStream()
        DataOutputStream(header).use {
            it.write(MAGIC)
            it.writeInt(params.memKb); it.writeInt(params.iterations); it.writeInt(params.parallelism)
            it.write(salt)
        }
        val hb = header.toByteArray()
        out.write(hb)
        val parts = ArrayList<Pair<String, File>>()
        for (item in good) {
            parts.add("blobs/${item.id}" to store.blobFile(item.id))
            File(files.thumbs, item.id).takeIf { it.exists() }?.let { parts.add("thumbs/${item.id}" to it) }
        }
        val index = store.sealList(list.copy(items = good, lastBackup = whenMade))
        val enc = DataOutputStream(BufferedOutputStream(StreamCrypto(key).encryptTo(out, hb), 1 shl 16))
        key.fill(0)
        enc.writeByte(T_KEY); enc.writeInt(mk.size); enc.write(mk)
        enc.writeByte(T_FILE); enc.writeUTF("index.bin"); enc.writeLong(index.size.toLong()); enc.write(index)
        val buf = ByteArray(1 shl 18)
        for ((name, f) in parts) {
            if (!NAME_OK.matches(name)) continue
            if (store.closed) throw IllegalStateException("Locked")
            val len = f.length()
            enc.writeByte(T_FILE); enc.writeUTF(name); enc.writeLong(len)
            var togo = len
            FileInputStream(f).use { inp ->
                while (togo > 0) {
                    val n = inp.read(buf, 0, minOf(buf.size.toLong(), togo).toInt())
                    if (n < 0) throw IOException("A stored file changed while backing up")
                    enc.write(buf, 0, n)
                    togo -= n; done += n
                    progress(done.coerceAtMost(total), total)
                    if (store.closed) throw IllegalStateException("Locked")
                }
            }
        }
        enc.writeByte(T_END)
        enc.close()
        return Private.BackupResult(good.size, left)
    }

    /** Reads a finished backup from start to end: the password opens it, the right key is in it, and every item is there whole. */
    fun check(inp: InputStream, password: CharArray, mk: ByteArray, items: Int) {
        var blobs = 0
        val key = read(inp, password) { name, len, src ->
            if (name.startsWith("blobs/")) blobs++
            val buf = ByteArray(1 shl 18)
            var togo = len
            while (togo > 0) {
                val n = src.read(buf, 0, minOf(buf.size.toLong(), togo).toInt())
                if (n < 0) throw BadBackup("This backup is cut short")
                togo -= n
            }
        }
        val same = MessageDigest.isEqual(key, mk)
        key.fill(0)
        if (!same || blobs != items) throw BadBackup("The backup did not read back correctly")
    }

    /** Unpacks a backup into an empty vault folder and returns the main key. */
    fun restore(inp: InputStream, password: CharArray, target: VaultFiles, totalBytes: Long = 0, progress: (Long, Long) -> Unit = { _, _ -> }): ByteArray {
        target.mkdirs()
        var done = 0L
        val buf = ByteArray(1 shl 18)
        try {
            return read(inp, password) { name, len, src ->
                var left = len
                SyncOnClose(FileOutputStream(File(target.root, name))).use { o ->
                    while (left > 0) {
                        val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) throw BadBackup("This backup is cut short")
                        o.write(buf, 0, n)
                        left -= n; done += n
                        progress(done, totalBytes)
                    }
                }
            }
        } catch (e: BadBackup) {
            target.root.deleteRecursively()
            throw e
        } catch (e: IOException) {
            target.root.deleteRecursively()
            throw BadBackup("This backup is cut short or damaged, or the phone ran out of space")
        }
    }

    /** Walks through a backup, handing each stored file to [each], and returns the main key. */
    private fun read(inp: InputStream, password: CharArray, each: (String, Long, InputStream) -> Unit): ByteArray {
        val raw = DataInputStream(BufferedInputStream(inp, 1 shl 16))
        val magic = ByteArray(MAGIC.size)
        try { raw.readFully(magic) } catch (e: IOException) { throw BadBackup("This is not a Torus Gallery Private backup") }
        if (!magic.contentEquals(MAGIC)) throw BadBackup("This is not a Torus Gallery Private backup")
        val params = KdfParams(raw.readInt(), raw.readInt(), raw.readInt())
        if (params.memKb !in 8192..1048576 || params.iterations !in 1..64 || params.parallelism !in 1..16) throw BadBackup("This backup is damaged")
        val salt = ByteArray(16).also { raw.readFully(it) }
        val header = ByteArrayOutputStream()
        DataOutputStream(header).use {
            it.write(MAGIC); it.writeInt(params.memKb); it.writeInt(params.iterations); it.writeInt(params.parallelism); it.write(salt)
        }
        val key = Kdf.derive(password, salt, params)
        val dec = DataInputStream(BufferedInputStream(StreamCrypto(key).decryptFrom(raw, header.toByteArray()), 1 shl 16))
        key.fill(0)
        val first = try { dec.readUnsignedByte() } catch (e: IOException) { throw WrongBackupPassword() }
        if (first != T_KEY) throw BadBackup("This backup is damaged")
        val mkLen = dec.readInt()
        if (mkLen != 32) throw BadBackup("This backup is damaged")
        val mk = ByteArray(32).also { dec.readFully(it) }
        while (true) {
            val t = dec.readUnsignedByte()
            if (t == T_END) break
            if (t != T_FILE) throw BadBackup("This backup is damaged")
            val name = dec.readUTF()
            val len = dec.readLong()
            if (!NAME_OK.matches(name) || len < 0) throw BadBackup("This backup is damaged")
            each(name, len, dec)
        }
        return mk
    }
}
