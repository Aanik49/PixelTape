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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixeltape.app.RecorderState.Phase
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
    onScreenshot: () -> Unit,
    onSeeAll: () -> Unit,
    onPlay: (Recording) -> Unit,
    onChanged: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(Modifier.padding(top = 20.dp)) {
                Text("Pixel Tape", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("Capture every moment.", color = Pt.Muted)
            }
        }
        item { RecordCard(phase, onRecord, onPause, onResume, onStop) }
        error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Pill("🔊  Device audio", Modifier.weight(1f), enabled = false) {}
                MicPill(settings.mic, Modifier.weight(1f), onMic)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("📷", "Facecam", soon = true, Modifier.weight(1f))
                Tile("📸", "Screenshot", soon = false, Modifier.weight(1f), onScreenshot)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("✂️", "Video Editor", soon = true, Modifier.weight(1f))
                Tile("GIF", "GIF Maker", soon = true, Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Recent recordings", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Text("See all ›", color = Pt.Blue, modifier = Modifier.clickable(onClick = onSeeAll))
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
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Pt.CardBrush).padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (phase == Phase.IDLE) {
            RecordDot(onRecord)
            Text("Start Recording", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        } else {
            Text(
                when (phase) { Phase.COUNTDOWN -> "Starting…"; Phase.PAUSED -> "Paused"; Phase.SHOT -> "Capturing…"; else -> "Recording" },
                fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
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
    Box(Modifier.size(84.dp).clip(CircleShape).background(Color.White).clickable(onClick = onClick), Alignment.Center) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(Pt.Red))
    }
}

@Composable
private fun PillButton(label: String, onClick: () -> Unit, color: Color = Color(0x33FFFFFF)) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(color).clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp),
    ) { Text(label, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun Pill(text: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(50)).background(Pt.Card).clickable(enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
    ) { Text(text, color = if (enabled) Color.White else Pt.Muted, fontSize = 14.sp) }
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
        modifier.clip(RoundedCornerShape(16.dp)).background(Pt.Card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(glyph, fontSize = 26.sp, color = if (soon) Pt.Muted else Color.White)
        Text(label, color = if (soon) Pt.Muted else Color.White)
        if (soon) Text("Soon", color = Pt.Muted, fontSize = 11.sp)
    }
}

@Composable
fun RecordingsScreen(recordings: List<Recording>, onPlay: (Recording) -> Unit, onChanged: () -> Unit) {
    var filter by remember { mutableStateOf<Boolean?>(null) } // null = all, true = videos, false = screenshots
    val shown = recordings.filter { filter == null || it.isVideo == filter }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Recordings", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 20.dp)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(filter == null, { filter = null }, { Text("All") })
                FilterChip(filter == true, { filter = true }, { Text("Videos") })
                FilterChip(filter == false, { filter = false }, { Text("Screenshots") })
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
            if (r.isVideo) Text(
                Recordings.duration(r.durationMs), fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color(0xAA000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(r.name.substringBeforeLast('.'), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(r.dateAddedSec * 1000)) +
                    " • ${if (r.isVideo) "${r.shortSide}p" else "Screenshot"} • ${Recordings.size(r.sizeBytes)}",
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
fun ToolsScreen(recordings: List<Recording>, onChanged: () -> Unit) {
    var picking by remember { mutableStateOf(false) }
    var trimming by remember { mutableStateOf<Recording?>(null) }
    val videos = recordings.filter { it.isVideo }
    if (picking) AlertDialog(
        onDismissRequest = { picking = false },
        title = { Text("Pick a video to trim") },
        text = {
            if (videos.isEmpty()) Text("No recordings yet.")
            else LazyColumn {
                items(videos, key = { it.uri.toString() }) {
                    Text(
                        "${it.name.substringBeforeLast('.')}  (${Recordings.duration(it.durationMs)})",
                        Modifier.fillMaxWidth().clickable { picking = false; trimming = it }.padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton({ picking = false }) { Text("Cancel") } },
    )
    trimming?.let { TrimScreen(it, { trimming = null }, onChanged) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Tools", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("✂️", "Trim", soon = false, Modifier.weight(1f)) { picking = true }
            Tile("🗜", "Compress", soon = true, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("🎞", "Merge", soon = true, Modifier.weight(1f))
            Tile("GIF", "Video to GIF", soon = true, Modifier.weight(1f))
        }
    }
}

@Composable
fun SettingsScreen(settings: Settings, onChange: (Settings) -> Unit, onBall: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Settings", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Resolution", color = Pt.Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(720, 1080).forEach { FilterChip(settings.shortSide == it, { onChange(settings.copy(shortSide = it)) }, { Text("${it}p") }) }
        }
        Text("Frame rate", color = Pt.Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(30, 60).forEach { FilterChip(settings.fps == it, { onChange(settings.copy(fps = it)) }, { Text("$it fps") }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("3-second countdown", Modifier.weight(1f))
            Switch(settings.countdown, { onChange(settings.copy(countdown = it)) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Floating ball", Modifier.weight(1f))
            Switch(settings.ball, onBall)
        }
        Text("Videos: Movies/PixelTape. Screenshots: Pictures/PixelTape.", color = Pt.Muted, fontSize = 13.sp)
    }
}
