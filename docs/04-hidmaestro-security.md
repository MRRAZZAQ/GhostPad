# HIDMaestro: requirements, authenticity and security implications

## 1. What we verified in Phase 0

From the official GitHub API (`https://api.github.com/repos/hifihedgehog/HIDMaestro/releases/latest`) and a direct download of the x64 release:

| Check | Result |
|---|---|
| Repository | `hifihedgehog/HIDMaestro`, MIT license |
| Latest release | `v2.4.2`, author `hifihedgehog` |
| Draft / prerelease | `False` / `False` |
| Published | 2026-11-30T23:19:09Z |
| ZIP name | `HIDMaestro-v2.4.2.zip` |
| ZIP SHA-256 (published) | `3ad70c8e93a8984eb340faab3cbc72549432971cb8677b9c5eae5faa51a15f36` |
| ZIP SHA-256 (computed locally) | identical — **match** |
| `HIDMaestro.Core.dll` SHA-256 (release notes) | `ad4ca788f37a29cc4ef23e4d43e71f7352712cf7593afeee69580c2ead6072b0` |
| `HIDMaestro.Core.dll` SHA-256 (computed locally) | identical — **match** |
| Archive contents | SDK DLL, LICENSE, README, THIRD-PARTY-NOTICES, `HIDMaestroTest`, `HIDMaestroUninstall`, `HIDMaestroProfileCheck`, `HIDMaestroProfileExtractor` |
| Installation performed | **No** |
| Certificate/driver changes performed | **No** |

Local verification copy: `<download-dir>\expanded\`.

## 2. Driver model

### x64 Windows (this project's target)

- HIDMaestro installs a **UMDF2 user-mode driver** package. It has **no kernel driver of its own** on x64, so it cannot blue-screen the machine from its own code.
- The package is **signed on the local machine** with a self-signed certificate that HIDMaestro creates and adds to the machine's **Trusted Root** and **Trusted Publishers** stores.
- No EV certificate is needed and **no `testsigning` boot mode** is required.
- **Administrator privileges are required** to install the driver and to create virtual controllers.

### ARM64 Windows (not our current target)

- Windows ARM64 does not accept that self-signed UMDF2 package. HIDMaestro instead uses a **USB/IP backend** with a kernel-mode host-controller driver from `usbip-win2` that HIDMaestro carries and installs.

### Unsupported

- Windows in **S mode** cannot install the driver.

## 3. Security implications (plain language)

1. **You trust a locally generated certificate.** HIDMaestro adds a certificate to machine-level trust stores. This is a deliberate, visible change to Windows trust configuration. Only accept it from the official, hash-verified release.
2. **An elevated process is required.** The companion (or a one-time install step) runs as Administrator. Keep it scoped to this app; do not run unrelated code in that process.
3. **The virtual device is indistinguishable from an Xbox 360 pad to games.** That is the whole point, but it means anti-cheat or DRM may reject it. This is expected and documented, not a malfunction.
4. **Network attack surface is minimal but real.** Any device on the same private network that learns the PIN could pair. Use a random 6-digit PIN, keep the Wi-Fi network trusted, and never expose UDP 27381 to the internet.
5. **Input is authenticated and encrypted (v1 final).** AES-256-GCM prevents forged/altered packets and hides payload contents on the LAN. HMAC-16 was evaluated and replaced; see protocol spec Appendix A.
6. **Older ViGEm/HidHide updaters had a known domain/security issue** after the 2023 retirement. We are **not installing ViGEm**, so this does not apply — but do not install random older controller tools alongside this project.
7. **Pin the dependency.** Record the release tag and hashes above; do not silently upgrade HIDMaestro without re-verifying.

## 4. Trust boundaries

| Boundary | Protection |
|---|---|
| Phone app → companion | PIN pairing + AES-256-GCM AEAD + sequence/replay window |
| Companion → HIDMaestro SDK | Local process, official hash-verified DLL |
| HIDMaestro SDK → driver | Vendor's own protocol; machine-local signed package |
| Companion → game | Standard Windows XInput; no hooks or proxy DLLs |
| Internet | None used; no cloud dependency |

## 5. Safe-use rules for development

- Do not install the driver until Phase 2 and explicit user approval.
- Do not run the companion elevated from an untrusted directory.
- Do not load third-party HIDMaestro profiles from unknown sources.
- Keep the UDP firewall rule scoped to **Private** networks.
- Stop the companion and remove the virtual pad when not playing (see [07-rollback.md](07-rollback.md)).
- If the driver install is refused by policy, stop — do **not** disable driver signing or Secure Boot as a workaround.

## 6. Verification commands (re-run anytime)

```powershell
$asset = (Invoke-RestMethod -Uri 'https://api.github.com/repos/hifihedgehog/HIDMaestro/releases/latest' -Headers @{'User-Agent'='phonepad-check'}).assets | Where-Object name -eq 'HIDMaestro-v2.4.2.zip'
(Get-FileHash '<download-dir>\HIDMaestro-v2.4.2.zip' -Algorithm SHA256).Hash.ToLowerInvariant()
$asset.digest
```
