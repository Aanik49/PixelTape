package com.pixeltape.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.pixeltape.app.RecorderState.Phase
import com.pixeltape.app.ui.HomeScreen
import com.pixeltape.app.ui.PixelTapeTheme
import com.pixeltape.app.ui.PlayerScreen
import com.pixeltape.app.ui.Pt
import com.pixeltape.app.ui.RecordingsScreen
import com.pixeltape.app.ui.SettingsScreen
import com.pixeltape.app.ui.Tool
import com.pixeltape.app.ui.ToolsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    // Set by the Quick Settings tile; consumed once by the screen.
    private var autoRecord by mutableStateOf(false)
    private var autoShot by mutableStateOf(false)
    private var openTools by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readExtras(intent)
        setContent {
            AppRoot(autoRecord, autoShot, openTools, { openTools = false }) { autoRecord = false; autoShot = false }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readExtras(intent)
    }

    private fun readExtras(i: Intent) {
        autoRecord = i.getBooleanExtra(EXTRA_AUTO_RECORD, false)
        autoShot = i.getBooleanExtra(EXTRA_AUTO_SHOT, false)
        openTools = i.getBooleanExtra(EXTRA_OPEN_TOOLS, false)
    }

    companion object {
        const val EXTRA_AUTO_RECORD = "auto_record"
        const val EXTRA_AUTO_SHOT = "auto_shot"
        const val EXTRA_OPEN_TOOLS = "open_tools"
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Default.Home),
    Recordings("Recordings", Icons.Default.PlayArrow),
    Tools("Tools", Icons.Default.Build),
    Settings("Settings", Icons.Default.Settings),
}

@Composable
private fun AppRoot(autoRecord: Boolean, autoShot: Boolean, openTools: Boolean, onToolsHandled: () -> Unit, onAutoHandled: () -> Unit) {
    val ctx = LocalContext.current
    val phase by RecorderState.phase.collectAsState()
    val error by RecorderState.lastError.collectAsState()
    var settings by remember { mutableStateOf(Settings.load(ctx)) }
    var tab by remember { mutableIntStateOf(0) }
    var recordings by remember { mutableStateOf(emptyList<Recording>()) }
    var reload by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf<Recording?>(null) }
    // What the next capture consent is for, and whether to return to the previous app afterwards.
    var shotMode by remember { mutableStateOf(false) }
    var fromOutside by remember { mutableStateOf(false) }

    fun update(s: Settings) { settings = s; Settings.save(ctx, s) }

    // Reload the list when a recording finishes or one is deleted.
    LaunchedEffect(phase, reload) {
        if (phase == Phase.IDLE) recordings = withContext(Dispatchers.IO) { Recordings.load(ctx) }
    }

    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            val intent = if (shotMode) RecorderService.screenshotIntent(ctx, r.resultCode, data)
            else RecorderService.startIntent(ctx, r.resultCode, data, settings)
            ContextCompat.startForegroundService(ctx, intent)
        }
        // Started from the ball or tile: hand the screen back to whatever the user was doing.
        if (fromOutside) (ctx as? Activity)?.moveTaskToBack(true)
        fromOutside = false
    }

    fun requestCapture() {
        val mpm = ctx.getSystemService(MediaProjectionManager::class.java)
        // With the default-display config the system dialog has no "share one app" picker, only entire screen.
        val intent = if (Build.VERSION.SDK_INT >= 34 && settings.entireScreen)
            mpm.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
        else mpm.createScreenCaptureIntent()
        capture.launch(intent)
    }

    // Microphone and notification permissions first; capture consent comes after, so the
    // foreground service never starts with a mic type it is not allowed to use.
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == false) update(settings.copy(mic = false, deviceAudio = false))
        requestCapture()
    }

    // Facecam and Brush draw over other apps, so they need the overlay permission; the user taps again after granting it.
    val facecamOn by FacecamService.isOn.collectAsState()
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) FacecamService.toggle(ctx) }
    fun overlayGranted(): Boolean {
        if (android.provider.Settings.canDrawOverlays(ctx)) return true
        ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)))
        return false
    }
    fun onFacecam() {
        when {
            facecamOn -> FacecamService.toggle(ctx)
            !overlayGranted() -> {}
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> FacecamService.toggle(ctx)
            else -> camPerm.launch(Manifest.permission.CAMERA)
        }
    }
    fun onBrush() { if (overlayGranted()) BrushService.start(ctx) }
    var showSetup by remember { mutableStateOf(false) }
    var toolRequest by remember { mutableStateOf<Tool?>(null) }

    fun onShotClick() {
        if (phase == Phase.RECORDING || phase == Phase.PAUSED) { // already capturing: grab a frame, no new consent prompt
            ctx.startService(RecorderService.actionIntent(ctx, RecorderService.ACTION_LIVE_SHOT))
            return
        }
        shotMode = true; requestCapture()
    }

    fun onRecordClick() {
        shotMode = false
        val needed = buildList {
            if (settings.mic || settings.deviceAudio) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) requestCapture() else perms.launch(needed.toTypedArray())
    }

    LaunchedEffect(openTools) { if (openTools) { tab = Tab.Tools.ordinal; onToolsHandled() } }

    LaunchedEffect(autoRecord, autoShot) {
        if (autoRecord || autoShot) {
            onAutoHandled()
            fromOutside = true
            if (autoShot) {
                onShotClick()
                if (phase == Phase.RECORDING || phase == Phase.PAUSED) { fromOutside = false; (ctx as? Activity)?.moveTaskToBack(true) }
            } else if (phase == Phase.IDLE) onRecordClick()
        }
    }

    val overlay = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (android.provider.Settings.canDrawOverlays(ctx)) {
            update(settings.copy(ball = true))
            ContextCompat.startForegroundService(ctx, BallService.startIntent(ctx))
        }
    }

    fun setBall(on: Boolean) {
        when {
            !on -> { update(settings.copy(ball = false)); ctx.startService(BallService.ballOffIntent(ctx)) }
            android.provider.Settings.canDrawOverlays(ctx) -> {
                update(settings.copy(ball = true))
                ContextCompat.startForegroundService(ctx, BallService.startIntent(ctx))
            }
            else -> overlay.launch(
                Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName))
            )
        }
    }

    // The ball can be turned off from its notification; pick that up when the app is shown again.
    LifecycleResumeEffect(Unit) {
        settings = Settings.load(ctx)
        // Exit in the bar stops the service; bring the bar back whenever the app is shown again.
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (settings.notifBar && granted) ContextCompat.startForegroundService(ctx, BallService.startIntent(ctx))
        onPauseOrDispose { }
    }
    // The control bar needs the notification permission on Android 13+; ask once when the bar is on.
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (settings.notifBar) ContextCompat.startForegroundService(ctx, BallService.startIntent(ctx))
    }
    LaunchedEffect(settings.notifBar) {
        val ball = settings.ball && android.provider.Settings.canDrawOverlays(ctx)
        when {
            settings.notifBar && Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            settings.notifBar || ball -> ContextCompat.startForegroundService(ctx, BallService.startIntent(ctx))
            else -> ctx.startService(BallService.ballOffIntent(ctx)) // bar switched off: stops the service unless the ball needs it
        }
    }

    fun send(action: String) { ctx.startService(RecorderService.actionIntent(ctx, action)) }

    PixelTapeTheme(settings.theme) {
    Scaffold(
        containerColor = Pt.Bg,
        bottomBar = {
            NavigationBar(containerColor = Pt.Card) {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(tab == i, { tab = i }, { Icon(t.icon, t.label) }, label = { Text(t.label) })
                }
            }
        },
    ) { pad ->
        val m = Modifier.fillMaxSize().padding(pad)
        androidx.compose.foundation.layout.Box(m) {
            when (Tab.entries[tab]) {
                Tab.Home -> HomeScreen(
                    phase, settings, error, recordings,
                    onRecord = { if (settings.setupDialog) showSetup = true else onRecordClick() },
                    onPause = { send(RecorderService.ACTION_PAUSE) },
                    onResume = { send(RecorderService.ACTION_RESUME) },
                    onStop = { send(RecorderService.ACTION_STOP) },
                    onMic = { update(settings.copy(mic = it, deviceAudio = settings.deviceAudio && !it)) },
                    onDeviceAudio = { update(settings.copy(deviceAudio = it, mic = settings.mic && !it)) },
                    facecamOn = facecamOn,
                    onFacecam = ::onFacecam,
                    onTool = { toolRequest = it; tab = Tab.Tools.ordinal },
                    onScreenshot = ::onShotClick,
                    onSeeAll = { tab = Tab.Recordings.ordinal },
                    onPlay = { playing = it },
                    onChanged = { reload++ },
                )
                Tab.Recordings -> RecordingsScreen(recordings, { playing = it }) { reload++ }
                Tab.Tools -> ToolsScreen(recordings, toolRequest, { toolRequest = null }, ::onBrush) { reload++ }
                Tab.Settings -> SettingsScreen(settings, ::update, ::setBall)
            }
        }
    }
    if (showSetup) com.pixeltape.app.ui.SetupDialog(settings, ::update, { showSetup = false; onRecordClick() }) { showSetup = false }
    playing?.let { PlayerScreen(it) { playing = null } }
    }
}
