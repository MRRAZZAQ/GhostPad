# Windows environment verification checklist

Phase 0 performed **read-only checks only**. No SDK, driver or firewall changes were made.

## 1. Verified machine facts (Phase 0)

| Item | Result | Source |
|---|---|---|
| OS | Microsoft Windows 11 Pro | `Get-CimInstance Win32_OperatingSystem` |
| Architecture | 64-bit OS, 64-bit process | `[Environment]::Is64BitOperatingSystem`, `Is64BitProcess` |
| CPU / GPU | Intel Core i7-12700F / NVIDIA RTX 3060 12 GB (user-reported) | User |
| Administrator rights on account | Available (user-reported) | User |
| Current shell elevation | **Not elevated** | `WindowsPrincipal.IsInRole(Administrator)` → `False` |
| .NET SDK | **Not installed** (`dotnet` command absent; the standard .NET install location missing) | `Get-Command dotnet`, path check |
| winget | Present, v1.30.320 | `winget --version` |
| Available .NET SDK package | **Microsoft .NET SDK 10.0, version 10.0.405** | `winget search --id Microsoft.DotNet.SDK.10 --exact` |
| Visual Studio 2022 | Not installed | Path check |
| Windows SDK / WDK 10 | Not installed | Path check |
| MSBuild / C++ compiler `cl` | Not installed on PATH | `Get-Command` |
| Git | Installed (Git on PATH) | `Get-Command` |
| ViGEm / HIDMaestro / HidHide services | None found | `Get-Service` filter |
| Existing controller configuration | **Not inspected or modified** | Restriction honored |

## 2. What must be installed before Phase 2

### Required

1. **.NET 10 SDK**. Not installed in Phase 0. Install when approved:
   ```powershell
   winget install --id Microsoft.DotNet.SDK.10 --exact --accept-source-agreements --accept-package-agreements
   ```
   Verify:
   ```powershell
   dotnet --list-sdks
   ```
   Expected: a `10.0.405` (or newer 10.0.x) entry.

2. **HIDMaestro release artifacts** — already downloaded and hash-verified into:
   `<download-dir>\expanded\`
   (`HIDMaestro.Core.dll`, LICENSE, README, THIRD-PARTY-NOTICES, tools). **Not installed.**

3. **Elevation**: the companion and any driver install must be run from an elevated process. Verify with:
   ```powershell
   ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
   ```
   Expected: `True` in the elevated session.

### Not required (unless we rebuild HIDMaestro from source)

- Visual Studio 2022 with MSVC x64/ARM64 build tools.
- Windows SDK 10.0.26100.0 and WDK 10.0.26100.0.

We consume the official prebuilt `HIDMaestro.Core.dll`; these are only needed if we later fork/patch the driver itself.

## 3. Network prerequisites (apply only after approval)

- PC and phone on the same private network (LAN or phone hotspot).
- Inbound UDP port **27381** allowed for the companion on **Private** network profiles only:
  ```powershell
  New-NetFirewallRule -DisplayName "PhonePad Companion UDP 27381" -Direction Inbound -Protocol UDP -LocalPort 27381 -Action Allow -Profile Private
  ```
  **Not applied in Phase 0.**
- No router configuration, port forwarding or UPnP.

## 4. Compatibility notes

- HIDMaestro v2.4.2's published test systems cover specific Windows 11 builds. This PC is **Windows 11 Pro** — not explicitly listed. Phase 2 must run HIDMaestro's own test app first; if it fails, stop and reassess.
- Windows S mode would block the driver install; this machine is Windows 11 Pro, so not an issue.
- The physical Cosmic Byte controller should be connected before launching the companion so it is enumerated first. Verify visibility read-only with:
  ```powershell
  Get-PnpDevice -Class HIDClass | Where-Object FriendlyName -Match 'Cosmic|Xbox|Game'
  ```

## 5. Phase 0 restrictions confirmation

- [x] No virtual controller driver installed.
- [x] No Windows driver security setting modified (no `testsigning`, no certificate added).
- [x] No existing controller configuration changed.
- [x] No firewall rule created.
- [x] No software installed (SDK install deliberately deferred).
- [x] No application implementation code created.
- [x] No purchase or paid service used.
