package com.pixeltape.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Outline
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val TOOLS_CHANNEL = "tools"

private fun toolNotification(ctx: Context, id: Int, title: String, serviceClass: Class<*>): Notification {
    ctx.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(TOOLS_CHANNEL, "Overlay tools", NotificationManager.IMPORTANCE_LOW))
    val off = PendingIntent.getService(
        ctx, id, Intent(ctx, serviceClass).setAction(ACTION_OFF), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return NotificationCompat.Builder(ctx, TOOLS_CHANNEL)
        .setSmallIcon(android.R.drawable.ic_menu_edit).setContentTitle(title).setOngoing(true)
        .addAction(0, ctx.getString(R.string.ball_turn_off), off).build()
}

private const val ACTION_OFF = "com.pixeltape.app.TOOL_OFF"

private fun overlayParams(w: Int, h: Int, touchable: Boolean) = WindowManager.LayoutParams(
    w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
    PixelFormat.TRANSLUCENT,
).apply { gravity = Gravity.TOP or Gravity.START }

/** Front-camera bubble over other apps, so it shows up in the recording. Drag to move; turn off from the notification or Home. */
class FacecamService : LifecycleService() {
    private var view: PreviewView? = null
    private lateinit var wm: WindowManager

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_OFF || view != null) {
            if (intent?.action == ACTION_OFF) stopSelf()
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED ||
            !android.provider.Settings.canDrawOverlays(this)
        ) { stopSelf(); return START_NOT_STICKY }
        ServiceCompat.startForeground(
            this, 3, toolNotification(this, 3, "Facecam is on", FacecamService::class.java), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
        )
        wm = getSystemService(WindowManager::class.java)
        val d = resources.displayMetrics.density
        val px = (140 * d).toInt()
        val v = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE // TextureView, so the circle clip works
            scaleType = PreviewView.ScaleType.FILL_CENTER
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
            }
            clipToOutline = true
        }
        val lp = overlayParams(px, px, true).apply { x = (16 * d).toInt(); y = (120 * d).toInt() }
        v.setOnTouchListener(dragListener(lp, v))
        wm.addView(v, lp)
        view = v
        ProcessCameraProvider.getInstance(this).addListener({
            val provider = ProcessCameraProvider.getInstance(this).get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = v.surfaceProvider }
            runCatching { provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, preview) }
                .onFailure { stopSelf() }
        }, ContextCompat.getMainExecutor(this))
        _active.value = true
        return START_NOT_STICKY
    }

    private fun dragListener(lp: WindowManager.LayoutParams, v: View): View.OnTouchListener {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        return View.OnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (e.rawX - downX).toInt(); lp.y = startY + (e.rawY - downY).toInt()
                    wm.updateViewLayout(v, lp)
                }
            }
            true
        }
    }

    override fun onDestroy() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        _active.value = false
        super.onDestroy()
    }

    companion object {
        private val _active = MutableStateFlow(false)
        val isOn: StateFlow<Boolean> get() = _active
        fun toggle(ctx: Context) {
            if (_active.value) ctx.startService(Intent(ctx, FacecamService::class.java).setAction(ACTION_OFF))
            else ContextCompat.startForegroundService(ctx, Intent(ctx, FacecamService::class.java))
        }
    }
}

/** Draw on the screen with a finger. A toolbar picks colour, clears, switches to pass-through touches, or closes. */
class BrushService : Service() {
    private var draw: DrawView? = null
    private var bar: View? = null
    private lateinit var wm: WindowManager
    private lateinit var drawLp: WindowManager.LayoutParams

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_OFF) { stopSelf(); return START_NOT_STICKY }
        if (draw != null || !android.provider.Settings.canDrawOverlays(this)) return START_NOT_STICKY
        ServiceCompat.startForeground(
            this, 4, toolNotification(this, 4, "Brush is on", BrushService::class.java), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        wm = getSystemService(WindowManager::class.java)
        val d = resources.displayMetrics.density
        val dv = DrawView(this)
        drawLp = overlayParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, true)
        wm.addView(dv, drawLp)
        draw = dv

        fun chip(label: String, color: Int? = null, click: (TextView) -> Unit) = TextView(this).apply {
            text = label; textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            if (color != null) { text = "●"; setTextColor(color); textSize = 26f }
            setOnClickListener { click(this) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xE6141C45.toInt())
            listOf(Color.RED, Color.YELLOW, Color.CYAN, Color.WHITE).forEach { c -> addView(chip("", c) { dv.color = c }) }
            addView(chip("🧹") { dv.clear() })
            addView(chip("✋") { t ->
                val through = drawLp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0
                drawLp.flags = if (through) drawLp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                else drawLp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                wm.updateViewLayout(dv, drawLp)
                t.text = if (through) "✏️" else "✋" // pass-through lets you use other apps with the drawing still visible
            })
            addView(chip("✕") { stopSelf() })
        }
        val barLp = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, true)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (48 * d).toInt() }
        wm.addView(row, barLp)
        bar = row
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        draw?.let { runCatching { wm.removeView(it) } }
        bar?.let { runCatching { wm.removeView(it) } }
        draw = null; bar = null
        super.onDestroy()
    }

    private class DrawView(ctx: Context) : View(ctx) {
        var color = Color.RED
        private val strokes = mutableListOf<Pair<Path, Int>>()
        private var current: Path? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 10f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }

        fun clear() { strokes.clear(); invalidate() }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> current = Path().apply { moveTo(e.x, e.y) }.also { strokes.add(it to color) }
                MotionEvent.ACTION_MOVE -> current?.lineTo(e.x, e.y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> current = null
            }
            invalidate()
            return true
        }

        override fun onDraw(c: Canvas) {
            for ((p, col) in strokes) { paint.color = col; c.drawPath(p, paint) }
        }
    }

    companion object {
        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, BrushService::class.java))
    }
}
