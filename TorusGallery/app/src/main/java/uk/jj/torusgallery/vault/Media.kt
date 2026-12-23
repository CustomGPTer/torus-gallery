// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.vault

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import okio.Buffer
import okio.buffer
import okio.source
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.MediaItem
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/** Small preview pictures for the Private album's grid, made before a file goes in. */
object Thumbs {
    private const val EDGE = 480

    fun make(f: File, video: Boolean): ByteArray? = try {
        val bmp = if (video) ThumbnailUtils.createVideoThumbnail(f, Size(EDGE, EDGE), null)
        else ThumbnailUtils.createImageThumbnail(f, Size(EDGE, EDGE), null)
        jpeg(bmp)
    } catch (_: Throwable) {
        null
    }

    fun fromUri(cr: ContentResolver, uri: Uri): ByteArray? = try {
        jpeg(cr.loadThumbnail(uri, Size(EDGE, EDGE), null))
    } catch (_: Throwable) {
        null
    }

    private fun jpeg(b: Bitmap): ByteArray =
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray().also { b.recycle() }
}

/** What goes into the Private album from the gallery and from other apps' Share menus. */
object Intake {
    private val TYPES = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp",
        "gif" to "image/gif", "heic" to "image/heic", "heif" to "image/heif", "avif" to "image/avif",
        "dng" to "image/x-adobe-dng", "bmp" to "image/bmp",
        "mp4" to "video/mp4", "m4v" to "video/mp4", "3gp" to "video/3gpp", "webm" to "video/webm",
        "mkv" to "video/x-matroska", "mov" to "video/quicktime",
    )

    fun mimeOf(name: String): String = TYPES[name.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"

    /** A gallery file: moved in, and the original deleted once it is safely stored. */
    fun ofItem(m: MediaItem, removeOriginal: Boolean = true): Private.Incoming {
        val f = m.file
        return Private.Incoming(
            name = f.name, mime = mimeOf(f.name), video = m.isVideo,
            modified = f.lastModified(), taken = m.time,
            width = m.width, height = m.height, durationMs = m.duration,
            origPath = f.path,
            open = { FileInputStream(f) },
            thumb = { Private.thumbMaker(f, m.isVideo) },
            removeAfter = if (removeOriginal) f else null,
            stamp = { stampOf(f) },
        )
    }

    /** Which file is at this path right now: its number on the storage, its size and when it was last written. */
    fun stampOf(f: File): String? = try {
        val s = android.system.Os.stat(f.path)
        "${s.st_dev}:${s.st_ino}:${s.st_size}:${s.st_mtim.tv_sec}.${s.st_mtim.tv_nsec}"
    } catch (_: Throwable) {
        if (f.isFile) "${f.length()}:${f.lastModified()}" else null
    }

    /**
     * Something handed over by another app's Share menu. It is always copied, never moved: the app that sent it
     * decides what happens to its own, even when that is a file this app could reach. Asks the other app for
     * details, so it is never called on the main thread.
     */
    fun ofUri(ctx: Context, uri: Uri): Private.Incoming? {
        val cr = ctx.contentResolver
        val path = realPath(ctx, uri)
        if (path != null) {
            val f = File(path)
            if (f.isFile && (Naming.isPhoto(f.name) || Naming.isVideo(f.name))) return ofItem(MediaItem.of(f), removeOriginal = false)
        }
        var name = "Shared ${System.currentTimeMillis()}"
        try {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { name = it }
            }
        } catch (_: Exception) {
        }
        val type = cr.getType(uri) ?: mimeOf(name)
        if (!type.startsWith("image/") && !type.startsWith("video/")) return null
        if (!name.contains('.')) name += when {
            type == "image/png" -> ".png"
            type.startsWith("image/") -> ".jpg"
            else -> ".mp4"
        }
        val now = System.currentTimeMillis()
        return Private.Incoming(
            name = Private.safeName(name, type), mime = type, video = type.startsWith("video/"),
            modified = now, taken = now, width = 0, height = 0, durationMs = 0, origPath = null,
            open = { cr.openInputStream(uri) ?: throw java.io.IOException("Could not read it") },
            thumb = { Thumbs.fromUri(cr, uri) },
            removeAfter = null,
        )
    }

    /** The file behind a photo-index address, when there is one. */
    private fun realPath(ctx: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        if (uri.authority != MediaStore.AUTHORITY) return null
        return try {
            ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}

/** The address Coil is given for a Private album picture: the small preview, or the photo itself. */
data class PrivatePic(val id: String, val full: Boolean, val generation: Int)

/** Hands Coil a Private album picture, decrypted on the fly. Nothing decrypted is written to storage. */
class PrivatePicFetcher(private val data: PrivatePic, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        if (data.generation != Private.generation || !Private.isOpen) throw IllegalStateException("Locked")
        val item = Private.item(data.id)
        return if (!data.full || item?.kind == Kind.VIDEO) {
            val bytes = Private.thumb(data.id) ?: throw IllegalStateException("No preview")
            SourceResult(ImageSource(Buffer().write(bytes), options.context), "image/jpeg", DataSource.MEMORY)
        } else {
            SourceResult(ImageSource(Private.openStream(data.id).source().buffer(), options.context), item?.mime, DataSource.DISK)
        }
    }

    class Factory : Fetcher.Factory<PrivatePic> {
        override fun create(data: PrivatePic, options: Options, imageLoader: ImageLoader): Fetcher = PrivatePicFetcher(data, options)
    }

    /** Keys include the opening number, and the memory is emptied on every lock. */
    class Key : Keyer<PrivatePic> {
        override fun key(data: PrivatePic, options: Options): String = "private:${data.generation}:${data.id}:${data.full}"
    }
}

/** Lets the video player read a Private album video, decrypting only the part being played. */
@UnstableApi
class PrivateDataSource(private val id: String) : BaseDataSource(false) {
    private var ch: SeekableByteChannel? = null
    private var uri: Uri? = null
    private var left = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val c = Private.openSeekable(id)
        c.position(dataSpec.position)
        ch = c
        val size = c.size()
        left = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else (size - dataSpec.position).coerceAtLeast(0)
        opened = true
        transferStarted(dataSpec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), left).toInt()
        val n = ch!!.read(ByteBuffer.wrap(buffer, offset, want))
        if (n < 0) return C.RESULT_END_OF_INPUT
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try { ch?.close() } catch (_: Exception) {}
        ch = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}
