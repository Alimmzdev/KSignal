# Changelog

This file tracks user-facing changes in SignalR Klient, formerly KSignal.
Dates follow GitHub Releases in UTC. See [Versions and upgrades](docs/versions.md)
for the source-only [0.3.0 tag](https://github.com/Alimmzdev/SignalR-Klient/tree/v0.3.0)
and the 0.4.0 through 0.19.0 development snapshots.

## [Unreleased]

### Added

- Published a searchable [Dokka API reference](https://signalr-klient.alimmz.dev/api/) alongside the guides.
- Added a [Kotlin cookbook](COOKBOOK.md) with examples for authentication, streaming and reconnects.

### Changed

- Replaced the Compose echo demo with a [two-way chat](composeApp/README.md) for Android and desktop. The sample server now serves chat at `/chat` and keeps the echo endpoint at `/hub`.

## [1.0.0-RC1] - 2026-12-19

First release candidate under the SignalR Klient name. Changes below cover the full upgrade from 0.2.0.

### Breaking changes

- Replace `dev.alimmz:ksignal:0.2.0` with `dev.alimmz:signalr-klient:1.0.0-RC1` and switch imports from `dev.alimmz.ksignal` to `dev.alimmz.signalr.klient`. The package change breaks binary compatibility. Rebuild modules that expose library types. See the [migration guide](docs/migration.md).
- For source builds, the Gradle module changed from `:ksignal` to `:signalr-klient`.

### Added

- Added Server-Sent Events, Long Polling, negotiation redirects and optional transport fallback.
- Added MessagePack over WebSockets and Long Polling, including binary values, timestamps and custom extensions.
- Added cancellable server streams, multiple client uploads and duplex streaming with Kotlin Flow.
- Added client results, invocation deadlines, custom retry policies, dynamic URLs and stateful reconnect for negotiated WebSockets.
- Added custom headers, WebSocket bearer authentication, typed connection failures and extension points for protocols and transports.
- Added connection metrics, diagnostics and a runtime switch for message content logging. Content logging defaults to off.

### Changed

- SSE and Long Polling now consult the token factory on each HTTP request. Cache valid tokens and coordinate concurrent refreshes.

## [0.2.0] - 2026-12-15

### Added

- Added Kotlin arguments to `send` and `invoke`, plus `hubArg` for serializable models.
- Added support for events with zero or multiple arguments, scoped listeners and listener removal.
- Exposed negotiated connection IDs, disconnect causes and multiple lifecycle callbacks.

### Changed

- Added `Disconnecting` to `HubState`. Update exhaustive Kotlin `when` expressions to handle it.

## [0.1.0] - 2026-12-14

### Added

- Released KSignal for Android, iOS, JVM and browser WasmJS as `dev.alimmz:ksignal:0.1.0`.
- Added Ktor WebSockets with optional negotiation, JSON protocol v1, typed events, suspending hub calls, automatic reconnect and keepalives.

[Unreleased]: https://github.com/Alimmzdev/SignalR-Klient/compare/v1.0.0-RC1...main
[1.0.0-RC1]: https://github.com/Alimmzdev/SignalR-Klient/releases/tag/v1.0.0-RC1
[0.2.0]: https://github.com/Alimmzdev/SignalR-Klient/releases/tag/v0.2.0
[0.1.0]: https://github.com/Alimmzdev/SignalR-Klient/releases/tag/v0.1.0
