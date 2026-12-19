# Metrics and performance

Available in the [0.16.0 snapshot](./versions#v0160). Metrics are opt-in. The library stores counters in memory and sends no telemetry.

## Inspect a connection

```kotlin
import dev.alimmz.signalr.klient.*
import io.ktor.client.HttpClient

suspend fun measure(client: HttpClient, url: String): HubMetrics {
    val hub = HubConnectionBuilder.create(url)
        .withHttpClient(client)
        .withMetrics()
        .withDiagnostics { level, message -> println("$level $message") }
        .build()
    try {
        hub.start()
        hub.invoke<String>("Echo", "hello")
        return checkNotNull(hub.metrics).value
    } finally {
        hub.stop()
    }
}
```

`metrics` is a nullable `StateFlow<HubMetrics>`. It stays null unless enabled. Snapshots accumulate over the lifetime of the hub, across stops and reconnects. Subtract two snapshots for an interval. A slow collector may skip intermediate snapshots. The JVM chat sample prints a snapshot with `METRICS=true`.

| Fields | Meaning |
| --- | --- |
| `messagesSent`, `messagesReceived` | Successful frame writes and complete decoded messages, including handshake, control frames and replays. |
| `bytesSent`, `bytesReceived` | SignalR payload bytes at the transport boundary, including framing. Text uses UTF-8. Excludes HTTP negotiation, SSE envelopes, WebSocket headers, TLS and TCP. |
| `activeCalls`, `successfulCalls`, `failedCalls`, `cancelledCalls` | Invocation and upload outcomes through hub completion. Caller cancellation counts separately. Excludes streams, send-only calls and subsequent typed result conversion. |
| `timedOutCalls`, `lastCallDurationUs` | Configured invocation timeouts are a subset of failures. Duration covers the most recent successful call in microseconds, including upload time. |
| `reconnectAttempts`, `reconnects`, `statefulResumes` | Attempts and successful recoveries include stateful retries. Resumes count only successful stateful recoveries. |
| `connectionFailures`, `lastFailureStage`, `lastHttpStatus` | Connection attempt or session failures, including failed transport startups. Explicit hub Close messages are excluded. HTTP status is optional. |

Diagnostics report invocation errors and timeouts without payloads or server error text. Metrics contain no URLs, credentials or message contents. Configure logging on your injected Ktor client separately.

## Message content logging

Available in the [0.19.0 snapshot](./versions#v0190). Content logging starts disabled. Register a diagnostic sink, then enable it only for the time you need.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withDiagnostics { level, message -> println("$level $message") }
    .build()

hub.start()
try {
    hub.logMessageContent = true
    hub.invoke<String>("Echo", "hello")
} finally {
    hub.logMessageContent = false
    hub.stop()
}
```

Use `withMessageContentLogging()` before `build()` to start enabled. The flag belongs to one hub and survives reconnects and restarts. Switching it off keeps normal diagnostics active. Only `withDiagnostics` receives the content, at `LogLevel.Debug`. Keep the callback fast.

Entries start with `Sent hub message` or `Received hub message`. They show the decoded JSON-shaped representation of invocations, stream items, completions, stream invocations and cancellations, including MessagePack traffic. Stateful replays do not produce duplicate entries. The logger skips negotiation, handshake, transport credentials, headers and control frames. It masks completion errors and common sensitive object fields such as `password`, `authorization`, `apiKey` and keys ending in `token`. Nested data is limited to 32 levels.

**Privacy warning.** Free text, positional arguments, URLs inside payloads and unrecognized fields may contain personal data or secrets. Use test data and a private sink. Disabling logging cannot retract earlier entries.

## Reproduce the load test

The GitHub Actions interop job starts ASP.NET Core 8 on loopback and writes a table to the job summary. To reproduce it, start the [integration hub](./messagepack#run-the-integration-test) and run the following in PowerShell.

```powershell
$env:KSIGNAL_INTEROP_URL = "http://127.0.0.1:39511/hub"
$env:KSIGNAL_REPORT = Join-Path $env:TEMP "signalr-report.md"
.\gradlew.bat :signalr-klient:jvmTest --tests dev.alimmz.signalr.klient.CloudLoadTest --rerun
Get-Content $env:KSIGNAL_REPORT
```

Each protocol uses WebSockets with metrics enabled. After 200 warmups, 32 workers verify 2,000 Echo calls with unique multilingual strings. The report includes throughput, median and 95th percentile round-trip time and framed bytes. A separate burst launches 1,000 coroutines on one connection per protocol. The test also races calls against concurrent stop requests on 20 connections. Weak-reference collection is observational because JVM garbage collection timing varies.

The common tests simulate 50 transport drops with 20 pending calls each. They verify session cleanup and that no calls remain active. CI checks correctness without fixed speed thresholds. Shared runners, JVM warmup and protocol order influence results. Measure on target devices before making mobile performance or battery claims.

## Runtime checks

[Runtime CI](https://github.com/Alimmzdev/SignalR-Klient/actions/workflows/runtime.yml) starts ASP.NET Core 8 on each Linux runner. An Android API 34 emulator using Ktor OkHttp and Chrome Headless using Ktor JS run the same direct WebSocket probe. The hub aborts each live connection three times. The probe checks reconnect callbacks, a multilingual echo before and after each interruption, and shutdown with no active calls. This covers transport loss while the device remains online.

The JVM load job also reuses one negotiated hub for ten start, interrupt, reconnect and stop cycles. Each pending invocation must fail on disconnect. Each recovery must produce a new connection ID and a working echo. The job checks active calls after each stop and reports whether the reused hub was garbage collected. These observations do not establish leak freedom on other runtimes.

See the [Compose sample and test commands](https://github.com/Alimmzdev/SignalR-Klient/tree/main/composeApp) for local setup.
