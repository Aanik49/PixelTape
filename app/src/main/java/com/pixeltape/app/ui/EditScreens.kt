@file:OptIn(UnstableApi::class)

package com.pixeltape.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Transformer
import com.pixeltape.app.Recording
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Text(label)
        Slider(value, onChange, valueRange = range)
    }
}

/** Rotate, flip, speed, mute and colour tweaks; saved as a new video. The original stays untouched. */
@Composable
fun EditVideoScreen(r: Recording, onClose: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    var turns by remember { mutableIntStateOf(0) }
    var flip by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var mute by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(0f) }
    var saving by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Transformer?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Pt.Bg).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Edit video", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall, color = Pt.Text)
            Text(r.name.substringBeforeLast('.'), color = Pt.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ turns = (turns + 1) % 4 }) { Text("Rotate 90° (${turns * 90}°)") }
                OutlinedButton({ flip = !flip }) { Text(if (flip) "Flipped" else "Flip") }
            }
            Text("Speed", color = Pt.Text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.5f, 1f, 1.5f, 2f).forEach { FilterChip(speed == it, { speed = it }, { Text("${it}x") }) }
            }
            LabeledSlider("Brightness", brightness, -0.5f..0.5f) { brightness = it }
            LabeledSlider("Contrast", contrast, -0.5f..0.5f) { contrast = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Remove sound", Modifier.weight(1f), color = Pt.Text)
                Switch(mute, { mute = it })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClose, Modifier.weight(1f)) { Text("Cancel") }
                Button({
                    saving = true
                    job = ToolOps.editVideo(ctx, r, turns * 90f, flip, speed, mute, brightness, contrast) { ok ->
                        saving = false; job = null
                        Toast.makeText(ctx, if (ok) "Edited video saved" else "Could not edit video", Toast.LENGTH_SHORT).show()
                        if (ok) { onSaved(); onClose() }
                    }
                }, Modifier.weight(1f), enabled = !saving) { Text(if (saving) "Saving…" else "Save") }
            }
        }
    }
}

private fun colorMatrix(brightness: Float, contrast: Float, saturation: Float): ColorMatrix {
    val sat = ColorMatrix().apply { setSaturation(saturation) }
    val c = 1f + contrast
    val b = brightness * 255f
    val cb = ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, b + 128f * (1 - c), 0f, c, 0f, 0f, b + 128f * (1 - c), 0f, 0f, c, 0f, b + 128f * (1 - c), 0f, 0f, 0f, 1f, 0f))
    sat.postConcat(cb)
    return sat
}

private val RATIOS = listOf("Original" to 0f, "1:1" to 1f, "4:3" to 4f / 3f, "16:9" to 16f / 9f, "9:16" to 9f / 16f)

/** Rotate, flip, centre-crop to a ratio, brightness, contrast, saturation; saved as a new PNG. */
@Composable
fun EditPhotoScreen(r: Recording, onClose: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val source by produceState<Bitmap?>(null, r.uri) {
        value = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(r.uri)?.use { BitmapFactory.decodeStream(it) } }
    }
    var turns by remember { mutableIntStateOf(0) }
    var flip by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(0f) }
    var brightness by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var saving by remember { mutableStateOf(false) }

    /** The result of every control, applied to the full-size bitmap. */
    fun render(src: Bitmap): Bitmap {
        val m = Matrix().apply { postRotate(turns * 90f); if (flip) postScale(-1f, 1f) }
        val turned = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        var w = turned.width; var h = turned.height
        if (ratio > 0f) { if (w.toFloat() / h > ratio) w = (h * ratio).toInt() else h = (w / ratio).toInt() }
        val cropped = Bitmap.createBitmap(turned, (turned.width - w) / 2, (turned.height - h) / 2, w, h)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(cropped, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(colorMatrix(brightness, contrast, saturation)) })
        return out
    }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Pt.Bg).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Edit photo", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall, color = Pt.Text)
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).clipToBounds(), Alignment.Center) {
                // Live preview: rotation, flip and colour only; the crop is applied when saving and shown as a ratio chip.
                source?.let { bmp ->
                    Image(
                        bmp.asImageBitmap(), null,
                        Modifier.fillMaxWidth().heightIn(max = 300.dp).padding(8.dp).graphicsLayer(rotationZ = turns * 90f, scaleX = if (flip) -1f else 1f),
                        contentScale = ContentScale.Fit,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(colorMatrix(brightness, contrast, saturation).array)),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ turns = (turns + 1) % 4 }) { Text("Rotate 90°") }
                OutlinedButton({ flip = !flip }) { Text(if (flip) "Flipped" else "Flip") }
            }
            Text("Crop to", color = Pt.Text)
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RATIOS.forEach { (l, v) -> FilterChip(ratio == v, { ratio = v }, { Text(l, softWrap = false) }) }
            }
            LabeledSlider("Brightness", brightness, -0.5f..0.5f) { brightness = it }
            LabeledSlider("Contrast", contrast, -0.5f..0.5f) { contrast = it }
            LabeledSlider("Saturation", saturation, 0f..2f) { saturation = it }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClose, Modifier.weight(1f)) { Text("Cancel") }
                Button({
                    val src = source ?: return@Button
                    saving = true
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                val file = java.io.File(ctx.cacheDir, "photo_edit.png")
                                file.outputStream().use { render(src).compress(Bitmap.CompressFormat.PNG, 100, it) }
                                ToolOps.save(ctx, ToolOps.newName("edit") + ".png", "image/png", file)
                            }.getOrDefault(false)
                        }
                        saving = false
                        Toast.makeText(ctx, if (ok) "Edited photo saved" else "Could not edit photo", Toast.LENGTH_SHORT).show()
                        if (ok) { onSaved(); onClose() }
                    }
                }, Modifier.weight(1f), enabled = !saving && source != null) { Text(if (saving) "Saving…" else "Save") }
            }
        }
    }
}
