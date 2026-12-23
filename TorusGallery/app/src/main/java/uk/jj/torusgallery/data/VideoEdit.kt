// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import uk.jj.torusgallery.core.Naming
import java.io.File
import java.nio.ByteBuffer

/**
 * Cutting a video shorter and taking its sound off. The pictures and sound
 * are copied across as they are, not made again, so it is quick and nothing
 * is lost in quality. Because of that a cut can only start on one of the
 * video's own "key" pictures, which come every second or so: the start may
 * land a moment earlier than asked.
 */
object VideoEdit {
    /**
     * Saves the part of [src] from [startMs] to [endMs] beside it, without
     * sound if [mute] is set. Returns the new file, or null if it could not
     * be done. The original is never changed.
     */
    /** Where a cut asked for at [startMs] will really begin: on the key picture at or before it. */
    fun realStart(src: File, startMs: Long): Long {
        if (startMs <= 0) return 0
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(src.path)
            for (i in 0 until ex.trackCount) if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                ex.selectTrack(i)
                ex.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                return (ex.sampleTime / 1000).coerceIn(0, startMs)
            }
            startMs
        } catch (_: Exception) {
            startMs
        } finally {
            try { ex.release() } catch (_: Exception) {}
        }
    }

    fun cut(src: File, startMs: Long, endMs: Long, mute: Boolean): File? {
        val dir = src.parentFile ?: return null
        val name = Naming.uniqueName(Naming.base(src.name) + (if (mute && startMs <= 0 && endMs <= 0) "_silent" else "_cut") + ".mp4") { File(dir, it).exists() }
        val dest = File(dir, name)
        val tmp = File(dir, Store.tempName(name))
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            extractor.setDataSource(src.path)
            tmp.delete()
            muxer = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val map = HashMap<Int, Int>()
            var biggest = 1 shl 20
            var pictures = false
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                val video = mime.startsWith("video/")
                val audio = mime.startsWith("audio/")
                if (!video && !(audio && !mute)) continue
                if (video) pictures = true
                extractor.selectTrack(i)
                map[i] = muxer.addTrack(f)
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) biggest = maxOf(biggest, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            if (map.isEmpty() || !pictures) return null
            // Which way up the video is held is a note in the file, not part of the pictures.
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(src.path)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()?.let { muxer.setOrientationHint(it) }
            } catch (_: Exception) {
            } finally {
                try { r.release() } catch (_: Exception) {}
            }
            val startUs = startMs.coerceAtLeast(0) * 1000
            val endUs = if (endMs > 0) endMs * 1000 else Long.MAX_VALUE
            if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            muxer.start()
            started = true
            val buf = ByteBuffer.allocate(biggest.coerceAtMost(32 shl 20))
            val info = MediaCodec.BufferInfo()
            var base = -1L
            var wrote = 0
            while (true) {
                val track = extractor.sampleTrackIndex
                if (track < 0) break
                val t = extractor.sampleTime
                if (t > endUs) break
                val out = map[track]
                if (out != null) {
                    info.offset = 0
                    info.size = extractor.readSampleData(buf, 0)
                    if (info.size < 0) break
                    if (base < 0) base = t
                    info.presentationTimeUs = (t - base).coerceAtLeast(0)
                    info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    muxer.writeSampleData(out, buf, info)
                    wrote++
                }
                if (!extractor.advance()) break
            }
            muxer.stop()
            started = false
            muxer.release()
            muxer = null
            if (wrote == 0 || tmp.length() == 0L) {
                tmp.delete()
                return null
            }
            tmp.setLastModified(src.lastModified() + 1000)
            if (!tmp.renameTo(dest)) {
                tmp.delete()
                return null
            }
            return dest
        } catch (e: Throwable) {
            tmp.delete()
            return null
        } finally {
            try { if (started) muxer?.stop() } catch (_: Throwable) {}
            try { muxer?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
    }
}
