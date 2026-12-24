# Windows companion (scaffold)

C# / .NET 10 tray application. Receives controller state over UDP, feeds a HIDMaestro virtual Xbox 360 controller, and forwards XInput force-feedback output back to the phone.

Planned projects under `src/`:

- `Companion.Core` — state models, logging, lifecycle.
- `Companion.Protocol` — packet encode/decode (mirrors [docs/02-protocol.md](../docs/02-protocol.md)).
- `Companion.Net` — UDP listener, discovery responder, pairing, reconnection.
- `Companion.VirtualPad` — `IVirtualPadBackend` abstraction + HIDMaestro implementation.
- `Companion.App` — tray/status UI, status display, install helpers.

Status: scaffold only. No C# sources or project files created yet.
