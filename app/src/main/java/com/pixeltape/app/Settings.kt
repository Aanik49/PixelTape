package com.pixeltape.app

import android.content.Context

/** Recording options, persisted so the Quick Settings tile records with the last-used choices. */
data class Settings(
    val mic: Boolean = false,
    val deviceAudio: Boolean = false,
    val shortSide: Int = 720,
    val fps: Int = 30,
    val countdown: Int = 3, // seconds before recording starts; 0 = off
    val ball: Boolean = false,
    val entireScreen: Boolean = true, // Android 14+: skip the "share one app / entire screen" picker
    val quality: Int = 0, // 0 adaptive, 1 low, 2 medium, 3 high: scales the video bitrate
    val orientation: Int = 0, // 0 adaptive (follows the screen), 1 portrait, 2 landscape
    val hideBall: Boolean = true, // hide the floating ball while recording
    val shotPopup: Boolean = true, // toast after a screenshot is saved
    val setupDialog: Boolean = true, // ask for audio and resolution before each recording started from Home
    val notifBar: Boolean = true, // control bar stays in the notification shade until Exit
    val shake: Boolean = false, // shake the phone to start or stop; runs inside the floating ball service
    val gifMode: Boolean = false, // convert each recording to a GIF (first 30 s) and drop the video
    val menuShot: Boolean = true, // which buttons the floating ball menu shows
    val menuFacecam: Boolean = true,
    val menuBrush: Boolean = true,
    val theme: Int = 0, // ui.ThemeMode: 0 system, 1 light, 2 dark
) {
    companion object {
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("pixeltape", Context.MODE_PRIVATE)

        /** Folder name under Movies, Pictures and Music where everything is saved. */
        fun folder(ctx: Context): String = prefs(ctx).getString("folder", "PixelTape")!!.ifBlank { "PixelTape" }

        fun setFolder(ctx: Context, name: String) {
            prefs(ctx).edit().putString("folder", name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").trim('.', ' ')).apply()
        }

        fun load(ctx: Context): Settings = prefs(ctx).let {
            Settings(
                mic = it.getBoolean("mic", false),
                deviceAudio = it.getBoolean("device_audio", false),
                shortSide = it.getInt("short_side", 720),
                fps = it.getInt("fps", 30),
                // Older versions stored an on/off switch under "countdown"; on meant 3 seconds.
                countdown = if (it.contains("countdown_s")) it.getInt("countdown_s", 3) else if (it.getBoolean("countdown", true)) 3 else 0,
                ball = it.getBoolean("ball", false),
                entireScreen = it.getBoolean("entire_screen", true),
                theme = it.getInt("theme", 0),
                notifBar = it.getBoolean("notif_bar", true),
                shake = it.getBoolean("shake", false),
                gifMode = it.getBoolean("gif_mode", false),
                menuShot = it.getBoolean("menu_shot", true),
                menuFacecam = it.getBoolean("menu_facecam", true),
                menuBrush = it.getBoolean("menu_brush", true),
                quality = it.getInt("quality", 0),
                orientation = it.getInt("orientation", 0),
                hideBall = it.getBoolean("hide_ball", true),
                shotPopup = it.getBoolean("shot_popup", true),
                setupDialog = it.getBoolean("setup_dialog", true),
            )
        }

        fun save(ctx: Context, s: Settings) {
            prefs(ctx).edit()
                .putBoolean("mic", s.mic).putBoolean("device_audio", s.deviceAudio).putInt("short_side", s.shortSide)
                .putInt("fps", s.fps).putInt("countdown_s", s.countdown).putBoolean("ball", s.ball)
                .putBoolean("entire_screen", s.entireScreen).putInt("theme", s.theme)
                .putInt("quality", s.quality).putInt("orientation", s.orientation).putBoolean("hide_ball", s.hideBall)
                .putBoolean("shot_popup", s.shotPopup).putBoolean("setup_dialog", s.setupDialog)
                .putBoolean("notif_bar", s.notifBar).putBoolean("shake", s.shake).putBoolean("gif_mode", s.gifMode).putBoolean("menu_shot", s.menuShot)
                .putBoolean("menu_facecam", s.menuFacecam).putBoolean("menu_brush", s.menuBrush).apply()
        }
    }
}
