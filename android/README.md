# Android application

Kotlin application, API 26+ (primary devices: Android 13 and 14).

Stage 3 MVP:

- `app/` — fullscreen landscape activity, controller screen, pairing form and settings.
- `core/input/` — touch state, radial dead zone, sensitivity, stick/trigger normalization.
- `core/net/` — UDP discovery, PIN pairing, authenticated input, heartbeat, status and rumble receive.
- `core/haptics/` — vibrator mapping, intensity, test effect and stop handling.
- `core/settings/` — persisted PC IPv4 address, dead zone, sensitivity and haptic intensity.
- `ui/` — custom multi-touch Xbox-style controller surface.

The project shares the pure Kotlin protocol sources. It targets API 26+. To assemble the APK, use Android Studio or Gradle 9.6/JDK 17 with Android SDK platform 36. The current workspace has no Android SDK or emulator, so an Android build and device run remain outstanding. See [../docs/01-architecture.md](../docs/01-architecture.md).
