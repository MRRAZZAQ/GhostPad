# Phase 3 Android controller MVP

Date: 2026-12-21

## Implemented

- Native fullscreen landscape Android activity with a multi-touch controller surface: left/right sticks and clicks, D-pad, A/B/X/Y, LB/RB, LT/RT, Back and Start.
- Manual local IPv4 or broadcast PC discovery, protocol v1 PIN pairing and AES-GCM session setup using the existing Kotlin protocol mirror.
- 120 Hz input send, authenticated PING/PONG and STATUS/RUMBLE receive with server endpoint pinning, inbound replay checks and a two-second heartbeat timeout.
- Screen-size-based control spacing and a saved 65–135% control-size setting. Controls use the short screen dimension for sizing so they remain separated on wide phones.
- A simpler connection dialog with a six-digit PC code first, optional PC address, same-Wi-Fi guidance and readable timeout messages.
- An optional low-latency Wi-Fi lock while connected and the controller screen is active.
- A custom Android launcher icon built from `Ghost pad Icon.png` and Ghostpad app branding.
- A drag-and-resize layout editor with individually saved positions and sizes for the sticks, D-pad, face/shoulder buttons, triggers, Back/Start and separate L3/R3 buttons.
- Device vibrator output with merged left/right strength, intensity setting and vibration test.
- Persisted local PC address, dead zone, stick sensitivity and vibration intensity. The PIN is not persisted.
- Gradle project configured for Android Gradle Plugin 9.4.0, Gradle 9.6.0, JDK 17+ and Android SDK platform 36. Gradle's distribution checksum is pinned from the [official checksum list](https://gradle.org/release-checksums/).

## Verification and limits

The first GitHub Actions Android build succeeded and generated a debug APK. The latest UI and input changes still need a cloud build and a physical phone recheck. The workspace has no Android SDK or emulator, so local Android framework compilation and device testing are unavailable here. The pure Kotlin protocol, input and network sources compiled with the bundled Kotlin/JVM compiler before these changes.

Rebuild after installing the Android SDK:

```powershell
cd android
.\gradlew.bat :app:assembleDebug
```

The Android UI uses native Views instead of Compose. Control positions are fixed for now; users can change the shared control size in Settings.
