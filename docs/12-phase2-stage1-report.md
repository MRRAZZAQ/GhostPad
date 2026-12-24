# Phase 2 Stage 1 report — Windows companion core

Date: 2026-12-21

## Scope completed

Stage 1 is complete with **no system-level changes**: no driver install, no certificate install, no service changes, no firewall rules, no driver-security changes and no controller configuration changes.

Implemented:

| Requirement | Implementation |
|---|---|
| UDP listener | `Companion.Net/UdpCompanion.cs`; configurable port (default 27381), IPv4 bind, broadcast-enabled socket, async receive loop, structured error datagrams |
| Secure session management / pairing | `Companion.Net/SessionManager.cs`; PIN verification against per-discovery provisioning keys, busy/wrong-PIN/malformed outcomes, endpoint pinning, session expiry |
| Cryptographically secure random session generation | `RandomNumberGenerator` for 8-byte server nonces, 16-byte install id, non-zero 4-byte session ids; HKDF-SHA256 session keys |
| Connection monitoring / latency | `Companion.Net/ConnectionStatistics.cs`; received/dropped/auth-failure/sequence-gap/input counters, bounded RTT window with last/median/p95; `PING`/`PONG` correlation and 5000 ms silence timeout |
| `IVirtualPadBackend` abstraction | `Companion.VirtualPad/IVirtualPadBackend.cs` plus `NullVirtualPadBackend` test implementation; rumble callback forwarding |
| Structured logging / error handling | `Companion.Core/Logging.cs`; console + optional file sink, in-memory test sink, consistent categories, centralized `ProtocolException` → protocol `ERROR` mapping |
| Console host | `Companion.App/Program.cs`; `--port`, `--pin`, `--log`, `--pc-name`, periodic status logs, clean Ctrl+C shutdown |

Protocol v1 remains unchanged. All post-discovery traffic stays AES-256-GCM with exact-header AAD and the shared nonce/sequence rules.

## Verification

### Build

```text
dotnet build windows/Companion.slnx
Build succeeded. 0 Warning(s), 0 Error(s)
```

### Tests

```text
dotnet test windows/Companion.slnx --nologo
Companion.Protocol.Tests: 40 passed, 0 failed
Companion.Net.Tests:       9 passed, 0 failed
```

Network tests use real loopback UDP sockets with a synthetic phone built on the same `Companion.Protocol` codec. Covered:

1. Discovery + pairing creates a session and connects the backend.
2. Offers use fresh server nonces and a stable install id.
3. Wrong PIN is rejected with `ERROR(0x0003)` and no session.
4. Input reaches the backend; a rogue endpoint is rejected with `UNKNOWN_SESSION`.
5. Replay and bad authentication are rejected and counted.
6. `PING`/`PONG` produces an RTT sample; silence expires the session and disconnects the backend.
7. Backend force feedback is forwarded as an encrypted `RUMBLE` datagram.
8. Unsupported header version is rejected with `ERROR(0x0007)`.
9. Session-manager-generated session ids are unique and non-zero.

### Phase 1 regression

```text
tools/run-phase1-tests.ps1
C# xUnit: 40 passed, 0 failed
Kotlin vectors: 27 passed, 0 failed, 27 total
```

## System-state confirmation

Nothing in Stage 1 touched the operating system configuration. No HIDMaestro or ViGEm installation/update was performed in this stage. The verified HIDMaestro ZIP and DLL remain only in the temporary verification folder.

## Outstanding issues / limitations

- The virtual pad is a null backend in Stage 1; no XInput device exists yet.
- RTT correlation assumes a single outstanding PC→phone PING because the v1 `PONG` payload is empty and does not echo a token. This is sufficient for current statistics but is documented as a limitation.
- Broadcast discovery works on a broadcast-capable LAN; tests cover unicast discovery to loopback, not a physical phone/hotspot.
- No tray UI (intentionally deferred beyond Stage 1).
- No firewall rule was created. If the phone cannot reach the listener, the user must allow the app through Windows Defender when prompted; this is left as a manual decision.

## Stage 2 progress

Stage 2 elevated compatibility validation completed on 2026-12-21. The release hashes matched, the official test app exposed a second XInput device in slot 1 on Windows 11 Pro, and the physical controller stayed connected in slot 0. The official cleanup command removed the test controller and slot 1 became empty. See [13-stage2-baseline.md](13-stage2-baseline.md) for the machine-state record.

The companion now includes `HidMaestroVirtualPadBackend`, maps input state to the `xbox-360-wired` profile, and forwards decoded motor output as protocol rumble. A full Windows solution rebuild succeeded with 0 errors. It reported two `NU1900` warnings because NuGet's vulnerability feed was unreachable in this environment. End-to-end phone input and rumble verification remains outstanding.

Secure Boot will not be disabled, `testsigning` will not be enabled, and no Windows driver-security setting will be modified.
