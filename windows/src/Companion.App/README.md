# `Companion.App`

Stage 2 console host (not a tray app yet).

```text
Companion.App [--port 27381] [--pin 123456] [--log path] [--pc-name name] [--null-backend]
```

- Defaults to a cryptographically random six-digit PIN printed once at startup if `--pin` is omitted.
- Uses the HIDMaestro Xbox 360 backend by default. Run as Administrator before pairing.
- `--null-backend` selects the hardware-free test backend.
- Prints private IPv4 addresses for active Wi-Fi/Ethernet adapters, install id, listener port and backend status. Virtual adapters are hidden to avoid confusing them with the LAN address.
- Logs structured status every 5 seconds: session id, RTT (last/median/p95), input and drop counters.
- Exits cleanly on Ctrl+C.

A Windows tray UI remains out of scope for Phase 2. The HIDMaestro SDK is the verified v2.4.2 build in `windows/vendor/hidmaestro/`.
