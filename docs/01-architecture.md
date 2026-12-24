# PhonePad — Technical Architecture (v1)

Status: approved architecture, Phase 0 documentation. This document is the authoritative design reference; implementation has not started.

## 1. Goals and non-goals

### Goals

1. Android phone behaves as a **second independent Xbox/XInput controller** on Windows 11.
2. Coexists with an existing physical Cosmic Byte XInput controller — never hides, intercepts or rebinds it.
3. Works on a **Wi-Fi LAN** and when the **phone itself is the mobile hotspot**.
4. Local network only; no cloud, account, subscription or internet dependency.
5. Low input latency, reliable reconnection, secure pairing.
6. Xbox-style fullscreen landscape UI with customizable layouts, profiles, dead zones, sensitivity.
7. Forwards game force-feedback (rumble) to the phone with honest hardware limitations.
8. Free/open-source dependencies where practical.

### Non-goals (explicit)

- Forcing a specific XInput player slot (Windows does not expose that capability).
- Reproducing true left/right dual-motor rumble on phones without two addressable actuators.
- Supporting online games with anti-cheat that rejects virtual controllers.
- Hiding the physical controller (no HidHide-style filtering).
- Driving the phone from a cloud relay.

## 2. Technology decisions

| Subsystem | Choice | Rationale |
|---|---|---|
| Android language | Kotlin, API 26+ (devices: Android 13/14) | Modern touch/coroutine APIs; vibration amplitude API from 26; multi-vibrator detection from 31 |
| Android UI | Native Android Views with a custom multi-touch surface | Responsive pointer handling without an additional UI dependency |
| Transport | **UDP**, fixed PC port 27381, phone ephemeral source port | Lowest latency; no TCP head-of-line blocking; stale inputs can be dropped safely |
| Discovery | Phone → `255.255.255.255:27381` probe, PC unicast reply; manual IP fallback | Works on LAN and phone-hotspot subnets without internet |
| Security | PIN pairing → HKDF-derived keys → **AES-256-GCM** AEAD with 16-byte tag and AAD = header | Local-only authenticated encryption without accounts or certificates; HMAC-16 evaluated and replaced |
| Windows companion | C# / .NET 10, tray application | HIDMaestro ships a .NET SDK; fast development, small footprint |
| Virtual controller | **HIDMaestro v2.4.2**, `xbox-360-wired` profile | Active, MIT-licensed, real XInput device, force-feedback output events, multiple pads |
| Haptics | `Vibrator` / `VibrationEffect` / `VibratorManager` | Native APIs, no dependency |

Detailed rationale for rejected alternatives is in [10-decision-log.md](10-decision-log.md).

## 3. Component diagram

```text
┌──────────────────────────── Android (Kotlin) ────────────────────────────┐
│  UI (fullscreen landscape)                                                │
│   ├─ touch surface → InputSampler → GamepadState (protocol v1)            │
│   └─ settings: profiles, layout, dead zone, sensitivity, intensity        │
│  Net: discovery / pairing / UDP send / rumble receive / reconnect         │
│  Haptics: capability detection → left+right merge → VibrationEffect       │
└──────────────────────────────────┬───────────────────────────────────────┘
                                   │ UDP 27381, local subnet only
┌──────────────────────────────────▼───────────────────────────────────────┐
│  Windows companion (.NET 10, tray)                                        │
│   ├─ Net: discovery, session, AEAD decrypt/verify, seq/latency counters  │
│   ├─ Protocol: packet codec                                                │
│   ├─ VirtualPad: IVirtualPadBackend → HIDMaestro Xbox 360 pad              │
│   │     └─ Submit(GamepadState); OutputReport → RumbleCommand             │
│   └─ App: IP display, PIN, status, logs, start/stop, rollback link         │
└──────────────────────────────────┬───────────────────────────────────────┘
                                   │ HID / XUSB / inbox Xbox drivers
┌──────────────────────────────────▼───────────────────────────────────────┐
│  Windows XInput                                                            │
│   Slot A: Cosmic Byte physical pad (untouched)                             │
│   Slot B: HIDMaestro virtual pad (phone)                                   │
└──────────────────────────────────┬───────────────────────────────────────┘
                                   │ game (offline Tekken/MK/FIFA/WWE, story games)
```

## 4. Data flows

### 4.1 Input (phone → game)

1. Touch surface produces a `GamepadState` at 60–120 Hz (configurable).
2. Dead-zone/sensitivity transforms are applied locally on the phone.
3. `Companion.Net` encodes protocol v1 `INPUT` packet, adds sequence/timestamp, encrypts with AES-GCM and appends the 16-byte tag.
4. UDP datagram sent to PC IP:27381.
5. Windows companion decrypts/authenticates the packet, checks session and sequence, then decodes state.
6. `IVirtualPadBackend.Submit()` calls HIDMaestro `SubmitState()` on the Xbox 360 profile.
7. Windows exposes it through normal XInput; game reads it like any other pad.

Stale/out-of-order input packets are **discarded**, not queued — a controller should reflect the newest state, not replay history.

### 4.2 Rumble (game → phone)

1. Game calls `XInputSetState` with two motor magnitudes (0–255).
2. HIDMaestro raises its output-report event in the companion.
3. Companion maps it to protocol v1 `RUMBLE` (left, right, mode, duration) and sends UDP to the phone's source endpoint.
4. Phone decrypts/authenticates the packet, applies intensity scaling and capability-aware mapping, and plays a `VibrationEffect`.

### 4.3 Discovery, pairing and reconnect

1. Phone periodically sends `DISCOVER` broadcast to UDP 27381 (LAN or hotspot subnet); in manual mode it is unicast to the entered PC IP.
2. PC replies `OFFER` unicast with PC name and session hints.
3. User enters the 6-digit PIN shown by the companion (or confirms a displayed code).
4. Phone sends `PAIR_REQUEST` with nonce+PIN; both sides derive the same key via HKDF; PC replies `PAIR_RESPONSE`.
5. Phone sends `INPUT`; PC sends `RUMBLE`/`PING`. Absence of traffic for 5 s marks the session stalled; the phone resumes discovery and reconnects transparently. The timeout is refreshed once the virtual controller finishes startup.

See [02-protocol.md](02-protocol.md) for exact packet layouts, timers and error codes.

## 5. Virtual controller strategy

HIDMaestro's `xbox-360-wired` profile reproduces the identity and HID behavior of a wired Xbox 360 controller and reaches XInput through the XUSB companion path, exactly as real hardware does. Consequences:

- Games use **stock XInput**; no proxy DLL, API hook or per-game integration.
- Force feedback arrives as ordinary XInput output reports; HIDMaestro exposes them to the SDK.
- Multiple virtual devices with distinct identity keys can coexist.
- The physical Cosmic Byte controller is a separate devnode and is never hidden or filtered.

Backend isolation (`IVirtualPadBackend`) means a future ViGEmBus compatibility path or other driver can be added without changing protocol/UI code. **No driver is installed in Phase 0.**

### Why not the alternatives

- **ViGEm/ViGEmBus:** technically proven but officially retired/archived in 2023 after a trademark dispute; no further updates.
- **Nefarius VirtualPad:** commercial, business-partner only.
- **vJoy/DirectInput/keyboard emulation:** games expecting XInput do not treat them as Xbox pads.
- **GKME:** real open-source precedent (Kotlin, WebSocket, HIDMaestro, GPL‑3.0). Used as a design reference only; its GPL source is not copied into this project.

## 6. Multiple controllers and local multiplayer

- XInput enumerates up to **4** controllers; Windows assigns indices dynamically.
- Our companion creates exactly **one** virtual pad; the physical pad remains independently enumerated.
- **There is no supported API to force a player index.** We can bias ordering by starting the companion after the physical pad is connected, but P1/P2 assignment must be verified per game.
- HIDMaestro's stable identity helps games that use Steam Input / SDL; raw XInput games may still assign by slot.
- Target games: offline modes of Tekken, Mortal Kombat, FIFA/EA FC, WWE, and single-player story titles. **Fall Guys online and other anti-cheat-protected online modes are explicitly out of scope** — anti-cheat may reject virtual devices.
- Not every game supports two local controllers; this will be documented per tested title.

## 7. Haptics design

1. On startup, query `Vibrator.hasVibrator()`, `hasAmplitudeControl()` and (API 31+) `VibratorManager.getVibratorIds()`.
2. If **two genuine actuators** are exposed and can be individually driven, map left motor → actuator A, right motor → actuator B using `CombinedVibration`/`VibratorManager`.
3. Otherwise merge: `amplitude = clamp(max(left, right) × intensity, 1..255)`. Document that stereo position is not reproducible.
4. Short effects: `VibrationEffect.createOneShot(ms, amplitude)` or predefined click/tick effects. Continuous: repeating waveform updated/cancelled on new rumble commands.
5. Provide an intensity slider and a **vibration test** button in settings.
6. Vibration is foreground-only on Android; the controller activity stays in the foreground during play.

Known limitations: many phones have a single linear actuator; amplitude control may be absent; OEM implementations vary; `VibratorManager` IDs are not guaranteed to correspond to physical left/right locations.

## 8. Networking details

- PC binds UDP 27381 on the private network interface; firewall rule should be scoped to **Private networks** (applied only after approval, not in Phase 0).
- Phone uses an ephemeral source port; all PC replies go back to that endpoint, avoiding a second fixed port.
- Mobile hotspot: phone is DHCP server/gateway (commonly `192.168.137.x`). Phone-to-client unicast works; broadcast discovery is best-effort and may be restricted by OEM firmware. Manual PC IP is the guaranteed fallback.
- No peer discovery through internet, mDNS relay, or third-party server.
- No automatic router configuration or UPnP.

### Latency budget (target, to be measured in Phase 7)

| Segment | Target |
|---|---|
| Touch sampling + normalization | ≤ 8 ms |
| UDP encode + Wi-Fi transmission | 3–20 ms |
| Companion decode + HIDMaestro `SubmitState` | < 1 ms (driver measurements are tens of µs) |
| XInput read by game | next game tick |
| **End-to-end** | **typically 10–30 ms**, highly dependent on Wi-Fi conditions |

## 9. Customization and profiles

- Multiple named profiles persisted on the phone; each stores control positions/sizes, dead zones, sensitivity and vibration intensity.
- Layout editor (Phase 5): drag/resize controls in a landscape canvas; reset-to-default option.
- Settings also store last PC IP, pairing identity and capability detection results.

## 10. Security and privacy

- No internet access, no telemetry, no account, no cloud storage.
- Pairing PIN prevents an arbitrary LAN device from injecting input; AES-GCM protects integrity and confidentiality.
- Session keys stay on the two devices; they are never transmitted.
- Discovery messages are informational and unauthenticated — a spoofed `OFFER` cannot produce a valid paired session without the PIN.
- Replay protection uses session ID + monotonic sequence window.
- HIDMaestro's certificate/driver trust implications are documented in [04-hidmaestro-security.md](04-hidmaestro-security.md).

## 11. Risks and limitations register

| Risk / limitation | Impact | Mitigation |
|---|---|---|
| HIDMaestro is a newer project (2026) than retired ViGEm | Unknown long-term stability | Pin verified v2.4.2 release; backend abstraction; full regression test locally |
| Driver requires admin and machine-local self-signed certificate | Installation friction / policy block | Explicit consent; documented rollback; never auto-install |
| Windows 11 Pro is not in HIDMaestro's published test list | Compatibility uncertainty | Verify with official test app before relying on it |
| XInput slot order cannot be forced | P1/P2 confusion | Connect physical pad first; per-game verification; document mapping |
| Anti-cheat may reject virtual pad | Game refuses to start/play | Offline-first scope; list unsupported titles |
| Phone hotspot broadcast restrictions | Auto-discovery fails | Manual IP fallback; status/error guidance |
| Single-actuator vibration | No stereo rumble | Capability detection + intelligent merge; disclose to user |
| Wi-Fi jitter/packet loss | Input feels inconsistent | Sequence-based stale drop, 120 Hz, latency/packet counters |
| Android background vibration limits | No rumble if app backgrounded | Keep controller foreground; document |

## 12. References

- HIDMaestro repository: https://github.com/hifihedgehog/HIDMaestro (MIT)
- HIDMaestro v2.4.2 release notes and hashes: https://github.com/hifihedgehog/HIDMaestro/releases/tag/v2.4.2
- Android `VibrationEffect`: https://developer.android.com/reference/android/os/VibrationEffect
- Android `Vibrator`: https://developer.android.com/reference/android/os/Vibrator
- Android `VibratorManager`: https://developer.android.com/reference/android/os/VibratorManager
- ViGEm end-of-life: https://docs.nefarius.at/projects/ViGEm/End-of-Life/
- GKME (design reference, GPL‑3.0): https://github.com/4zyz4/GKME
