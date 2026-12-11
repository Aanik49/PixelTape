# PixelTape

Free, offline Android screen recorder. Kotlin + Jetpack Compose, minSdk 26.

## Features
- Screen recording (720p/1080p, 30/60 fps, optional mic) with 3-second countdown, pause and resume
- Screenshots
- Floating ball (tap for Record / Screenshot / Open app), Quick Settings tile, notification controls
- Library: play, rename, share, delete, filter videos and screenshots
- Device audio capture (Android 10+; replaces the mic, one audio source at a time)
- 3-second on-screen countdown (needs the overlay permission, otherwise toasts)
- Facecam bubble and Brush drawing overlay
- Tools: Trim, Compress (480p), Merge, Video to GIF (10 s max). Each makes a new file

Videos save to `Movies/PixelTape`, screenshots to `Pictures/PixelTape`. No account, no network, no ads.

## Build
```
./gradlew :app:installDebug
```
JDK 17+ and the Android SDK are required. On some Windows setups Gradle fails with
"Unable to establish loopback connection"; set
`JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=<short writable dir>` first.

## Notes for a Play Store release
- Foreground service types need a Play Console declaration with a short demo video:
  `mediaProjection` (screen capture), `microphone` (optional mic audio), `specialUse`
  (subtype `floating_recording_control`: the overlay ball).
- `SYSTEM_ALERT_WINDOW` is used only for the floating ball. Describe that in the permission declaration.
- `RECORD_AUDIO` is requested only when the microphone switch is on.
- Capture always shows the system consent dialog. On Android 14+ the user can choose
  "Share one app"; the app does not bypass this.
- Samsung, Xiaomi and similar phones may kill the service in the background. Users may need to
  exempt PixelTape from battery optimization.
- Release builds are unsigned until you add your own keystore (never commit `*.jks` / `*.keystore`).

## Known limits
- Device audio is merged into the video after you stop; long recordings take a moment to finish.
- Merge keeps sound only when every clip has it.
- GIF export is slow on low-end phones and uses a fixed 252-colour palette.
- Facecam and Brush are not in the floating-ball menu yet.
