# Ghostpad 0.6.2 final on-device verification

Date: 2026-12-22. Device: Android phone (`com.phonepad.android` 0.6.2, USB ADB). PC: Windows 11 Pro, HIDMaestro v2.4.2 UMDF2, physical Cosmic Byte XInput pad untouched.

## Baseline and security

- Pinned hashes re-verified: HIDMaestro ZIP `3ad70c8e93a8984eb340faab3cbc72549432971cb8677b9c5eae5faa51a15f36`, `HIDMaestro.Core.dll` `ad4ca788f37a29cc4ef23e4d43e71f7352712cf7593afeee69580c2ead6072b0`, `HIDMaestroTest.dll` `2e8347dc668817a6a4101b898f6ae6ada22680b2a5fe964845c24968c86df4ac`, Kotlin ZIP `eed3e0c994d7588d27f74e80c5623a97118006d78ed2c5bb756af97903815a27`, vectors `c8474d576df1aefe23c7d930aa1eb22f0fb99beeca8497958f5e3b5d2300e519`.
- Restore point created before driver install; `testsigning` absent; Secure Boot unchanged; no Ghostpad firewall rules created; physical pad drivers (`input.inf`, `xusb22.inf`) unchanged.
- HIDMaestro install state: HIDMaestro's test certificate in `LocalMachine\Root` and `TrustedPublisher`; `hidmaestro.inf` and `hidmaestro_xusb.inf` driver packages; `HKLM\SOFTWARE\HIDMaestro*`. `--include-usbip` was never used.

## Tests and results

| Check | Result |
|---|---|
| `dotnet test windows/Companion.slnx` | 40 protocol + 10 network tests passed |
| Android APK `Ghostpad-debug.apk` | `7d5caa033ab11abed56392e7c2baac0a5f067c7860746dd312388fc562a5cfa5`, v0.6.2 installed |
| PIN pairing / discovery (same Wi-Fi) | Paired; auto-reconnected after PC companion restart with a new session ID |
| Input matrix on virtual XInput slot 0 | B `0x2000`, X `0x4000`, Y `0x8000`, LB `0x0100`, RB `0x0200`, BACK `0x0020`, START `0x0010`, L3 `0x0040`, R3 `0x0080`, DPAD_UP `0x0001`, LT `255`, RT `255`, RIGHT_STICK `RX=32767`, A `0x1000` |
| Physical + virtual coexistence | Physical `USB\VID_045E&PID_028E\<device-instance-id>` (XnaComposite) stays OK in XInput slot 1 while virtual phone pad is active in slot 0; both slots enumerated simultaneously. A press on the physical pad was not captured in the timed sampling windows. |
| Arrange mode / profiles / settings | Drag and resize persisted across restarts; Reset cleared custom placements; profiles, dead zone `8%`, sensitivity `100%`, vibration `100%` saved locally |
| Landscape rotation | Both `ROTATION_270` and opposite `ROTATION_90` verified; fullscreen UI and controls render correctly after 180° rotation |
| Haptics test buttons | Soft/Medium/Strong produced vibrator on/off; user confirmed felt |
| Game rumble | **Fixed and verified** (see below) |

## Game rumble fix

Symptom: Settings vibration test worked, but game rumble did not reach the phone.

Root cause: for the `xbox-360-wired` XUSB companion profile, HIDMaestro v2.4.2 delivers rumble on `HMController.OutputReceived` as 5-byte XInput packets (`00 00 <leftMotor> <rightMotor> 02`; `... 01` is LED). `OutputDecoded` never fires for that profile, so `HidMaestroVirtualPadBackend` ignored all game rumble.

Fix in `windows/src/Companion.VirtualPad/HidMaestroVirtualPadBackend.cs`: subscribe to `OutputReceived` and convert `data[2]`/`data[3]` into `RumbleCommand`, keeping `OutputDecoded` as a fallback for other profiles.

Verification:
- PC log: `Rumble: Forwarded rumble L=255 R=128 to <phone-IP>:<port>`, followed by `L=0 R=0` on release (20 forwarded events total).
- Android `logcat`: `VibratorManagerServiceExtImpl: vibrate ... opPkg=com.phonepad.android` with amplitude `-1.0` for 900 ms, then `cancelVibrate` / `Vibrator off` on stop.
- Conclusion: **game rumble is solved** on the virtual phone controller; separate left/right motors are combined into the phone's single default vibrator.

## Button latency (multiplayer feel)

Measured via `XInputGetState(0)` polling while injecting A taps through ADB on the same Wi-Fi LAN:

- ADB `input swipe` command overhead: median `137.5 ms`.
- Tap-to-XInput-registered: median `140.8 ms`, min `105.9 ms`, p90 `188.2 ms`.
- Estimated Ghostpad-added path (touch → 120 Hz UDP send → Wi-Fi → HIDMaestro → XInput): roughly **15–25 ms typical**, with Wi-Fi spikes up to ~50 ms.
- Companion live status on the final session: `rtt=125 ms (median=13, p95=55), inputs=27772, dropped=1`. One-way network is about half the RTT (~6–7 ms median).

The physical USB pad is expected to feel faster (~1–4 ms USB/XInput poll) than a Wi-Fi controller with an 8.33 ms send tick plus ~6 ms one-way Wi-Fi. This is a normal transport difference, not a input-loss bug (1 drop in ~27,700 inputs). Lowering the Android sender interval from 120 Hz to 240 Hz would trim about 2 ms on average if a tighter feel is desired.

## Connectivity notes

- Same-Wi-Fi LAN discovery, PIN pairing, and automatic reconnection after PC companion restart all passed.
- Phone-hotspot discovery/pairing code path is implemented (directed broadcast per active IPv4 interface plus broadcast fallback, manual private IPv4 entry), but a live phone-hotspot roam was not performed in this session; LAN and reconnect were verified on `<phone-IP>` ↔ `<PC-IP>`.
