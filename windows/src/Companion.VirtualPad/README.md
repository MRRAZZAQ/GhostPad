# `Companion.VirtualPad`

Driver isolation boundary for the virtual controller.

Status: **HIDMaestro backend implemented**. The driver was compatibility validated on Windows 11 Pro (see [Stage 2 baseline](../../../../docs/13-stage2-baseline.md)).

- `IVirtualPadBackend`:
  ```text
  Connect() / Disconnect()
  Submit(GamepadState state)
  event RumbleReceived(RumbleCommand command)
  ```
- `NullVirtualPadBackend`: headless test backend that records submitted states and can inject force-feedback commands. Touches no hardware.
- `HidMaestroVirtualPadBackend`: creates one `xbox-360-wired` device, maps protocol buttons, D-pad, sticks and triggers to the SDK, and forwards decoded motor values as protocol rumble commands. It never enumerates or modifies physical controllers.

`Companion.App` uses the HIDMaestro backend by default. Run it as Administrator before pairing so HIDMaestro can create the virtual device. Use `--null-backend` to run the network companion without touching a driver.

The pinned SDK is in `windows/vendor/hidmaestro/`; its release hash is recorded in [13-stage2-baseline.md](../../../../docs/13-stage2-baseline.md).
