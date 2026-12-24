# Installation and first-run procedure (planned)

**Status: PARTIALLY PERFORMED.** The .NET 10 SDK was installed and the HIDMaestro v2.4.2 test app was validated on Windows 11 Pro. The temporary virtual controller was cleaned up. The HIDMaestro test certificate remains in the machine Root and TrustedPublisher stores. No PhonePad firewall rule or companion deployment was created. See [13-stage2-baseline.md](13-stage2-baseline.md) for the observed state.

## Prerequisites

1. Windows 11 x64 (this machine: Windows 11 Pro) with an administrator account.
2. .NET 10 SDK installed (see [03-windows-environment-checklist.md](03-windows-environment-checklist.md)).
3. Android 13 or 14 phone on the same Wi-Fi network or acting as the hotspot.
4. Verified HIDMaestro v2.4.2 artifacts (see [04-hidmaestro-security.md](04-hidmaestro-security.md)).
5. Physical Cosmic Byte controller connected first.

## Planned steps (execute only after Phase 2+ approval)

1. **Confirm .NET 10 SDK** (`10.0.405` is installed from Stage 2 validation; if missing, install with the command below).
   ```powershell
   winget install --id Microsoft.DotNet.SDK.10 --exact --accept-source-agreements --accept-package-agreements
   dotnet --list-sdks
   ```
2. **Verify HIDMaestro artifacts** against the hashes in `04-hidmaestro-security.md`. Do not proceed on a mismatch.
3. **Run HIDMaestro's own test app elevated first** (`HIDMaestroTest.exe list` / `latency xbox-360-wired`) to confirm the driver installs on Windows 11 Pro before our companion depends on it.
4. **Build the companion** (Phase 2+) from `windows/` and publish/self-contained as preferred.
5. **Elevate the companion** (Run as administrator). Approve the Windows UAC prompt and the HIDMaestro certificate/driver install when asked.
6. **Allow inbound UDP 27381 on Private networks** if Windows Firewall prompts; otherwise add the scoped rule from the checklist doc.
7. **Start the virtual pad** from the tray UI; confirm with `joy.cpl` and an XInput state reader that a second "Xbox 360 Controller" appears.
8. **Pair the phone**: open the Android app, choose Wi-Fi LAN or hotspot mode, enter the PC IP if discovery fails, type the 6-digit PIN shown in the tray UI.
9. **Test inputs** in `joy.cpl` and the app's test screen; test vibration with the settings test button.
10. **Play** an offline game that supports two local controllers. Assign P1/P2 in-game; if slots are swapped, connect devices in a different order and restart the companion.

## First-run verification checklist

- [ ] `dotnet --list-sdks` shows 10.0.x.
- [ ] HIDMaestro ZIP and DLL hashes match.
- [ ] HIDMaestro test app creates an Xbox 360 controller visible in `joy.cpl`.
- [ ] Companion shows connection status and PC IP.
- [ ] Phone discovers PC (or manual IP connects).
- [ ] Pairing succeeds; all buttons/axes/triggers register.
- [ ] Rumble test vibrates the phone.
- [ ] Physical controller still works independently.
- [ ] Second controller is visible to an offline game.

## Uninstall / rollback

See [07-rollback.md](07-rollback.md). No rollback was needed after Phase 0 because nothing was installed.
