@file:OptIn(UnstableApi::class)

package com.pixeltape.app.ui

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import android.widget.Toast
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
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
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.pixeltape.app.Recording
import com.pixeltape.app.Recordings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Cuts a clip to a start/end range and saves it as a new file; the original stays untouched. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimScreen(r: Recording, onClose: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val total = r.durationMs.coerceAtLeast(1000L).toFloat()
    var range by remember { mutableStateOf(0f..total) }
    var saving by remember { mutableStateOf(false) }
    var video by remember { mutableStateOf<VideoView?>(null) }
    var transformer by remember { mutableStateOf<Transformer?>(null) }

    // Stop an export that is still running if the screen goes away.
    DisposableEffect(Unit) { onDispose { transformer?.cancel() } }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !saving, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize().background(Pt.Bg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Trim", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
            AndroidView<VideoView>(
                factory = { c -> VideoView(c).apply { setVideoURI(r.uri); setOnPreparedListener { seekTo(0) }; video = this } },
                modifier = Modifier.fillMaxWidth().weight(1f),
                onRelease = { it.stopPlayback() },
            )
            RangeSlider(
                range, { new ->
                    // Show the frame at whichever handle moved.
                    video?.seekTo((if (new.start != range.start) new.start else new.endInclusive).toInt())
                    range = new
                },
                valueRange = 0f..total, enabled = !saving,
            )
            Text("${Recordings.duration(range.start.toLong())} – ${Recordings.duration(range.endInclusive.toLong())}  (${Recordings.duration((range.endInclusive - range.start).toLong())})", color = Pt.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClose, Modifier.weight(1f), enabled = !saving) { Text("Cancel") }
                Button(
                    {
                        saving = true
                        val out = File(ctx.cacheDir, "trim.mp4").also { it.delete() }
                        val clip = MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(range.start.toLong()).setEndPositionMs(range.endInclusive.toLong()).build()
                        transformer = Transformer.Builder(ctx).addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { saveTrimmed(ctx, r, out) }
                                    saving = false
                                    Toast.makeText(ctx, if (ok) "Trimmed clip saved" else "Could not save clip", Toast.LENGTH_SHORT).show()
                                    if (ok) { onSaved(); onClose() }
                                }
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                saving = false
                                Toast.makeText(ctx, "Trim failed", Toast.LENGTH_SHORT).show()
                            }
                        }).build().also {
                            it.start(MediaItem.Builder().setUri(r.uri).setClippingConfiguration(clip).build(), out.absolutePath)
                        }
                    },
                    Modifier.weight(1f), enabled = !saving && range.endInclusive - range.start >= 500f,
                ) { Text(if (saving) "Saving…" else "Save copy") }
            }
        }
    }
}

private fun saveTrimmed(ctx: Context, r: Recording, file: File): Boolean {
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, r.name.substringBeforeLast('.') + "_trim.mp4")
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/PixelTape")
        put(MediaStore.Video.Media.IS_PENDING, 1)
    }
    val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        ctx.contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
        ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        true
    } catch (e: Exception) {
        ctx.contentResolver.delete(uri, null, null)
        false
    } finally {
        file.delete()
    }
}
