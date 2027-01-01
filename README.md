# Ghostpad — Wireless Android Game Controller for PC

**Ghostpad** turns an Android phone into a **second, independent Xbox/XInput-compatible wireless game controller** on Windows 11, alongside an existing physical Cosmic Byte XInput pad — ideal for local/split-screen multiplayer and single-player games. Everything runs over the local network (same Wi-Fi LAN or the phone's mobile hotspot): no cloud, account, internet, paid service, or subscription.

**Version:** 0.6.4 · **Status:** Complete and verified on-device (see [docs/18-final-verification-report.md](docs/18-final-verification-report.md)).

## Features

- **Full Xbox/XInput controls:** dual analog sticks, D-pad, A/B/X/Y, LB/RB, LT/RT, Back, Start, L3/R3, plus game rumble forwarded to the phone's vibrator.
- **Safe disconnect:** `Connect` appears only when offline; while connected, use **Settings → Disconnect from PC** with confirmation so an accidental tap never ends your session.
- **Customizable layout:** **Arrange** mode lets you drag, resize, and **Hide/Show** individual controls; hidden controls are completely invisible and untouchable, and the **Hidden (N)** menu restores them one by one or all at once. Layouts and visibility are saved per profile and survive restarts. `Reset` restores defaults.
- **Custom background & looping video:** choose any image from your phone in **Settings**, or pick a short video that loops silently strictly behind the controls — buttons, sticks, and touch response stay unchanged. A **Background visibility** slider keeps the backdrop readable; Reset restores the built-in neon background.
- **Practical D-pad:** large touch area, center dead zone, and 4-way cardinal input (up/down/left/right) to prevent accidental or diagonal presses.
- **Polished fullscreen landscape UI:** vibrant neon-on-dark glass styling with live connection status, branded header, and consistent dialogs/buttons.
- **Profiles & tuning:** per-game profiles with saved placements, stick dead zone, sensitivity, and vibration intensity; optional global Y-axis inversion; runtime haptic capability detection and Soft/Medium/Strong vibration test.
- **Easy connection:** automatic local discovery, six-digit PIN pairing with AES-256-GCM encryption, manual PC LAN address fallback, and automatic reconnection when the companion restarts.
- **Physical pad untouched:** the phone appears as a virtual XInput controller in slot 0 while the physical Cosmic Byte pad stays fully functional in slot 1; no physical controller drivers or settings are modified.

## Build and install

### Android app (APK)

The repository includes a GitHub Actions workflow, **Build update test APK** (`.github/workflows/android-apk.yml`), that builds `update test.apk` on every Android change and on manual trigger:

1. Open **Releases** → **update test** and download `update test.apk` directly on your phone.
2. You can also open **Actions** → **Build update test APK** → latest successful run and download the **update test** artifact, then unzip it.
3. You can also trigger a fresh build with **Run workflow**.

See [docs/15-build-android-apk-on-github.md](docs/15-build-android-apk-on-github.md) for details.

### Windows companion

1. Build/run `windows/Companion.slnx` (Windows 11 Pro, .NET 10) and start **Ghostpad Companion**.
2. On first use, approve installation of the free MIT-licensed **HIDMaestro v2.4.2** (`xbox-360-wired`, UMDF2) virtual XInput device when prompted. `--include-usbip` is never used.
3. Enter the six-digit code shown in the companion window into the Android app's **Connect** dialog. Same Wi-Fi or phone hotspot both work; if auto-discovery fails, type the PC LAN address shown in the companion.

Security requirements: **do not** disable Secure Boot, enable `testsigning`, weaken driver-signature enforcement, or add firewall rules for Ghostpad. If the virtual driver install fails for a security-related reason, stop and report it rather than bypassing protections. See [docs/04-hidmaestro-security.md](docs/04-hidmaestro-security.md).

## Testing

```powershell
dotnet test windows/Companion.slnx --nologo
```

50 automated checks (40 protocol + 10 network) pass. On-device verification results, latency measurements, and the game-rumble fix are recorded in [docs/18-final-verification-report.md](docs/18-final-verification-report.md).

## Documentation

| Document | Contents |
|---|---|
| [docs/00-phase0-report.md](docs/00-phase0-report.md) | Phase 0 results: files, verified dependencies, environment findings, outstanding issues, Phase 1 proposal |
| [docs/01-architecture.md](docs/01-architecture.md) | Complete architecture, technology choices, limitations, multi-controller and haptics design |
| [docs/02-protocol.md](docs/02-protocol.md) | Android ↔ Windows communication protocol v1 (packets, discovery, pairing, reconnect, security) |
| [docs/03-windows-environment-checklist.md](docs/03-windows-environment-checklist.md) | Windows prerequisites and verification/install checklist |
| [docs/04-hidmaestro-security.md](docs/04-hidmaestro-security.md) | HIDMaestro requirements, driver model, certificate/security implications, authenticity verification |
| [docs/05-installation.md](docs/05-installation.md) | End-to-end installation and first-run procedure |
| [docs/06-troubleshooting.md](docs/06-troubleshooting.md) | Known issues and diagnostic steps |
| [docs/07-rollback.md](docs/07-rollback.md) | Uninstall and rollback procedure |
| [docs/08-testing-plan.md](docs/08-testing-plan.md) | Practical test matrix for inputs, latency, networks, vibration and multiplayer |
| [docs/10-decision-log.md](docs/10-decision-log.md) | Architectural decision record |
| [docs/11-phase1-report.md](docs/11-phase1-report.md) | Phase 1 test results and interoperability proof |
| [docs/12-phase2-stage1-report.md](docs/12-phase2-stage1-report.md) | Windows companion implementation and Stage 2 validation progress |
| [docs/13-stage2-baseline.md](docs/13-stage2-baseline.md) | HIDMaestro validation, hashes and Windows machine state |
| [docs/14-stage3-android-mvp.md](docs/14-stage3-android-mvp.md) | Android controller MVP implementation and build limitations |
| [docs/15-build-android-apk-on-github.md](docs/15-build-android-apk-on-github.md) | Building the debug APK with GitHub Actions |
| [docs/16-phase4-connectivity-hardening.md](docs/16-phase4-connectivity-hardening.md) | Phase 4 network discovery, reconnect behavior and hotspot guidance |
| [docs/17-phase5-6-customization-haptics.md](docs/17-phase5-6-customization-haptics.md) | Phase 5 profiles and Phase 6 haptics implementation and validation status |
| [docs/18-final-verification-report.md](docs/18-final-verification-report.md) | Final on-device verification, game-rumble fix and latency measurements |

## Repository layout

```text
android/                 Android Kotlin app and shared protocol mirror
  app/                   Landscape UI, controller surface and pairing screen
  core/input/            Input state, dead zones, sensitivity and normalization
  core/net/              UDP discovery, pairing, input, heartbeat and rumble
  core/haptics/          Vibrator capability and rumble mapping
  core/settings/         Persisted connection, layout and input settings
  ui/                    Controller UI documentation
windows/                 Windows companion, HIDMaestro backend and tests
  src/Companion.Core/    State models, logging, lifecycle
  src/Companion.Protocol/ Packet encode/decode shared with protocol spec
  src/Companion.Net/     UDP listener, discovery, pairing, reconnect
  src/Companion.VirtualPad/ IVirtualPadBackend + HIDMaestro implementation
  src/Companion.App/     Tray/status UI, install helpers
  tests/                 Windows-side unit/integration tests
shared/protocol/          Versioned protocol spec + golden vectors (vectors.json)
android/protocol/         Pure Kotlin protocol mirror and JVM conformance runner
tests/                    Cross-platform test plans and manifests
tools/                    Verification and diagnostic scripts
.github/workflows/       GitHub Actions APK build workflow
docs/                     All project documentation
```

## Phase status

| Phase | Scope | Status |
|---|---|---|
| 0 | Structure, architecture, protocol, environment/release verification, docs | **Complete** |
| 1 | Shared protocol + unit tests (AES-GCM, golden vectors, C#/Kotlin interop) | **Complete** — 40 C# tests + 27/27 Kotlin vectors passed |
| 2 | Windows companion MVP (HIDMaestro virtual pad) | **Complete** — virtual XInput pad and game rumble verified alongside the physical pad |
| 3 | Android UI MVP | **Complete** — fullscreen landscape controller verified in both rotations |
| 4 | Connectivity/hotspot hardening | **Implemented** — same-Wi-Fi discovery, PIN pairing and auto-reconnect verified; hotspot path implemented |
| 5 | Customization, profiles, layout editor | **Complete** — drag/resize, Hide/Show, per-game profiles and tuning |
| 6 | Haptics polish and test screen | **Complete** — runtime capability detection, intensity/test buttons and game rumble verified |
| 7 | Full testing and documentation finalization | **Complete** — 50 automated checks and on-device verification recorded in docs/18 |

## Design constraints

- Local network only; no cloud, paid services, or subscriptions.
- Physical controller must never be hidden, intercepted or replaced.
- Virtual controller must be a real XInput device, not a game-specific integration.
- Any driver installation requires explicit user approval and elevation; never weaken Windows security settings.
- GKME (GPL-3.0) is used as a design reference only; no GPL source is copied into this project.
