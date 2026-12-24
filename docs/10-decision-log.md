# Architectural decision log

| ID | Decision | Status | Reason / consequence |
|---|---|---|---|
| ADR-001 | Use HIDMaestro as the virtual XInput backend | Approved | MIT, actively maintained in 2026, real XInput Xbox 360 profile, rumble output events, multi-pad support. Requires admin + machine-local self-signed driver. |
| ADR-002 | Do not use ViGEm/ViGEmBus as primary dependency | Approved | Officially retired/archived Nov 2023; user requires maintained dependencies. Keep abstraction so it can be a fallback later. |
| ADR-003 | Do not use Nefarius VirtualPad | Approved | Commercial, business-partner only. |
| ADR-004 | Fresh modular codebase; GKME as design reference only | Approved | Tailored architecture and maintainability; avoids copying GPL‑3.0 source into this project. |
| ADR-005 | UDP for input and rumble on fixed PC port 27381 | Approved | Lowest latency; stale inputs can be dropped safely; no TCP head-of-line blocking. |
| ADR-006 | PIN pairing + HKDF + AES-256-GCM AEAD (HMAC-16 evaluated and rejected for payloads) | Approved | Secure local pairing without accounts/cloud; integrity **and confidentiality** over LAN; nonce uniqueness guaranteed by prefix + sessionId + sequence + direction. See protocol spec Appendix A. |
| ADR-007 | Phone-initiated discovery with unicast PC reply + manual IP fallback | Approved | Works on LAN and phone-hotspot subnets; robust to broadcast restrictions. |
| ADR-008 | Android API 26+, primary devices 13/14 | Approved | Covers VibrationEffect amplitude and VibratorManager detection on target phones. |
| ADR-009 | Intelligent L/R vibration merge with optional dual-actuator mapping | Approved | Honest handling of Android hardware limits; includes intensity control and test screen. |
| ADR-010 | Accept XInput slot-order limitation; offline games first | Approved | Windows cannot force player index; anti-cheat titles excluded from scope. |
| ADR-011 | No driver install, no security-setting change, no controller config change in Phase 0 | Approved | Explicit user restriction; Phase 0 is documentation + verification only. |
| ADR-012 | Pin HIDMaestro v2.4.2 with verified hashes | Approved | Authenticity before reliance; upgrade only after re-verification. |
