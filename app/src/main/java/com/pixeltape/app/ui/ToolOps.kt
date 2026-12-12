@file:OptIn(UnstableApi::class)

package com.pixeltape.app.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.pixeltape.app.Recording
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** File work behind Trim, Compress, Merge and GIF Maker. Every result is a new file; originals stay untouched. */
object ToolOps {

    fun newName(prefix: String) = "PixelTape_${prefix}_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    /** Copies a finished file into Movies/PixelTape (or Pictures/PixelTape for a GIF) and deletes the source. */
    fun save(ctx: Context, displayName: String, mime: String, file: File): Boolean {
        val video = mime.startsWith("video/")
        val audio = mime.startsWith("audio/")
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, (if (video) "Movies/" else if (audio) "Music/" else "Pictures/") + com.pixeltape.app.Settings.folder(ctx))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(collection, values) ?: return false
        return try {
            ctx.contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
            ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            true
        } catch (e: Exception) {
            ctx.contentResolver.delete(uri, null, null)
            false
        } finally {
            file.delete()
        }
    }

    /**
     * Runs a Media3 export into a cache file and saves it as [displayName].mp4. [done] gets true on success.
     * Must be called on the main thread. Returns the transformer so the caller can cancel it.
     */
    fun export(
        ctx: Context,
        displayName: String,
        bitrate: Int? = null,
        start: (Transformer, String) -> Unit,
        done: (Boolean) -> Unit,
    ): Transformer {
        val out = File(ctx.cacheDir, "export.mp4").also { it.delete() }
        val builder = Transformer.Builder(ctx)
        if (bitrate != null) {
            builder.setEncoderFactory(
                DefaultEncoderFactory.Builder(ctx)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build()).build(),
            )
        }
        val t = builder.addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                Thread { val ok = save(ctx, "$displayName.mp4", "video/mp4", out); android.os.Handler(ctx.mainLooper).post { done(ok) } }.start()
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                android.util.Log.e("PixelTape", "export failed: ${exportException.errorCodeName}", exportException)
                out.delete()
                done(false)
            }
        }).build()
        start(t, out.absolutePath)
        return t
    }

    /** Re-encode at 480p and a low bitrate. */
    fun compress(ctx: Context, r: Recording, done: (Boolean) -> Unit): Transformer =
        export(ctx, newName("small"), bitrate = 1_200_000, start = { t, path ->
            val item = EditedMediaItem.Builder(MediaItem.fromUri(r.uri))
                .setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(480)))).build()
            t.start(item, path)
        }, done = done)

    /** Rotation, flip, speed, mute and colour in one pass. Speed changes video and audio together. */
    fun editVideo(
        ctx: Context, r: Recording, rotation: Float, flip: Boolean, speed: Float, mute: Boolean,
        brightness: Float, contrast: Float, done: (Boolean) -> Unit,
    ): Transformer = export(ctx, newName("edit"), start = { t, path ->
        val effects = buildList<androidx.media3.common.Effect> {
            if (rotation != 0f || flip) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(rotation).setScale(if (flip) -1f else 1f, 1f).build())
            if (brightness != 0f) add(Brightness(brightness))
            if (contrast != 0f) add(Contrast(contrast))
        }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(r.uri)).setRemoveAudio(mute).setEffects(Effects(emptyList(), effects))
        if (speed != 1f) item.setSpeed(object : androidx.media3.common.audio.SpeedProvider {
            override fun getSpeed(timeUs: Long) = speed
            override fun getNextSpeedChangeTimeUs(timeUs: Long) = androidx.media3.common.C.TIME_UNSET
        })
        t.start(item.build(), path)
    }, done = done)

    /** Joins clips in the given order into one video. */
    fun merge(ctx: Context, clips: List<Recording>, done: (Boolean) -> Unit): Transformer =
        export(ctx, newName("merged"), start = { t, path ->
            val items = clips.map { EditedMediaItem.Builder(MediaItem.fromUri(it.uri)).build() }
            // shortcut: a mix of clips with and without sound stalls the muxer on the test phone (forcing silence did not help),
            // so sound is kept only when every clip has it. Revisit with a newer Media3.
            val allAudio = clips.all { hasAudio(ctx, it.uri) }
            val sequence = if (allAudio) EditedMediaItemSequence.withAudioAndVideoFrom(items) else EditedMediaItemSequence.withVideoFrom(items)
            t.start(Composition.Builder(sequence).build(), path)
        }, done = done)

    /** Copies the first audio track of [r] into an .m4a file. Run off the main thread. */
    fun toAudio(ctx: Context, r: Recording): Boolean {
        val out = File(ctx.cacheDir, "audio_export.m4a").also { it.delete() }
        val ex = android.media.MediaExtractor()
        return try {
            ctx.contentResolver.openFileDescriptor(r.uri, "r")!!.use { ex.setDataSource(it.fileDescriptor) }
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)!!.startsWith("audio/") }
                ?: return false
            ex.selectTrack(track)
            val muxer = android.media.MediaMuxer(out.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val idx = muxer.addTrack(ex.getTrackFormat(track))
            muxer.start()
            val buf = java.nio.ByteBuffer.allocate(1 shl 20)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                info.set(0, n, ex.sampleTime, ex.sampleFlags)
                muxer.writeSampleData(idx, buf, info)
                ex.advance()
            }
            muxer.stop(); muxer.release()
            save(ctx, newName("audio") + ".m4a", "audio/mp4", out)
        } catch (e: Exception) {
            android.util.Log.e("PixelTape", "audio export failed", e)
            out.delete()
            false
        } finally {
            ex.release()
        }
    }

    private fun hasAudio(ctx: Context, uri: Uri): Boolean {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(ctx, uri)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        } catch (e: Exception) {
            false
        } finally {
            mmr.release()
        }
    }

    /** Samples the range at 10 fps, 320 px wide, and writes a looping GIF. Run off the main thread. */
    fun gif(ctx: Context, uri: Uri, startMs: Long, endMs: Long): Boolean {
        val mmr = MediaMetadataRetriever()
        val file = File(ctx.cacheDir, "clip.gif")
        return try {
            mmr.setDataSource(ctx, uri)
            val srcW = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
            val srcH = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
            val w = minOf(320, srcW) / 2 * 2
            val h = (srcH * w / srcW)
            file.outputStream().buffered().use { out ->
                val enc = GifEncoder(out, w, h, delayMs = 100)
                var t = startMs
                while (t < endMs) {
                    val frame = (if (Build.VERSION.SDK_INT >= 27) mmr.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST, w, h)
                    else mmr.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { Bitmap.createScaledBitmap(it, w, h, true) })
                    if (frame != null) enc.add(frame)
                    t += 100
                }
                enc.finish()
            }
            save(ctx, newName("gif") + ".gif", "image/gif", file)
        } catch (e: Exception) {
            file.delete()
            false
        } finally {
            mmr.release()
        }
    }
}

/** Minimal GIF89a writer: fixed 252-colour palette, no dithering, infinite loop. */
class GifEncoder(private val out: OutputStream, private val w: Int, private val h: Int, private val delayMs: Int) {
    private var wroteHeader = false

    private fun le(v: Int) { out.write(v and 255); out.write(v shr 8 and 255) }

    private fun header() {
        out.write("GIF89a".toByteArray())
        le(w); le(h)
        out.write(0xF7); out.write(0); out.write(0)
        for (i in 0 until 256) {
            if (i < 252) {
                val r = i / 42; val g = i / 6 % 7; val b = i % 6
                out.write(r * 51); out.write(g * 255 / 6); out.write(b * 51)
            } else { out.write(0); out.write(0); out.write(0) }
        }
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B) + "NETSCAPE2.0".toByteArray() + byteArrayOf(3, 1, 0, 0, 0))
        wroteHeader = true
    }

    fun add(frame: Bitmap) {
        if (!wroteHeader) header()
        val px = IntArray(w * h)
        Bitmap.createScaledBitmap(frame, w, h, true).getPixels(px, 0, w, 0, 0, w, h)
        val idx = ByteArray(px.size) {
            val c = px[it]
            val r = ((c shr 16 and 255) * 5 + 127) / 255
            val g = ((c shr 8 and 255) * 6 + 127) / 255
            val b = ((c and 255) * 5 + 127) / 255
            (r * 42 + g * 6 + b).toByte()
        }
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0)); le(delayMs / 10); out.write(0); out.write(0)
        out.write(0x2C); le(0); le(0); le(w); le(h); out.write(0)
        lzw(idx)
        out.write(0)
    }

    fun finish() { if (wroteHeader) out.write(0x3B) }

    private fun lzw(data: ByteArray) {
        out.write(8)
        val block = ByteArray(255)
        var blockLen = 0
        fun flushBlock() { if (blockLen > 0) { out.write(blockLen); out.write(block, 0, blockLen); blockLen = 0 } }
        var bits = 0; var bitCount = 0; var size = 9; var next = 258
        fun emit(code: Int, grow: Boolean = true) {
            bits = bits or (code shl bitCount); bitCount += size
            while (bitCount >= 8) {
                block[blockLen++] = (bits and 255).toByte()
                if (blockLen == 255) flushBlock()
                bits = bits ushr 8; bitCount -= 8
            }
            if (grow && next > (1 shl size) - 1 && size < 12) size++
        }
        val dict = HashMap<Int, Int>()
        emit(256, grow = false)
        var prefix = data[0].toInt() and 255
        for (i in 1 until data.size) {
            val c = data[i].toInt() and 255
            val key = (prefix shl 8) or c
            val hit = dict[key]
            if (hit != null) { prefix = hit; continue }
            emit(prefix)
            if (next < 4096) dict[key] = next++
            else { emit(256, grow = false); dict.clear(); next = 258; size = 9 }
            prefix = c
        }
        emit(prefix); emit(257, grow = false)
        if (bitCount > 0) { block[blockLen++] = (bits and 255).toByte() }
        flushBlock()
    }
}
