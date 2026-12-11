package com.pixeltape.app

import android.content.Context

/** Recording options, persisted so the Quick Settings tile records with the last-used choices. */
data class Settings(
    val mic: Boolean = false,
    val deviceAudio: Boolean = false,
    val shortSide: Int = 720,
    val fps: Int = 30,
    val countdown: Boolean = true,
    val ball: Boolean = false,
) {
    companion object {
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("pixeltape", Context.MODE_PRIVATE)

        fun load(ctx: Context): Settings = prefs(ctx).let {
            Settings(
                mic = it.getBoolean("mic", false),
                deviceAudio = it.getBoolean("device_audio", false),
                shortSide = it.getInt("short_side", 720),
                fps = it.getInt("fps", 30),
                countdown = it.getBoolean("countdown", true),
                ball = it.getBoolean("ball", false),
            )
        }

        fun save(ctx: Context, s: Settings) {
            prefs(ctx).edit()
                .putBoolean("mic", s.mic).putBoolean("device_audio", s.deviceAudio).putInt("short_side", s.shortSide)
                .putInt("fps", s.fps).putBoolean("countdown", s.countdown).putBoolean("ball", s.ball).apply()
        }
    }
}
