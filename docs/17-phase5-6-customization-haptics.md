# Phases 5 and 6: controller profiles and haptics

Date: 2026-12-22

## Phase 5: customization and profiles

- The Arrange mode continues to move every control and resize the selected control independently.
- Settings now includes controller profiles. Create, load, save and delete named profiles; each stores all control positions and sizes, stick dead zone, stick response and rumble intensity.
- The built-in Default profile cannot be deleted. Profile data is stored locally in Android private preferences; no account or network service is involved.
- Loading a profile immediately updates the live controller layout and stick and rumble settings.

## Phase 6: haptics

- Settings reports whether a vibrator is available and whether variable vibration amplitude is supported.
- Soft, Medium and Strong test pulses use the saved intensity. Phones without a vibrator clearly report that rumble is unavailable.
- Windows rumble continues to map to the phone's single default vibrator; separate left/right motors cannot be reproduced as independent physical actuators on a typical phone.

## Verification status

Windows protocol and network suites pass (40 and 10 tests); all 27 Kotlin protocol vectors pass. GitHub built Ghostpad 0.6.2, installed here as `Ghostpad-debug.apk`. USB installation on an Android phone confirmed the app launches without a crash. On-device checks verified scrolling reaches all three haptics test buttons, the Soft test returns without a crash, and a temporary named profile can be saved, activated, and deleted.

The first real PC pairing uncovered a 1.5-second response deadline shorter than HIDMaestro startup on this PC. Ghostpad 0.6.2 raises the phone pairing wait to 10 seconds, increases the PC idle timeout to 5 seconds, and refreshes the PC session deadline after controller startup. A two-second delayed-backend regression test passes. With 0.6.2, the phone paired to the PC on Wi-Fi and remained connected during the check. The PC received about 14,600 input frames with two dropped packets; measured RTT median was 10–15 ms and recent p95 was about 26–32 ms. Windows XInput showed neutral axes at idle, the phone A button as XInput button `0x1000` while held and clear after release, and the left stick clamped at `LX=32767` when dragged beyond its drawn circle, then returned to zero on release.

Still to verify physically: rotate the phone to the opposite landscape side; move and resize controls by hand; check the right stick and remaining buttons; confirm the vibration can be felt and check PC rumble; test a game and physical-controller coexistence; test phone-hotspot pairing and reconnect after Wi-Fi interruption. These checks were paused at the user's request and are the next work to resume.
