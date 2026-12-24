# Phase 4 connectivity and hotspot hardening

Date: 2026-12-22

## Implemented

- Android discovery now sends to limited broadcast and each active non-loopback IPv4 interface's directed broadcast address. This covers LAN subnets and phone-hotspot subnets where `255.255.255.255` alone can be ignored.
- A manually entered PC address is tried first. If it does not answer, the app falls back to broadcast discovery.
- After a successfully paired session drops, the phone reopens its UDP socket and searches the last PC address first, then falls back to broadcast. Retry delay grows through 2, 4, 8 and 10 seconds, and resets after pairing succeeds.
- A stale PC session returning “already paired” is retried, allowing the Windows session expiry to clear after a Wi-Fi interruption. Wrong PIN and unsupported protocol errors stop instead of retrying forever.
- The connection form now explains same-Wi-Fi and phone-hotspot setup and tells users where to get the manual PC address.
- The Windows startup screen lists private addresses only from active Wi-Fi/Ethernet adapters and omits common virtual adapters, reducing confusion between a real LAN address and WSL/Hyper-V addresses.

## Validation still needed

- Physical phone-to-PC tests on a home Wi-Fi LAN and on an Android phone hotspot.
- Verify auto-discovery on both networks, manual IP fallback, disconnect/reconnect after Wi-Fi is toggled, and pairing after the PC companion is restarted.
- Record phone model, Android version, network topology, whether the Windows firewall allowed the companion on the Private network, and connection result.

The app does not create or modify Windows firewall rules. If Windows Firewall blocks discovery or pairing, allow Ghostpad on the trusted Private network in Windows' prompt/settings.
