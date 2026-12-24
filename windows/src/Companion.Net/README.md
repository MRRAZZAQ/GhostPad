# `Companion.Net`

UDP companion listener, session/pairing state, monitoring and statistics.

Status: **Stage 1 implemented** (no driver or system changes).

- `UdpCompanion`: UDP listener on a configurable port (default 27381), broadcast-capable socket, DISCOVER/OFFER, PAIR_REQUEST/PAIR_RESPONSE, authenticated INPUT, PING/PONG, RUMBLE forwarding, STATUS, error datagrams, endpoint pinning and connection-timeout cleanup.
- `SessionManager`: PIN verification against pending discovery offers, CSPRNG server nonces and non-zero random session IDs, HKDF provisioning/session keys, endpoint pinning and timeout state.
- `CompanionSession`: per-direction replay windows, next-sequence allocation (skips zero on wrap), last-activity tracking.
- `ConnectionStatistics`: received/dropped/auth-failure/sequence-gap/input counters and bounded RTT samples with median/p95.
- RTT uses a single outstanding PC→phone PING correlated with the next authenticated PONG.

Tests in `windows/tests/Companion.Net.Tests` exercise the real codec over loopback UDP with a synthetic phone.
