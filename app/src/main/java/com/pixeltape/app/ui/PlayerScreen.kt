package com.pixeltape.app.ui

import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pixeltape.app.Recording

/** Full-screen playback with the platform VideoView; no extra dependency. */
@Composable
fun PlayerScreen(recording: Recording, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                VideoView(ctx).apply {
                    val controls = MediaController(ctx)
                    controls.setAnchorView(this)
                    setMediaController(controls)
                    setVideoURI(recording.uri)
                    setOnPreparedListener { start() }
                    setOnErrorListener { _, _, _ -> onClose(); true }
                }
            },
            onRelease = { it.stopPlayback() },
        )
        IconButton(onClose, Modifier.align(Alignment.TopStart).padding(top = 32.dp, start = 8.dp)) {
            Icon(Icons.Default.Close, "Close", tint = Color.White)
        }
    }
}
