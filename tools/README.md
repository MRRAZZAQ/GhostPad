# Tools and diagnostics

## `run-phase1-tests.ps1`

Reproduces the entire Phase 1 verification in one command:

```powershell
powershell -ExecutionPolicy Bypass -File tools\run-phase1-tests.ps1
```

It regenerates `shared/protocol/vectors.json`, runs the C# xUnit suite, then compiles and runs the Kotlin JVM conformance runner. Expected: 40 C# tests passed, 27/27 Kotlin vectors passed. See [docs/11-phase1-report.md](../docs/11-phase1-report.md).

The script uses the per-user `.NET 10 SDK`, portable JDK 21 and portable Kotlin 2.5.0 installed during Phase 1; adjust the paths at the top if you install them machine-wide.

Phase 0 verification commands are recorded in [docs/00-phase0-report.md](../docs/00-phase0-report.md). No other scripts have been committed yet.
