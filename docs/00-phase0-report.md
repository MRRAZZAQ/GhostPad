# Phase 0 report — structure, documentation and verification

Date: 2026-12-21. Scope: planning, documentation, environment verification and release authenticity. **No implementation, driver install or system configuration change was performed.**

## 1. Files and folders created

Root:

```text
.gitignore
README.md
docs/00-phase0-report.md
docs/01-architecture.md
docs/02-protocol.md
docs/03-windows-environment-checklist.md
docs/04-hidmaestro-security.md
docs/05-installation.md
docs/06-troubleshooting.md
docs/07-rollback.md
docs/08-testing-plan.md
docs/10-decision-log.md
android/README.md
android/app/README.md
android/core/README.md
android/core/input/README.md
android/core/net/README.md
android/core/haptics/README.md
android/core/settings/README.md
android/ui/README.md
windows/README.md
windows/src/Companion.Core/README.md
windows/src/Companion.Protocol/README.md
windows/src/Companion.Net/README.md
windows/src/Companion.VirtualPad/README.md
windows/src/Companion.App/README.md
windows/tests/README.md
shared/README.md
shared/protocol/README.md
tests/README.md
tools/README.md
```

All module directories contain only a `README.md` describing planned contents. No Kotlin, C#, Gradle, solution or project files exist yet.

External temporary artifact (not part of repository):
`<download-dir>\HIDMaestro-v2.4.2.zip` and its `expanded\` contents — downloaded read-only for hash verification.

## 2. Dependencies verified

| Dependency / fact | Status | Detail |
|---|---|---|
| Windows OS | Verified | Windows 11 Pro, 64-bit |
| Administrator account | User-confirmed | Shell currently **not elevated** |
| .NET 10 SDK | **Missing** | `dotnet` not on PATH, the standard .NET install location absent |
| winget | Present | v1.30.320 |
| Available .NET SDK package | Available | `Microsoft.DotNet.SDK.10` version **10.0.405** (not installed) |
| Visual Studio 2022 | Missing | Not required unless rebuilding HIDMaestro |
| Windows SDK / WDK 10 | Missing | Not required unless rebuilding HIDMaestro |
| MSBuild / `cl` | Missing on PATH | Same as above |
| Git | Present | Git on PATH |
| HIDMaestro | Verified, not installed | Official repo `hifihedgehog/HIDMaestro`, MIT, release v2.4.2, non-draft, non-prerelease |
| HIDMaestro ZIP hash | **Match** | Published and computed SHA-256 both `3ad70c8e…1a15f36` |
| HIDMaestro SDK DLL hash | **Match** | Published and computed SHA-256 both `ad4ca788…6072b0` |
| Existing ViGEm/HIDMaestro/HidHide services | None found | No virtual controller driver present |
| Physical controller configuration | Untouched | Not inspected/modified |

## 3. Environment verification results

- The machine is a valid target: Windows 11 x64 Pro with administrator rights available.
- The current process is **not elevated**; elevation will be required only when installing/running the driver-backed companion in Phase 2+.
- The .NET 10 SDK must be installed before any C# work; winget can supply 10.0.405. This was **not** done in Phase 0.
- HIDMaestro's official release is authentic by hash comparison and suitable as a pinned dependency. Its published test matrix covers specific Windows 11 builds; this machine is Windows 11 Pro, so Phase 2 begins with HIDMaestro's own test app before relying on it.
- No driver, certificate, firewall rule, signing policy or controller configuration was changed.
- The release archive includes the official uninstaller, which supports the rollback plan.

## 4. Outstanding issues / decisions for later phases

1. **.NET 10 SDK installation** — required before Phase 1; needs your approval/action.
2. **Elevation workflow** — driver install and companion runtime must be elevated; plan to test with an elevated terminal.
3. **Windows 11 Pro compatibility** — must be validated with HIDMaestro's test app; if it fails, stop and reassess (no workaround that weakens driver signing).
4. **Hotspot discovery** — broadcast may be blocked by OEM firmware; manual PC IP fallback is mandatory, not optional.
5. **Phone haptics** — actual actuator count/amplitude control can only be determined at runtime on the Android device.
6. **Anti-cheat** — Fall Guys online and similar protected modes are out of scope; offline games are the test target.
7. **Firewall rule** — must be scoped to Private networks and applied only with approval.
8. **GKME licensing** — reference-only; no GPL source copied.
9. **Protocol vectors** — golden test vectors will be generated in Phase 1.
10. **Physical controller presence check** — read-only command is in the checklist; not yet executed.

## 5. Proposed Phase 1 implementation steps

Phase 1 scope: **shared protocol + unit tests only**. No sockets, no UI, no driver calls.

1. With approval, install .NET 10 SDK via winget and verify `dotnet --list-sdks`.
2. Create a .NET solution skeleton under `windows/` containing `Companion.Core`, `Companion.Protocol` and a test project; add Android Gradle skeleton under `android/` if tooling is available.
3. Implement the protocol v1 codec from [02-protocol.md](02-protocol.md):
   - 16-byte header with little-endian fields and magic/version validation.
   - All message payload definitions with strict length checks.
   - HKDF-SHA256 pairing/session key derivation and HMAC-SHA256-16 tag generation/verification.
   - Sequence-window replay protection and error-code handling.
4. Generate golden conformance vectors (hex packets + expected HMACs) into `shared/protocol/vectors.json`.
5. Add unit tests for: header parsing, endianness, every payload type, valid/invalid HMAC, wrong PIN/session, sequence wrap/duplicate, oversized/malformed packets, version rejection.
6. Mirror the codec in a Kotlin module with JVM unit tests consuming the same vectors, proving both sides agree on the wire format.
7. Record results in the docs and request approval before Phase 2 (Windows companion MVP with HIDMaestro).

## 6. Phase 0 restriction confirmation

- [x] No virtual controller driver installed.
- [x] No Windows driver security setting changed.
- [x] No existing controller configuration changed.
- [x] No full application implementation started.
- [x] No purchase or paid service used.
- [x] Architecture approved by user before work began.

## 7. Phase 1 addendum — protocol change

After Phase 0, the user required an evaluation of AES-GCM before finalizing Protocol v1. The evaluation is recorded in [02-protocol.md](02-protocol.md), Appendix A. **Protocol v1 was changed from HMAC-16 to AES-256-GCM authenticated encryption**; the HKDF-derived keys, nonce construction, replay rules and golden vectors are described in the final spec. The Phase 0 text above remains a historical record of the initial proposal.
