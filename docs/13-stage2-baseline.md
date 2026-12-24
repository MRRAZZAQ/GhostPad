# Phase 2 Stage 2 baseline and hash verification

Date: 2026-12-21. All checks in this file are **read-only** and were performed before any restore point, driver, certificate or virtual-controller change.

## 1. Pinned release hashes (re-verified)

Source: GitHub API `https://api.github.com/repos/hifihedgehog/HIDMaestro/releases/latest`

| Check | Expected / published | Locally computed | Result |
|---|---|---|---|
| Release tag | `v2.4.2` | `v2.4.2` | Match |
| Draft / prerelease | `False` / `False` | `False` / `False` | Match |
| Published | `2026-11-30T23:19:09Z` | same | Match |
| `HIDMaestro-v2.4.2.zip` SHA-256 | `3ad70c8e93a8984eb340faab3cbc72549432971cb8677b9c5eae5faa51a15f36` | identical | Match |
| `HIDMaestro.Core.dll` SHA-256 (release notes) | `ad4ca788f37a29cc4ef23e4d43e71f7352712cf7593afeee69580c2ead6072b0` | identical | Match |
| `HIDMaestroTest.dll` SHA-256 (inventory only) | n/a | `2e8347dc668817a6a4101b898f6ae6ada22680b2a5fe964845c24968c86df4ac` | Recorded |
| `shared/protocol/vectors.json` SHA-256 | `c8474d576df1aefe23c7d930aa1eb22f0fb99beeca8497958f5e3b5d2300e519` | identical | Match |
| `kotlin-compiler-2.5.0.zip` SHA-256 | `eed3e0c994d7588d27f74e80c5623a97118006d78ed2c5bb756af97903815a27` | identical | Match |

No hash mismatch was found. The pinned free, MIT-licensed v2.4.2 release remains the only driver dependency.

## 2. Machine and policy baseline

| Item | Result |
|---|---|
| OS | Windows 11 Pro, 64-bit |
| Shell elevation | **Not elevated** for all read-only checks |
| `testsigning` | Off (not present in current BCD) |
| Secure Boot query | Could not query without elevation; no setting changed |
| System Restore | `RPSessionInterval=1`; VSS service Stopped/Manual (normal until a checkpoint is requested) |
| Existing restore points | None returned before validation |
| HIDMaestro driver store packages | None found |
| HIDMaestro registry keys (`HKLM\SOFTWARE\HIDMaestro*`) | Absent |
| HIDMaestro certificates in `LocalMachine\Root` / `TrustedPublisher` | Absent |
| PhonePad firewall rules | None found |
| Firewall rules created | **None** |

## 3. Physical controller baseline

Present controller devices before validation:

| Device | Instance ID | Status |
|---|---|---|
| Xbox 360 Controller for Windows (XnaComposite) | `USB\VID_045E&PID_028E\<device-instance-id>` | OK |
| HID-compliant game controller | `HID\VID_045E&PID_028E&IG_00\<device-instance-id>` | OK |
| USB Input Device | `HID\VID_045E&PID_028E&IG_00\<device-instance-id>` | OK |

XInput baseline (read-only `XInputGetState` via `xinput1_4.dll`, no extra dependency):

- Slot 0: **connected**, packet counter advancing, all buttons/axes neutral.
- Slots 1–3: empty (`0x0000048F`).

This is the physical pad that must remain functional and independently addressable. No driver, filter or configuration for it was touched.

## 4. Test application inventory

`HIDMaestroTest.exe list` was run read-only with `DOTNET_ROOT` pointed at the per-user .NET install. It lists:

```text
xbox-360-wired    Xbox 360 Controller (Wired)    045E:028E
```

Official commands to be used:

```text
HIDMaestroTest.exe emulate xbox-360-wired
HIDMaestroTest.exe cleanup
HIDMaestroUninstall.exe --preview
HIDMaestroUninstall.exe --yes
```

`--include-usbip` will **not** be used: this x64 machine uses the UMDF2 backend and that option restarts USB 3 root hubs.

## 5. Stage 2 compatibility validation (2026-12-21)

The user approved the documented validation. The archive and core DLL hashes were rechecked immediately before execution and matched the values above. The official test app first required the .NET 10 runtime; SDK `10.0.405` was installed with winget from Microsoft's download endpoint.

`HIDMaestroTest.exe emulate xbox-360-wired` created a second XInput device on Windows 11 Pro. Read-only `XInputGetState` results during the run:

| Slot | During validation | After cleanup |
|---|---|---|
| 0 | Connected (physical controller) | Connected (physical controller) |
| 1 | Connected (HIDMaestro test controller) | Empty |
| 2–3 | Empty | Empty |

The official `HIDMaestroTest.exe cleanup` command was then run. The test app exited and slot 1 was empty afterward. No firewall rule, Secure Boot setting, `testsigning` setting, or physical controller configuration was changed.

Machine-level records observed after validation:

- HIDMaestro's test certificate, is present in both `LocalMachine\Root` and `LocalMachine\TrustedPublisher`.
- `pnputil /enum-drivers` did not show a package with a HIDMaestro provider/name. The test controller was successfully exposed through XInput during the run.
- After cleanup, the HIDMaestro test process and virtual XInput device were absent. The locally trusted certificate remains installed.
- No system restore point was created or recorded.

Result: **HIDMaestro v2.4.2's x64 UMDF2 path successfully created an XInput controller on Windows 11 Pro while preserving the physical controller.** The SDK is now integrated behind `IVirtualPadBackend`; phone-to-controller end-to-end verification remains outstanding.

The hash-verified `HIDMaestro.Core.dll`, upstream MIT `LICENSE`, and `THIRD-PARTY-NOTICES.txt` were copied into `windows/vendor/hidmaestro/` for the companion reference. The vendored DLL's SHA-256 was checked again and still matches the published hash.

## Change log

- 2026-12-22: Integrated `HidMaestroVirtualPadBackend` with live PIN pairing, XInput slot coexistence with the physical pad, and fixed game rumble by handling `OutputReceived` 5-byte XInput packets from the XUSB companion. See `docs/18-final-verification-report.md` for complete Stage 2 + Phase 3–6 verification, rumble fix, and latency measurements.
