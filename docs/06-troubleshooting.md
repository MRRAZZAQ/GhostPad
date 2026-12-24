# Troubleshooting

Applies to Phase 2+; Phase 0 installed nothing, so no runtime issues can exist yet.

## Driver / Windows

| Symptom | Likely cause | Action |
|---|---|---|
| HIDMaestro install refused with an error | Windows policy, unsupported edition (S mode), or build incompatibility | Do **not** disable Secure Boot or `testsigning`. Confirm Windows 11 Pro x64, run elevated, test with `HIDMaestroTest.exe` first, stop if it still fails. |
| UAC/certificate prompt | Expected: local self-signed UMDF2 package | Accept only if the binary hash matches [04-hidmaestro-security.md](04-hidmaestro-security.md). |
| No second controller in `joy.cpl` | Companion not elevated, virtual pad not started, or driver install failed | Run companion as Administrator, use tray "Start virtual pad", check logs. |
| Game sees only one controller | Game started before virtual pad; XInput slot enumeration | Connect physical pad first, start companion, restart game. In-game controller assignment may be needed. |
| Anti-cheat error / game refuses to launch | Virtual device rejected | Use offline modes; Fall Guys online and similar titles are out of scope. |
| Physical Cosmic Byte pad stops working | Unrelated driver/install conflict | We never hide or filter it; check Device Manager, remove other controller utilities, then use [07-rollback.md](07-rollback.md) if needed. |

## Network / discovery

| Symptom | Likely cause | Action |
|---|---|---|
| Phone cannot find PC | Broadcast blocked on hotspot/OEM firmware; firewall | Enter PC IP manually in phone settings; confirm inbound UDP 27381 allowed on Private networks. |
| PC IP changed | DHCP lease renewed | Re-read IP from tray UI and update phone profile. |
| Connects then drops after pairing | PC controller startup can take longer than the pairing wait, or traffic is being lost | Use Ghostpad 0.6.2 or newer; keep both devices on the same Wi-Fi and check PC packet counters. |
| Discovery works on LAN but not hotspot | Hotspot client isolation or broadcast restriction | Use manual IP (`192.168.137.x` gateway range is typical), keep phone screen on. |
| High latency / rubber-banding | Wi-Fi congestion, power saving, 2.4 GHz interference | Use 5 GHz if available, disable battery optimization for the app, keep screen on, lower send rate to 60 Hz if unstable. |

## Input

| Symptom | Likely cause | Action |
|---|---|---|
| Stick drifts at center | Dead zone too small or touch offset | Increase dead zone in profile settings; recalibrate. |
| Buttons feel unresponsive | Send rate too low / packet loss | Set 120 Hz, check status counters. |
| Triggers stuck | Missed release event on touch cancel | Restart controller surface; report with logs (Phase 3+ bug). |
| Both sticks move together | Multi-touch pointer tracking bug | Report with reproduction steps; check phone supports multi-touch. |

## Vibration

| Symptom | Likely cause | Action |
|---|---|---|
| No vibration in game | App backgrounded, `VIBRATE` permission denied, or game sends no rumble | Keep controller in foreground; grant permission; use settings vibration test to isolate. |
| Vibration weak or on/off only | `hasAmplitudeControl()` false | Expected hardware limitation; adjust intensity slider. |
| Left/right feels identical | Single physical actuator | Expected; see architecture §7. |
| Vibration continues after game closes | Stale continuous command | App should cancel on session timeout; tap Stop / disconnect. |

## Diagnostics to collect

- Companion log (structured, timestamps, sequence numbers).
- Phone app status screen: PC IP, session ID, packet rx/tx, drops, RTT.
- `Get-PnpDevice -Class HIDClass` output around test time.
- Windows build: `winver`.
- HIDMaestro version and SDK hash.
