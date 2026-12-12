@file:OptIn(UnstableApi::class)

package com.pixeltape.app.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Transformer
import com.pixeltape.app.Recording
import com.pixeltape.app.Recordings

enum class Tool(val label: String) { Trim("trim"), Compress("compress"), Merge("merge"), Gif("make a GIF from"), Audio("extract audio from"), Edit("edit"), Photo("edit") }

@Composable
fun ToolsScreen(recordings: List<Recording>, request: Tool?, onRequestHandled: () -> Unit, onBrush: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var picking by remember { mutableStateOf<Tool?>(null) }
    var trimming by remember { mutableStateOf<Recording?>(null) }
    var gifFor by remember { mutableStateOf<Recording?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Transformer?>(null) }
    val videos = recordings.filter { it.isVideo }
    val photos = recordings.filter { !it.isVideo && !it.isAudio && !it.name.endsWith(".gif", ignoreCase = true) }
    var editing by remember { mutableStateOf<Recording?>(null) }
    var editingPhoto by remember { mutableStateOf<Recording?>(null) }

    // A Home tile can open a tool directly.
    LaunchedEffect(request) { if (request != null) { picking = request; onRequestHandled() } }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    fun finished(ok: Boolean, what: String) {
        working = null; job = null
        Toast.makeText(ctx, if (ok) "$what saved" else "Could not make $what", Toast.LENGTH_SHORT).show()
        if (ok) onChanged()
    }

    picking?.let { tool ->
        VideoPicker(tool, if (tool == Tool.Photo) photos else videos, { picking = null }) { chosen ->
            picking = null
            when (tool) {
                Tool.Trim -> trimming = chosen.first()
                Tool.Gif -> gifFor = chosen.first()
                Tool.Compress -> { working = "Compressing…"; job = ToolOps.compress(ctx, chosen.first()) { finished(it, "Compressed copy") } }
                Tool.Edit -> editing = chosen.first()
                Tool.Photo -> editingPhoto = chosen.first()
                Tool.Audio -> {
                    working = "Extracting audio…"
                    Thread {
                        val ok = ToolOps.toAudio(ctx, chosen.first())
                        android.os.Handler(ctx.mainLooper).post { finished(ok, "Audio file") }
                    }.start()
                }
                Tool.Merge -> { working = "Merging…"; job = ToolOps.merge(ctx, chosen) { finished(it, "Merged video") } }
            }
        }
    }
    editing?.let { EditVideoScreen(it, { editing = null }, onChanged) }
    editingPhoto?.let { EditPhotoScreen(it, { editingPhoto = null }, onChanged) }
    trimming?.let { TrimScreen(it, { trimming = null }, onChanged) }
    gifFor?.let { TrimScreen(it, { gifFor = null }, onChanged, gif = true) }
    working?.let {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(it) },
            text = { CircularProgressIndicator() },
            confirmButton = { TextButton({ job?.cancel(); job = null; working = null }) { Text("Cancel") } },
        )
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Tools", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("✂️", "Trim", soon = false, Modifier.weight(1f)) { picking = Tool.Trim }
            Tile("🗜", "Compress", soon = false, Modifier.weight(1f)) { picking = Tool.Compress }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("🎞", "Merge", soon = false, Modifier.weight(1f)) { picking = Tool.Merge }
            Tile("GIF", "Video to GIF", soon = false, Modifier.weight(1f)) { picking = Tool.Gif }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("🎬", "Edit Video", soon = false, Modifier.weight(1f)) { picking = Tool.Edit }
            Tile("🖼", "Edit Photo", soon = false, Modifier.weight(1f)) { picking = Tool.Photo }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("🖌", "Brush", soon = false, Modifier.weight(1f), onBrush)
            Tile("🎵", "Video to Audio", soon = false, Modifier.weight(1f)) { picking = Tool.Audio }
        }
    }
}

/** Lists videos; Merge allows several (joined in the order tapped), the other tools take one. */
@Composable
private fun VideoPicker(tool: Tool, videos: List<Recording>, onDismiss: () -> Unit, onPick: (List<Recording>) -> Unit) {
    val multi = tool == Tool.Merge
    val chosen = remember { mutableStateListOf<Recording>() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (multi) "Pick videos to merge" else if (tool == Tool.Photo) "Pick a photo to ${tool.label}" else "Pick a video to ${tool.label}") },
        text = {
            if (videos.isEmpty()) Text("No recordings yet.")
            else LazyColumn {
                items(videos, key = { it.uri.toString() }) { v ->
                    val n = chosen.indexOf(v) + 1
                    Text(
                        (if (n > 0) "$n.  " else "") + v.name.substringBeforeLast('.') + if (v.isVideo) "  (${Recordings.duration(v.durationMs)})" else "",
                        Modifier.fillMaxWidth().clickable {
                            if (!multi) onPick(listOf(v)) else if (n > 0) chosen.remove(v) else chosen.add(v)
                        }.padding(vertical = 12.dp),
                        color = if (n > 0) Pt.Blue else androidx.compose.ui.graphics.Color.Unspecified,
                    )
                }
            }
        },
        confirmButton = { if (multi) TextButton({ onPick(chosen.toList()) }, enabled = chosen.size >= 2) { Text("Merge") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
