# Rollback and uninstall (planned)

**Current state after Stage 2 validation:** the temporary HIDMaestro test controller was removed and the physical controller remains connected. The .NET 10 SDK (`10.0.405`) is installed. The certificate HIDMaestro's test certificate remains in `LocalMachine\Root` and `LocalMachine\TrustedPublisher`. No PhonePad firewall rule was created. See [13-stage2-baseline.md](13-stage2-baseline.md) for the full record.

## Planned rollback order (Phase 2+)

1. **Stop play** in the game.
2. **Dispose the virtual controller** from the companion tray UI ("Stop virtual pad"). The companion's normal shutdown/dispose removes the virtual device.
3. **Close the companion** normally. If it was killed, the next companion start performs HIDMaestro's stale-device sweep.
4. **Verify the physical Cosmic Byte controller** still appears in `joy.cpl` and works. We never hide/filter it, so it should be unaffected.
5. **Remove HIDMaestro** using the official tool from the verified release:
   - Run `HIDMaestroUninstall\HIDMaestroUninstall.exe` **as Administrator**.
   - Confirm no HIDMaestro/Xbox 360 virtual device remains in `joy.cpl` / Device Manager.
6. **Remove the locally trusted certificate only if you want to fully undo HIDMaestro's trust change** — identify the HIDMaestro-created certificate by issuer/subject before deleting it. Do not delete unrelated certificates. If unsure, leave it; it is inert without the driver.
7. **Remove the firewall rule** if one was added:
   ```powershell
   Remove-NetFirewallRule -DisplayName "PhonePad Companion UDP 27381"
   ```
8. **Delete project build output** (`windows/**/bin`, `obj`) if desired; source/docs remain.
9. **Optionally uninstall .NET 10 SDK** via `winget uninstall --id Microsoft.DotNet.SDK.10 --exact` if it was installed only for this project.
10. **Delete the verified release copy** in the temp folder if no longer needed.

## What rollback must NOT do

- Must not disable devices, change the physical controller's driver, or run HidHide.
- Must not change Secure Boot or driver-signing policy.
- Must not remove other applications' virtual controllers — use HIDMaestro's own cleanup which targets only its devices.

## Recovery if something goes wrong

- Re-run HIDMaestro's official uninstaller elevated.
- Use Device Manager → View hidden devices → remove stale HIDMaestro/Xbox 360 virtual devices if present.
- Reboot only if a device node refuses removal.
- Restore from a system restore point as a last resort (only if one was created deliberately before driver install).
