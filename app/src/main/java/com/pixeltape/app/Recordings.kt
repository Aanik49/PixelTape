package com.pixeltape.app

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import java.util.Locale

data class Recording(
    val uri: Uri,
    val name: String,
    val dateAddedSec: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val shortSide: Int,
    val isVideo: Boolean = true,
    val isAudio: Boolean = false,
) {
    val mime get() = if (isAudio) "audio/mp4" else if (isVideo) "video/mp4" else if (name.endsWith(".gif", ignoreCase = true)) "image/gif" else "image/png"
}

object Recordings {
    /** Files this app created are readable without a media permission (scoped storage). */
    fun load(ctx: Context): List<Recording> = (loadVideos(ctx) + loadScreenshots(ctx) + loadAudio(ctx)).sortedByDescending { it.dateAddedSec }

    private fun loadScreenshots(ctx: Context): List<Recording> {
        val out = mutableListOf<Recording>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE, MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT,
        )
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection,
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.IS_PENDING} = 0",
            arrayOf("Pictures/${Settings.folder(ctx)}%"), null,
        )?.use { c ->
            while (c.moveToNext()) {
                out += Recording(
                    uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                    name = c.getString(1), dateAddedSec = c.getLong(2), durationMs = 0,
                    sizeBytes = c.getLong(3), shortSide = minOf(c.getInt(4), c.getInt(5)), isVideo = false,
                )
            }
        }
        return out
    }

    private fun loadAudio(ctx: Context): List<Recording> {
        val out = mutableListOf<Recording>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.SIZE,
        )
        ctx.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection,
            "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Audio.Media.IS_PENDING} = 0",
            arrayOf("Music/${Settings.folder(ctx)}%"), null,
        )?.use { c ->
            while (c.moveToNext()) {
                out += Recording(
                    uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                    name = c.getString(1), dateAddedSec = c.getLong(2), durationMs = c.getLong(3),
                    sizeBytes = c.getLong(4), shortSide = 0, isVideo = false, isAudio = true,
                )
            }
        }
        return out
    }

    private fun loadVideos(ctx: Context): List<Recording> {
        val out = mutableListOf<Recording>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT,
        )
        ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection,
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Video.Media.IS_PENDING} = 0",
            arrayOf("Movies/${Settings.folder(ctx)}%"), "${MediaStore.Video.Media.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                out += Recording(
                    uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                    name = c.getString(1),
                    dateAddedSec = c.getLong(2),
                    durationMs = c.getLong(3),
                    sizeBytes = c.getLong(4),
                    shortSide = minOf(c.getInt(5), c.getInt(6)),
                )
            }
        }
        return out
    }

    fun thumbnail(ctx: Context, uri: Uri): Bitmap? =
        if (Build.VERSION.SDK_INT >= 29) runCatching { ctx.contentResolver.loadThumbnail(uri, Size(320, 180), null) }.getOrNull()
        else null // shortcut: no thumbnails below API 29, add MediaMetadataRetriever if needed

    /** Renames a file this app owns; keeps the extension. Returns false if the name is blank or the update fails. */
    fun rename(ctx: Context, r: Recording, newBase: String): Boolean {
        val base = newBase.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (base.isEmpty()) return false
        val ext = r.name.substringAfterLast('.', "")
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, if (ext.isEmpty()) base else "$base.$ext")
        }
        return runCatching { ctx.contentResolver.update(r.uri, values, null, null) > 0 }.getOrDefault(false)
    }

    fun duration(ms: Long): String = "%02d:%02d".format(Locale.US, ms / 60000, ms / 1000 % 60)
    fun size(bytes: Long): String =
        if (bytes >= 1_048_576) "%.0f MB".format(Locale.US, bytes / 1_048_576.0) else "%.0f KB".format(Locale.US, bytes / 1024.0)
}
