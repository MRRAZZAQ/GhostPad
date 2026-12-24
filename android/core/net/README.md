# `android/core/net`

`PhoneSessionClient` supports directed IPv4 subnet broadcast and limited broadcast discovery, direct manual IPv4 discovery, six-digit PIN pairing, AES-GCM input at 120 Hz, PING/PONG heartbeats, replay validation, STATUS and RUMBLE receive. After an established session drops, it reopens its UDP socket, retries the last PC address first, then falls back to broadcast discovery with bounded backoff. Initial PIN or protocol failures remain explicit and stop the attempt. See [protocol v1](../../../docs/02-protocol.md).
