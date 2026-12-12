package com.pixeltape.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.widget.Toast
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.pixeltape.app.RecorderState.Phase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecorderService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var pfd: ParcelFileDescriptor? = null
    private var outputUri: Uri? = null
    private var shotReader: ImageReader? = null
    private var recSurface: android.view.Surface? = null
    private var recSize = 0 to 0
    private var settings = Settings()
    private var countdownView: android.widget.TextView? = null
    private var startNowView: android.view.View? = null
    private var deviceAudio: DeviceAudioRecorder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_SCREENSHOT -> screenshot(intent)
            ACTION_START_NOW -> startNow()
            ACTION_LIVE_SHOT -> liveShot()
            ACTION_EXIT -> { stop(); startService(BallService.quitIntent(this)) } // stops recording and turns the ball off
            ACTION_STOP -> stop()
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        if (RecorderState.phase.value != Phase.IDLE) return
        // Options the intent does not carry (quality, orientation) come from the saved settings.
        settings = Settings.load(this).copy(
            // Device audio replaces the mic: MediaRecorder carries only one audio track.
            deviceAudio = Build.VERSION.SDK_INT >= 29 && intent.getBooleanExtra(EXTRA_DEVICE_AUDIO, false),
            mic = intent.getBooleanExtra(EXTRA_MIC, false) && !intent.getBooleanExtra(EXTRA_DEVICE_AUDIO, false),
            shortSide = intent.getIntExtra(EXTRA_SHORT_SIDE, 720),
            fps = intent.getIntExtra(EXTRA_FPS, 30),
            countdown = intent.getIntExtra(EXTRA_COUNTDOWN, 0),
        )
        // Android 14+ requires the foreground service to be running with the mediaProjection type
        // before getMediaProjection() is called.
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (settings.mic || settings.deviceAudio) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        ServiceCompat.startForeground(this, NOTIF_ID, notification(getString(R.string.notif_title), paused = false), type)

        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        if (data == null) return fail("Missing screen capture permission")

        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val mp = mpm.getMediaProjection(resultCode, data) ?: error("Screen capture was denied")
            projection = mp
            // Callback must be registered before createVirtualDisplay on Android 14+.
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stop() }
            }, null)
        } catch (e: Exception) {
            return fail(e.message ?: "Could not start recording")
        }

        RecorderState.setError(null)
        if (settings.countdown > 0) countdown(settings.countdown) else begin()
    }

    /** One-shot capture: a projection grabs a single frame, saves it as PNG, then everything is released. */
    private fun screenshot(intent: Intent) {
        if (RecorderState.phase.value != Phase.IDLE) return
        ServiceCompat.startForeground(
            this, NOTIF_ID, notification(getString(R.string.notif_shot), paused = false),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        RecorderState.setPhase(Phase.SHOT) // hides the floating ball
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        if (data == null) return fail("Missing screen capture permission")
        try {
            val mp = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(intent.getIntExtra(EXTRA_RESULT_CODE, 0), data) ?: error("Screen capture was denied")
            projection = mp
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stop() }
            }, null)
            val bounds = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
            val w = bounds.width()
            val h = bounds.height()
            val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            shotReader = reader
            display = mp.createVirtualDisplay(
                "PixelTapeShot", w, h, resources.configuration.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null,
            )
            // Give the consent dialog and our activity time to leave the screen.
            handler.postDelayed({ grabFrame(reader, w, h, 0) }, 900)
        } catch (e: Exception) {
            fail(e.message ?: "Could not take screenshot")
        }
    }

    private fun grabFrame(reader: ImageReader, w: Int, h: Int, attempt: Int) {
        val image = reader.acquireLatestImage()
        if (image == null) {
            if (attempt < 10) handler.postDelayed({ grabFrame(reader, w, h, attempt + 1) }, 200)
            else fail("Screenshot failed")
            return
        }
        try {
            saveImage(image, w, h)
            if (Settings.load(this).shotPopup) Toast.makeText(this, R.string.shot_saved, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            RecorderState.setError(e.message ?: "Screenshot failed")
        } finally {
            image.close()
        }
        finishShot()
    }

    private fun saveImage(image: android.media.Image, w: Int, h: Int) {
        val plane = image.planes[0]
        val rowPadding = plane.rowStride - plane.pixelStride * w
        val padded = Bitmap.createBitmap(w + rowPadding / plane.pixelStride, h, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        savePng(Bitmap.createBitmap(padded, 0, 0, w, h))
    }

    /**
     * Screenshot while recording, with no consent prompt and no toast or notification (they would land in the video).
     * The recording's own display is pointed at an ImageReader for a moment, then back at the encoder.
     * shortcut: the clip skips a few frames meanwhile and the PNG has the recording's resolution (720p by default).
     */
    private fun liveShot() {
        val phase = RecorderState.phase.value
        if ((phase != Phase.RECORDING && phase != Phase.PAUSED) || shotReader != null) return
        val d = display ?: return
        val back = recSurface ?: return
        val (w, h) = recSize
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        shotReader = reader
        d.surface = reader.surface
        // A still screen sends no new frame to the reader, so a 1px, almost transparent overlay is toggled to force one.
        val wm = getSystemService(WindowManager::class.java)
        val nudge = if (android.provider.Settings.canDrawOverlays(this)) android.view.View(this) else null
        nudge?.let {
            val lp = WindowManager.LayoutParams(
                1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.START }
            runCatching { wm.addView(it, lp) }
        }
        fun done() {
            nudge?.let { runCatching { wm.removeView(it) } }
            runCatching { d.surface = back }
            reader.close()
            if (shotReader === reader) shotReader = null
        }
        fun grab(attempt: Int) {
            if (shotReader !== reader) return // recording ended meanwhile
            nudge?.setBackgroundColor(if (attempt % 2 == 0) 0x01000000 else 0x02000000)
            val image = reader.acquireLatestImage()
            if (image == null) {
                if (attempt < 10) handler.postDelayed({ grab(attempt + 1) }, 150) else done()
                return
            }
            try { saveImage(image, w, h) } catch (e: Exception) { RecorderState.setError(e.message ?: "Screenshot failed") }
            finally { image.close() }
            done()
        }
        handler.postDelayed({ grab(0) }, 250)
    }

    private fun savePng(bmp: Bitmap) {
        val name = "PixelTape_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/" + Settings.folder(this@RecorderService))
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Could not create screenshot file")
        try {
            contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: error("Could not open screenshot file")
            contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            throw e
        }
    }

    private fun finishShot() {
        shotReader?.close(); shotReader = null
        cleanup(deleteOutput = false)
        RecorderState.setPhase(Phase.IDLE)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun countdown(left: Int) {
        if (left == 0) { hideCountdown(); return begin() }
        RecorderState.setPhase(Phase.COUNTDOWN)
        notify(notification("Recording starts in $left…", paused = false))
        showCountdown(left)
        showStartNow()
        handler.postDelayed({ countdown(left - 1) }, 1000)
    }

    /** Big number in the middle of the screen. Needs the overlay permission; without it the notification and a toast still show. */
    private fun showCountdown(n: Int) {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Recording in $n…", Toast.LENGTH_SHORT).show()
            return
        }
        val view = countdownView ?: android.widget.TextView(this).apply {
            textSize = 120f
            setTextColor(android.graphics.Color.WHITE)
            setShadowLayer(12f, 0f, 0f, android.graphics.Color.BLACK)
            gravity = android.view.Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setBackgroundColor(0x66000000)
        }.also {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            )
            getSystemService(WindowManager::class.java).addView(it, lp)
            countdownView = it
        }
        view.text = n.toString()
    }

    private fun hideCountdown() {
        val wm = getSystemService(WindowManager::class.java)
        countdownView?.let { runCatching { wm.removeView(it) } }
        countdownView = null
        startNowView?.let { runCatching { wm.removeView(it) } }
        startNowView = null
    }

    /** Skips the rest of the countdown. */
    private fun startNow() {
        if (RecorderState.phase.value != Phase.COUNTDOWN) return
        handler.removeCallbacksAndMessages(null)
        hideCountdown()
        begin()
    }

    /** Small touchable button under the number; the number window itself stays untouchable so the screen can still be set up. */
    private fun showStartNow() {
        if (startNowView != null || !android.provider.Settings.canDrawOverlays(this)) return
        val btn = android.widget.Button(this).apply {
            text = getString(R.string.start_now)
            setOnClickListener { startNow() }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = android.view.Gravity.CENTER; y = (150 * resources.displayMetrics.density).toInt() }
        getSystemService(WindowManager::class.java).addView(btn, lp)
        startNowView = btn
    }

    private fun begin() {
        try {
            val mp = projection ?: error("Screen capture ended")
            val (w, h, dpi) = captureSize(settings.shortSide)
            val rec = prepareRecorder(w, h, settings.fps, settings.mic)
            recorder = rec
            recSurface = rec.surface
            recSize = w to h
            display = mp.createVirtualDisplay(
                "PixelTape", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                rec.surface, null, null,
            )
            rec.start()
            if (Build.VERSION.SDK_INT >= 29 && settings.deviceAudio) {
                deviceAudio = DeviceAudioRecorder(mp, java.io.File(cacheDir, "device_audio.m4a")).also { it.start() }
            }
            RecorderState.setPhase(Phase.RECORDING)
            notify(notification(getString(R.string.notif_title), paused = false))
        } catch (e: Exception) {
            cleanup(deleteOutput = true)
            fail(e.message ?: "Could not start recording")
        }
    }

    private fun pause() {
        if (RecorderState.phase.value != Phase.RECORDING) return
        recorder?.pause()
        if (Build.VERSION.SDK_INT >= 29) deviceAudio?.paused = true
        RecorderState.setPhase(Phase.PAUSED)
        notify(notification(getString(R.string.notif_paused), paused = true))
    }

    private fun resume() {
        if (RecorderState.phase.value != Phase.PAUSED) return
        recorder?.resume()
        if (Build.VERSION.SDK_INT >= 29) deviceAudio?.paused = false
        RecorderState.setPhase(Phase.RECORDING)
        notify(notification(getString(R.string.notif_title), paused = false))
    }

    private var gifBusy = false

    private fun stop() {
        if (gifBusy) return // a late callback must not end the foreground service while the GIF is encoding
        handler.removeCallbacksAndMessages(null)
        hideCountdown()
        var gifSource: Uri? = null
        when {
            RecorderState.phase.value == Phase.IDLE && recorder == null -> {}
            recorder == null -> cleanup(deleteOutput = true) // stopped during countdown: nothing recorded
            else -> try {
                recorder?.stop()
                val saved = outputUri
                cleanup(deleteOutput = false)
                if (settings.gifMode) gifSource = saved
            } catch (_: RuntimeException) {
                // stop() throws if almost nothing was recorded; the file is unusable then.
                cleanup(deleteOutput = true)
                RecorderState.setError("Recording too short")
            }
        }
        RecorderState.setPhase(Phase.IDLE)
        // The service stays in the foreground while the GIF is made, or the system freezes the process mid-encode.
        if (gifSource != null) {
            notify(notification("Making GIF…", paused = false))
            return toGif(gifSource)
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Gif mode: turns the finished video into a GIF of its first 30 seconds and removes the video. */
    private fun toGif(video: Uri) {
        val app = applicationContext
        gifBusy = true
        Thread {
            val mmr = android.media.MediaMetadataRetriever()
            val ms = try {
                mmr.setDataSource(app, video)
                mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
            } finally { mmr.release() }
            val ok = com.pixeltape.app.ui.ToolOps.gif(app, video, 0, minOf(ms, 30_000L))
            if (ok) app.contentResolver.delete(video, null, null)
            handler.post {
                Toast.makeText(app, if (ok) "GIF saved" else "Could not make GIF", Toast.LENGTH_SHORT).show()
                gifBusy = false
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.start()
    }

    private fun fail(message: String) {
        handler.removeCallbacksAndMessages(null)
        hideCountdown()
        cleanup(deleteOutput = true)
        RecorderState.setError(message)
        RecorderState.setPhase(Phase.IDLE)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanup(deleteOutput: Boolean) {
        shotReader?.close(); shotReader = null
        val audioOk = Build.VERSION.SDK_INT >= 29 && deviceAudio?.stop() == true
        val audioFile = deviceAudio?.file
        deviceAudio = null
        display?.release(); display = null
        recorder?.release(); recorder = null
        projection?.stop(); projection = null
        pfd?.close(); pfd = null
        val uri = outputUri
        outputUri = null
        if (uri != null) {
            if (deleteOutput) {
                contentResolver.delete(uri, null, null)
            } else {
                // shortcut: merging runs on the calling thread, fine for clips up to a few minutes; move to a worker for long ones.
                if (audioOk && audioFile != null) runCatching { muxDeviceAudio(uri, audioFile) }
                // Publish the file only after it is finalized.
                contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            }
        }
        audioFile?.delete()
    }

    /** Adds the captured device audio as a second track of the recorded video, rewriting the file in place. */
    private fun muxDeviceAudio(video: Uri, audio: java.io.File) {
        val merged = java.io.File(cacheDir, "merged.mp4")
        val ve = android.media.MediaExtractor()
        val ae = android.media.MediaExtractor()
        val muxer = android.media.MediaMuxer(merged.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            contentResolver.openFileDescriptor(video, "r")!!.use { ve.setDataSource(it.fileDescriptor) }
            ae.setDataSource(audio.path)
            val vt = (0 until ve.trackCount).first { ve.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)!!.startsWith("video/") }
            ve.selectTrack(vt); ae.selectTrack(0)
            val vo = muxer.addTrack(ve.getTrackFormat(vt))
            val ao = muxer.addTrack(ae.getTrackFormat(0))
            muxer.start()
            for ((ex, out) in listOf(ve to vo, ae to ao)) {
                val buf = java.nio.ByteBuffer.allocate(1 shl 20)
                val info = android.media.MediaCodec.BufferInfo()
                while (true) {
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) break
                    info.set(0, n, ex.sampleTime, ex.sampleFlags)
                    muxer.writeSampleData(out, buf, info)
                    ex.advance()
                }
            }
            muxer.stop()
            contentResolver.openOutputStream(video, "wt")!!.use { o -> merged.inputStream().use { it.copyTo(o) } }
        } finally {
            ve.release(); ae.release(); muxer.release(); merged.delete()
        }
    }

    private fun prepareRecorder(w: Int, h: Int, fps: Int, withMic: Boolean): MediaRecorder {
        val name = "PixelTape_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/" + Settings.folder(this@RecorderService))
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create output file")
        outputUri = uri
        val fd = contentResolver.openFileDescriptor(uri, "w") ?: error("Could not open output file")
        pfd = fd

        val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        if (withMic) rec.setAudioSource(MediaRecorder.AudioSource.MIC)
        rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        rec.setOutputFile(fd.fileDescriptor)
        rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        if (withMic) {
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioEncodingBitRate(128_000)
            rec.setAudioSamplingRate(44_100)
        }
        rec.setVideoSize(w, h)
        rec.setVideoFrameRate(fps)
        rec.setVideoEncodingBitRate(bitrate(w, h, fps, settings.quality))
        rec.prepare()
        return rec
    }

    /** Scale the screen so its short side matches [shortSide], keeping aspect; sizes must be even for H.264. */
    private fun captureSize(shortSide: Int): Triple<Int, Int, Int> {
        val bounds = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        val dpi = resources.configuration.densityDpi
        val sw = bounds.width()
        val sh = bounds.height()
        // shortSide 0 = adaptive: the native resolution, capped at 1080p.
        val target = if (shortSide == 0) minOf(minOf(sw, sh), 1080) else shortSide
        val scale = target.toFloat() / minOf(sw, sh)
        fun even(v: Float) = (v.toInt() / 2) * 2
        val w = even(sw * scale)
        val h = even(sh * scale)
        // Forced orientation: the display is scaled into a frame of the requested shape.
        return when (settings.orientation) {
            1 -> Triple(minOf(w, h), maxOf(w, h), dpi)
            2 -> Triple(maxOf(w, h), minOf(w, h), dpi)
            else -> Triple(w, h, dpi)
        }
    }

    private fun bitrate(w: Int, h: Int, fps: Int, quality: Int): Int {
        val factor = when (quality) { 1 -> 0.04; 2 -> 0.07; 3 -> 0.12; else -> 0.07 }
        return (w * h * fps * factor).toInt().coerceIn(1_000_000, 40_000_000)
    }

    private fun notify(n: Notification) = getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)

    private fun action(label: Int, action: String, code: Int) = NotificationCompat.Action(
        0, getString(label),
        PendingIntent.getService(
            this, code, Intent(this, RecorderService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    )

    private fun notification(title: String, paused: Boolean): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(title)
            .setContentIntent(open)
            .setOngoing(true)
        if (RecorderState.phase.value == Phase.COUNTDOWN) {
            b.addAction(action(R.string.start_now, ACTION_START_NOW, 4)) // also covers the case without overlay permission
        } else {
            if (paused) b.addAction(action(R.string.notif_resume, ACTION_RESUME, 1))
            else b.addAction(action(R.string.notif_pause, ACTION_PAUSE, 2))
        }
        val phase = RecorderState.phase.value
        if (phase == Phase.RECORDING || phase == Phase.PAUSED) {
            // Same control bar as the floating-ball notification, with Record turned into Stop.
            fun svc(a: String, code: Int) = PendingIntent.getService(
                this, code, actionIntent(this, a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            fun app(code: Int, extra: String?) = PendingIntent.getActivity(
                this, code,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .apply { if (extra != null) putExtra(extra, true) },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val bar = android.widget.RemoteViews(packageName, R.layout.notif_controls).apply {
                setImageViewResource(R.id.img_record, R.drawable.ic_ctl_stop)
                setTextViewText(R.id.txt_record, getString(R.string.ctl_stop))
                setOnClickPendingIntent(R.id.btn_record, svc(ACTION_STOP, 21))
                setOnClickPendingIntent(R.id.btn_shot, svc(ACTION_LIVE_SHOT, 22))
                setOnClickPendingIntent(R.id.btn_tools, app(23, MainActivity.EXTRA_OPEN_TOOLS))
                setOnClickPendingIntent(R.id.btn_home, app(24, null))
                setOnClickPendingIntent(R.id.btn_exit, svc(ACTION_EXIT, 25))
            }
            b.setStyle(NotificationCompat.DecoratedCustomViewStyle()).setCustomContentView(bar).setCustomBigContentView(bar)
        }
        return b.addAction(action(R.string.notif_stop, ACTION_STOP, 3)).build()
    }

    override fun onDestroy() {
        // System killed the service mid-recording: finalize what we can.
        handler.removeCallbacksAndMessages(null)
        if (recorder != null) {
            try { recorder?.stop() } catch (_: RuntimeException) { }
            cleanup(deleteOutput = false)
        }
        RecorderState.setPhase(Phase.IDLE)
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.pixeltape.app.START"
        const val ACTION_STOP = "com.pixeltape.app.STOP"
        const val ACTION_SCREENSHOT = "com.pixeltape.app.SCREENSHOT"
        const val ACTION_START_NOW = "com.pixeltape.app.START_NOW"
        const val ACTION_LIVE_SHOT ="com.pixeltape.app.LIVE_SHOT"
        const val ACTION_EXIT = "com.pixeltape.app.EXIT"
        const val ACTION_PAUSE ="com.pixeltape.app.PAUSE"
        const val ACTION_RESUME = "com.pixeltape.app.RESUME"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        const val EXTRA_MIC = "mic"
        const val EXTRA_DEVICE_AUDIO = "device_audio"
        const val EXTRA_SHORT_SIDE = "short_side"
        const val EXTRA_FPS = "fps"
        const val EXTRA_COUNTDOWN = "countdown"
        private const val CHANNEL = "recording"
        private const val NOTIF_ID = 1

        fun startIntent(ctx: Context, resultCode: Int, data: Intent, s: Settings) =
            Intent(ctx, RecorderService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode).putExtra(EXTRA_DATA, data)
                .putExtra(EXTRA_MIC, s.mic).putExtra(EXTRA_DEVICE_AUDIO, s.deviceAudio).putExtra(EXTRA_SHORT_SIDE, s.shortSide)
                .putExtra(EXTRA_FPS, s.fps).putExtra(EXTRA_COUNTDOWN, s.countdown)

        fun screenshotIntent(ctx: Context, resultCode: Int, data: Intent) =
            Intent(ctx, RecorderService::class.java).setAction(ACTION_SCREENSHOT)
                .putExtra(EXTRA_RESULT_CODE, resultCode).putExtra(EXTRA_DATA, data)

        fun actionIntent(ctx: Context, action: String) = Intent(ctx, RecorderService::class.java).setAction(action)
    }
}
