package com.pixeltape.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.pixeltape.app.RecorderState.Phase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draggable record ball drawn over other apps.
 * Idle: faded and half-hidden in a screen edge. Touched or dragged: solid; snaps to the nearest edge on release.
 * Tap: dims the screen and fans out Record / Screenshot / Facecam / Brush / Open app; the ball turns into a close button.
 * Hidden while recording or capturing so it never appears in the video or screenshot.
 */
class BallService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var ball: View? = null
    private var scrim: FrameLayout? = null
    private var slide: ValueAnimator? = null
    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams

    private val dock = Runnable { dockBall() }
    private val autoClose = Runnable { closeMenu() }

    private val d get() = resources.displayMetrics.density
    private val screenW get() = resources.displayMetrics.widthPixels
    private val size get() = (BALL_DP * d).toInt()
    private val margin get() = (4 * d).toInt()

    /** x of the fully visible ball when it sits on the given side. */
    private fun visibleX(right: Boolean) = if (right) screenW - size - margin else margin
    private fun dockedX(right: Boolean) = if (right) screenW - size / 2 else -size / 2
    private fun onRight() = lp.x + size / 2 > screenW / 2

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            // Exit in the bar: ball off and service stopped. The notifBar setting stays, so the bar returns when the app is opened.
            ACTION_QUIT -> {
                Settings.save(this, Settings.load(this).copy(ball = false))
                stopSelf()
            }
            // Ball switch off: keep running for the bar if it is on.
            ACTION_BALL_OFF -> {
                removeBall()
                if (!Settings.load(this).notifBar) stopSelf()
            }
            else -> if (!started) start() else syncBall()
        }
        return START_NOT_STICKY
    }

    private var started = false

    /** Runs while the bar or the ball is on: the bar stays in the shade until Exit, the ball needs the overlay permission. */
    private fun start() {
        started = true
        ServiceCompat.startForeground(this, NOTIF_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        wm = getSystemService(WindowManager::class.java)
        startShake()
        val s = CoroutineScope(Dispatchers.Main)
        scope = s
        s.launch {
            RecorderState.phase.collect { phase ->
                if (phase != Phase.IDLE) closeMenu()
                // Delayed: the recorder removes its foreground notification just after it reports IDLE.
                else handler.postDelayed({ getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification()) }, 600)
                // Screenshots always hide the ball; recordings only when the user asks for it.
                ball?.visibility = if (phase == Phase.IDLE || (phase != Phase.SHOT && !Settings.load(this@BallService).hideBall)) View.VISIBLE else View.GONE
            }
        }
        syncBall()
    }

    private fun syncBall() {
        // Without the permission addView throws.
        if (ball == null && Settings.load(this).ball && AndroidSettings.canDrawOverlays(this)) showBall()
    }

    private fun removeBall() {
        scrim?.let { runCatching { wm.removeView(it) } }
        scrim = null
        ball?.let { runCatching { wm.removeView(it) } }
        ball = null
    }

    private fun showBall() {

        val view = View(this).apply {
            val body = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF2F6BFF.toInt(), 0xFF6A2BFF.toInt()))
                .apply { shape = GradientDrawable.OVAL }
            val ring = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(RED) }
            background = LayerDrawable(arrayOf(body, ring, dot)).apply {
                setLayerInset(1, (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
                setLayerInset(2, (15 * d).toInt(), (15 * d).toInt(), (15 * d).toInt(), (15 * d).toInt())
            }
            alpha = DOCKED_ALPHA
        }
        lp = overlayParams(size, size).apply {
            x = dockedX(true)
            y = resources.displayMetrics.heightPixels * 2 / 5 // shortcut: position is not saved across restarts
        }
        attachTouch(view)
        wm.addView(view, lp)
        ball = view
        // The ball lives at the screen edge, where the system back-swipe would otherwise steal every drag.
        if (Build.VERSION.SDK_INT >= 29) {
            view.post { view.systemGestureExclusionRects = listOf(Rect(0, 0, view.width, view.height)) }
        }

        view.visibility = if (RecorderState.phase.value == Phase.IDLE) View.VISIBLE else View.GONE
    }

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun attachTouch(v: View) {
        val slop = 8 * d
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(dock)
                    slide?.cancel()
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
                    moved = false
                    v.alpha = 1f
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop) moved = true
                    if (moved) {
                        lp.x = startX + (e.rawX - downX).toInt()
                        lp.y = startY + (e.rawY - downY).toInt()
                        wm.updateViewLayout(v, lp)
                    }
                }
                MotionEvent.ACTION_UP -> if (moved) snapTo(onRight()) else openMenu()
                MotionEvent.ACTION_CANCEL -> snapTo(onRight())
            }
            true
        }
    }

    /** Slide to the fully visible spot on a side, then half-hide after a pause. */
    private fun snapTo(right: Boolean) {
        animateX(visibleX(right)) { handler.postDelayed(dock, DOCK_DELAY_MS) }
    }

    private fun dockBall() {
        val v = ball ?: return
        if (scrim != null) return
        animateX(dockedX(onRight())) { }
        v.animate().alpha(DOCKED_ALPHA).setDuration(200).start()
    }

    private fun animateX(target: Int, end: () -> Unit) {
        val v = ball ?: return
        slide?.cancel()
        slide = ValueAnimator.ofInt(lp.x, target).apply {
            duration = 180
            addUpdateListener { lp.x = it.animatedValue as Int; if (v.isAttachedToWindow) wm.updateViewLayout(v, lp) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) { if (!cancelled) end() }
            })
            start()
        }
    }

    private fun openMenu() {
        val v = ball ?: return
        if (scrim != null) return
        handler.removeCallbacks(dock)
        val right = onRight()
        slide?.cancel()
        lp.x = visibleX(right) // menu geometry assumes the ball is fully on screen
        wm.updateViewLayout(v, lp)
        v.visibility = View.INVISIBLE

        val cx = lp.x + size / 2
        val cy = lp.y + size / 2
        val root = FrameLayout(this).apply {
            setBackgroundColor(0x99000000.toInt())
            setOnClickListener { closeMenu() }
        }
        // The dim layer starts below the status bar. Build the buttons first, assuming that offset, so the very
        // first layout pass already has them; a later pass would leave early taps falling through to the dim layer.
        val statusBar = resources.getIdentifier("status_bar_height", "dimen", "android")
            .let { if (it > 0) resources.getDimensionPixelSize(it) else 0 }
        fillMenu(root, cx, cy - statusBar, right)
        wm.addView(root, overlayParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT))
        scrim = root
        // If the layer really starts elsewhere, shift the content down by the difference.
        root.post {
            if (scrim !== root) return@post
            val loc = IntArray(2)
            root.getLocationOnScreen(loc)
            val delta = statusBar - loc[1]
            if (delta > 0) root.setPadding(0, delta, 0, 0)
        }
        handler.postDelayed(autoClose, MENU_TIMEOUT_MS)
    }

    private fun fillMenu(root: FrameLayout, cx: Int, cy: Int, right: Boolean) {
        val button = (40 * d).toInt()
        val radius = 76 * d
        fun place(btn: View, x: Float, y: Float) {
            root.addView(btn, FrameLayout.LayoutParams(button, button).apply {
                leftMargin = (x - button / 2).toInt(); topMargin = (y - button / 2).toInt()
            })
        }
        val s = Settings.load(this)
        val actions = buildList<Pair<View, () -> Unit>> {
            add(circleButton(null, RED) to { openApp(MainActivity.EXTRA_AUTO_RECORD) })
            if (s.menuShot) add(circleButton("📷", null) to { openApp(MainActivity.EXTRA_AUTO_SHOT) })
            if (s.menuFacecam) add(circleButton("🤳", null) to { facecam() })
            if (s.menuBrush) add(circleButton("🖌", null) to { BrushService.start(this@BallService) })
            add(circleButton("🏠", null) to { openApp(null) })
        }
        // Fan over a half circle on the side away from the edge: straight up, sideways, straight down.
        val fan = mutableListOf<Triple<View, Float, Float>>()
        actions.forEachIndexed { i, (btn, act) ->
            val angle = Math.toRadians(180.0 * i / (actions.size - 1))
            val dx = (radius * sin(angle)).toFloat() * if (right) -1 else 1
            val dy = (-radius * cos(angle)).toFloat()
            btn.setOnClickListener { closeMenu(); act() }
            place(btn, cx + dx, cy + dy)
            fan += Triple(btn, dx, dy)
        }
        val close = TextView(this).apply {
            text = "✕"; setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke((2 * d).toInt(), Color.WHITE) }
            setOnClickListener { closeMenu() }
        }
        place(close, cx.toFloat(), cy.toFloat())

        // Buttons grow out of the ball. Driven by a plain ValueAnimator so they always end fully visible.
        fun setFan(f: Float) = fan.forEach { (b, dx, dy) -> b.alpha = f; b.translationX = -dx * (1 - f); b.translationY = -dy * (1 - f) }
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 160
            addUpdateListener { setFan(it.animatedValue as Float) }
            start()
        }
        // The animator sometimes stalls on its first frame (buttons stuck invisible, seen on device), so force the end state.
        handler.postDelayed({ if (scrim === root) setFan(1f) }, 300)
    }

    private fun circleButton(glyph: String?, dotColor: Int?): View {
        val bg = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
        return if (dotColor != null) {
            View(this).apply {
                val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
                background = LayerDrawable(arrayOf(bg, dot)).apply {
                    val i = (11 * d).toInt(); setLayerInset(1, i, i, i, i)
                }
            }
        } else {
            TextView(this).apply { text = glyph; textSize = 18f; gravity = Gravity.CENTER; background = bg }
        }
    }

    private fun closeMenu() {
        handler.removeCallbacks(autoClose)
        val root = scrim ?: return
        scrim = null
        runCatching { wm.removeView(root) }
        ball?.let { it.visibility = View.VISIBLE; it.alpha = 1f }
        handler.postDelayed(dock, DOCK_DELAY_MS)
    }

    /** Needs the camera permission, which can only be asked for from the app screen. */
    private fun facecam() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            FacecamService.toggle(this)
        } else {
            android.widget.Toast.makeText(this, "Tap Facecam once in PixelTape to allow the camera", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** Allowed from the background because the app holds the overlay permission. */
    private fun openApp(extra: String?) {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (extra != null) i.putExtra(extra, true)
        startActivity(i)
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.ball_notif_title), NotificationManager.IMPORTANCE_LOW)
        )
        fun app(code: Int, extra: String?) = PendingIntent.getActivity(
            this, code,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply { if (extra != null) putExtra(extra, true) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val off = PendingIntent.getService(this, 10, quitIntent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // Control bar in the notification shade: Record, Screenshot, Tools, Home, Exit.
        val bar = android.widget.RemoteViews(packageName, R.layout.notif_controls).apply {
            setOnClickPendingIntent(R.id.btn_record, app(11, MainActivity.EXTRA_AUTO_RECORD))
            setOnClickPendingIntent(R.id.btn_shot, app(12, MainActivity.EXTRA_AUTO_SHOT))
            setOnClickPendingIntent(R.id.btn_tools, app(13, MainActivity.EXTRA_OPEN_TOOLS))
            setOnClickPendingIntent(R.id.btn_home, app(14, null))
            setOnClickPendingIntent(R.id.btn_exit, off)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(getString(R.string.ball_notif_title))
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(bar)
            .setCustomBigContentView(bar)
            .setOngoing(true)
            .build()
    }

    private var shakeListener: android.hardware.SensorEventListener? = null
    private var lastShake = 0L

    /** Two hard jolts within a second count as a shake; the next shake is ignored for 2 s. */
    private fun startShake() {
        val sm = getSystemService(android.hardware.SensorManager::class.java)
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER) ?: return
        var firstJolt = 0L
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val g = kotlin.math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / android.hardware.SensorManager.GRAVITY_EARTH
                val now = android.os.SystemClock.elapsedRealtime()
                if (g < 2.6f || now - lastShake < 2000) return
                if (now - firstJolt > 1000) { firstJolt = now; return }
                if (now - firstJolt < 150) return
                lastShake = now; firstJolt = 0
                if (!Settings.load(this@BallService).shake) return
                when (RecorderState.phase.value) {
                    Phase.IDLE -> openApp(MainActivity.EXTRA_AUTO_RECORD)
                    Phase.RECORDING, Phase.PAUSED -> startService(RecorderService.actionIntent(this@BallService, RecorderService.ACTION_STOP))
                    else -> {}
                }
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        sm.registerListener(l, sensor, android.hardware.SensorManager.SENSOR_DELAY_UI)
        shakeListener = l
    }

    override fun onDestroy() {
        shakeListener?.let { getSystemService(android.hardware.SensorManager::class.java).unregisterListener(it) }
        scope?.cancel()
        slide?.cancel()
        handler.removeCallbacksAndMessages(null)
        scrim?.let { runCatching { wm.removeView(it) } }
        scrim = null
        ball?.let { runCatching { wm.removeView(it) } }
        ball = null
        super.onDestroy()
    }

    companion object {
        private const val ACTION_QUIT = "com.pixeltape.app.BALL_QUIT"
        private const val ACTION_BALL_OFF = "com.pixeltape.app.BALL_OFF"
        private const val CHANNEL = "ball_controls" // new id: an existing channel keeps its old (minimum) importance
        // Same id as RecorderService: one shared notification (Samsung folds two from one app into a collapsed group).
        // While recording it shows the recorder's bar; the ball re-posts its own once recording ends.
        private const val NOTIF_ID = 1
        private const val BALL_DP = 44
        private const val DOCKED_ALPHA = 0.55f
        private const val DOCK_DELAY_MS = 3000L
        private const val MENU_TIMEOUT_MS = 4000L
        private const val RED = 0xFFFF3B3B.toInt()

        fun startIntent(ctx: Context) = Intent(ctx, BallService::class.java)
        fun ballOffIntent(ctx: Context) = Intent(ctx, BallService::class.java).setAction(ACTION_BALL_OFF)
        fun quitIntent(ctx: Context) = Intent(ctx, BallService::class.java).setAction(ACTION_QUIT)
    }
}
