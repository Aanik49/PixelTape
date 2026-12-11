package com.pixeltape.app

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import androidx.annotation.RequiresApi
import java.io.File

/**
 * Captures what the phone plays (apps, games, media) into an AAC file. MediaRecorder cannot take this
 * source, so audio is encoded here and merged into the screen video once recording stops.
 * Audio is dropped while [paused] so it stays in step with the paused video.
 */
@RequiresApi(29)
class DeviceAudioRecorder(private val projection: MediaProjection, val file: File) {
    @Volatile var paused = false
    @Volatile private var running = false
    @Volatile private var ok = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission") // RECORD_AUDIO is requested before recording starts.
    fun start() {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val rec = AudioRecord.Builder().setAudioPlaybackCaptureConfig(config).setAudioFormat(format)
            .setBufferSizeInBytes(CHUNK * 8).build()
        running = true
        thread = Thread { runCatching { encode(rec) } }.also { it.start() }
    }

    /** Finishes the file. Returns false when no audio was written. */
    fun stop(): Boolean {
        running = false
        thread?.join(5000)
        return ok
    }

    private fun encode(rec: AudioRecord) {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(
            MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK)
            },
            null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
        )
        codec.start()
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var muxing = false
        val info = MediaCodec.BufferInfo()
        val pcm = ByteArray(CHUNK)
        var samples = 0L
        var eosSent = false
        var done = false
        try {
            rec.startRecording()
            while (!done) {
                val stopping = !running
                val n = if (stopping) 0 else rec.read(pcm, 0, pcm.size)
                if (stopping && !eosSent) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        codec.queueInputBuffer(i, 0, 0, samples * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        eosSent = true
                    }
                } else if (!stopping && !paused && n > 0) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        codec.getInputBuffer(i)!!.apply { clear(); put(pcm, 0, n) }
                        codec.queueInputBuffer(i, 0, n, samples * 1_000_000 / RATE, 0)
                        samples += n / FRAME_BYTES
                    }
                }
                while (true) {
                    val o = codec.dequeueOutputBuffer(info, 0)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(codec.outputFormat); muxer.start(); muxing = true
                    } else if (o >= 0) {
                        val out = codec.getOutputBuffer(o)!!
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && muxing) {
                            muxer.writeSampleData(track, out, info)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                    } else break
                }
            }
            ok = muxing
        } finally {
            runCatching { rec.stop() }
            rec.release()
            runCatching { codec.stop() }
            codec.release()
            if (muxing) runCatching { muxer.stop() }
            muxer.release()
        }
    }

    private companion object {
        const val RATE = 44_100
        const val FRAME_BYTES = 4 // 16-bit stereo
        const val CHUNK = 4096
    }
}
