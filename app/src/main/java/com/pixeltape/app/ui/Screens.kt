package com.pixeltape.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixeltape.app.RecorderState.Phase
import com.pixeltape.app.R
import com.pixeltape.app.Recording
import com.pixeltape.app.Recordings
import com.pixeltape.app.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(
    phase: Phase,
    settings: Settings,
    error: String?,
    recents: List<Recording>,
    onRecord: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onMic: (Boolean) -> Unit,
    onDeviceAudio: (Boolean) -> Unit,
    facecamOn: Boolean,
    onFacecam: () -> Unit,
    onTool: (Tool) -> Unit,
    onScreenshot: () -> Unit,
    onSeeAll: () -> Unit,
    onPlay: (Recording) -> Unit,
    onChanged: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.padding(top = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                // Adaptive launcher layers drawn by hand: Compose cannot load the mipmap directly.
                // The oversized layers are cropped so the logo fills the rounded square.
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)), Alignment.Center) {
                    Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.requiredSize(78.dp))
                    Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(78.dp))
                }
                Column(Modifier.padding(start = 14.dp)) {
                    Text("Pixel Tape", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("Capture every moment.", color = Pt.Muted)
                }
            }
        }
        item { RecordCard(phase, onRecord, onPause, onResume, onStop) }
        error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Capturing other apps' audio needs Android 10+.
                Pill(
                    "🔊  Device audio${if (settings.deviceAudio) " · On" else ""}", Modifier.weight(1f),
                    enabled = android.os.Build.VERSION.SDK_INT >= 29,
                ) { onDeviceAudio(!settings.deviceAudio) }
                MicPill(settings.mic, Modifier.weight(1f), onMic)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("📷", if (facecamOn) "Facecam · On" else "Facecam", soon = false, Modifier.weight(1f), onFacecam)
                Tile("📸", "Screenshot", soon = false, Modifier.weight(1f), onScreenshot)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("✂️", "Video Editor", soon = false, Modifier.weight(1f)) { onTool(Tool.Trim) }
                Tile("GIF", "GIF Maker", soon = false, Modifier.weight(1f)) { onTool(Tool.Gif) }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Recent recordings", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Text("See all ›", color = Pt.Blue, fontWeight = FontWeight.Medium, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onSeeAll).padding(8.dp))
            }
        }
        if (recents.isEmpty()) item { Text("No recordings yet.", color = Pt.Muted) }
        items(recents.take(3), key = { it.uri.toString() }) { RecordingRow(it, onPlay, onChanged) }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun RecordCard(phase: Phase, onRecord: () -> Unit, onPause: () -> Unit, onResume: () -> Unit, onStop: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Pt.CardBrush).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (phase == Phase.IDLE) {
            RecordDot(onRecord)
            Text("Start Recording", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        } else {
            Text(
                when (phase) { Phase.COUNTDOWN -> "Starting…"; Phase.PAUSED -> "Paused"; Phase.SHOT -> "Capturing…"; else -> "Recording" },
                fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (phase == Phase.PAUSED) PillButton("Resume", onResume)
                else if (phase == Phase.RECORDING) PillButton("Pause", onPause)
                PillButton("Stop", onStop, Pt.Red)
            }
        }
    }
}

@Composable
private fun RecordDot(onClick: () -> Unit) {
    Box(Modifier.size(60.dp).clip(CircleShape).background(Color.White).clickable(onClick = onClick), Alignment.Center) {
        Box(Modifier.size(50.dp).clip(CircleShape).background(Pt.Red))
    }
}

@Composable
private fun PillButton(label: String, onClick: () -> Unit, color: Color = Color(0x33FFFFFF)) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(color).clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp),
    ) { Text(label, fontWeight = FontWeight.SemiBold, color = Color.White) }
}

@Composable
private fun Pill(text: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(50)).background(Pt.Card).clickable(enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
    ) { Text(text, color = if (enabled) Pt.Text else Pt.Muted, fontSize = 14.sp) }
}

@Composable
private fun MicPill(on: Boolean, modifier: Modifier, onMic: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Pill("🎤  Microphone ${if (on) "· On" else "· Off"}", Modifier.fillMaxWidth(), true) { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Microphone on") }, { onMic(true); open = false })
            DropdownMenuItem({ Text("Microphone off") }, { onMic(false); open = false })
        }
    }
}

@Composable
fun Tile(glyph: String, label: String, soon: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(Pt.Card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(glyph, fontSize = 26.sp, color = if (soon) Pt.Muted else Pt.Text)
        Text(label, color = if (soon) Pt.Muted else Pt.Text)
        if (soon) Text("Soon", color = Pt.Muted, fontSize = 11.sp)
    }
}

@Composable
fun RecordingsScreen(recordings: List<Recording>, onPlay: (Recording) -> Unit, onChanged: () -> Unit) {
    var filter by remember { mutableStateOf<Int?>(null) } // null = all, 0 videos, 1 screenshots, 2 audio
    val shown = recordings.filter { filter == null || filter == (if (it.isAudio) 2 else if (it.isVideo) 0 else 1) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Recordings", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 20.dp)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(filter == null, { filter = null }, { Text("All") })
                FilterChip(filter == 0, { filter = 0 }, { Text("Videos") })
                FilterChip(filter == 1, { filter = 1 }, { Text("Photos") })
                FilterChip(filter == 2, { filter = 2 }, { Text("Audio") })
            }
        }
        if (shown.isEmpty()) item { Text("Nothing here yet.", color = Pt.Muted) }
        items(shown, key = { it.uri.toString() }) { RecordingRow(it, onPlay, onChanged) }
    }
}

@Composable
private fun RecordingRow(r: Recording, onPlay: (Recording) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var trimming by remember { mutableStateOf(false) }
    val thumb by produceState<Bitmap?>(null, r.uri) { value = withContext(Dispatchers.IO) { Recordings.thumbnail(ctx, r.uri) } }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { if (r.isVideo) onPlay(r) else open(ctx, r) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(120.dp).height(68.dp).clip(RoundedCornerShape(10.dp)).background(Pt.Card)) {
            thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (r.isAudio) Text("🎵", Modifier.align(Alignment.Center), fontSize = 28.sp)
            if (r.isVideo) Text(
                Recordings.duration(r.durationMs), fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color(0xAA000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(r.name.substringBeforeLast('.'), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(r.dateAddedSec * 1000)) +
                    " • ${if (r.isVideo) "${r.shortSide}p" else if (r.isAudio) "Audio" else if (r.name.endsWith(".gif", ignoreCase = true)) "GIF" else "Screenshot"} • ${Recordings.size(r.sizeBytes)}",
                color = Pt.Muted, fontSize = 13.sp,
            )
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
            DropdownMenu(menu, { menu = false }) {
                if (r.isVideo) DropdownMenuItem({ Text("Trim") }, { menu = false; trimming = true })
                DropdownMenuItem({ Text("Rename") }, { menu = false; renaming = true })
                DropdownMenuItem({ Text("Share") }, { menu = false; share(ctx, r) })
                DropdownMenuItem({ Text("Delete") }, { menu = false; deleting = true })
            }
        }
    }
    if (renaming) RenameDialog(r, { renaming = false }) { name ->
        if (!Recordings.rename(ctx, r, name)) android.widget.Toast.makeText(ctx, "Could not rename", android.widget.Toast.LENGTH_SHORT).show()
        renaming = false
        onChanged()
    }
    if (trimming) TrimScreen(r, { trimming = false }, onChanged)
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this file?") },
        text = { Text("This cannot be undone.") },
        confirmButton = { TextButton({ deleting = false; ctx.contentResolver.delete(r.uri, null, null); onChanged() }) { Text("Delete") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
    )
}

@Composable
private fun RenameDialog(r: Recording, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(r.name.substringBeforeLast('.')) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = { TextButton({ onConfirm(text) }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

private fun open(ctx: Context, r: Recording) {
    ctx.startActivity(
        Intent(Intent.ACTION_VIEW).setDataAndType(r.uri, r.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )
}

private fun share(ctx: Context, r: Recording) {
    val send = Intent(Intent.ACTION_SEND).setType(r.mime).putExtra(Intent.EXTRA_STREAM, r.uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, null))
}

@Composable
fun SettingsScreen(settings: Settings, onChange: (Settings) -> Unit, onBall: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Settings", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        SettingsSection("Appearance") {
            ChipRow("Theme", listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark"), settings.theme) { onChange(settings.copy(theme = it)) }
        }
        SettingsSection("Recording") {
            ChipRow("Resolution", RESOLUTIONS, settings.shortSide) { onChange(settings.copy(shortSide = it)) }
            ChipRow("Quality", listOf(0 to "Adaptive", 1 to "Low", 2 to "Medium", 3 to "High"), settings.quality) { onChange(settings.copy(quality = it)) }
            ChipRow("Frame rate", listOf(24 to "24 fps", 30 to "30 fps", 60 to "60 fps"), settings.fps) { onChange(settings.copy(fps = it)) }
            ChipRow("Orientation", listOf(0 to "Adaptive", 1 to "Portrait", 2 to "Landscape"), settings.orientation) { onChange(settings.copy(orientation = it)) }
            ChipRow("Countdown", listOf(0 to "Off", 3 to "3s", 5 to "5s", 10 to "10s"), settings.countdown) { onChange(settings.copy(countdown = it)) }
            SwitchRow("GIF recorder", "Save each recording as a GIF (first 30 s)", settings.gifMode) { onChange(settings.copy(gifMode = it)) }
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                SwitchRow("Always record entire screen", "Skips the \"share one app\" choice", settings.entireScreen) { onChange(settings.copy(entireScreen = it)) }
            }
        }
        SettingsSection("Control") {
            SwitchRow("Recording setup dialog", "Ask for audio and resolution before recording", settings.setupDialog) { onChange(settings.copy(setupDialog = it)) }
            SwitchRow("Hide floating ball while recording", "Keeps the ball out of your video", settings.hideBall) { onChange(settings.copy(hideBall = it)) }
            SwitchRow("Notification bar", "Keeps Record, Screenshot, Tools and Home in the shade", settings.notifBar) { onChange(settings.copy(notifBar = it)) }
            SwitchRow("Shake to start or stop", "Works while the notification bar or ball is on", settings.shake) { onChange(settings.copy(shake = it)) }
            SwitchRow("Pop-up after screenshots", "Show a message when a screenshot is saved", settings.shotPopup) { onChange(settings.copy(shotPopup = it)) }
        }
        SettingsSection("Floating tools") {
            SwitchRow("Floating ball", "Quick controls over other apps", settings.ball, onBall)
            SwitchRow("Screenshot button", "In the ball menu", settings.menuShot) { onChange(settings.copy(menuShot = it)) }
            SwitchRow("Facecam button", "In the ball menu", settings.menuFacecam) { onChange(settings.copy(menuFacecam = it)) }
            SwitchRow("Brush button", "In the ball menu", settings.menuBrush) { onChange(settings.copy(menuBrush = it)) }
        }
        StorageSection()
        AboutSection()
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), color = Pt.Blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, modifier = Modifier.padding(start = 4.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Pt.Card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
    }
}

@Composable
private fun ChipRow(label: String, options: List<Pair<Int, String>>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontWeight = FontWeight.Medium)
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (v, l) -> FilterChip(selected == v, { onSelect(v) }, { Text(l, softWrap = false) }) }
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Pt.Muted, fontSize = 13.sp)
        }
        Switch(checked, onChange)
    }
}

val RESOLUTIONS = listOf(480 to "480p", 720 to "720p", 1080 to "1080p", 0 to "Auto")

/** Asked before a recording started from Home. Mute switches both audio sources off. */
@Composable
fun SetupDialog(settings: Settings, onChange: (Settings) -> Unit, onStart: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Recording setup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SwitchRow("Device audio", "Record sound from the device", settings.deviceAudio && android.os.Build.VERSION.SDK_INT >= 29) {
                    onChange(settings.copy(deviceAudio = it, mic = settings.mic && !it))
                }
                SwitchRow("Microphone", "Record voice and external sound", settings.mic) { onChange(settings.copy(mic = it, deviceAudio = settings.deviceAudio && !it)) }
                SwitchRow("Mute", "No audio at all", !settings.mic && !settings.deviceAudio) { if (it) onChange(settings.copy(mic = false, deviceAudio = false)) }
                ChipRow("Resolution", RESOLUTIONS, settings.shortSide) { onChange(settings.copy(shortSide = it)) }
            }
        },
        confirmButton = { TextButton(onStart) { Text("Start") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun StorageSection() {
    val ctx = LocalContext.current
    var folder by remember { mutableStateOf(Settings.folder(ctx)) }
    var editing by remember { mutableStateOf(false) }
    val free = remember { android.os.Environment.getExternalStorageDirectory().usableSpace }
    SettingsSection("Storage") {
        Column(Modifier.fillMaxWidth().clickable { editing = true }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Save location", fontWeight = FontWeight.Medium)
            Text("Movies, Pictures and Music / $folder", color = Pt.Blue, fontSize = 14.sp)
            Text("${Recordings.size(free)} free", color = Pt.Muted, fontSize = 13.sp)
        }
    }
    if (editing) {
        var text by remember { mutableStateOf(folder) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Save folder name") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, supportingText = { Text("Existing files stay in the old folder") }) },
            confirmButton = { TextButton({ Settings.setFolder(ctx, text); folder = Settings.folder(ctx); editing = false }) { Text("Save") } },
            dismissButton = { TextButton({ editing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AboutSection() {
    val ctx = LocalContext.current
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    SettingsSection("About") {
        Column(Modifier.fillMaxWidth().clickable {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Allow background activity", fontWeight = FontWeight.Medium)
            Text("Stops the system from ending a long recording", color = Pt.Muted, fontSize = 13.sp)
        }
        Column(Modifier.fillMaxWidth().clickable {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Try Pixel Tape, a free screen recorder.")
            ctx.startActivity(Intent.createChooser(send, null))
        }) { Text("Share app", fontWeight = FontWeight.Medium) }
        Row { Text("Version", Modifier.weight(1f), fontWeight = FontWeight.Medium); Text(version, color = Pt.Muted) }
    }
}
