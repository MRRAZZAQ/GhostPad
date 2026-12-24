# `Companion.Core`

Shared protocol-independent models (`GamepadState`, `RumbleCommand`, `StatusInfo`) and structured logging.

Status: **Stage 1 implemented**.

- `IAppLogger` with `ConsoleLogger` (console + optional file sink) and thread-safe `MemoryLogger` for tests.
- `LogLevel`, `LogEntry`, and extension helpers (`Trace`, `Debug`, `Info`, `Warning`, `Error`).
- No driver, socket or UI dependencies.
