@file:OptIn(UnstableApi::class)

package com.pixeltape.app.ui

import android.widget.Toast
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Transformer
import com.pixeltape.app.Recording
import com.pixeltape.app.Recordings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val GIF_MAX_MS = 10_000f

/**
 * Pick a start/end range of a clip and save it as a new file: a trimmed video, or with [gif] a looping GIF
 * of at most 10 seconds. The original stays untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimScreen(r: Recording, onClose: () -> Unit, onSaved: () -> Unit, gif: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val total = r.durationMs.coerceAtLeast(1000L).toFloat()
    var range by remember { mutableStateOf(0f..(if (gif) minOf(total, GIF_MAX_MS) else total)) }
    var saving by remember { mutableStateOf(false) }
    var video by remember { mutableStateOf<VideoView?>(null) }
    var transformer by remember { mutableStateOf<Transformer?>(null) }

    // Stop an export that is still running if the screen goes away.
    DisposableEffect(Unit) { onDispose { transformer?.cancel() } }

    fun finished(ok: Boolean, what: String) {
        saving = false
        Toast.makeText(ctx, if (ok) "$what saved" else "Could not save $what", Toast.LENGTH_SHORT).show()
        if (ok) { onSaved(); onClose() }
    }

    fun save() {
        saving = true
        val s = range.start.toLong()
        val e = range.endInclusive.toLong()
        if (gif) {
            scope.launch { finished(withContext(Dispatchers.IO) { ToolOps.gif(ctx, r.uri, s, e) }, "GIF") }
        } else {
            val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s).setEndPositionMs(e).build()
            transformer = ToolOps.export(ctx, r.name.substringBeforeLast('.') + "_trim", start = { t, path ->
                t.start(MediaItem.Builder().setUri(r.uri).setClippingConfiguration(clip).build(), path)
            }, done = { finished(it, "Trimmed clip") })
        }
    }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !saving, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize().background(Pt.Bg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (gif) "GIF Maker" else "Trim", style = MaterialTheme.typography.headlineSmall)
            AndroidView<VideoView>(
                factory = { c -> VideoView(c).apply { setVideoURI(r.uri); setOnPreparedListener { seekTo(0) }; video = this } },
                modifier = Modifier.fillMaxWidth().weight(1f),
                onRelease = { it.stopPlayback() },
            )
            RangeSlider(
                range, { new ->
                    // Show the frame at whichever handle moved; a GIF range is capped at 10 s.
                    val moved = if (new.start != range.start) new.start else new.endInclusive
                    video?.seekTo(moved.toInt())
                    range = if (gif && new.endInclusive - new.start > GIF_MAX_MS) {
                        if (new.start != range.start) new.start..(new.start + GIF_MAX_MS) else (new.endInclusive - GIF_MAX_MS)..new.endInclusive
                    } else new
                },
                valueRange = 0f..total, enabled = !saving,
            )
            Text(
                "${Recordings.duration(range.start.toLong())} – ${Recordings.duration(range.endInclusive.toLong())}  " +
                    "(${Recordings.duration((range.endInclusive - range.start).toLong())})" + if (gif) "  max 10s" else "",
                color = Pt.Muted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClose, Modifier.weight(1f), enabled = !saving) { Text("Cancel") }
                Button(
                    { save() },
                    Modifier.weight(1f), enabled = !saving && range.endInclusive - range.start >= 500f,
                ) { Text(if (saving) "Saving…" else if (gif) "Make GIF" else "Save copy") }
            }
        }
    }
}
