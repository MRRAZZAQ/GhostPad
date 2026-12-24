# `android/protocol` — Kotlin protocol mirror (Phase 1)

Pure Kotlin implementation of protocol v1. It accepts and returns byte arrays and has **no Android framework, socket or driver dependency**, so it can be verified on the JVM and later copied into the Android app.

```text
src/main/kotlin/phonepad/protocol/
  ProtocolConstants.kt   magic, versions, flags, directions, HKDF info strings
  ByteUtil.kt            little-endian scalars, UTF-8/ASCII text, hex helpers
  Models.kt              GamepadState, RumbleCommand, StatusInfo, payload records
  KeyDerivation.kt       HKDF-SHA256, AES-GCM nonce derivation
  ReplayWindow.kt        per-direction sequence validation
  Header.kt              16-byte header parse/write
  PacketCodec.kt         AES-256-GCM seal/open and all message encoders/decoders
src/test/kotlin/phonepad/protocol/
  VectorTestRunner.kt    consumes shared/protocol/vectors.json
```

Crypto uses only `javax.crypto` (`Mac "HmacSHA256"`, `Cipher "AES/GCM/NoPadding"` with a 128-bit tag), so the same code works on Android API 26+.

## Run the conformance tests

```powershell
powershell -ExecutionPolicy Bypass -File ..\..\tools\run-phase1-tests.ps1
```

or compile directly:

```powershell
$env:JAVA_HOME = '<path-to-jdk21>'
$kotlinc = (Get-Command kotlinc.bat).Source
$sources = Get-ChildItem src -Filter *.kt -Recurse | ForEach-Object FullName
& $kotlinc -include-runtime -d build/protocol-tests.jar $sources
& "$env:JAVA_HOME\bin\java.exe" -jar build/protocol-tests.jar
```

Expected: `Kotlin vectors: 27 passed, 0 failed, 27 total`.

Status: complete for Phase 1. The Android app includes these sources directly and implements the Stage 3 UI and UDP session in `../app` and `../core`.
