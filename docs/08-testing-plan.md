# Practical testing procedure

Phase 7 includes the automated checks and the physical-device matrix below. Each device test should record date, Windows build, phone model/Android version, Wi-Fi band, send rate, and result.

## Tools

- Windows: `joy.cpl`, an XInput state reader, companion status UI, Device Manager, optional Wireshark on UDP 27381.
- Android: app status overlay (session, tx/rx, drops, RTT), vibration test screen.
- Games: offline Tekken, Mortal Kombat, FIFA/EA FC, WWE; one single-player story title. **Fall Guys online is excluded** (anti-cheat).

## 1. Button input accuracy

1. Open the phone controller screen and `joy.cpl` (or XInput reader) on PC.
2. Press/release each control individually: D-pad 4 directions, A/B/X/Y, LB/RB, Start/Back, L3/R3.
3. Verify exactly one button toggles in the reader, no ghosting, release registered within one tick.
4. Repeat with all buttons held simultaneously (rollover check).
Pass: 100% correct mapping, no stuck buttons.

## 2. Analog joystick accuracy

1. Slowly move each stick through center, edges and diagonals.
2. Observe XInput axis values; check range reaches −32768..32767, center rests near 0.
3. Verify dead zone removes jitter at rest and that sensitivity curve matches the setting.
4. Repeat with two thumbs moving both sticks at once.
Pass: smooth full-range motion, correct axes, no cross-talk.

## 3. Trigger accuracy

1. Press LT/RT lightly, halfway and fully; verify 0..255 range.
2. Release and confirm return to 0.
3. Press both together.
Pass: monotonic values, no stuck triggers.

## 4. Input latency

1. Enable the app's latency overlay (phone timestamp echoed in PC status).
2. Tap a button 30 times while recording companion timestamps; compute median and p95 end-to-end.
3. Repeat on 2.4 GHz, 5 GHz, and hotspot.
Pass/target: median ≤ 30 ms on LAN, document p95 and outliers. Any value above ~50 ms triggers investigation (power saving, band, distance).

## 5. Packet loss / connection stability

1. Run for 10 minutes at 120 Hz; record tx, rx, sequence gaps, auth failures.
2. Walk to the edge of Wi-Fi coverage briefly, then return.
3. Verify no duplicate/stale inputs and automatic reconnection.
Pass: < 1% loss in normal conditions; no stuck state after disturbance.

## 6. Wi-Fi LAN connectivity

1. Connect both devices to the same router network.
2. Auto-discover, pair, verify input and rumble.
3. Also test manual IP entry.
Pass: both discovery paths work; status shows correct PC IP.

## 6A. Phase 4 hotspot and reconnect checks

1. On the same Wi-Fi, test auto-discovery and then enter the PC LAN address manually.
2. Enable the phone hotspot, connect the PC to it, and test auto-discovery. If the hotspot blocks broadcasts, enter the private PC address printed by the companion.
3. While paired, toggle Wi-Fi off and back on. Verify that the phone clears held input, shows reconnect progress, then pairs again without re-entering the PIN.
4. Restart the PC companion while paired and verify that the phone reconnects after the PC returns.
5. Enter a wrong PIN while starting a fresh connection and verify that the app reports the error once instead of retrying continuously.

Pass: both discovery modes can be diagnosed, established sessions retry after temporary network loss, and permanent pairing errors remain visible without retry loops.

## 7. Mobile hotspot connectivity

1. Enable phone hotspot; connect PC to it.
2. Open app; attempt discovery.
3. If broadcast is blocked, enter PC IP shown in tray UI.
4. Verify input, rumble and reconnection after toggling PC Wi-Fi off/on.
Pass: fully playable with no internet access (verify by disabling other internet paths).

## 8. Reconnection after disconnection

1. While paired, force-close phone Wi-Fi for 5 s, then restore.
2. Observe companion status: disconnected → searching → connected.
3. Confirm no game crash and inputs resume.
Pass: reconnect within ~5 s of network return; no stale buttons held.

## 9. Vibration feedback

1. Run the app's settings vibration test at 25/50/75/100% intensity; record perceived strength.
2. In a game with rumble, trigger a known event (collision, engine) and verify phone vibrates.
3. If two actuators are detected, test whether they feel distinct; otherwise verify combined behavior.
4. Background the app and confirm documented no-vibration behavior.
Pass: test effect works; in-game rumble arrives; intensity slider changes strength.

## 10. Simultaneous physical + virtual controllers

1. Connect Cosmic Byte pad first; start companion; verify two XInput devices.
2. Move both sticks / press buttons on each; verify independent state.
3. Stop companion; verify physical pad still works.
4. Restart companion; verify physical pad unaffected.
Pass: independent operation in both directions; no interference.

## 11. Local multiplayer compatibility

1. Launch an offline game supporting two controllers.
2. Assign devices in-game; confirm P1 physical, P2 phone (or document actual slot mapping).
3. Play a short session with both players; check simultaneous inputs.
4. Repeat per title: Tekken, Mortal Kombat, FIFA/EA FC, WWE.
Pass: both players controllable simultaneously. Record per-game slot behavior. Non-supporting games must be documented, not "fixed" via hacks.

## 12. Regression / safety checks

- No HidHide or physical-controller filter installed.
- No driver-signing/Secure Boot change.
- Firewall rule scoped to Private only.
- Rollback procedure tested once on a non-critical session.
